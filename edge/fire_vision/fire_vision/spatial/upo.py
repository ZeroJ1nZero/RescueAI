"""Convert a UPO "Into the smoke" ROS1 bag into a session folder (session.h5 v1.1.0 + map.json).

Dataset: https://robotics.upo.es/datasets/smoke (CC BY-NC-SA 3.0, non-commercial use only).
D. Alejo, R. Rey, J. A. Cobano, F. Caballero, L. Merino, "Data Fusion of RADAR and LIDAR for Robot
Localization Under Low-Visibility Conditions in Structured Environments", ROBOT2022, Springer, 2023.

This is measured public data from a ground robot (TI IWR6843 AOP radars, USB RGB cameras, wheel
odometry), NOT Gemini 2 data. It has no depth camera and no camera IMU, so those streams stay empty
and the result is always ``partial``.

What is written:
- RGB: one camera topic, decoded from JPEG and down-sampled to ``color_hz`` (raw rate is ~26 Hz).
- Platform trajectory: ``/odom`` (wheel odometry) re-expressed relative to the first pose kept,
  i.e. the session origin is where the robot was when recording started (the "entry point").
- Radar: every scan of the selected ``radar_scan_pcl`` topics in its sensor frame, and the same
  points transformed into the session map with the mounting extrinsics. UPO publishes the radar
  mounts on ``/tf`` (repeatedly, constant) rather than ``/tf_static``; a ``/tf`` edge is used as an
  extrinsic only if it never moves more than ``STATIC_TF_TOLERANCE`` during the recording.
"""
from __future__ import annotations

from datetime import datetime, timezone
import hashlib
import io
import json
import logging
import os
from pathlib import Path
import time

import h5py
import numpy as np
from PIL import Image

from .extension import (PLATFORM_POSE, RADAR_SCAN, SCHEMA_VERSION_EXTENDED, EXTENSION_DATASETS,
                        interpolate_pose, is_rigid, transform)
from .storage import RawRecorder, TEXT, append_array, sha256, strict_json

log = logging.getLogger(__name__)

DATASET_URL = "https://robotics.upo.es/datasets/smoke"
LICENSE = "CC BY-NC-SA 3.0"
CITATION = ("D. Alejo, R. Rey, J. A. Cobano, F. Caballero, L. Merino, \"Data Fusion of RADAR and LIDAR for "
            "Robot Localization Under Low-Visibility Conditions in Structured Environments\", ROBOT2022: "
            "Fifth Iberian Robotics Conference, AISC, pp. 301-313, Springer, 2023.")
DEVICE_NOTE = ("UPO ground robot with TI IWR6843 AOP radars, USB RGB cameras and wheel odometry; "
               "not Orbbec Gemini 2 data (no depth, no camera IMU)")

DEFAULT_COLOR_TOPIC = "/usb_cam_front/image_flipped/compressed"
DEFAULT_ODOM_TOPIC = "/odom"
RADAR_SUFFIX = "/radar_scan_pcl"
STATIC_TF_TOLERANCE = 1e-3  # m / rotation-matrix element

# sensor_msgs/PointField datatypes
_FIELD_DTYPES = {1: "i1", 2: "u1", 3: "i2", 4: "u2", 5: "i4", 6: "u4", 7: "f4", 8: "f8"}


def stamp_ns(header):
    return int(header.stamp.sec) * 1_000_000_000 + int(header.stamp.nanosec)


def pointcloud_xyz(msg):
    """(N,3) float32 xyz plus intensity/velocity (NaN when absent) from a sensor_msgs/PointCloud2."""
    fields = {f.name: f for f in msg.fields}
    if not {"x", "y", "z"} <= set(fields):
        raise ValueError("PointCloud2 without x/y/z fields")
    order = ">" if msg.is_bigendian else "<"
    names, formats, offsets = [], [], []
    for f in msg.fields:
        if f.datatype not in _FIELD_DTYPES or f.count != 1:
            continue
        names.append(f.name)
        formats.append(order + _FIELD_DTYPES[f.datatype])
        offsets.append(f.offset)
    dtype = np.dtype({"names": names, "formats": formats, "offsets": offsets, "itemsize": msg.point_step})
    count = int(msg.width) * int(msg.height)
    data = np.frombuffer(bytes(msg.data[:count * msg.point_step]), dtype=dtype, count=count)
    xyz = np.stack([data["x"], data["y"], data["z"]], axis=1).astype(np.float32)
    nan = np.full(count, np.nan, np.float32)
    intensity = data["intensity"].astype(np.float32) if "intensity" in data.dtype.names else nan
    velocity = data["velocity"].astype(np.float32) if "velocity" in data.dtype.names else nan
    return xyz, intensity, velocity


class _Frames:
    """Static transform graph from /tf_static."""

    def __init__(self):
        self.edges = {}

    def add(self, parent, child, matrix):
        parent, child = parent.lstrip("/"), child.lstrip("/")
        self.edges.setdefault(parent, {})[child] = matrix
        self.edges.setdefault(child, {})[parent] = np.linalg.inv(matrix)

    def lookup(self, target, source):
        """T_target_from_source by breadth-first search over static edges."""
        target, source = target.lstrip("/"), source.lstrip("/")
        if target == source:
            return np.eye(4)
        pending = [(target, np.eye(4))]
        seen = {target}
        while pending:
            frame, t = pending.pop(0)
            for nxt, t_frame_from_next in self.edges.get(frame, {}).items():
                if nxt in seen:
                    continue
                t_next = t @ t_frame_from_next
                if nxt == source:
                    return t_next
                seen.add(nxt)
                pending.append((nxt, t_next))
        raise ValueError(f"no static transform from {source} to {target}; known frames: {sorted(self.edges)}")


def _tf_matrix(tr):
    t, q = tr.transform.translation, tr.transform.rotation
    return transform((t.x, t.y, t.z), (q.x, q.y, q.z, q.w))


class _Color:
    def __init__(self, data, frame_id, sensor_timestamp, host_monotonic_ns, time_us):
        self.data, self.frame_id, self.sensor_timestamp = data, frame_id, sensor_timestamp
        self.host_monotonic_ns, self.time_us = host_monotonic_ns, time_us
        self.clock, self.timestamp_unit = "ros_header_stamp", "ns"


def session_id_for(bag_path, start_ns):
    start = datetime.fromtimestamp(start_ns / 1e9, tz=timezone.utc)
    stat = Path(bag_path).stat()
    tag = hashlib.sha256(f"upo-smoke:{Path(bag_path).name}:{stat.st_size}".encode()).hexdigest()[:12]
    return f"{start:%Y%m%dT%H%M%S}-{tag}"


def convert(bag_path, out_root, color_topic=DEFAULT_COLOR_TOPIC, color_hz=2.0, odom_topic=DEFAULT_ODOM_TOPIC,
            radar_topics=None, max_seconds=None, jpeg_quality=None):
    """Write <out_root>/<session_id>/{session.h5,map.json}. Returns the map.json path."""
    from rosbags.highlevel import AnyReader
    from rosbags.typesys import Stores, get_typestore

    if color_hz <= 0:
        raise ValueError("color_hz must be positive")
    bag_path = Path(bag_path).resolve()
    started = time.monotonic()
    with AnyReader([bag_path], default_typestore=get_typestore(Stores.ROS1_NOETIC)) as reader:
        topics = {c.topic: c for c in reader.connections}
        if radar_topics is None:
            radar_topics = sorted(t for t in topics if t.endswith(RADAR_SUFFIX))
        missing = [t for t in [color_topic, odom_topic, "/tf_static", *radar_topics] if t not in topics]
        if missing or not radar_topics:
            raise ValueError(f"bag lacks required topics {missing or 'radar_scan_pcl'}; available: {sorted(topics)}")
        start_ns = int(reader.start_time)
        end_ns = int(reader.end_time) if max_seconds is None else min(int(reader.end_time), start_ns + int(max_seconds * 1e9))
        session_id = session_id_for(bag_path, start_ns)
        directory = Path(out_root).resolve() / session_id
        if (directory / "map.json").exists():
            raise FileExistsError(f"session already converted: {directory}")
        directory.mkdir(parents=True, exist_ok=True)
        for stale in ("session.h5.partial", "map.json.partial"):
            (directory / stale).unlink(missing_ok=True)

        def rel_us(ns):
            return (ns - start_ns) // 1000

        frames = _Frames()
        for conn, _, raw in reader.messages(connections=[topics["/tf_static"]]):
            for tr in reader.deserialize(raw, conn.msgtype).transforms:
                frames.add(tr.header.frame_id, tr.child_frame_id, _tf_matrix(tr))
        camera_info = None
        info_topic = color_topic.split("/image")[0] + "/camera_info"
        if info_topic in topics:
            for conn, _, raw in reader.messages(connections=[topics[info_topic]]):
                m = reader.deserialize(raw, conn.msgtype)
                camera_info = {"topic": info_topic, "frame_id": m.header.frame_id, "width": int(m.width),
                               "height": int(m.height), "distortion_model": m.distortion_model,
                               "K": [float(v) for v in m.K], "D": [float(v) for v in m.D]}
                break

        metadata = {"synthetic": False, "source": "upo_into_the_smoke", "bag": bag_path.name,
                    "bag_start_ns": start_ns, "device_note": DEVICE_NOTE, "dataset_url": DATASET_URL,
                    "license": LICENSE, "clock_conversion": {
                        "method": "ROS header stamp minus bag start time", "session_start_ns": start_ns,
                        "synchronization": "single robot ROS clock"}}
        config = {"converter": "fire_vision.spatial.upo", "color_topic": color_topic, "color_hz": color_hz,
                  "odom_topic": odom_topic, "radar_topics": radar_topics, "max_seconds": max_seconds,
                  "sync": {"tolerance_us": 20000}, "hdf5": {"compression": "lzf", "chunk_rows": 4096}}
        calibration = {"camera_info": camera_info}
        recorder = RawRecorder(directory, metadata, calibration, config)
        h5 = recorder.h5

        odom_rows, base_frame = [], None
        scans, raw_pos, raw_int, raw_vel = [], [], [], []
        radar_frame = {}
        dropped = {"before_start": 0, "nonfinite_radar_points": 0, "color_decode_errors": 0}
        next_color_us = 0
        color_period_us = int(1e6 / color_hz)
        color_count = 0
        tf_edges = {}  # (parent, child) -> [first matrix, max deviation]
        wanted = [topics[t] for t in [color_topic, odom_topic, *radar_topics, "/tf"] if t in topics]
        for conn, bag_ns, raw in reader.messages(connections=wanted, start=start_ns, stop=end_ns + 1):
            if conn.topic == color_topic:
                msg = reader.deserialize(raw, conn.msgtype)
                ns = stamp_ns(msg.header)
                t = rel_us(ns)
                if t < 0:
                    dropped["before_start"] += 1
                    continue
                if t < next_color_us:
                    continue
                try:
                    rgb = np.asarray(Image.open(io.BytesIO(bytes(msg.data))).convert("RGB"))
                except Exception:
                    dropped["color_decode_errors"] += 1
                    continue
                if color_count and h5["raw/color/time_us"][-1] >= t:
                    continue
                recorder._sample("color", _Color(rgb, int(msg.header.seq) if hasattr(msg.header, "seq") else color_count,
                                                 ns, int(bag_ns), t))
                append_array(h5["derived/detections_by_color"], [[-1, 0]])
                append_array(h5["derived/observations_by_color"], [[-1, 0]])
                color_count += 1
                next_color_us = t - t % color_period_us + color_period_us
            elif conn.topic == "/tf":
                for tr in reader.deserialize(raw, conn.msgtype).transforms:
                    key = (tr.header.frame_id, tr.child_frame_id)
                    m = _tf_matrix(tr)
                    e = tf_edges.get(key)
                    if e is None:
                        tf_edges[key] = [m, 0.0]
                    else:
                        e[1] = max(e[1], float(np.abs(m - e[0]).max()))
            elif conn.topic == odom_topic:
                msg = reader.deserialize(raw, conn.msgtype)
                ns = stamp_ns(msg.header)
                if rel_us(ns) < 0:
                    dropped["before_start"] += 1
                    continue
                base_frame = base_frame or msg.child_frame_id
                p, q = msg.pose.pose.position, msg.pose.pose.orientation
                odom_rows.append((rel_us(ns), transform((p.x, p.y, p.z), (q.x, q.y, q.z, q.w))))
            else:
                msg = reader.deserialize(raw, conn.msgtype)
                ns = stamp_ns(msg.header)
                if rel_us(ns) < 0:
                    dropped["before_start"] += 1
                    continue
                radar_frame.setdefault(conn.topic, msg.header.frame_id)
                xyz, inten, vel = pointcloud_xyz(msg)
                ok = np.isfinite(xyz).all(axis=1)
                dropped["nonfinite_radar_points"] += int((~ok).sum())
                scans.append((radar_topics.index(conn.topic), rel_us(ns), ns, int(bag_ns), int(ok.sum())))
                raw_pos.append(xyz[ok]); raw_int.append(inten[ok]); raw_vel.append(vel[ok])

    if not odom_rows:
        raise ValueError("no odometry messages in the selected time range")
    if color_count == 0:
        raise ValueError("no RGB frames in the selected time range")

    # Platform trajectory relative to the first pose kept (session origin = start/entry point).
    odom_rows.sort(key=lambda r: r[0])
    times, mats = [], []
    origin_inv = np.linalg.inv(odom_rows[0][1])
    for t, m in odom_rows:
        if times and t <= times[-1]:
            continue
        times.append(t)
        mats.append(origin_inv @ m)
    poses = np.zeros(len(times), PLATFORM_POSE)
    poses["time_us"] = times
    poses["submap_id"] = 0
    poses["status"] = b"tracked"
    poses["T_map_from_base"] = np.asarray(mats)
    poses["source"] = b"wheel_odometry"
    h5.create_dataset("derived/platform_poses", data=poses, chunks=True)
    h5["derived/platform_poses"].attrs.update(frame="session_map_local", base_frame=base_frame or "",
                                              source_topic=odom_topic)

    # Radar: raw scans (sorted by time) and map points.
    constant_tf = sorted(f"{a}->{b}" for (a, b), (_, dev) in tf_edges.items() if dev <= STATIC_TF_TOLERANCE)
    for (parent, child), (m, dev) in tf_edges.items():
        if dev <= STATIC_TF_TOLERANCE:
            frames.add(parent, child, m)
    sensors = []
    for i, topic in enumerate(radar_topics):
        frame = radar_frame.get(topic)
        if frame is None:
            raise ValueError(f"radar topic has no messages in range: {topic}")
        ext = frames.lookup(base_frame, frame)
        if not is_rigid(ext):
            raise ValueError(f"non-rigid radar extrinsic for {topic}")
        sensors.append({"index": i, "name": topic.strip("/").split("/")[0], "topic": topic, "frame_id": frame,
                        "model": "TI IWR6843 AOP (per dataset description)", "base_frame": base_frame,
                        "T_base_from_sensor": ext.tolist()})
    order = sorted(range(len(scans)), key=lambda k: (scans[k][1], scans[k][0]))
    scan_rows = np.zeros(len(order), RADAR_SCAN)
    start = 0
    for row, k in enumerate(order):
        sensor, t, ns, bag_ns, n = scans[k]
        scan_rows[row] = (sensor, t, ns, bag_ns, start, n)
        start += n
    cat = (lambda parts, shape: np.concatenate(parts) if parts else np.empty(shape, np.float32))
    pos = cat([raw_pos[k] for k in order], (0, 3)).astype(np.float32)
    inten = cat([raw_int[k] for k in order], (0,)).astype(np.float32)
    vel = cat([raw_vel[k] for k in order], (0,)).astype(np.float32)
    g = h5.require_group("raw/radar")
    g.attrs.update(clock="ros_header_stamp", timestamp_unit="ns", processing_time_unit="us",
                   point_frame="sensor", unit="m")
    g.create_dataset("sensors_json", data=strict_json(sensors), dtype=TEXT)
    g.attrs["extrinsics_source"] = "/tf_static plus /tf edges constant within %g" % STATIC_TF_TOLERANCE
    h5["calibration/json"][()] = strict_json({"camera_info": camera_info, "radar_sensors": sensors,
                                              "constant_tf_edges_used": constant_tf})
    g.create_dataset("scans", data=scan_rows, chunks=True)
    pg = g.require_group("points")
    pg.create_dataset("positions", data=pos.reshape(-1, 3), chunks=True, maxshape=(None, 3), compression="lzf")
    pg.create_dataset("intensity", data=inten, chunks=True, maxshape=(None,), compression="lzf")
    pg.create_dataset("velocity", data=vel, chunks=True, maxshape=(None,), compression="lzf")

    exts = [np.asarray(s["T_base_from_sensor"]) for s in sensors]
    map_pos, map_scan, map_point, map_int = [], [], [], []
    unmapped_scans = 0
    times_arr, mats_arr = np.asarray(times), np.asarray(mats)
    for si, row in enumerate(scan_rows):
        n = int(row["point_count"])
        if n == 0:
            continue
        t_map_base = interpolate_pose(times_arr, mats_arr, int(row["time_us"]))
        if t_map_base is None:
            unmapped_scans += 1
            continue
        s = int(row["point_start"])
        tr = t_map_base @ exts[int(row["sensor_index"])]
        p = pos[s:s + n].astype(float) @ tr[:3, :3].T + tr[:3, 3]
        map_pos.append(p.astype(np.float32))
        map_scan.append(np.full(n, si, np.int64))
        map_point.append(np.arange(s, s + n, dtype=np.int64))
        map_int.append(inten[s:s + n])
    mg = h5.require_group("map/radar_points")
    mg.attrs.update(frame="session_map_local", unit="m",
                    pose_interpolation="linear translation + quaternion slerp between bracketing platform poses",
                    max_pose_gap_us=200000)
    mapped = np.concatenate(map_pos) if map_pos else np.empty((0, 3), np.float32)
    mg.create_dataset("positions", data=mapped, chunks=True, maxshape=(None, 3), compression="lzf")
    mg.create_dataset("scan_index", data=np.concatenate(map_scan) if map_scan else np.empty(0, np.int64),
                      chunks=True, maxshape=(None,), compression="lzf")
    mg.create_dataset("point_index", data=np.concatenate(map_point) if map_point else np.empty(0, np.int64),
                      chunks=True, maxshape=(None,), compression="lzf")
    mg.create_dataset("submap_id", data=np.zeros(len(mapped), np.int64), chunks=True, maxshape=(None,),
                      compression="lzf")
    mg.create_dataset("intensity", data=np.concatenate(map_int) if map_int else np.empty(0, np.float32),
                      chunks=True, maxshape=(None,), compression="lzf")

    color_times = h5["raw/color/time_us"][:]
    bag_span = [int(h5["raw/color/host_monotonic_ns"][0]), int(h5["raw/color/host_monotonic_ns"][-1])]
    bag_span += [int(scan_rows["host_monotonic_ns"].min()), int(scan_rows["host_monotonic_ns"].max())] if len(scan_rows) else []
    metrics = {"color_frames": int(color_count), "color_hz_written": color_hz, "depth_frames": 0, "imu_samples": 0,
               "platform_poses": len(times), "radar_sensors": len(sensors), "radar_scans": int(len(scan_rows)),
               "radar_points_raw": int(len(pos)), "radar_points_mapped": int(len(mapped)),
               "radar_scans_without_pose": unmapped_scans, "dropped": dropped,
               "trajectory_length_m": float(np.linalg.norm(np.diff(mats_arr[:, :3, 3], axis=0), axis=1).sum()),
               "color_time_span_s": float((color_times[-1] - color_times[0]) / 1e6),
               "conversion_s": time.monotonic() - started}
    h5.create_dataset("quality/metrics", data=strict_json(metrics), dtype=TEXT)
    h5.attrs.update(schema_version=SCHEMA_VERSION_EXTENDED)

    features = {
        "recording": {"status": "success"},
        "depth": {"status": "disabled", "reason": "no_depth_camera_in_public_dataset"},
        "imu": {"status": "disabled", "reason": "no_camera_imu_in_public_dataset"},
        "detector": {"status": "disabled", "reason": "server_side_gemma_analysis_only"},
        "pose": {"status": "disabled", "reason": "camera_pose_requires_depth"},
        "platform_odometry": {"status": "partial", "reason": "wheel_odometry_drift_no_loop_closure",
                              "source_topic": odom_topic},
        "radar": {"status": "success", "reason": None, "sensors": len(sensors)},
        "mapping": {"status": "partial", "reason": "radar_points_on_wheel_odometry_only"},
    }
    result = {
        "schema_version": SCHEMA_VERSION_EXTENDED, "session_id": session_id, "result_revision": 1,
        "status": "partial", "synthetic": False,
        "hdf5": {"path": "session.h5", "size_bytes": 0, "sha256": "0" * 64},
        "coordinates": {"length_unit": "m", "angle_unit": "rad", "depth_optical": "X right, Y down, Z forward",
                        "color_optical": "X right, Y down, Z forward", "map_local": "X forward, Y left, Z up",
                        "matrix_storage": "row-major",
                        "multiplication": "column vectors: p_map = T_map_from_depth @ p_depth",
                        "T_initial_map_from_depth": [[0, 0, 1, 0], [-1, 0, 0, 0], [0, -1, 0, 0], [0, 0, 0, 1]],
                        "origin": "platform pose at session start (entry point); wheel odometry",
                        "gravity_aligned": False},
        "time": {"unit": "us", "dtype": "int64", "basis": "session_start",
                 "duration_us": (max(bag_span) - min(bag_span)) // 1000,
                 "duration_basis": "host_monotonic_receive_span", "clock_conversion": metadata["clock_conversion"]},
        "submaps": [{"id": 0, "alignment_status": "local_only", "aligned_to": None, "origin_pose_index": 0,
                     "origin_pose_dataset": "/derived/platform_poses"}],
        "datasets": {"points": "/map/points/positions", "point_colors": "/map/points/colors",
                     "point_pose_index": "/map/points/pose_index", "point_submap_id": "/map/points/submap_id",
                     "trajectory": "/derived/poses", "observations": "/derived/observations",
                     **EXTENSION_DATASETS},
        "source": {"kind": "public_dataset", "name": "UPO Into the smoke", "url": DATASET_URL, "license": LICENSE,
                   "citation": CITATION, "recording": bag_path.name, "non_commercial_only": True,
                   "device_note": DEVICE_NOTE},
        "objects": [], "features": features,
        "quality": {"metrics": metrics, "tracking_failures": [],
                    "warnings": ["public_dataset_not_gemini2", "no_depth_no_camera_imu",
                                 "wheel_odometry_drift_no_loop_closure", "radar_points_include_noise_and_multipath",
                                 "unobserved_space_unknown", "surface_points_do_not_establish_safe_routes",
                                 "no_object_detections"],
                    "events_dataset": "/quality/events"},
    }
    from .reader import validate_hdf5, validate_manifest
    validate_hdf5(h5, result)
    h5.attrs["finalized"] = True
    recorder.close()
    temp = directory / "session.h5.partial"
    with temp.open("r+b") as stream:  # writable handle: Windows rejects fsync on read-only handles
        os.fsync(stream.fileno())
    final = directory / "session.h5"
    temp.replace(final)
    result["hdf5"].update(size_bytes=final.stat().st_size, sha256=sha256(final))
    validate_manifest(result)
    partial = directory / "map.json.partial"
    with partial.open("x", encoding="utf-8") as stream:
        stream.write(strict_json(result) + "\n")
        stream.flush()
        os.fsync(stream.fileno())
    partial.replace(directory / "map.json")
    log.info("UPO session written: %s (%s)", directory, json.dumps(metrics, ensure_ascii=False))
    return directory / "map.json"
