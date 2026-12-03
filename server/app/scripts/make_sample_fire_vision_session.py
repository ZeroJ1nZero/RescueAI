"""
연암소방대 - 시험용 임베디드 세션 생성기 (Jetson·카메라 없이 가져오기 시험)

공용 규격(docs/contracts/ssd_session/README.md)의 세션 폴더(session.h5 + map.json)를 만듭니다.
서버가 읽는 부분(/raw/color, /raw/imu)만 채우고, 지도·탐지 데이터셋은 빈 배열로 둡니다.
  출력 폴더/<session_id>/
    session.h5   /raw/color/{data,time_us,frame_id}, /raw/imu/{accel,gyro}/{data,time_us}
    map.json     schema_version 1.0.0, status partial, synthetic true, hdf5{path,size_bytes,sha256}

사용 예 (server/에서):
  # 1) 실제 사진 폴더로 세션 만들기 (사진 1장 = 1초, Gemma 실제 성능 확인용)
  python app/scripts/make_sample_fire_vision_session.py D:/test_sessions --images D:/photos
  # 2) 사진 없이 합성 영상 만들기 (5초, 15fps, 파이프라인 동작 확인용)
  python app/scripts/make_sample_fire_vision_session.py D:/test_sessions

  # 만든 세션 가져오기 (출력에 표시된 폴더)
  python app/scripts/import_fire_vision_session.py D:/test_sessions/<session_id> --mission 1

임베디드가 만든 예시 세션은 docs/contracts/ssd_session/sample/ 에 있습니다 (64x48 합성 영상).
※ 실제 측정 데이터가 아니므로 결과를 실험 결과로 보고하지 마세요. IMU 값은 고정된 가짜 값입니다.
"""

import argparse
import hashlib
import json
import sys
import uuid
from datetime import datetime, timezone
from pathlib import Path

import h5py
import numpy as np
from PIL import Image

IMAGE_EXT = {".jpg", ".jpeg", ".png", ".bmp", ".webp"}
MAX_SIDE = 1280
IMU_HZ = 100


def _frames(args) -> tuple:
    """(uint8 [N,H,W,3], time_us [N], 길이 us)"""
    if args.images:
        src = sorted(p for p in Path(args.images).iterdir() if p.suffix.lower() in IMAGE_EXT)
        if not src:
            raise ValueError(f"사진이 없습니다: {args.images}")
        imgs = []
        for p in src:
            img = Image.open(p).convert("RGB")
            scale = min(1.0, MAX_SIDE / max(img.size))
            if scale < 1.0:
                img = img.resize((round(img.width * scale), round(img.height * scale)))
            imgs.append(img)
        # 한 데이터셋([N,H,W,3])에 담기 위해 첫 사진 크기로 맞춤
        size = imgs[0].size
        data = np.stack([np.asarray(i if i.size == size else i.resize(size), dtype=np.uint8) for i in imgs])
        return data, np.arange(len(src), dtype=np.int64) * 1_000_000, len(src) * 1_000_000
    n = max(1, int(args.seconds * args.fps))
    data = np.full((n, 800, 1280, 3), 40, np.uint8)
    for i in range(n):
        x = 200 + i * 5
        data[i, 300:500, x:x + 200] = (220, 80, 30)  # 이동하는 주황 사각형
    return data, (np.arange(n, dtype=np.int64) * 1_000_000) // args.fps, int(args.seconds * 1e6)


def main() -> int:
    ap = argparse.ArgumentParser(description="시험용 session.h5 + map.json 세션 생성")
    ap.add_argument("out", help="세션 폴더를 만들 상위 폴더 (그 안에 <session_id>/ 생성)")
    ap.add_argument("--images", help="사진 폴더 (jpg/png). 지정하면 사진 1장을 1초 간격 프레임으로 사용")
    ap.add_argument("--seconds", type=float, default=5.0, help="합성 영상 길이(초, --images 미지정 시)")
    ap.add_argument("--fps", type=int, default=15, help="합성 영상 fps (--images 미지정 시)")
    args = ap.parse_args()

    try:
        data, time_us, duration_us = _frames(args)
    except ValueError as e:
        print(f"[오류] {e}")
        return 2
    session_id = datetime.now(timezone.utc).strftime("%Y%m%dT%H%M%S") + "-" + uuid.uuid4().hex[:12]
    root = Path(args.out) / session_id
    root.mkdir(parents=True)
    h5_path = root / "session.h5"

    n_imu = max(1, duration_us * IMU_HZ // 1_000_000)
    imu_t = np.arange(n_imu, dtype=np.int64) * (1_000_000 // IMU_HZ)
    with h5py.File(h5_path, "w") as f:
        f.attrs["schema_version"] = "1.0.0"
        f.attrs["synthetic"] = True
        f.attrs["finalized"] = True
        meta = {"synthetic": True, "device": "rescueai-server sample generator",
                "note": "시험용 생성 데이터, 실측 아님", "source": "photos" if args.images else "synthetic"}
        f["/meta/json"] = json.dumps(meta, ensure_ascii=False)
        color = f.create_group("/raw/color")
        color.attrs.update({"channel_order": "RGB", "color_space": "sRGB", "timestamp_unit": "us",
                            "clock": "synthetic_device", "processing_time_unit": "us"})
        color.create_dataset("data", data=data, chunks=(1, *data.shape[1:]), compression="lzf")
        color["time_us"] = time_us
        color["frame_id"] = np.arange(len(time_us), dtype=np.int64)
        for k, v in (("accel", [0.0, 9.80665, 0.0]), ("gyro", [0.0, 0.0, 0.0])):
            f[f"/raw/imu/{k}/data"] = np.tile(np.array(v, dtype=np.float64), (n_imu, 1))
            f[f"/raw/imu/{k}/time_us"] = imu_t
        # map.json datasets가 가리키는 경로 (지도 없음 → 빈 배열)
        f["/map/points/positions"] = np.empty((0, 3), np.float32)
        f["/map/points/colors"] = np.empty((0, 3), np.uint8)
        f["/map/points/pose_index"] = np.empty((0,), np.int64)
        f["/map/points/submap_id"] = np.empty((0,), np.int64)
        f["/derived/poses"] = np.empty((0,), np.int64)
        f["/derived/observations"] = np.empty((0,), np.int64)
        f.create_dataset("/quality/events", shape=(0,), dtype=h5py.string_dtype())

    raw = h5_path.read_bytes()
    disabled = {"status": "disabled", "reason": "server_sample_generator"}
    manifest = {
        "schema_version": "1.0.0", "session_id": session_id, "result_revision": 1,
        "status": "partial", "synthetic": True,
        "hdf5": {"path": "session.h5", "size_bytes": len(raw), "sha256": hashlib.sha256(raw).hexdigest()},
        "coordinates": {"length_unit": "m", "angle_unit": "rad",
                        "depth_optical": "X right, Y down, Z forward", "color_optical": "X right, Y down, Z forward",
                        "map_local": "X forward, Y left, Z up", "matrix_storage": "row-major",
                        "multiplication": "column vectors: p_map = T_map_from_depth @ p_depth",
                        "T_initial_map_from_depth": [[0, 0, 1, 0], [-1, 0, 0, 0], [0, -1, 0, 0], [0, 0, 0, 1]],
                        "origin": "first valid camera pose of each independent submap", "gravity_aligned": False},
        "time": {"unit": "us", "dtype": "int64", "basis": "session_start", "duration_us": int(duration_us),
                 "duration_basis": "host_monotonic_receive_span",
                 "clock_conversion": {"method": "synthetic", "synchronization": "synthetic_known"}},
        "submaps": [],
        "datasets": {"points": "/map/points/positions", "point_colors": "/map/points/colors",
                     "point_pose_index": "/map/points/pose_index", "point_submap_id": "/map/points/submap_id",
                     "trajectory": "/derived/poses", "observations": "/derived/observations"},
        "objects": [],
        "features": {"recording": {"status": "success"}, "detector": disabled, "pose": disabled,
                     "tracking": disabled, "mapping": disabled},
        "quality": {"metrics": {}, "tracking_failures": [],
                    "warnings": ["synthetic_input_not_a_measured_map"], "events_dataset": "/quality/events"},
    }
    (root / "map.json").write_text(json.dumps(manifest, ensure_ascii=False), encoding="utf-8")
    print(f"[완료] {root} - RGB 프레임 {len(time_us)}개 {data.shape[2]}x{data.shape[1]} ({duration_us / 1e6:.1f}초)")
    return 0


if __name__ == "__main__":
    sys.exit(main())
