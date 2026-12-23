"""Live uplink: sends camera poses and Gemma snapshots to the server while recording.

Recording stays the source of truth: the uplink never blocks or fails a session.
Every call from the analysis thread is a non-blocking offer; a sender thread
decimates, batches and posts.

Local buffer (write-ahead spool): every pose batch and every snapshot is first written
to disk (the session SSD, ``<storage>/live-spool/<session_key>/``) and deleted only after
the server accepted it. A dropped wireless link therefore loses nothing: when the
server answers again the spool is sent in order (poses oldest first, so the path is
rebuilt in sequence; snapshots newest first, so the latest scene reaches Gemma first).
Files the server rejects with a permanent 4xx go to ``rejected/`` instead of being
retried forever. Anything left when the session ends stays on disk and can be sent
later with ``fire-vision spatial live-flush``.

Only the transport touches the network. Moving from PC to the Jetson board (or
to another link) means replacing ``HttpTransport``; the payloads are the server
contract in docs/api_specification.md (live map section).

Payloads (session coordinates: submap origin, X forward, Y left, Z up, m):
  pose   {time_us, timestamp, status, reason, submap_id, position[3], yaw_rad}
  frame  {frame_index, time_us, timestamp, jpeg(base64), pose{submap_id, T_map_from_depth}|null,
          points{shape[h,w,3], dtype float16, encoding zlib+base64, data}|null, points_stride}
         points[r, c] is the depth-frame 3D point registered to color pixel (c*stride, r*stride), NaN = none.
  radar  {time_us, timestamp, position[3], position_frame session|device, submap_id|null, pose_age_ms|null,
          position_radar[3], range_m, azimuth_deg, elevation_deg, num_points, num_frames, doppler_mps, snr_db,
          points[[x, y, z, doppler, snr]] (radar frame)}
         position: the moving cluster placed with the latest tracked camera pose (session coordinates); with no
         tracked pose yet it is relative to the device (position_frame=device, submap_id null).
         Radar detections are sent ahead of snapshots and wake the sender at once (demo target: marker in ~2 s).
"""
from __future__ import annotations

import base64
import io
import json
import logging
import math
import os
import tempfile
import threading
import time
import urllib.error
import urllib.request
import zlib
from collections import deque
from pathlib import Path

import numpy as np

from .geometry import AXIS_MAP_FROM_OPTICAL

log = logging.getLogger("fire_vision.live")


def yaw_of(T_map_from_depth):
    """Heading of the optical axis (depth +Z) in the map XY plane, CCW from +X."""
    r = np.asarray(T_map_from_depth, float)[:3, :3]
    return math.atan2(r[1, 2], r[0, 2])


def encode_points(points):
    """float16 [h, w, 3] → contract dict (NaN kept as 'no depth')."""
    arr = np.ascontiguousarray(np.asarray(points, dtype="<f2"))
    return {"shape": [int(v) for v in arr.shape], "dtype": "float16", "encoding": "zlib+base64",
            "data": base64.b64encode(zlib.compress(arr.tobytes(), 6)).decode("ascii")}


def encode_jpeg(rgb, quality=85):
    from PIL import Image
    buf = io.BytesIO()
    Image.fromarray(np.asarray(rgb, np.uint8), "RGB").save(buf, "JPEG", quality=int(quality))
    return base64.b64encode(buf.getvalue()).decode("ascii")


class TransportError(Exception):
    def __init__(self, message, status=None):
        super().__init__(message)
        self.status = status


def permanent(e):
    """A 4xx other than timeout / rate limit: resending the same body cannot succeed."""
    return e.status is not None and 400 <= e.status < 500 and e.status not in (408, 429)


class HttpTransport:
    """JSON over HTTP with device credentials (X-Device-Id / X-Device-Key)."""
    def __init__(self, server_url, mission_id, device_id, device_key, timeout_s=3.0):
        self.base = f"{server_url.rstrip('/')}/api/v1/missions/{int(mission_id)}/live"
        self.headers = {"Content-Type": "application/json", "X-Device-Id": device_id, "X-Device-Key": device_key}
        self.timeout_s = float(timeout_s)

    def post(self, path, body):
        req = urllib.request.Request(self.base + path, data=json.dumps(body).encode("utf-8"),
                                     headers=self.headers, method="POST")
        try:
            with urllib.request.urlopen(req, timeout=self.timeout_s) as res:
                return json.loads(res.read() or b"{}")
        except urllib.error.HTTPError as e:
            detail = e.read()[:300].decode("utf-8", "replace")
            raise TransportError(f"HTTP {e.code}: {detail}", e.code) from e
        except (urllib.error.URLError, OSError, ValueError) as e:
            raise TransportError(f"{type(e).__name__}: {e}") from e


def make_transport(live):
    key = os.environ.get(live.get("device_key_env") or "RESCUE_EDGE_DEVICE_KEY") or live.get("device_key")
    for name, value in (("server_url", live.get("server_url")), ("mission_id", live.get("mission_id")),
                        ("device_id", live.get("device_id")), ("device_key", key)):
        if value in (None, ""):
            raise ValueError(f"live.{name} required when live.enabled")
    return HttpTransport(live["server_url"], live["mission_id"], live["device_id"], key,
                         live.get("timeout_s", 3.0))


class Spool:
    """Write-ahead disk buffer. One JSON file per pose batch / snapshot: ``<seq>.<kind>.json``.

    A file exists until the server accepted its content (``done``) or rejected it for good
    (``reject`` → ``rejected/``). Writes are atomic (temp file + rename), so a crash leaves
    either the whole item or nothing. Sequence numbers continue across restarts.
    """
    KINDS = ("poses", "frame", "radar")

    def __init__(self, directory):
        self.dir = Path(directory)
        self.dir.mkdir(parents=True, exist_ok=True)
        self.lock = threading.Lock()
        self.files = {k: {} for k in self.KINDS}  # kind → {seq: size}
        seq = -1
        for path in self.dir.glob("*.json"):
            parts = path.name.split(".")
            if len(parts) == 3 and parts[1] in self.KINDS and parts[0].isdigit():
                self.files[parts[1]][int(parts[0])] = path.stat().st_size
                seq = max(seq, int(parts[0]))
        self.seq = seq + 1

    def path(self, kind, seq):
        return self.dir / f"{seq:010d}.{kind}.json"

    def put(self, kind, body):
        data = json.dumps(body, separators=(",", ":")).encode("utf-8")
        with self.lock:
            seq, self.seq = self.seq, self.seq + 1
        fd, tmp = tempfile.mkstemp(dir=self.dir, prefix=".tmp-")
        try:
            with os.fdopen(fd, "wb") as f:
                f.write(data)
                f.flush()
                os.fsync(f.fileno())
            os.replace(tmp, self.path(kind, seq))
        except BaseException:
            Path(tmp).unlink(missing_ok=True)
            raise
        with self.lock:
            self.files[kind][seq] = len(data)
        return seq

    def pending(self, kind, newest_first=False):
        with self.lock:
            return sorted(self.files[kind], reverse=newest_first)

    def load(self, kind, seq):
        return json.loads(self.path(kind, seq).read_bytes())

    def done(self, kind, seq):
        self.path(kind, seq).unlink(missing_ok=True)
        with self.lock:
            self.files[kind].pop(seq, None)

    def reject(self, kind, seq):
        target = self.dir / "rejected"
        target.mkdir(exist_ok=True)
        src = self.path(kind, seq)
        if src.exists():
            os.replace(src, target / src.name)
        with self.lock:
            self.files[kind].pop(seq, None)

    def counts(self):
        with self.lock:
            return {k: len(v) for k, v in self.files.items()}, sum(sum(v.values()) for v in self.files.values())


class LiveUplink:
    def __init__(self, config, session_key, transport=None, clock=time.monotonic, wall=time.time, spool_dir=None):
        self.config = dict(config)
        self.session_key = session_key
        self.transport = transport or make_transport(self.config)
        self.clock, self.wall = clock, wall
        self.pose_period_us = int(1e6 / float(self.config.get("pose_hz", 10)))
        self.frame_period_us = int(float(self.config.get("frame_interval_s", 1.0)) * 1e6)
        self.batch_s = float(self.config.get("batch_interval_s", 0.2))
        self.stride = int(self.config.get("points_stride", 4))
        self.jpeg_quality = int(self.config.get("jpeg_quality", 85))
        self.max_batch = int(self.config.get("max_batch_poses", 500))
        self.max_radar_batch = 50  # server limit per request
        # radar position seen from the camera (right, forward, up, m); set by the controller from radar.offset_m
        self.radar_offset_m = list(self.config.get("radar_offset_m") or [0.0, 0.0, -0.05])
        # Disk budget for the spool; above it new snapshots are dropped (poses are tiny and always kept).
        self.spool_max_bytes = int(self.config.get("spool_max_bytes", 2 * 1024**3))
        if self.pose_period_us <= 0 or self.frame_period_us <= 0 or self.batch_s <= 0 or self.stride < 1:
            raise ValueError("live rates, batch interval and points_stride must be positive")
        if not 1 <= self.max_batch <= 500:
            raise ValueError("live.max_batch_poses must be in 1..500 (server limit)")
        spool_dir = spool_dir or self.config.get("spool_dir") or tempfile.mkdtemp(prefix=f"live-spool-{session_key}-")
        self.spool = Spool(spool_dir)
        self.lock = threading.Lock()
        self.poses = deque()     # offered, not yet spooled (sender spools every batch interval)
        self.frames = deque()    # offered snapshots (raw arrays), not yet encoded/spooled
        self.radar = deque()     # offered radar detections, not yet spooled
        self.last_tracked = None  # (T_map_from_depth ndarray, submap_id, time_us) of the latest tracked pose
        self.last_pose_us = None
        self.last_status = None
        self.last_frame_us = None
        self.offset_ms = None
        self.session_id = None
        self.closing = threading.Event()
        self.wake = threading.Event()  # radar detection offered: send now instead of at the next batch tick
        self.thread = None
        self.stats = {"poses_offered": 0, "tracked_poses_offered": 0, "poses_sent": 0, "poses_dropped": 0, "frames_sent": 0,
                      "frames_dropped": 0, "frames_spooled": 0, "errors": 0, "last_error": None, "connected": False,
                      "live_session_id": None, "rejected_files": 0, "max_spool_files": 0,
                      "offline_since": None, "longest_offline_s": 0.0,
                      "radar_offered": 0, "radar_sent": 0, "radar_dropped": 0, "radar_without_pose": 0}

    # ------------------------------------------------------------ analysis thread
    def offer(self, result, color=None, color_index=-1):
        """Non-blocking. result: AnalysisPipeline.process output; color: RGB uint8 frame or None."""
        pose = result.get("pose") or {}
        t = pose.get("time_us")
        if t is None or t < 0:
            return
        if self.offset_ms is None:
            self.offset_ms = self.wall() * 1000.0 - t / 1000.0
        timestamp = int(self.offset_ms + t / 1000.0)
        status = pose.get("status") or "unknown"
        T = pose.get("T_map_from_depth")
        tracked = status == "tracked" and T is not None
        with self.lock:
            if tracked:
                self.last_tracked = (np.asarray(T, float), int(pose["submap_id"]), int(t))
            due = self._due(t, self.last_pose_us, self.pose_period_us)
            if due or status != self.last_status:
                item = {"time_us": int(t), "timestamp": timestamp, "status": status, "reason": pose.get("reason"),
                        "submap_id": pose.get("submap_id") if tracked else None}
                if tracked:
                    m = np.asarray(T, float)
                    item.update(position=[round(float(v), 4) for v in m[:3, 3]], yaw_rad=round(yaw_of(m), 5))
                self.poses.append(item)
                self.stats["poses_offered"] += 1
                self.stats["tracked_poses_offered"] += int(tracked)
                self.last_pose_us, self.last_status = t, status
            points = result.get("registered_points")
            # Prefer a frame that has depth points (objects can be placed); without one, send late rather than never.
            if color is not None and self._due(t, self.last_frame_us, self.frame_period_us) and (
                    points is not None or self._due(t, self.last_frame_us, 1.5 * self.frame_period_us)):
                self.frames.append({"frame_index": int(color_index), "time_us": int(t), "timestamp": timestamp,
                                    "color": color, "points": points,
                                    "pose": {"submap_id": int(pose["submap_id"]),
                                             "T_map_from_depth": np.asarray(T, float).tolist()} if tracked else None})
                self.last_frame_us = t

    # ------------------------------------------------------------ radar thread
    def offer_radar(self, detection):
        """Non-blocking. detection: radar.MotionDetector output (position_radar in the radar frame)."""
        from .radar import radar_to_optical
        wall_ms = self.wall() * 1000.0
        with self.lock:
            if self.offset_ms is None:  # no camera frame yet: session time origin unknown
                self.stats["radar_dropped"] += 1
                return
            time_us = max(0, int((wall_ms - self.offset_ms) * 1000.0))
            p = np.append(radar_to_optical(detection["position_radar"], self.radar_offset_m), 1.0)
            if self.last_tracked is not None:
                T, submap, t_pose = self.last_tracked
                m = T @ p
                item = {"position_frame": "session", "submap_id": submap,
                        "pose_age_ms": max(0, int((time_us - t_pose) / 1000))}
            else:
                m = AXIS_MAP_FROM_OPTICAL @ p
                item = {"position_frame": "device", "submap_id": None, "pose_age_ms": None}
                self.stats["radar_without_pose"] += 1
            item.update(time_us=time_us, timestamp=int(wall_ms), position=[round(float(v), 4) for v in m[:3]])
            item.update({k: detection[k] for k in ("position_radar", "range_m", "azimuth_deg", "elevation_deg",
                                                   "num_points", "num_frames", "doppler_mps", "snr_db", "points")
                         if k in detection})
            self.radar.append(item)
            self.stats["radar_offered"] += 1
        self.wake.set()

    @staticmethod
    def _due(t, last, period):
        # 10 % slack absorbs frame-time jitter (30 fps frames land at 99 999 us, not 100 000 us)
        return last is None or t < last or t - last >= period - period // 10

    # ------------------------------------------------------------ sender thread
    def start(self):
        self.thread = threading.Thread(target=self._run, name="live-uplink", daemon=True)
        self.thread.start()
        return self

    def close(self, timeout_s=None):
        self.closing.set()
        self.wake.set()
        if self.thread is not None:
            self.thread.join(float(self.config.get("close_timeout_s", 30.0)) if timeout_s is None else timeout_s)

    def status(self):
        counts, size = self.spool.counts()
        with self.lock:
            stats = dict(self.stats)
            if stats["offline_since"] is not None:  # still offline: count the ongoing outage too
                stats["longest_offline_s"] = max(stats["longest_offline_s"],
                                                 round(self.clock() - stats["offline_since"], 2))
            return dict(stats, pose_backlog=len(self.poses), spool_pending_poses=counts["poses"],
                        spool_pending_frames=counts["frame"], spool_pending_radar=counts["radar"],
                        spool_bytes=size, spool_dir=str(self.spool.dir))

    def _error(self, exc):
        with self.lock:
            self.stats["errors"] += 1
            self.stats["last_error"] = str(exc)[:300]
            if self.stats["connected"] or self.stats["offline_since"] is None:
                self.stats["offline_since"] = self.clock()
            self.stats["connected"] = False
        log.warning("live uplink: %s", exc)

    def _online(self):
        with self.lock:
            if self.stats["offline_since"] is not None:
                self.stats["longest_offline_s"] = max(self.stats["longest_offline_s"],
                                                      round(self.clock() - self.stats["offline_since"], 2))
                self.stats["offline_since"] = None
            self.stats["connected"] = True

    def _open(self):
        body = {"session_key": self.session_key, "pose_backend": self.config.get("pose_backend"),
                "session_start_ms": int(self.offset_ms) if self.offset_ms is not None else None,
                "info": {"software": "fire-vision-spatial live/2", "points_stride": self.stride,
                         "pose_hz": 1e6 / self.pose_period_us, "frame_interval_s": self.frame_period_us / 1e6,
                         "local_buffer": "disk spool"}}
        res = self.transport.post("/sessions", body)
        self.session_id = int(res["session"]["live_session_id"])
        with self.lock:
            self.stats.update(live_session_id=self.session_id, last_error=None)
        self._online()
        log.info("live uplink connected: live_session_id=%s", self.session_id)

    def _spool_offered(self):
        """Memory → disk, independent of the network (this is what survives a dropped link)."""
        with self.lock:
            poses = list(self.poses)
            self.poses.clear()
            frames = list(self.frames)
            self.frames.clear()
            radar = list(self.radar)
            self.radar.clear()
        for i in range(0, len(poses), self.max_batch):
            self.spool.put("poses", {"poses": poses[i:i + self.max_batch]})
        for i in range(0, len(radar), self.max_radar_batch):
            self.spool.put("radar", {"detections": radar[i:i + self.max_radar_batch]})
        for frame in frames:
            if self.spool.counts()[1] >= self.spool_max_bytes:
                with self.lock:
                    self.stats["frames_dropped"] += 1
                continue
            body = {"frame_index": frame["frame_index"], "time_us": frame["time_us"], "timestamp": frame["timestamp"],
                    "jpeg": encode_jpeg(frame["color"], self.jpeg_quality), "pose": frame["pose"],
                    "points": encode_points(frame["points"]) if frame["points"] is not None else None,
                    "points_stride": self.stride if frame["points"] is not None else None}
            self.spool.put("frame", body)
            with self.lock:
                self.stats["frames_spooled"] += 1
        counts, _ = self.spool.counts()
        with self.lock:
            self.stats["max_spool_files"] = max(self.stats["max_spool_files"], sum(counts.values()))

    def _send_poses(self):
        """All spooled pose files, oldest first, merged up to max_batch poses per request."""
        self._send_batches("poses", "poses", "/poses", self.max_batch, "poses_sent", "poses_dropped")

    def _send_radar(self):
        """All spooled radar detections, oldest first (the server merges repeats into one marker)."""
        self._send_batches("radar", "detections", "/radar", self.max_radar_batch, "radar_sent", "radar_dropped")

    def _send_batches(self, kind, key, path, limit, sent_stat, dropped_stat):
        while True:
            seqs, batch = [], []
            for seq in self.spool.pending(kind):
                items = self.spool.load(kind, seq)[key]
                if batch and len(batch) + len(items) > limit:
                    break
                seqs.append(seq)
                batch.extend(items)
            if not batch:
                for seq in seqs:  # empty files
                    self.spool.done(kind, seq)
                return
            try:
                self.transport.post(f"/sessions/{self.session_id}{path}", {key: batch})
            except TransportError as e:
                if permanent(e):
                    for seq in seqs:
                        self.spool.reject(kind, seq)
                    with self.lock:
                        self.stats[dropped_stat] += len(batch)
                        self.stats["rejected_files"] += len(seqs)
                raise
            for seq in seqs:
                self.spool.done(kind, seq)
            with self.lock:
                self.stats[sent_stat] += len(batch)
            self._online()

    def _send_frame(self):
        """The newest spooled snapshot (the latest scene goes to Gemma first). False when none left."""
        pending = self.spool.pending("frame", newest_first=True)
        if not pending:
            return False
        seq = pending[0]
        try:
            self.transport.post(f"/sessions/{self.session_id}/frames", self.spool.load("frame", seq))
        except TransportError as e:
            if permanent(e):
                self.spool.reject("frame", seq)
                with self.lock:
                    self.stats["frames_dropped"] += 1
                    self.stats["rejected_files"] += 1
            raise
        self.spool.done("frame", seq)
        with self.lock:
            self.stats["frames_sent"] += 1
        self._online()
        return True

    def _send_all(self, deadline=None):
        if self.session_id is None:
            self._open()
        while True:
            self._send_poses()
            self._send_radar()
            if not self._send_frame():
                return
            self._spool_offered()  # keep fresh poses flowing while a snapshot backlog drains
            if deadline is not None and self.clock() >= deadline:
                return

    def _run(self):
        retry_at = 0.0
        retry_s = float(self.config.get("retry_s", 2.0))
        drain_until = None  # set when closing: keep retrying the backlog until then (server may be down right now)
        while True:
            if self.closing.is_set() and drain_until is None:
                drain_until = self.clock() + max(float(self.config.get("close_timeout_s", 30.0)) - 1.0, 0.0)
                retry_at = 0.0
            try:
                self._spool_offered()
            except Exception as e:  # disk full etc.: never take down recording
                self._error(e)
            if self.clock() >= retry_at:
                try:
                    self._send_all(deadline=self.clock() + max(self.batch_s, 1.0))
                except TransportError as e:
                    self._error(e)
                    retry_at = self.clock() + retry_s
                except Exception as e:  # never let the uplink take down recording
                    self._error(e)
                    retry_at = self.clock() + retry_s
            if drain_until is not None:
                if not sum(self.spool.counts()[0].values()) or self.clock() >= drain_until:
                    break
                time.sleep(min(0.2, retry_s))
                continue
            self.wake.wait(self.batch_s)
            self.wake.clear()
        self._finish()

    def _finish(self):
        """Final drain. The session is ended only when nothing is left, so a later live-flush can continue it."""
        try:
            self._spool_offered()
            if self.session_id is not None or sum(self.spool.counts()[0].values()):
                self._send_all()
            if sum(self.spool.counts()[0].values()) == 0 and self.session_id is not None:
                self.transport.post(f"/sessions/{self.session_id}/end", {})
        except Exception as e:
            self._error(e)
        counts, size = self.spool.counts()
        if sum(counts.values()):
            log.warning("live uplink: %s pose batches, %s radar batches and %s snapshots (%d bytes) left in %s; "
                        "send later with `fire-vision spatial live-flush`", counts["poses"], counts["radar"],
                        counts["frame"], size, self.spool.dir)


def spool_directory(config, session_key):
    """``live.spool_dir`` (relative paths: inside storage.path), default ``<storage.path>/live-spool``.
    Kept beside, not inside, the session folder so the session contract stays session.h5 + map.json."""
    root = Path(config["storage"]["path"])
    custom = (config.get("live") or {}).get("spool_dir")
    if custom:
        root = Path(custom) if Path(custom).is_absolute() else root / custom
    else:
        root = root / "live-spool"
    return root / session_key


def flush(config, spool_dir, session_key=None, timeout_s=None):
    """Send what an earlier session left in its spool (server was unreachable when it ended)."""
    spool_dir = Path(spool_dir)
    up = LiveUplink(config, session_key or spool_dir.name, spool_dir=spool_dir)
    deadline = time.monotonic() + (float(timeout_s) if timeout_s else 600.0)
    retry_s = float(config.get("retry_s", 2.0))
    while time.monotonic() < deadline:
        try:
            up._send_all()
            break
        except TransportError as e:
            up._error(e)
            if permanent(e) and up.session_id is None:
                break
            time.sleep(retry_s)
    if sum(up.spool.counts()[0].values()) == 0 and up.session_id is not None:
        try:
            up.transport.post(f"/sessions/{up.session_id}/end", {})
        except TransportError as e:
            up._error(e)
    return up.status()
