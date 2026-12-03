"""UPO bag → session.h5 v1.1.0 + map.json, using a tiny generated ROS1 bag with the UPO topic layout."""
import io
import json
import math

import h5py
import numpy as np
import pytest
from PIL import Image

pytest.importorskip("rosbags")
from rosbags.rosbag1 import Writer  # noqa: E402
from rosbags.typesys import Stores, get_typestore  # noqa: E402

from fire_vision.spatial.extension import interpolate_pose  # noqa: E402
from fire_vision.spatial.reader import Reader  # noqa: E402
from fire_vision.spatial.upo import convert  # noqa: E402

TS = get_typestore(Stores.ROS1_NOETIC)
if "tf2_msgs/msg/TFMessage" not in TS.types:  # real bags carry this definition themselves
    from rosbags.typesys import get_types_from_msg
    TS.register(get_types_from_msg("geometry_msgs/TransformStamped[] transforms", "tf2_msgs/msg/TFMessage"))
T = TS.types
T0 = 1_606_476_267_000_000_000  # 2020-11-27T11:24:27Z


def _time(ns):
    return T["builtin_interfaces/msg/Time"](sec=ns // 1_000_000_000, nanosec=ns % 1_000_000_000)


def _header(ns, frame, seq=0):
    return T["std_msgs/msg/Header"](seq=seq, stamp=_time(ns), frame_id=frame)


def _quat_yaw(yaw):
    return T["geometry_msgs/msg/Quaternion"](x=0.0, y=0.0, z=math.sin(yaw / 2), w=math.cos(yaw / 2))


def _vec(x, y, z, kind="Vector3"):
    return T[f"geometry_msgs/msg/{kind}"](x=x, y=y, z=z)


def _cloud(ns, frame, pts):
    pts = np.asarray(pts, np.float32)
    F = T["sensor_msgs/msg/PointField"]
    fields = [F(name=n, offset=4 * i, datatype=7, count=1) for i, n in enumerate(("x", "y", "z", "intensity"))]
    data = np.concatenate([pts, np.full((len(pts), 1), 10.0, np.float32)], axis=1).tobytes()
    return T["sensor_msgs/msg/PointCloud2"](header=_header(ns, frame), height=1, width=len(pts), fields=fields,
                                            is_bigendian=False, point_step=16, row_step=16 * len(pts),
                                            data=np.frombuffer(data, np.uint8), is_dense=True)


def _bag(path, seconds=4):
    with Writer(path) as w:
        def conn(topic, typ):
            return w.add_connection(topic, typ, typestore=TS)

        c_tf = conn("/tf_static", "tf2_msgs/msg/TFMessage")
        c_odom = conn("/odom", "nav_msgs/msg/Odometry")
        c_img = conn("/usb_cam_front/image_flipped/compressed", "sensor_msgs/msg/CompressedImage")
        c_left = conn("/ti_mmwave_left_radar/radar_scan_pcl", "sensor_msgs/msg/PointCloud2")
        c_right = conn("/ti_mmwave_right_radar/radar_scan_pcl", "sensor_msgs/msg/PointCloud2")

        def write(c, ns, msg):
            w.write(c, ns, TS.serialize_ros1(msg, c.msgtype))

        tfs = []
        for child, y, yaw in (("left_radar", 0.2, math.pi / 2), ("right_radar", -0.2, -math.pi / 2)):
            tfs.append(T["geometry_msgs/msg/TransformStamped"](
                header=_header(T0, "base_link"), child_frame_id=child,
                transform=T["geometry_msgs/msg/Transform"](translation=_vec(0.0, y, 0.3), rotation=_quat_yaw(yaw))))
        write(c_tf, T0, T["tf2_msgs/msg/TFMessage"](transforms=tfs))
        buf = io.BytesIO()
        Image.new("RGB", (32, 24), (200, 50, 10)).save(buf, "JPEG")
        jpeg = np.frombuffer(buf.getvalue(), np.uint8)
        pose_cov = T["geometry_msgs/msg/PoseWithCovariance"]
        twist_cov = T["geometry_msgs/msg/TwistWithCovariance"]
        for k in range(seconds * 20 + 1):  # odom 20 Hz, starts at odom (5,3) facing +Y, moves 0.5 m/s forward
            ns = T0 + k * 50_000_000
            pose = T["geometry_msgs/msg/Pose"](position=_vec(5.0, 3.0 + 0.5 * k * 0.05, 0.0, "Point"),
                                               orientation=_quat_yaw(math.pi / 2))
            write(c_odom, ns, T["nav_msgs/msg/Odometry"](
                header=_header(ns, "odom", k), child_frame_id="base_link",
                pose=pose_cov(pose=pose, covariance=np.zeros(36)),
                twist=twist_cov(twist=T["geometry_msgs/msg/Twist"](linear=_vec(0, 0, 0), angular=_vec(0, 0, 0)),
                                covariance=np.zeros(36))))
        for k in range(seconds * 10):  # camera 10 Hz
            ns = T0 + 10_000_000 + k * 100_000_000
            write(c_img, ns, T["sensor_msgs/msg/CompressedImage"](header=_header(ns, "cam", k), format="jpeg",
                                                                 data=jpeg))
        for k in range(seconds * 5):  # radar 5 Hz each
            ns = T0 + 30_000_000 + k * 200_000_000
            write(c_left, ns, _cloud(ns, "left_radar", [[1.0, 0.0, 0.0], [2.0, 0.5, 0.1]]))
            write(c_right, ns + 1_000_000, _cloud(ns + 1_000_000, "right_radar", [[1.5, 0.0, 0.0]]))
    return path


def test_upo_bag_converts_to_valid_v110_session(tmp_path):
    bag = _bag(tmp_path / "experiment_test.bag")
    map_path = convert(bag, tmp_path / "out", color_hz=2.0)
    manifest = json.loads(map_path.read_text(encoding="utf-8"))
    assert manifest["schema_version"] == "1.1.0"
    assert manifest["status"] == "partial" and manifest["synthetic"] is False
    assert manifest["session_id"].startswith("20201127T112427-")
    assert map_path.parent.name == manifest["session_id"]
    assert manifest["source"]["license"] == "CC BY-NC-SA 3.0"
    assert manifest["source"]["kind"] == "public_dataset"
    assert manifest["features"]["depth"]["status"] == "disabled"
    assert manifest["features"]["imu"]["status"] == "disabled"
    assert manifest["submaps"][0]["origin_pose_dataset"] == "/derived/platform_poses"

    with Reader(map_path) as r:  # full schema, hash and reference validation
        h5 = r.h5
        assert len(h5["raw/color/time_us"]) == 8  # 4 s at 2 Hz
        assert np.all(np.diff(h5["raw/color/time_us"][:]) >= 400_000)
        assert len(h5["raw/depth/time_us"]) == 0 and len(h5["raw/imu/accel/time_us"]) == 0
        poses = h5["derived/platform_poses"][:]
        assert np.allclose(poses["T_map_from_base"][0], np.eye(4))
        # robot faced +Y in odom and moved +Y → forward (+X) in session map
        assert np.allclose(poses["T_map_from_base"][-1][:3, 3], [2.0, 0.0, 0.0], atol=1e-6)
        scans = h5["raw/radar/scans"][:]
        assert len(scans) == 40 and scans["point_count"].sum() == 60
        mapped = h5["map/radar_points/positions"][:]
        assert len(mapped) == len(h5["map/radar_points/point_index"])
        # left radar (y=+0.2, yaw +90°) point x=1 at robot origin → map (0, 1.2, 0.3) at t≈30 ms
        first = int(np.flatnonzero(h5["map/radar_points/scan_index"][:] == 0)[0])
        pose = interpolate_pose(poses["time_us"], poses["T_map_from_base"], int(scans[0]["time_us"]))
        assert np.allclose(mapped[first], pose[:3, 3] + [0.0, 1.2, 0.3], atol=1e-5)


def test_tampered_radar_point_is_rejected(tmp_path):
    map_path = convert(_bag(tmp_path / "experiment_test.bag", seconds=2), tmp_path / "out")
    h5_path = map_path.parent / "session.h5"
    with h5py.File(h5_path, "r+") as f:
        f["map/radar_points/positions"][0] = [9.0, 9.0, 9.0]
    with pytest.raises(ValueError):
        Reader(map_path, verify_hash=False)


def test_v100_manifest_cannot_carry_extension_fields(tmp_path):
    map_path = convert(_bag(tmp_path / "experiment_test.bag", seconds=2), tmp_path / "out")
    manifest = json.loads(map_path.read_text(encoding="utf-8"))
    manifest["schema_version"] = "1.0.0"
    from fire_vision.spatial.reader import validate_manifest
    with pytest.raises(ValueError):
        validate_manifest(manifest)


def test_second_conversion_refuses_to_overwrite(tmp_path):
    bag = _bag(tmp_path / "experiment_test.bag", seconds=2)
    convert(bag, tmp_path / "out")
    with pytest.raises(FileExistsError):
        convert(bag, tmp_path / "out")
