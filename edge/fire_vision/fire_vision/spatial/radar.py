"""TI IWR6843LEVM mmWave radar (SDK 3.5 Out-of-Box Demo) → moving-person detections for the live uplink.

Demo purpose: when smoke hides the camera (and Gemma), the radar still sees a person who moves
(a waving hand). Every detection goes to the server through ``LiveUplink.offer_radar`` and shows
up on the app map as a "radar detection" marker next to the Gemma markers.

Pipeline (one thread, ``RadarReceiver``):
  serial CLI port  ← cfg lines (clutterRemoval on: only moving points are reported)
  serial data port → ``PacketParser`` (TLV frames, 10 fps) → ``MotionDetector`` (densest cluster of
  moving points over the last few frames) → ``on_detection(detection)``

Scope (docs/intent/레이더_실시간_마커_시연.md): any motion counts as a person candidate. A person who
lies still, breathing/vital signs, people-vs-object classification and SSD recording are out of scope.

Radar frame: x right, y forward, z up (m), seen from the radar. ``radar_to_optical`` moves a point
into the depth camera optical frame (X right, Y down, Z forward) using the mounting offset, so the
uplink can place it in session coordinates with the camera pose.
"""
from __future__ import annotations

import logging
import math
import struct
import threading
import time
from collections import deque
from dataclasses import dataclass
from pathlib import Path

import numpy as np

log = logging.getLogger("fire_vision.radar")

MAGIC = b"\x02\x01\x04\x03\x06\x05\x08\x07"
HEADER_LEN = 40  # SDK 3.x: magic(8) + 8 x uint32
MAX_PACKET = 1 << 16
TLV_DETECTED_POINTS = 1
TLV_SIDE_INFO = 7
DEFAULT_CFG = Path(__file__).resolve().parents[2] / "configs" / "radar" / "iwr6843_3d.cfg"

DEFAULTS = {
    "cli_port": "/dev/ttyUSB0",   # CP2105 Enhanced COM port (Windows: COM9 on the development PC)
    "data_port": "/dev/ttyUSB1",  # CP2105 Standard COM port (Windows: COM10)
    "cli_baud": 115200,
    "data_baud": 921600,
    "cfg": None,                  # default: configs/radar/iwr6843_3d.cfg
    "offset_m": [0.0, 0.0, -0.05],  # radar position seen from the camera: right, forward, up (m)
    "min_range_m": 0.35,          # the demo firmware drops returns closer than ~35 cm anyway
    "max_range_m": 6.0,
    "min_snr_db": 0.0,
    "min_abs_doppler_mps": 0.0,   # clutterRemoval already keeps only moving points
    "window_s": 0.35,             # frames combined for one decision (10 fps → 3-4 frames)
    "cluster_radius_m": 0.5,
    "min_points": 3,              # points in the cluster (all frames of the window)
    "min_frames": 2,              # frames that contributed (rejects single-frame glitches)
    "emit_interval_s": 0.25,      # at most 4 detections per second go to the uplink
    "retry_s": 2.0,               # reopen the ports after an error
    "stale_after_s": 3.0,         # no frame for this long while connected → reopen
}


def radar_settings(config):
    out = dict(DEFAULTS)
    out.update({k: v for k, v in (config or {}).items() if v is not None or k == "cfg"})
    out["cfg"] = str(out["cfg"] or DEFAULT_CFG)
    offset = out["offset_m"]
    if not (isinstance(offset, (list, tuple)) and len(offset) == 3):
        raise ValueError("radar.offset_m must be [right, forward, up] in metres")
    out["offset_m"] = [float(v) for v in offset]
    for key in ("min_range_m", "max_range_m", "window_s", "cluster_radius_m", "emit_interval_s", "retry_s",
                "stale_after_s"):
        out[key] = float(out[key])
        if out[key] < 0:
            raise ValueError(f"radar.{key} must be nonnegative")
    if out["max_range_m"] <= out["min_range_m"]:
        raise ValueError("radar.max_range_m must exceed radar.min_range_m")
    for key in ("min_points", "min_frames"):
        out[key] = int(out[key])
        if out[key] < 1:
            raise ValueError(f"radar.{key} must be at least 1")
    return out


def check_settings(config):
    """Fail at prepare time (not mid-session): settings valid, cfg file present, pyserial installed."""
    s = radar_settings(config)
    if not Path(s["cfg"]).is_file():
        raise ValueError(f"radar.cfg not found: {s['cfg']}")
    try:
        import serial  # noqa: F401
    except ImportError as exc:
        raise ValueError("radar.enabled requires pyserial (pip install -e .[radar])") from exc
    return s


# ---------------------------------------------------------------- packets --

@dataclass
class RadarFrame:
    frame_no: int
    t: float                 # receive time (monotonic s)
    xyz: np.ndarray          # (N, 3) m, radar frame: x right, y forward, z up
    doppler: np.ndarray      # (N,) m/s
    snr_db: np.ndarray       # (N,)


def parse_packet(pkt, t):
    """One complete packet (starting with MAGIC) → RadarFrame, None if malformed."""
    (_ver, _total, _platform, frame_no, _cycles, num_obj, num_tlv, _subframe) = struct.unpack_from("<8I", pkt, 8)
    xyz = np.zeros((0, 3), np.float32)
    doppler = np.zeros(0, np.float32)
    snr = np.zeros(0, np.float32)
    off = HEADER_LEN
    for _ in range(num_tlv):
        if off + 8 > len(pkt):
            return None
        tlv_type, tlv_len = struct.unpack_from("<2I", pkt, off)
        off += 8
        body = pkt[off:off + tlv_len]
        if len(body) < tlv_len:
            return None
        if tlv_type == TLV_DETECTED_POINTS and num_obj:
            if tlv_len < num_obj * 16:
                return None
            arr = np.frombuffer(body, dtype="<f4", count=num_obj * 4).reshape(-1, 4)
            xyz, doppler = arr[:, :3].astype(np.float32), arr[:, 3].astype(np.float32)
        elif tlv_type == TLV_SIDE_INFO and num_obj and tlv_len >= num_obj * 4:
            side = np.frombuffer(body, dtype="<i2", count=num_obj * 2).reshape(-1, 2)
            snr = side[:, 0].astype(np.float32) * 0.1
        off += tlv_len
    if len(snr) != len(xyz):
        snr = np.zeros(len(xyz), np.float32)
    return RadarFrame(int(frame_no), float(t), xyz, doppler, snr)


class PacketParser:
    """Byte stream from the data port → complete frames (resynchronises on MAGIC)."""

    def __init__(self):
        self.buf = bytearray()
        self.bad_packets = 0

    def feed(self, chunk, t):
        self.buf += chunk
        frames = []
        while True:
            start = self.buf.find(MAGIC)
            if start < 0:
                del self.buf[:-7]
                break
            if start:
                del self.buf[:start]
            if len(self.buf) < HEADER_LEN:
                break
            total = struct.unpack_from("<I", self.buf, 12)[0]
            if total < HEADER_LEN or total > MAX_PACKET:
                self.bad_packets += 1
                del self.buf[:8]
                continue
            if len(self.buf) < total:
                break
            pkt = bytes(self.buf[:total])
            del self.buf[:total]
            try:
                frame = parse_packet(pkt, t)
            except (struct.error, ValueError):
                frame = None
            if frame is None:
                self.bad_packets += 1
                continue
            frames.append(frame)
        return frames


# --------------------------------------------------------------- detection --

def radar_to_optical(point, offset_m):
    """Radar frame (x right, y forward, z up) → camera optical frame (X right, Y down, Z forward)."""
    x, y, z = (float(point[i]) + float(offset_m[i]) for i in range(3))
    return np.array([x, -z, y])


class MotionDetector:
    """Densest cluster of moving points over the last ``window_s`` → one detection (rate limited)."""

    def __init__(self, settings):
        self.s = settings
        self.window = deque()   # (t, frame_no, points (N, 5): x y z doppler snr)
        self.last_emit = None

    def _keep(self, frame):
        if not len(frame.xyz):
            return np.zeros((0, 5), np.float32)
        rng = np.linalg.norm(frame.xyz, axis=1)
        ok = (rng >= self.s["min_range_m"]) & (rng <= self.s["max_range_m"]) & (frame.snr_db >= self.s["min_snr_db"])
        ok &= np.abs(frame.doppler) >= self.s["min_abs_doppler_mps"]
        ok &= np.isfinite(frame.xyz).all(1)
        return np.column_stack([frame.xyz[ok], frame.doppler[ok], frame.snr_db[ok]]).astype(np.float32)

    def feed(self, frame):
        """Returns a detection dict or None."""
        t = frame.t
        self.window.append((t, frame.frame_no, self._keep(frame)))
        while self.window and t - self.window[0][0] > self.s["window_s"]:
            self.window.popleft()
        if self.last_emit is not None and t - self.last_emit < self.s["emit_interval_s"]:
            return None
        if sum(len(p) for _, _, p in self.window) < self.s["min_points"]:
            return None
        frames = np.concatenate([np.full(len(p), fno) for _, fno, p in self.window])
        pts = np.concatenate([p for _, _, p in self.window]).astype(np.float64)
        xyz = pts[:, :3]
        # densest point: most neighbours within the cluster radius
        d = np.linalg.norm(xyz[:, None, :] - xyz[None, :, :], axis=2)
        near = d <= self.s["cluster_radius_m"]
        seed = int(np.argmax(near.sum(1)))
        members = near[seed]
        center = np.median(xyz[members], axis=0)
        members = np.linalg.norm(xyz - center, axis=1) <= self.s["cluster_radius_m"]
        if members.sum() < self.s["min_points"] or len(set(frames[members].tolist())) < self.s["min_frames"]:
            return None
        center = np.median(xyz[members], axis=0)
        self.last_emit = t
        cluster = pts[members]
        x, y, z = (float(v) for v in center)
        return {
            "t": t,
            "frame_no": int(frame.frame_no),
            "position_radar": [round(x, 3), round(y, 3), round(z, 3)],
            "range_m": round(math.sqrt(x * x + y * y + z * z), 3),
            "azimuth_deg": round(math.degrees(math.atan2(x, y)), 1),   # + = right of boresight
            "elevation_deg": round(math.degrees(math.atan2(z, math.hypot(x, y))), 1),
            "num_points": int(members.sum()),
            "num_frames": len(set(frames[members].tolist())),
            "doppler_mps": round(float(np.median(np.abs(cluster[:, 3]))), 3),
            "snr_db": round(float(cluster[:, 4].max()), 1),
            "points": [[round(float(v), 3) for v in row] for row in cluster[:32]],
        }


# ---------------------------------------------------------------- receiver --

def send_config(cli, cfg_path, timeout_s=3.0):
    """Send the cfg line by line; stop on the first command the board rejects."""
    cli.reset_input_buffer()
    for raw in Path(cfg_path).read_text(encoding="utf-8").splitlines():
        line = raw.strip()
        if not line or line.startswith("%"):
            continue
        cli.write((line + "\n").encode())
        reply = b""
        deadline = time.monotonic() + timeout_s
        while time.monotonic() < deadline:
            reply += cli.read(cli.in_waiting or 1)
            if b"Done" in reply or b"Error" in reply or b"not recognized" in reply:
                break
        text = reply.decode(errors="replace")
        if "Done" not in text and line != "sensorStop":
            raise RuntimeError(f"radar rejected cfg line {line!r}: {text.strip()[:200]}")
        if line.startswith("sensorStart"):
            break


class RadarReceiver:
    """Background thread: configure the radar, read frames, emit detections. Never raises into the session."""

    def __init__(self, config, on_detection, serial_factory=None, clock=time.monotonic):
        self.s = radar_settings(config)
        self.on_detection = on_detection
        self.on_frame = None  # optional screen preview: (frame, detection or None)
        self.clock = clock
        self.serial_factory = serial_factory
        self.stop_event = threading.Event()
        self.thread = None
        self.lock = threading.Lock()
        self.ports = []
        self.stats = {"connected": False, "frames": 0, "points": 0, "detections": 0, "bad_packets": 0,
                      "reconnects": 0, "last_error": None, "last_detection": None}

    def _open(self, port, baud):
        if self.serial_factory is not None:
            return self.serial_factory(port, baud)
        import serial
        return serial.Serial(port, baud, timeout=0.2)

    def start(self):
        self.thread = threading.Thread(target=self._run, name="radar", daemon=True)
        self.thread.start()
        return self

    def stop(self, timeout_s=3.0):
        self.stop_event.set()
        if self.thread is not None:
            self.thread.join(timeout_s)
        self._close()

    def status(self):
        with self.lock:
            return dict(self.stats)

    def _close(self):
        with self.lock:
            ports, self.ports = self.ports, []
        for i, port in enumerate(ports):
            try:
                if i == 0:  # CLI port: leave the radar idle
                    port.write(b"sensorStop\n")
            except Exception:
                pass
            try:
                port.close()
            except Exception:
                pass

    def _run(self):
        while not self.stop_event.is_set():
            try:
                self._session()
            except Exception as exc:  # unplugged, cfg rejected ...: retry, never take down recording
                with self.lock:
                    self.stats.update(connected=False, last_error=f"{type(exc).__name__}: {exc}"[:300])
                    self.stats["reconnects"] += 1
                log.warning("radar: %s (retry in %.0fs)", exc, self.s["retry_s"])
            self._close()
            self.stop_event.wait(self.s["retry_s"])

    def _session(self):
        cli = self._open(self.s["cli_port"], int(self.s["cli_baud"]))
        with self.lock:
            self.ports = [cli]
        data = self._open(self.s["data_port"], int(self.s["data_baud"]))
        with self.lock:
            self.ports.append(data)
        data.reset_input_buffer()
        send_config(cli, self.s["cfg"])
        parser, detector = PacketParser(), MotionDetector(self.s)
        last_frame = self.clock()
        with self.lock:
            self.stats.update(connected=True, last_error=None)
        log.info("radar running: %s / %s", self.s["cli_port"], self.s["data_port"])
        while not self.stop_event.is_set():
            chunk = data.read(data.in_waiting or 1)
            now = self.clock()
            if not chunk:
                if now - last_frame > self.s["stale_after_s"]:
                    raise RuntimeError(f"no radar frame for {self.s['stale_after_s']:.0f}s")
                continue
            frames = parser.feed(chunk, now)
            with self.lock:
                self.stats["bad_packets"] = parser.bad_packets
            for frame in frames:
                last_frame = now
                with self.lock:
                    self.stats["frames"] += 1
                    self.stats["points"] += len(frame.xyz)
                det = detector.feed(frame)
                if self.on_frame is not None:
                    try:
                        self.on_frame(frame, det)
                    except Exception:
                        log.exception("radar preview failed")
                if det is None:
                    continue
                with self.lock:
                    self.stats["detections"] += 1
                    self.stats["last_detection"] = {k: det[k] for k in ("range_m", "azimuth_deg", "num_points")}
                try:
                    self.on_detection(det)
                except Exception:
                    log.exception("radar detection handler failed")
