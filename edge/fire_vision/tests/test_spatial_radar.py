"""Radar demo path: IWR6843 packets → moving cluster → live uplink /radar (session coordinates)."""
import struct
import threading
import time

import numpy as np
import pytest

from fire_vision.spatial import radar
from fire_vision.spatial.analysis import PoseEstimator
from fire_vision.spatial.geometry import AXIS_MAP_FROM_OPTICAL
from fire_vision.spatial.live import LiveUplink
from fire_vision.spatial.radar import MAGIC, MotionDetector, PacketParser, RadarFrame, RadarReceiver, radar_settings

from test_spatial_live import FakeTransport, pose_result


def packet(frame_no, points, snr=None):
    """SDK 3.x Out-of-Box Demo packet: header + TLV 1 (x, y, z, doppler) + TLV 7 (snr, noise)."""
    pts = np.asarray(points, "<f4").reshape(-1, 4)
    tlvs = []
    if len(pts):
        tlvs.append(struct.pack("<2I", 1, pts.nbytes) + pts.tobytes())
        side = np.array([[int((s if snr is None else snr) * 10), 0] for s in [12.0] * len(pts)], "<i2")
        tlvs.append(struct.pack("<2I", 7, side.nbytes) + side.tobytes())
    body = b"".join(tlvs)
    total = 40 + len(body)
    header = MAGIC + struct.pack("<8I", 0x03050004, total, 0xA6843, frame_no, 0, len(pts), len(tlvs), 0)
    return header + body


def frame(t, no, points):
    pts = np.asarray(points, np.float32).reshape(-1, 4)
    return RadarFrame(no, t, pts[:, :3], pts[:, 3], np.full(len(pts), 12.0, np.float32))


def test_parser_resynchronises_and_reads_points():
    raw = b"junk" + packet(5, [[0.1, 1.5, 0.0, 0.4], [0.2, 1.6, 0.1, -0.3]]) + packet(6, [])
    parser = PacketParser()
    frames = []
    for i in range(0, len(raw), 7):  # serial reads arrive in small pieces
        frames += parser.feed(raw[i:i + 7], t=1.0)
    assert [f.frame_no for f in frames] == [5, 6]
    np.testing.assert_allclose(frames[0].xyz, [[0.1, 1.5, 0.0], [0.2, 1.6, 0.1]], atol=1e-6)
    np.testing.assert_allclose(frames[0].doppler, [0.4, -0.3], atol=1e-6)
    np.testing.assert_allclose(frames[0].snr_db, [12.0, 12.0])
    assert len(frames[1].xyz) == 0 and parser.bad_packets == 0


def test_parser_skips_corrupt_length():
    bad = MAGIC + struct.pack("<8I", 0, 10, 0, 1, 0, 0, 0, 0)  # total length < header
    frames = PacketParser().feed(bad + packet(9, [[0, 1, 0, 0.2]]), t=0.0)
    assert [f.frame_no for f in frames] == [9]


def test_detector_needs_a_cluster_over_several_frames():
    det = MotionDetector(radar_settings({}))
    hand = [[0.10, 1.50, 0.20, 0.5], [0.15, 1.55, 0.25, -0.4]]
    assert det.feed(frame(0.0, 1, hand)) is None            # one frame only
    out = det.feed(frame(0.1, 2, hand))
    assert out is not None
    assert out["num_points"] == 4 and out["num_frames"] == 2
    assert out["position_radar"] == pytest.approx([0.125, 1.525, 0.225], abs=1e-3)
    assert out["range_m"] == pytest.approx(1.547, abs=1e-2)
    assert out["azimuth_deg"] > 0                           # right of boresight
    assert det.feed(frame(0.2, 3, hand)) is None            # rate limited (emit_interval_s 0.25)
    assert det.feed(frame(0.4, 5, hand)) is not None


def test_detector_ignores_scattered_and_too_close_points():
    det = MotionDetector(radar_settings({}))
    scattered = [[-2.0, 3.0, 0.0, 0.3], [2.0, 1.0, 0.0, 0.3], [0.0, 5.0, 1.0, 0.3]]
    assert det.feed(frame(0.0, 1, scattered)) is None
    assert det.feed(frame(0.1, 2, scattered[:1] + [[0.0, 0.2, 0.0, 0.3]] * 3)) is None  # 20 cm: below min range


def test_radar_to_optical_axes():
    # radar 2 m ahead, 0.5 m right, 0.1 m up; radar mounted 5 cm below the camera
    p = radar.radar_to_optical([0.5, 2.0, 0.1], [0.0, 0.0, -0.05])
    np.testing.assert_allclose(p, [0.5, -0.05, 2.0])


def uplink(transport):
    cfg = {"pose_hz": 10, "frame_interval_s": 1.0, "batch_interval_s": 5.0, "points_stride": 4, "retry_s": 0.01,
           "radar_offset_m": [0.0, 0.0, 0.0]}
    return LiveUplink(cfg, "20261221T000000-radar", transport=transport, wall=lambda: 1_800_000_000.0)


DETECTION = {"position_radar": [0.0, 2.0, 0.0], "range_m": 2.0, "azimuth_deg": 0.0, "elevation_deg": 0.0,
             "num_points": 4, "num_frames": 2, "doppler_mps": 0.4, "snr_db": 12.0, "points": [[0, 2, 0, 0.4, 12]]}


def test_uplink_places_radar_with_latest_tracked_pose_and_sends_at_once(tmp_path):
    t = FakeTransport()
    up = uplink(t)
    up.offer_radar(DETECTION)                                # no camera frame yet: time origin unknown
    assert up.status()["radar_dropped"] == 1
    up.offer(pose_result(1_000_000, x=1.0))                  # camera at x = 1 m looking along +X
    up.offer(pose_result(1_100_000, status="lost"))          # smoke: tracking lost, last tracked pose is kept
    up.start()
    time.sleep(0.2)                                          # first batch tick sends the poses
    up.offer_radar(DETECTION)
    deadline = time.monotonic() + 2.0                        # batch interval is 5 s: only the wake can send it
    while not t.bodies("/radar") and time.monotonic() < deadline:
        time.sleep(0.01)
    up.close(timeout_s=5)
    (body,) = t.bodies("/radar")
    (d,) = body["detections"]
    assert "/sessions/7/radar" in t.paths()
    assert d["position_frame"] == "session" and d["submap_id"] == 0
    assert d["position"] == pytest.approx([3.0, 0.0, 0.0], abs=1e-6)  # 2 m ahead of the camera
    assert d["range_m"] == 2.0 and d["pose_age_ms"] >= 0
    assert up.status()["radar_sent"] == 1


def test_uplink_without_tracked_pose_sends_device_frame_position():
    t = FakeTransport()
    up = uplink(t)
    up.offer(pose_result(0, status="lost"))
    up.offer_radar(DETECTION)
    up._spool_offered()
    up._send_all()
    (d,) = t.bodies("/radar")[0]["detections"]
    assert d["position_frame"] == "device" and d["submap_id"] is None
    assert d["position"] == pytest.approx([2.0, 0.0, 0.0], abs=1e-6)  # map axes: X forward


def test_static_pose_backend_is_always_tracked():
    calib = {"T_color_from_depth": np.eye(4).tolist()}
    est = PoseEstimator({"backend": "static"}, calib, {})
    assert est.feature["status"] == "success"
    r = est.estimate(type("C", (), {"depth": type("D", (), {"time_us": 5})()})(), None, 3, sync_valid=False)
    assert r["status"] == "tracked" and r["submap_id"] == 0
    np.testing.assert_allclose(r["T_map_from_depth"], AXIS_MAP_FROM_OPTICAL)
    est.reset()
    assert est.estimate(type("C", (), {"depth": None})(), None, 4, sync_valid=True)["submap_id"] == 0


class FakeSerial:
    def __init__(self, replies=None, data=b""):
        self.replies, self.data = replies, bytearray(data)
        self.written = []
        self.closed = False
        self.pending = b""

    @property
    def in_waiting(self):
        return len(self.pending) if self.replies is not None else len(self.data)

    def reset_input_buffer(self):
        self.pending = b""

    def write(self, b):
        self.written.append(b.decode())
        if self.replies is not None:
            self.pending += b"\r\nDone\r\nmmwDemo:/>"

    def read(self, n):
        if self.replies is not None:
            out, self.pending = self.pending[:n], self.pending[n:]
            return out
        if not self.data:
            time.sleep(0.01)
            return b""
        out = bytes(self.data[:n])
        del self.data[:n]
        return out

    def close(self):
        self.closed = True


def test_receiver_configures_radar_and_emits_detections(tmp_path):
    cfg = tmp_path / "radar.cfg"
    cfg.write_text("% comment\nsensorStop\nflushCfg\nclutterRemoval -1 1\nsensorStart\n", encoding="utf-8")
    hand = [[0.1, 1.5, 0.2, 0.5], [0.15, 1.55, 0.25, -0.4]]
    stream = b"".join(packet(i, hand) for i in range(1, 6))
    ports = {"cli": FakeSerial(replies=True), "data": FakeSerial(data=stream)}
    clock = iter(np.arange(0.0, 1000.0, 0.1))  # every read advances 100 ms (10 fps)
    got = []
    done = threading.Event()

    def on_detection(d):
        got.append(d)
        done.set()

    rx = RadarReceiver({"cli_port": "cli", "data_port": "data", "cfg": str(cfg)}, on_detection,
                       serial_factory=lambda port, baud: ports[port], clock=lambda: float(next(clock)))
    rx.start()
    assert done.wait(3.0)
    rx.stop()
    assert ports["cli"].written[:4] == ["sensorStop\n", "flushCfg\n", "clutterRemoval -1 1\n", "sensorStart\n"]
    assert ports["cli"].written[-1] == "sensorStop\n" and ports["cli"].closed  # radar left idle
    assert got[0]["num_points"] >= 3 and rx.status()["frames"] >= 2


def test_check_settings_rejects_missing_cfg(tmp_path):
    with pytest.raises(ValueError, match="radar.cfg not found"):
        radar.check_settings({"cfg": str(tmp_path / "missing.cfg")})
    with pytest.raises(ValueError, match="offset_m"):
        radar_settings({"offset_m": [0, 0]})
