"""HDF5 contract v1.1.0 additive extension: platform trajectory and radar point clouds.

v1.1.0 keeps every v1.0.0 dataset unchanged and only adds optional groups:

- ``/derived/platform_poses``: platform (robot/drone body) trajectory in the session map frame.
- ``/raw/radar/*``: raw radar scans in each sensor frame plus mounting extrinsics.
- ``/map/radar_points/*``: radar points transformed into the session map frame.

The map frame keeps the v1.0.0 ``map_local`` axis convention (X forward, Y left, Z up, m). A submap whose
origin is a platform pose names ``origin_pose_dataset=/derived/platform_poses`` in map.json.

Radar points are transformed with the platform pose interpolated at the scan time
(linear translation, quaternion slerp; see :func:`interpolate_pose`). Reader re-derives sample points
with the same function, so writer and reader cannot silently disagree.
"""
from __future__ import annotations

import json
import math

import numpy as np

SCHEMA_VERSION_EXTENDED = "1.1.0"
SUPPORTED_SCHEMA_VERSIONS = ("1.0.0", SCHEMA_VERSION_EXTENDED)

PLATFORM_POSE = np.dtype([("time_us", "<i8"), ("submap_id", "<i8"), ("status", "S48"),
                          ("T_map_from_base", "<f8", (4, 4)), ("source", "S48")])
RADAR_SCAN = np.dtype([("sensor_index", "<i8"), ("time_us", "<i8"), ("sensor_timestamp", "<i8"),
                       ("host_monotonic_ns", "<i8"), ("point_start", "<i8"), ("point_count", "<i8")])

# map.json `datasets` keys that v1.1.0 may add, with their only permitted paths.
EXTENSION_DATASETS = {
    "platform_trajectory": "/derived/platform_poses",
    "radar_scans": "/raw/radar/scans",
    "radar_points": "/map/radar_points/positions",
    "radar_point_submap_id": "/map/radar_points/submap_id",
}
POSE_DATASETS = ("/derived/poses", "/derived/platform_poses")

# A radar scan is mapped only if a platform pose exists on both sides within this gap.
MAX_POSE_GAP_US = 200_000


def _decode(value):
    return value.decode("utf-8") if isinstance(value, bytes) else value


def quat_to_matrix(x, y, z, w):
    n = math.sqrt(x * x + y * y + z * z + w * w)
    if not math.isfinite(n) or n < 1e-9:
        raise ValueError("invalid quaternion")
    x, y, z, w = x / n, y / n, z / n, w / n
    return np.array([[1 - 2 * (y * y + z * z), 2 * (x * y - z * w), 2 * (x * z + y * w)],
                     [2 * (x * y + z * w), 1 - 2 * (x * x + z * z), 2 * (y * z - x * w)],
                     [2 * (x * z - y * w), 2 * (y * z + x * w), 1 - 2 * (x * x + y * y)]])


def matrix_to_quat(r):
    r = np.asarray(r, float)
    t = np.trace(r)
    if t > 0:
        s = math.sqrt(t + 1.0) * 2
        q = [(r[2, 1] - r[1, 2]) / s, (r[0, 2] - r[2, 0]) / s, (r[1, 0] - r[0, 1]) / s, 0.25 * s]
    elif r[0, 0] > r[1, 1] and r[0, 0] > r[2, 2]:
        s = math.sqrt(1.0 + r[0, 0] - r[1, 1] - r[2, 2]) * 2
        q = [0.25 * s, (r[0, 1] + r[1, 0]) / s, (r[0, 2] + r[2, 0]) / s, (r[2, 1] - r[1, 2]) / s]
    elif r[1, 1] > r[2, 2]:
        s = math.sqrt(1.0 + r[1, 1] - r[0, 0] - r[2, 2]) * 2
        q = [(r[0, 1] + r[1, 0]) / s, 0.25 * s, (r[1, 2] + r[2, 1]) / s, (r[0, 2] - r[2, 0]) / s]
    else:
        s = math.sqrt(1.0 + r[2, 2] - r[0, 0] - r[1, 1]) * 2
        q = [(r[0, 2] + r[2, 0]) / s, (r[1, 2] + r[2, 1]) / s, 0.25 * s, (r[1, 0] - r[0, 1]) / s]
    q = np.asarray(q)
    return q / np.linalg.norm(q)


def transform(translation, quaternion):
    t = np.eye(4)
    t[:3, :3] = quat_to_matrix(*quaternion)
    t[:3, 3] = translation
    return t


def is_rigid(matrix, atol=1e-5):
    m = np.asarray(matrix, float)
    if m.shape != (4, 4) or not np.isfinite(m).all():
        return False
    r = m[:3, :3]
    return (np.allclose(m[3], [0, 0, 0, 1], atol=atol) and np.allclose(r @ r.T, np.eye(3), atol=atol)
            and abs(np.linalg.det(r) - 1) < atol)


def _slerp(q0, q1, a):
    dot = float(np.dot(q0, q1))
    if dot < 0:
        q1, dot = -q1, -dot
    if dot > 0.9995:
        q = q0 + a * (q1 - q0)
        return q / np.linalg.norm(q)
    theta = math.acos(min(1.0, dot))
    s = math.sin(theta)
    return (math.sin((1 - a) * theta) * q0 + math.sin(a * theta) * q1) / s


def interpolate_pose(times_us, matrices, t_us, max_gap_us=MAX_POSE_GAP_US):
    """Pose at t_us from time-sorted tracked poses, or None if t_us is not bracketed closely enough."""
    times_us = np.asarray(times_us)
    if len(times_us) == 0 or t_us < times_us[0] or t_us > times_us[-1]:
        return None
    i = int(np.searchsorted(times_us, t_us, side="left"))
    if times_us[i] == t_us:
        return np.array(matrices[i], float)
    t0, t1 = int(times_us[i - 1]), int(times_us[i])
    if t1 - t0 > max_gap_us:
        return None
    a = (t_us - t0) / (t1 - t0)
    m0, m1 = np.asarray(matrices[i - 1], float), np.asarray(matrices[i], float)
    out = np.eye(4)
    out[:3, 3] = (1 - a) * m0[:3, 3] + a * m1[:3, 3]
    out[:3, :3] = quat_to_matrix(*_slerp(matrix_to_quat(m0[:3, :3]), matrix_to_quat(m1[:3, :3]), a))
    return out


def tracked_platform_poses(h5):
    """(times_us, matrices, submap_ids) of tracked platform poses, time-sorted."""
    rows = h5["/derived/platform_poses"][:]
    mask = np.array([_decode(s) == "tracked" for s in rows["status"]], bool)
    rows = rows[mask]
    return rows["time_us"], rows["T_map_from_base"], rows["submap_id"]


def _require(h5, path, dtype=None, tail=None):
    import h5py
    if path not in h5 or not isinstance(h5[path], h5py.Dataset):
        raise ValueError(f"missing dataset reference: {path}")
    ds = h5[path]
    if dtype is not None and ds.dtype != dtype:
        raise ValueError(f"dataset dtype mismatch: {path}")
    if tail is not None and (ds.ndim != 1 + len(tail) or ds.shape[1:] != tail):
        raise ValueError(f"dataset shape mismatch: {path}")
    return ds


def validate_extension(h5, result, submap_ids):
    """Validate v1.1.0 groups. Returns the set of submap ids with tracked platform poses."""
    tracked = set()
    has_platform = "/derived/platform_poses" in h5
    if has_platform:
        poses = _require(h5, "/derived/platform_poses", PLATFORM_POSE, ())
        rows = poses[:]
        if len(rows) and np.any(np.diff(rows["time_us"]) <= 0):
            raise ValueError("platform poses must be strictly time ordered")
        for row in rows:
            if _decode(row["status"]) == "tracked":
                if int(row["submap_id"]) not in submap_ids or not is_rigid(row["T_map_from_base"]):
                    raise ValueError("tracked platform pose requires valid submap and rigid transform")
                tracked.add(int(row["submap_id"]))
            elif not np.isnan(row["T_map_from_base"]).all():
                raise ValueError("invalid platform pose must not carry a map transform")
            if not _decode(row["source"]):
                raise ValueError("platform pose source required")
    has_radar = "/raw/radar" in h5
    if not has_radar:
        if "/map/radar_points" in h5:
            raise ValueError("map radar points without raw radar scans")
        return tracked
    sensors = json.loads(_decode(_require(h5, "/raw/radar/sensors_json")[()]))
    if not isinstance(sensors, list) or not sensors:
        raise ValueError("radar sensors metadata must be a non-empty list")
    extrinsics = []
    for i, s in enumerate(sensors):
        if s.get("index") != i or not s.get("name") or not is_rigid(s.get("T_base_from_sensor")):
            raise ValueError("radar sensor metadata requires index, name and rigid T_base_from_sensor")
        extrinsics.append(np.asarray(s["T_base_from_sensor"], float))
    scans = _require(h5, "/raw/radar/scans", RADAR_SCAN, ())[:]
    raw = _require(h5, "/raw/radar/points/positions", np.dtype("<f4"), (3,))
    for name in ("intensity", "velocity"):
        if len(_require(h5, "/raw/radar/points/" + name, np.dtype("<f4"), ())) != len(raw):
            raise ValueError(f"radar point {name} length differs")
    if len(scans):
        if np.any((scans["sensor_index"] < 0) | (scans["sensor_index"] >= len(sensors))):
            raise ValueError("invalid radar sensor index")
        if scans["point_start"][0] != 0 or np.any(scans["point_count"] < 0) or \
                np.any(scans["point_start"][1:] != scans["point_start"][:-1] + scans["point_count"][:-1]) or \
                int(scans["point_start"][-1] + scans["point_count"][-1]) != len(raw):
            raise ValueError("radar scans must cover raw points contiguously")
        if np.any(np.diff(scans["time_us"]) < 0):
            raise ValueError("radar scans must be time ordered")
    elif len(raw):
        raise ValueError("raw radar points without scans")
    for start in range(0, len(raw), 65536):
        if not np.isfinite(raw[start:start + 65536]).all():
            raise ValueError("raw radar positions contain invalid values")
    if "/map/radar_points" not in h5:
        return tracked
    if not has_platform:
        raise ValueError("map radar points require platform poses")
    g = "/map/radar_points/"
    pos = _require(h5, g + "positions", np.dtype("<f4"), (3,))
    scan_index = _require(h5, g + "scan_index", np.dtype("<i8"), ())
    point_index = _require(h5, g + "point_index", np.dtype("<i8"), ())
    submap = _require(h5, g + "submap_id", np.dtype("<i8"), ())
    intensity = _require(h5, g + "intensity", np.dtype("<f4"), ())
    if any(len(d) != len(pos) for d in (scan_index, point_index, submap, intensity)):
        raise ValueError("map radar point dataset lengths differ")
    for start in range(0, len(pos), 65536):
        end = start + 65536
        if not np.isfinite(pos[start:end]).all():
            raise ValueError("map radar positions contain invalid values")
        si, pi = scan_index[start:end], point_index[start:end]
        if np.any((si < 0) | (si >= len(scans))) or np.any((pi < 0) | (pi >= len(raw))):
            raise ValueError("invalid map radar point reference")
        if np.any((pi < scans["point_start"][si]) | (pi >= scans["point_start"][si] + scans["point_count"][si])):
            raise ValueError("map radar point references a point of another scan")
        if not set(np.unique(submap[start:end]).tolist()) <= tracked:
            raise ValueError("map radar point submap has no tracked platform pose")
    # Re-derive a bounded, evenly spaced sample with the documented interpolation.
    if len(pos):
        times, mats, _ = tracked_platform_poses(h5)
        for k in np.unique(np.linspace(0, len(pos) - 1, min(len(pos), 256)).astype(int)):
            scan = scans[int(scan_index[k])]
            t = interpolate_pose(times, mats, int(scan["time_us"]))
            if t is None:
                raise ValueError("map radar point scan time is not covered by platform poses")
            p = np.append(raw[int(point_index[k])].astype(float), 1.0)
            expected = (t @ extrinsics[int(scan["sensor_index"])] @ p)[:3]
            if not np.allclose(pos[k], expected, atol=1e-3):
                raise ValueError("map radar point disagrees with platform pose and extrinsics")
    return tracked
