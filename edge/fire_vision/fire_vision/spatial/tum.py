"""TUM RGB-D benchmark → replay input session (session.h5), and trajectory error against its ground truth.

Dataset: https://cvg.cit.tum.de/data/datasets/rgbd-dataset (CC BY 4.0).
J. Sturm, N. Engelhard, F. Endres, W. Burgard, D. Cremers, "A Benchmark for the Evaluation of RGB-D SLAM
Systems", IROS 2012.

Purpose: check, with public data that has a motion-capture ground truth, that camera video alone (no GPS,
no other position source) draws a usable path. The converted session is replayed through exactly the same
flow as a Gemini 2 recording (``spatial replay`` → live uplink → server → app map).

What is written (``<out_root>/<session_id>/session.h5``, a replay input; ``spatial replay`` makes the full
session.h5 + map.json):
- raw/color: RGB 640×480 PNG frames as recorded (≈30 Hz).
- raw/depth: 16-bit depth, already registered to the color camera by the Kinect driver (5000 units per metre).
- calibration: TUM's published intrinsics for the sequence family; depth_registered_to_color = true,
  T_color_from_depth = identity.
- reference/groundtruth: motion-capture pose of the color camera optical centre (time_us, position,
  quaternion xyzw) — never read by the analysis, only by ``evaluate``.
- No IMU (the fr3 accelerometer file is empty; the pipeline does not need IMU for pose).

Clock: TUM timestamps (ROS time, s) become host_monotonic_ns / sensor_timestamp (us); time_us is relative to
the first image, so replay ``--realtime`` keeps the recorded pacing.
"""
from __future__ import annotations

from datetime import datetime, timezone
import hashlib
import json
import logging
import math
import os
from pathlib import Path
import time

import h5py
import numpy as np
from PIL import Image

from .storage import RawRecorder, TEXT, append_array, strict_json
from .types import Sample

log = logging.getLogger(__name__)

DATASET_URL = "https://cvg.cit.tum.de/data/datasets/rgbd-dataset"
LICENSE = "CC BY 4.0"
CITATION = ("J. Sturm, N. Engelhard, F. Endres, W. Burgard, D. Cremers, \"A Benchmark for the Evaluation of "
            "RGB-D SLAM Systems\", Proc. IEEE/RSJ IROS, 2012.")
DEPTH_UNITS_PER_M = 5000.0
# https://cvg.cit.tum.de/data/datasets/rgbd-dataset/file_formats#intrinsic_camera_calibration_of_the_kinect
# Registered depth uses the color intrinsics. fr3 images are factory-undistorted; for fr1/fr2 TUM recommends
# the ROS default intrinsics when working with the registered (depth-to-color) images.
INTRINSICS = {"freiburg3": (535.4, 539.2, 320.1, 247.6), "default": (525.0, 525.0, 319.5, 239.5)}


def _list(path):
    rows = []
    for line in Path(path).read_text(encoding="utf-8").splitlines():
        line = line.strip()
        if line and not line.startswith("#"):
            rows.append(line.split())
    return rows


def _intrinsics(seq_dir):
    name = Path(seq_dir).name
    return INTRINSICS["freiburg3"] if "freiburg3" in name else INTRINSICS["default"], \
        "freiburg3" if "freiburg3" in name else "ros_default"


def session_id_for(seq_dir, start_s):
    start = datetime.fromtimestamp(start_s, tz=timezone.utc)
    tag = hashlib.sha256(f"tum-rgbd:{Path(seq_dir).name}".encode()).hexdigest()[:12]
    return f"{start:%Y%m%dT%H%M%S}-{tag}"


def convert(seq_dir, out_root, max_seconds=None):
    """Write <out_root>/<session_id>/session.h5 (replay input). Returns the session.h5 path."""
    seq_dir = Path(seq_dir).resolve()
    started = time.monotonic()
    rgb = [(float(t), seq_dir / f) for t, f in _list(seq_dir / "rgb.txt")]
    depth = [(float(t), seq_dir / f) for t, f in _list(seq_dir / "depth.txt")]
    gt = np.array([[float(v) for v in r] for r in _list(seq_dir / "groundtruth.txt")])
    if not rgb or not depth or not len(gt):
        raise ValueError("rgb.txt, depth.txt and groundtruth.txt with rows are required")
    t0 = min(rgb[0][0], depth[0][0])
    if max_seconds is not None:
        rgb = [r for r in rgb if r[0] - t0 <= max_seconds]
        depth = [d for d in depth if d[0] - t0 <= max_seconds]
    (fx, fy, cx, cy), family = _intrinsics(seq_dir)
    w, h = Image.open(rgb[0][1]).size
    session_id = session_id_for(seq_dir, t0)
    directory = Path(out_root).resolve() / session_id
    if (directory / "session.h5").exists():
        raise FileExistsError(f"session already converted: {directory}")
    directory.mkdir(parents=True, exist_ok=True)
    (directory / "session.h5.partial").unlink(missing_ok=True)

    camera = {"K": [[fx, 0., cx], [0., fy, cy], [0., 0., 1.]], "distortion": [0.] * 5, "width": w, "height": h,
              "distortion_model": "none"}
    calibration = {"color": dict(camera), "depth": dict(camera), "T_color_from_depth": np.eye(4).tolist(),
                   "depth_registered_to_color": True, "version": f"tum-rgbd-{family}",
                   "source": DATASET_URL + "/file_formats#intrinsic_camera_calibration_of_the_kinect"}
    metadata = {"synthetic": False, "source": "tum_rgbd", "sequence": seq_dir.name, "dataset_url": DATASET_URL,
                "license": LICENSE, "citation": CITATION,
                "device": {"model": "Microsoft Kinect / Asus Xtion (TUM RGB-D benchmark)", "note": "not Gemini 2"},
                "imu": {"enabled": False, "reason": "not used"},
                "clock_conversion": {"method": "TUM ROS timestamp minus first image time", "session_start_s": t0,
                                     "synchronization": "single ROS clock; depth registered to color by driver"}}
    config = {"converter": "fire_vision.spatial.tum", "max_seconds": max_seconds,
              "hdf5": {"compression": "lzf", "chunk_rows": 128}}
    recorder = RawRecorder(directory, metadata, calibration, config)
    h5 = recorder.h5

    def sample(stream, i, ts, data, scale=None):
        return Sample(stream, data, i, int(round(ts * 1e6)), "us", "tum_ros_stamp", int(round(ts * 1e9)),
                      int(round((ts - t0) * 1e6)), scale)

    # Interleave by time like a live camera (recorder appends per stream; order only matters per stream).
    events = sorted([(t, "color", i, p) for i, (t, p) in enumerate(rgb)] +
                    [(t, "depth", i, p) for i, (t, p) in enumerate(depth)])
    for n, (t, stream, i, path) in enumerate(events):
        if stream == "color":
            data = np.asarray(Image.open(path).convert("RGB"), np.uint8)
            recorder._sample("color", sample("color", i, t, data))
            for name in ("detections_by_color", "observations_by_color"):
                append_array(h5["derived/" + name], [[-1, 0]])
        else:
            data = np.asarray(Image.open(path), dtype=np.uint16)
            recorder._sample("depth", sample("depth", i, t, data, 1.0 / DEPTH_UNITS_PER_M))
            append_array(h5["raw/synthetic_poses"], [np.full((4, 4), np.nan)])
        if n and n % 500 == 0:
            log.info("TUM convert: %d / %d images", n, len(events))

    end_s = max(rgb[-1][0], depth[-1][0])
    keep = (gt[:, 0] >= t0 - 0.1) & (gt[:, 0] <= end_s + 0.1)
    ref = gt[keep]
    g = h5.require_group("reference")
    ds = g.create_dataset("groundtruth", data=np.column_stack([np.round((ref[:, 0] - t0) * 1e6), ref[:, 1:]]))
    ds.attrs.update(columns="time_us tx ty tz qx qy qz qw", frame="TUM motion-capture world; pose of the color "
                    "camera optical centre (X right, Y down, Z forward)", source="groundtruth.txt",
                    note="reference only: never used by the analysis")
    metrics = {"color_frames": len(rgb), "depth_frames": len(depth), "groundtruth_poses": int(len(ref)),
               "duration_s": round(end_s - t0, 3), "groundtruth_length_m": round(float(
                   np.linalg.norm(np.diff(ref[:, 1:4], axis=0), axis=1).sum()), 3),
               "conversion_s": round(time.monotonic() - started, 1)}
    h5.create_dataset("quality/metrics", data=strict_json(metrics), dtype=TEXT)
    h5.attrs["finalized"] = True
    h5.attrs["replay_input_only"] = True
    recorder.close()
    temp = directory / "session.h5.partial"
    with temp.open("r+b") as stream:
        os.fsync(stream.fileno())
    final = directory / "session.h5"
    temp.replace(final)
    (directory / "SOURCE.json").write_text(json.dumps({
        "dataset": "TUM RGB-D", "sequence": seq_dir.name, "url": DATASET_URL, "license": LICENSE, "citation": CITATION,
        "intrinsics": family, "metrics": metrics,
        "usage": "replay input: fire-vision spatial replay --config <cfg> session.h5"}, ensure_ascii=False, indent=2),
        encoding="utf-8")
    log.info("TUM session written: %s %s", final, metrics)
    return final


# ---------------------------------------------------------------------------- evaluation
def _quat_to_R(q):
    x, y, z, w = q
    return np.array([[1 - 2 * (y * y + z * z), 2 * (x * y - z * w), 2 * (x * z + y * w)],
                     [2 * (x * y + z * w), 1 - 2 * (x * x + z * z), 2 * (y * z - x * w)],
                     [2 * (x * z - y * w), 2 * (y * z + x * w), 1 - 2 * (x * x + y * y)]])


def umeyama(src, dst):
    """Rigid (no scale) R, t minimising |R src + t - dst|. src, dst: (N, 3)."""
    mu_s, mu_d = src.mean(0), dst.mean(0)
    cov = (dst - mu_d).T @ (src - mu_s) / len(src)
    U, _, Vt = np.linalg.svd(cov)
    S = np.eye(3)
    if np.linalg.det(U) * np.linalg.det(Vt) < 0:
        S[2, 2] = -1
    R = U @ S @ Vt
    return R, mu_d - R @ mu_s


def _gt_at(gt, t_us, max_gap_us=50_000):
    """Linear position + nearest rotation of the ground truth at t_us (None if no sample within max_gap)."""
    i = int(np.searchsorted(gt[:, 0], t_us))
    if i <= 0 or i >= len(gt):
        return None
    a, b = gt[i - 1], gt[i]
    if b[0] - a[0] > max_gap_us or min(t_us - a[0], b[0] - t_us) > max_gap_us:
        return None
    f = (t_us - a[0]) / (b[0] - a[0]) if b[0] > a[0] else 0.
    p = a[1:4] + f * (b[1:4] - a[1:4])
    q = a[4:8] if f < .5 else b[4:8]
    return p, _quat_to_R(q / np.linalg.norm(q))


def _heading(forward_xy):
    return math.atan2(forward_xy[1], forward_xy[0])


def evaluate(replay_h5, reference_h5, plot_path=None, title=None):
    """Trajectory error of a replay output (derived/poses) against the TUM ground truth.

    Two numbers, both on the tracked poses only:
    - ate: standard absolute trajectory error — each submap rigidly best-fit (Umeyama, no scale) to the
      ground truth, then position error (3D) per pose.
    - anchored: what the app map shows — each submap fixed only by its first pose (the commander taps where
      the firefighter is and which way they face; the server keeps that pose), then horizontal (2D) error.
    """
    with h5py.File(reference_h5, "r") as f:
        gt = f["reference/groundtruth"][:]
        recorded_depth = len(f["raw/depth/time_us"])
    with h5py.File(replay_h5, "r") as f:
        poses = f["derived/poses"][:]
    status = np.array([s.decode() if isinstance(s, bytes) else str(s) for s in poses["status"]])
    tracked = status == "tracked"
    rows = []
    for i in np.flatnonzero(tracked):
        p = poses[i]
        ref = _gt_at(gt, int(p["time_us"]))
        if ref is None:
            continue
        T = p["T_map_from_depth"]
        rows.append((int(p["submap_id"]), int(p["time_us"]), T[:3, 3].copy(), T[:3, 2].copy(), ref[0], ref[1][:, 2]))
    if not rows:
        raise ValueError("no tracked pose overlaps the ground truth")
    out_sub, all_ate, all_anch, plot = [], [], [], []
    up = _gt_up(gt)
    for sid in sorted({r[0] for r in rows}):
        rs = [r for r in rows if r[0] == sid]
        est = np.array([r[2] for r in rs])
        ref = np.array([r[4] for r in rs])
        if len(rs) >= 3:
            R, t = umeyama(est, ref)
            err = np.linalg.norm(est @ R.T + t - ref, axis=1)
        else:
            err = np.linalg.norm(est - est[0] + ref[0] - ref, axis=1)
        # anchored at the first pose, horizontal plane: est map XY (Z up) vs ground truth projected on the floor
        e_xy = est[:, :2] - est[0, :2]
        g_xy = _floor_xy(ref - ref[0], up)
        rot = _heading(_floor_xy(rs[0][5][None], up)[0]) - _heading(rs[0][3][:2])
        c, s = math.cos(rot), math.sin(rot)
        e_al = e_xy @ np.array([[c, -s], [s, c]]).T
        anch = np.linalg.norm(e_al - g_xy, axis=1)
        length = float(np.linalg.norm(np.diff(ref, axis=0), axis=1).sum())
        out_sub.append({"submap_id": sid, "poses": len(rs), "ground_truth_length_m": round(length, 2),
                        "duration_s": round((rs[-1][1] - rs[0][1]) / 1e6, 1),
                        "ate_mean_m": round(float(err.mean()), 3), "ate_rmse_m": round(float(np.sqrt((err ** 2).mean())), 3),
                        "anchored_mean_m": round(float(anch.mean()), 3), "anchored_final_m": round(float(anch[-1]), 3),
                        "anchored_drift_pct": round(100 * float(anch[-1]) / length, 1) if length > 0.5 else None})
        all_ate.append(err)
        all_anch.append(anch)
        plot.append((sid, g_xy, e_al))
    ate = np.concatenate(all_ate)
    anch = np.concatenate(all_anch)
    main = max(out_sub, key=lambda s: s["poses"])
    result = {
        "sequence": title, "depth_frames_recorded": recorded_depth, "frames_analyzed": int(len(poses)),
        "frames_tracked": int(tracked.sum()), "tracked_ratio_of_analyzed": round(float(tracked.mean()), 3),
        "poses_compared": int(len(ate)), "submaps": len(out_sub),
        "ground_truth_length_m": round(float(np.linalg.norm(np.diff(gt[:, 1:4], axis=0), axis=1).sum()), 2),
        "ate_mean_m": round(float(ate.mean()), 3), "ate_rmse_m": round(float(np.sqrt((ate ** 2).mean())), 3),
        "ate_median_m": round(float(np.median(ate)), 3), "ate_max_m": round(float(ate.max()), 3),
        "anchored_mean_m": round(float(anch.mean()), 3), "anchored_max_m": round(float(anch.max()), 3),
        "largest_submap": main, "per_submap": out_sub,
        "method": {"ate": "per-submap rigid best fit (Umeyama, no scale), 3D position error",
                   "anchored": "per-submap first pose fixed (position + heading, like the commander's tap), "
                               "horizontal error; ground truth projected on its floor plane"},
    }
    if plot_path:
        _plot(plot, result, plot_path, title)
        result["plot"] = str(plot_path)
    return result


def _gt_up(gt):
    """Ground-truth 'up': mocap world Z (TUM motion-capture frames are gravity-aligned with Z up)."""
    return np.array([0., 0., 1.])


def _floor_xy(v, up):
    v = np.asarray(v, float)
    return (v - np.outer(v @ up, up))[:, :2]


def _plot(plot, result, path, title):
    import matplotlib
    matplotlib.use("Agg")
    import matplotlib.pyplot as plt
    from matplotlib import font_manager
    for name in ("Malgun Gothic", "AppleGothic", "NanumGothic"):
        if any(name == f.name for f in font_manager.fontManager.ttflist):
            plt.rcParams["font.family"] = name
            break
    plt.rcParams["axes.unicode_minus"] = False
    fig, ax = plt.subplots(figsize=(7, 7), dpi=150)
    for k, (sid, g, e) in enumerate(plot):
        ax.plot(g[:, 0], g[:, 1], color="#888888", lw=3, alpha=.6, label="정답 경로 (모션 캡처)" if k == 0 else None)
        ax.plot(e[:, 0], e[:, 1], color="#d9480f", lw=1.6, label="카메라 영상만으로 추정한 경로" if k == 0 else None)
        ax.plot(*e[0], "o", color="#1c7ed6", ms=8, label="진입점 (첫 자세로 맞춤)" if k == 0 else None)
    ax.set_aspect("equal")
    ax.grid(alpha=.3)
    ax.set_xlabel("m")
    ax.set_ylabel("m")
    ax.legend(loc="best")
    ax.set_title(f"{title or 'TUM RGB-D'}\n평균 위치 오차 {result['ate_mean_m']:.2f} m (최적 정렬), "
                 f"{result['anchored_mean_m']:.2f} m (진입점만 맞춤)", fontsize=10)
    fig.tight_layout()
    fig.savefig(path)
    plt.close(fig)
