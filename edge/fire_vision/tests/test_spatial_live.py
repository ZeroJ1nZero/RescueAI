"""Live uplink (PC → server): payload contract, decimation, failure isolation, pose bridging."""
import base64
import math
import threading
import zlib

import numpy as np
import pytest

from fire_vision.spatial import live
from fire_vision.spatial.analysis import PoseEstimator
from fire_vision.spatial.controller import SessionController
from fire_vision.spatial.geometry import AXIS_MAP_FROM_OPTICAL
from fire_vision.spatial.live import LiveUplink, TransportError, encode_points, yaw_of


class FakeTransport:
    def __init__(self, fail_first=0, status=None):
        self.calls = []
        self.fail_first = fail_first
        self.status = status
        self.lock = threading.Lock()

    def post(self, path, body):
        with self.lock:
            self.calls.append((path, body))
            if self.fail_first > 0:
                self.fail_first -= 1
                raise TransportError("server down", self.status)
        if path == "/sessions":
            return {"session": {"live_session_id": 7}}
        return {}

    def paths(self):
        with self.lock:
            return [p for p, _ in self.calls]

    def bodies(self, suffix):
        with self.lock:
            return [b for p, b in self.calls if p.endswith(suffix)]


def pose_result(t_us, status="tracked", x=0.0, submap=0, yaw=0.0):
    T = None
    if status == "tracked":
        # camera looking along map +X rotated by yaw (optical → map axes, then yaw about Z)
        c, s = math.cos(yaw), math.sin(yaw)
        Rz = np.array([[c, -s, 0, 0], [s, c, 0, 0], [0, 0, 1, 0], [0, 0, 0, 1.]])
        T = Rz @ AXIS_MAP_FROM_OPTICAL
        T[0, 3] = x
        T = T.tolist()
    return {"pose": {"time_us": t_us, "status": status, "reason": None if status == "tracked" else "odometry_tracking_failed",
                     "submap_id": submap if status == "tracked" else None, "T_map_from_depth": T}}


def uplink(transport, **cfg):
    base = {"pose_hz": 10, "frame_interval_s": 1.0, "batch_interval_s": 0.01, "points_stride": 4, "retry_s": 0.01}
    base.update(cfg)
    return LiveUplink(base, "20261214T000000-abc", transport=transport, wall=lambda: 1_800_000_000.0)


def test_yaw_of_optical_axis():
    for yaw in (0.0, 0.7, -2.0):
        assert yaw_of(pose_result(0, yaw=yaw)["pose"]["T_map_from_depth"]) == pytest.approx(yaw)


def test_points_roundtrip_keeps_nan():
    pts = np.random.default_rng(1).normal(size=(30, 40, 3)).astype(np.float32)
    pts[0, 0] = np.nan
    blob = encode_points(pts)
    back = np.frombuffer(zlib.decompress(base64.b64decode(blob["data"])), "<f2").reshape(blob["shape"])
    assert blob["shape"] == [30, 40, 3] and blob["dtype"] == "float16"
    assert np.isnan(back[0, 0]).all()
    assert np.allclose(back[1:], pts[1:], atol=2e-2)


def test_offer_decimates_poses_and_keeps_status_changes():
    u = uplink(FakeTransport())
    for i in range(30):  # 30 fps for 1 s
        u.offer(pose_result(i * 33_333, x=i * 0.01))
    u.offer(pose_result(1_000_000, status="lost"))
    poses = list(u.poses)
    tracked = [p for p in poses if p["status"] == "tracked"]
    assert 9 <= len(tracked) <= 11
    assert poses[-1]["status"] == "lost" and "position" not in poses[-1]
    assert tracked[0]["timestamp"] == 1_800_000_000_000
    assert tracked[3]["position"][0] == pytest.approx(0.09, abs=0.011)


def test_frames_one_per_interval_all_kept():
    u = uplink(FakeTransport())
    color = np.zeros((12, 16, 3), np.uint8)
    pts = np.ones((3, 4, 3), np.float16)
    for i, t in enumerate((0, 400_000, 1_000_000, 1_500_000)):  # 1.5 s < next due (1.9 s)
        res = pose_result(t)
        res["registered_points"] = pts
        u.offer(res, color, i)
    assert [f["frame_index"] for f in u.frames] == [0, 2] and u.stats["frames_dropped"] == 0
    assert u.frames[-1]["pose"]["submap_id"] == 0


def test_sender_opens_sends_and_ends():
    t = FakeTransport()
    u = uplink(t).start()
    color = np.full((12, 16, 3), 128, np.uint8)
    res = pose_result(0)
    res["registered_points"] = np.ones((3, 4, 3), np.float16)
    u.offer(res, color, 0)
    for i in range(1, 5):
        u.offer(pose_result(i * 100_000, x=i * 0.1))
    u.close()
    paths = t.paths()
    assert paths[0] == "/sessions" and paths[-1] == "/sessions/7/end"
    assert sum(len(b["poses"]) for b in t.bodies("/poses")) == 5
    frame = t.bodies("/frames")[0]
    assert frame["points_stride"] == 4 and frame["points"]["shape"] == [3, 4, 3]
    assert base64.b64decode(frame["jpeg"])[:2] == b"\xff\xd8"


def test_server_down_keeps_pose_backlog_then_recovers():
    t = FakeTransport(fail_first=3)
    u = uplink(t).start()
    for i in range(5):
        u.offer(pose_result(i * 100_000))
    import time
    deadline = time.monotonic() + 5
    while u.status()["poses_sent"] < 5 and time.monotonic() < deadline:
        time.sleep(0.01)
    u.close()
    assert u.stats["errors"] == 3
    assert sum(len(b["poses"]) for b in t.bodies("/poses")) >= 5  # retried, nothing lost
    assert t.paths()[-1] == "/sessions/7/end"


def test_rejected_batch_is_set_aside_not_retried_forever(tmp_path):
    t = FakeTransport()
    u = uplink(t, spool_dir=str(tmp_path))
    u._open()
    u.offer(pose_result(0))
    u._spool_offered()
    t.fail_first, t.status = 1, 422
    with pytest.raises(TransportError):
        u._send_poses()
    assert u.spool.pending("poses") == [] and u.stats["poses_dropped"] == 1
    assert len(list((tmp_path / "rejected").glob("*.poses.json"))) == 1  # kept on disk for inspection


class OutageTransport(FakeTransport):
    """Server reachable, then down (every call fails), then back."""
    def __init__(self):
        super().__init__()
        self.down = False

    def post(self, path, body):
        if self.down:
            with self.lock:
                self.calls.append((path + "#failed", body))
            raise TransportError("connection refused")
        return super().post(path, body)


def test_outage_spools_to_disk_then_sends_everything_in_order(tmp_path):
    import time
    t = OutageTransport()
    u = uplink(t, spool_dir=str(tmp_path), retry_s=0.02).start()
    color = np.full((12, 16, 3), 90, np.uint8)
    pts = np.ones((3, 4, 3), np.float16)

    def feed(start, end):
        for i in range(start, end):  # 10 Hz poses, a snapshot every second
            res = pose_result(i * 100_000, x=i * 0.01)
            res["registered_points"] = pts
            u.offer(res, color, i)
            time.sleep(0.003)

    def wait(cond, s=5):
        deadline = time.monotonic() + s
        while not cond() and time.monotonic() < deadline:
            time.sleep(0.01)

    feed(0, 10)
    wait(lambda: u.status()["poses_sent"] == 10 and u.status()["frames_sent"] == 2)  # snapshots at i=0, 9 (10 % slack)
    t.down = True
    feed(10, 40)  # 3 s of data while the server is unreachable
    wait(lambda: u.status()["spool_pending_poses"] > 0 and u.status()["spool_pending_frames"] == 3)
    st = u.status()
    assert st["connected"] is False and st["spool_pending_frames"] == 3
    assert sorted(p.name.split(".")[1] for p in tmp_path.glob("*.json")).count("frame") == 3  # on disk
    t.down = False
    feed(40, 45)
    wait(lambda: u.status()["poses_sent"] == 45 and u.status()["frames_sent"] == 5)
    u.close()
    sent = [p["time_us"] for b in t.bodies("/poses") for p in b["poses"]]
    assert sent == sorted(sent) and len(sent) == 45 and len(set(sent)) == 45  # nothing lost, in order
    frames = [b["frame_index"] for b in t.bodies("/frames")]
    assert frames[:2] == [0, 9] and sorted(frames[2:]) == [18, 27, 36]
    after = frames[2:]  # backlog: newest snapshot first
    assert after[0] == max(after)
    assert not list(tmp_path.glob("*.json")) and t.paths()[-1] == "/sessions/7/end"
    assert u.status()["longest_offline_s"] > 0


def test_close_keeps_retrying_until_server_returns(tmp_path):
    """Recording ends while the server is down; it comes back within close_timeout_s → nothing left behind."""
    import threading
    t = OutageTransport()
    u = uplink(t, spool_dir=str(tmp_path), retry_s=0.05, close_timeout_s=5).start()
    for i in range(5):
        u.offer(pose_result(i * 100_000))
    t.down = True
    threading.Timer(0.8, lambda: setattr(t, "down", False)).start()
    u.close()
    assert sum(len(b["poses"]) for b in t.bodies("/poses")) == 5
    assert not list(tmp_path.glob("*.json")) and t.paths()[-1] == "/sessions/7/end"
    assert u.status()["longest_offline_s"] > 0


def test_unsent_spool_survives_close_and_is_flushed_later(tmp_path):
    t = OutageTransport()
    t.down = True
    u = uplink(t, spool_dir=str(tmp_path), close_timeout_s=2).start()
    for i in range(5):
        u.offer(pose_result(i * 100_000))
    u.close()
    assert u.spool.pending("poses") and not t.bodies("/end")  # session not ended: data still owed
    t.down = False
    import fire_vision.spatial.live as live_mod
    orig = live_mod.make_transport
    live_mod.make_transport = lambda cfg: t
    try:
        status = live_mod.flush({"retry_s": 0.01}, tmp_path, "20261214T000000-abc", timeout_s=5)
    finally:
        live_mod.make_transport = orig
    assert status["spool_pending_poses"] == 0
    assert sum(len(b["poses"]) for b in t.bodies("/poses")) == 5 and t.paths()[-1] == "/sessions/7/end"


def test_bridge_failures_keep_anchor_then_reset():
    cal = {"T_color_from_depth": np.eye(4).tolist(), "color": {}, "depth": {}}
    est = PoseEstimator({"backend": "disabled", "bridge_failures": 2}, cal, {"synthetic": False})
    est.T_map_from_color = np.eye(4)
    assert est._fail(0, 0, "odometry_tracking_failed")["reason"].endswith("_bridged")
    assert est._fail(1, 1, "odometry_tracking_failed")["reason"].endswith("_bridged")
    assert est.T_map_from_color is not None
    assert est._fail(2, 2, "odometry_tracking_failed")["reason"] == "odometry_tracking_failed"
    assert est.T_map_from_color is None
    default = PoseEstimator({"backend": "disabled"}, cal, {"synthetic": False})
    default.T_map_from_color = np.eye(4)
    default._fail(0, 0, "odometry_motion_gate")
    assert default.T_map_from_color is None


def test_controller_streams_synthetic_session(tmp_path, monkeypatch):
    t = FakeTransport()
    monkeypatch.setattr(live, "make_transport", lambda cfg: t)
    cfg = {"source": {"kind": "synthetic", "frames": 45, "width": 32, "height": 24, "fps": 15, "realtime": True},
           "storage": {"path": str(tmp_path), "allow_local": True, "min_free_bytes": 1},
           "queues": {"raw": 8, "ai": 8, "result": 8, "raw_timeout_s": 1},
           "detector": {"backend": "disabled"}, "pose": {"backend": "synthetic"}, "gpio": {"debounce_ms": 50},
           "depth": {"sample_stride": 4},
           "live": {"enabled": True, "pose_hz": 10, "frame_interval_s": 1.0, "batch_interval_s": 0.05,
                    "points_stride": 4}}
    c = SessionController(cfg)
    c.prepare()
    c.start()
    c.wait(30)
    assert c.state == "DONE", c.error
    assert (c.session_directory / "map.json").exists()  # recording unaffected
    assert t.paths()[0] == "/sessions" and t.paths()[-1] == "/sessions/7/end"
    assert t.bodies("/sessions")[0]["session_key"] == c.session_directory.name
    poses = [p for b in t.bodies("/poses") for p in b["poses"] if p["status"] == "tracked"]
    assert len(poses) >= 15
    # fixture moves 1 cm per frame along optical +x (= map -Y)
    assert poses[-1]["position"][1] < poses[0]["position"][1] - 0.2
    frames = t.bodies("/frames")
    assert frames and frames[0]["points"]["shape"] == [6, 8, 3]
    assert c.status()["live"]["live_session_id"] == 7


def test_controller_records_even_when_server_unreachable(tmp_path, monkeypatch):
    t = FakeTransport(fail_first=10**6)
    monkeypatch.setattr(live, "make_transport", lambda cfg: t)
    cfg = {"source": {"kind": "synthetic", "frames": 12, "width": 16, "height": 12, "fps": 30, "realtime": True},
           "storage": {"path": str(tmp_path), "allow_local": True, "min_free_bytes": 1},
           "detector": {"backend": "disabled"}, "pose": {"backend": "synthetic"}, "depth": {"sample_stride": 4},
           "live": {"enabled": True, "retry_s": 0.05, "batch_interval_s": 0.05}}
    c = SessionController(cfg)
    c.prepare()
    c.start()
    c.wait(30)
    assert c.state == "DONE", c.error
    assert c.status()["live"]["errors"] >= 1


def test_live_config_requires_credentials(monkeypatch):
    monkeypatch.delenv("RESCUE_EDGE_DEVICE_KEY", raising=False)
    with pytest.raises(ValueError, match="device_key"):
        live.make_transport({"enabled": True, "server_url": "http://x", "mission_id": 1, "device_id": "EDGE-CAM-01"})
    monkeypatch.setenv("RESCUE_EDGE_DEVICE_KEY", "k")
    tr = live.make_transport({"enabled": True, "server_url": "http://x/", "mission_id": 1, "device_id": "EDGE-CAM-01"})
    assert tr.headers["X-Device-Key"] == "k" and tr.base == "http://x/api/v1/missions/1/live"


def _wall_frame(shift_m, w=160, h=120, f=120.0, depth_m=3.0):
    """Textured wall at depth_m seen by a camera shifted shift_m along optical +x."""
    v, u = np.indices((h, w), dtype=float)
    X = (u - w / 2) / f * depth_m + shift_m
    Y = (v - h / 2) / f * depth_m
    tex = (np.sin(X * 9.0) * np.cos(Y * 7.0) + np.sin(X * 23.0 + Y * 5.0) * .5)
    gray = ((tex - tex.min()) / (np.ptp(tex) + 1e-9) * 255).astype(np.uint8)
    return np.repeat(gray[..., None], 3, -1), np.full((h, w), depth_m, np.float32)


@pytest.mark.parametrize("method,step,size", [("legacy", 0.02, (160, 120)), ("tensor", 0.02, (160, 120)),
                                              ("tensor", 0.08, (640, 480))])
def test_open3d_odometry_tracks_sideways_motion(method, step, size):
    pytest.importorskip("open3d")
    w, h = size
    f = w * 0.75
    cam = {"K": [[f, 0, w / 2], [0, f, h / 2], [0, 0, 1]], "distortion": [0.0] * 5, "width": w, "height": h,
           "distortion_model": "none"}
    est = PoseEstimator({"backend": "open3d", "open3d_method": method, "bridge_failures": 3, "max_depth_m": 6},
                        {"T_color_from_depth": np.eye(4).tolist(), "color": cam, "depth": cam}, {"synthetic": False})
    assert est.feature["status"] == "success", est.feature
    records = []
    for i in range(11):
        rgb, depth = _wall_frame(step * i, w, h, f)
        records.append(est._estimate_open3d({"color": rgb, "aligned_depth_color_m": depth}, i, i * 33_333))
    tracked = [r for r in records if r["status"] == "tracked"]
    assert len(tracked) >= 9
    T = np.asarray(tracked[-1]["T_map_from_depth"])
    first = np.asarray(tracked[0]["T_map_from_depth"])
    moved = T[:3, 3] - first[:3, 3]
    # optical +x = map -Y; ~2 cm per frame
    assert moved[1] == pytest.approx(-step * (len(tracked) - 1), abs=0.03 + 0.03 * step * 10), moved
    assert abs(moved[0]) < 0.03 and abs(moved[2]) < 0.03


def _render_wall(x_m, yaw_rad, w=640, h=480, f=480.0, depth_m=3.0):
    """Camera at optical x = x_m, rotated yaw about optical -y (turning left), looking at a textured wall z=depth_m."""
    cv2 = pytest.importorskip("cv2")
    rng = np.random.default_rng(0)
    tex = cv2.GaussianBlur(rng.random((800, 1200)).astype(np.float32), (0, 0), 3)
    tex = (tex - tex.min()) / np.ptp(tex)
    v, u = np.indices((h, w), dtype=float)
    d = np.stack([(u - w / 2) / f, (v - h / 2) / f, np.ones_like(u)], -1)
    c, s = math.cos(yaw_rad), math.sin(yaw_rad)
    R = np.array([[c, 0, -s], [0, 1, 0], [s, 0, c]])  # world_from_camera
    dw = d @ R.T
    t = depth_m / dw[..., 2]
    X, Y = x_m + t * dw[..., 0] + 6.0, t * dw[..., 1] + 4.0
    gray = (cv2.remap(tex, (X * 100).astype(np.float32), (Y * 100).astype(np.float32), cv2.INTER_LINEAR) * 255).astype(np.uint8)
    return np.repeat(gray[..., None], 3, -1), (t * d[..., 2]).astype(np.float32)


@pytest.mark.parametrize("motion", ["accelerating_walk", "turning"])
def test_live_odometry_settings_follow_walking_and_turning(motion):
    pytest.importorskip("open3d")
    cam = {"K": [[480., 0, 320], [0, 480., 240], [0, 0, 1]], "distortion": [0.0] * 5, "width": 640, "height": 480,
           "distortion_model": "none"}
    est = PoseEstimator({"backend": "open3d", "open3d_method": "tensor", "odometry_scale": 0.5, "motion_prior": True,
                         "bridge_failures": 3, "max_depth_m": 6},
                        {"T_color_from_depth": np.eye(4).tolist(), "color": cam, "depth": cam}, {"synthetic": False})
    if motion == "accelerating_walk":
        xs = np.cumsum([0, .05, .1, .15, .2, .25, .3, .3, .3])  # up to 30 cm/frame (~2.7 m/s at 9 Hz)
        frames = [(x, 0.0) for x in xs]
    else:
        frames = [(0.0, math.radians(6 * i)) for i in range(9)]
    records = [est._estimate_open3d(dict(zip(("color", "aligned_depth_color_m"), _render_wall(x, yaw))), i, i * 111_111)
               for i, (x, yaw) in enumerate(frames)]
    assert all(r["status"] == "tracked" for r in records[1:]), [r["reason"] for r in records]
    T0, T1 = np.asarray(records[1]["T_map_from_depth"]), np.asarray(records[-1]["T_map_from_depth"])
    if motion == "accelerating_walk":
        moved = T1[:3, 3] - T0[:3, 3]
        assert -moved[1] == pytest.approx(xs[-1] - xs[1], rel=0.05), moved  # optical +x = map -Y
    else:
        turned = yaw_of(T1) - yaw_of(T0)
        assert math.degrees(turned) == pytest.approx(6 * 7, abs=3)


def test_fill_splat_holes_closes_dot_grid_without_touching_measurements():
    from fire_vision.spatial.analysis import fill_splat_holes
    depth = np.zeros((8, 8), np.float32)
    depth[::2, ::2] = 2.0           # dot grid like Gemini 2 depth projected into color
    depth[2, 2] = 1.0               # nearer surface wins its neighbours
    out = fill_splat_holes(depth)
    assert (out > 0).all()
    assert out[2, 2] == 1.0 and out[2, 3] == 1.0 and out[0, 0] == 2.0
    np.testing.assert_array_equal(out[depth > 0], depth[depth > 0])
    wide = np.zeros((7, 7), np.float32); wide[0, 0] = 3.0
    assert fill_splat_holes(wide)[4, 4] == 0  # gaps wider than one pixel stay empty
