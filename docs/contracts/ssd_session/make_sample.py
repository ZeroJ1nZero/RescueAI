"""규격 예시 세션(sample/) 재생성 스크립트. numpy 필요.
  python make_sample.py sample   (sample/ 을 지운 뒤 실행)
합성 데이터이며 실측 결과가 아닙니다."""
import hashlib, json, sys
from pathlib import Path
import numpy as np
out = Path(sys.argv[1]); (out / "rgb").mkdir(parents=True)
t0 = 1_800_000_000_000_000_000
rows = []
for i in range(3):
    t = t0 + i * 1_000_000_000
    img = np.full((120, 160, 3), 40, np.uint8)
    img[40:80, 20 + i * 40:60 + i * 40] = (220, 80, 30)
    name = f"rgb/{i:06d}_{t}.npy"
    np.save(out / name, img, allow_pickle=False)
    rows.append({"timestamp_ns": t, "record_ns": t, "frame_id": "camera_color_optical_frame",
                 "topic": "/camera/color/image_raw", "path": name,
                 "sha256": hashlib.sha256((out / name).read_bytes()).hexdigest(),
                 "original_encoding": "rgb8", "normalized_encoding": "rgb8",
                 "width": 160, "height": 120, "dtype": "uint8"})
imu = lambda k: [{"timestamp_ns": t0 + j * 100_000_000, "record_ns": t0 + j * 100_000_000,
                  "frame_id": "camera_imu_frame", "topic": f"/camera/{k}/sample",
                  "value": [0.0, -9.81, 0.0] if k == "accel" else [0.0, 0.0, 0.0]} for j in range(30)]
manifest = {"format": "fire-vision-normalized-v1",
            "source": {"identity": "contract-sample", "sensor": "synthetic", "path": None, "sha256": {},
                       "note": "synthetic contract sample - not measured data"},
            "extraction": {"requested": {"start_offset_s": 0.0, "duration_s": 3.0}, "timestamp_basis": "header",
                           "complete": True, "start_ns": t0, "stop_ns": t0 + 3_000_000_000},
            "streams": {"rgb": rows, "depth": [], "accel": imu("accel"), "gyro": imu("gyro")}}
(out / "manifest.json").write_text(json.dumps(manifest, indent=1), encoding="utf-8")
(out / "calibration.json").write_text(json.dumps({"cameras": [], "transforms": [], "imu_intrinsics": []}, indent=1), encoding="utf-8")
