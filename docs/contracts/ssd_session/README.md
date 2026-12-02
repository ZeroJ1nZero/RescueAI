# SSD 세션 폴더 규격 (임베디드 → 서버) · `fire-vision-normalized-v1`

현장 데이터는 HTTP가 아니라 **외장 SSD의 세션 폴더**로 서버에 들어옵니다.
이 문서는 임베디드(`edge/`)가 만들고 서버(`server/`)가 읽는 세션 폴더의 **유일한 기준**입니다.
두 파트는 서로의 코드를 보지 않고 이 문서·검사기·샘플만으로 개발하고 확인합니다.

| 파일 | 용도 |
| :--- | :--- |
| `README.md` | 이 규격 |
| `check_session.py` | 규격 검사기. 표준 라이브러리만 사용 (Python 3.10+) |
| `sample/` | 규격에 맞는 합성 샘플 세션 (RGB 3프레임 160×120, 1초 간격, IMU 10Hz). **실측 아님** |
| `make_sample.py` | `sample/` 재생성 스크립트 (numpy 필요) |

## 1. 폴더 구조

```text
<세션 폴더>/                         ← edge: fire_vision extract-bag --out 으로 만든 폴더
  manifest.json                      필수 (UTF-8 JSON)
  calibration.json                   권장. 서버는 현재 참조하지 않음
  rgb/<순번 6자리>_<timestamp_ns>.npy 필수
  depth/...                          선택. 서버는 현재 사용하지 않음
```

## 2. `manifest.json`

```json
{
  "format": "fire-vision-normalized-v1",
  "source": { "identity": "...", "path": "...", "sha256": { } },
  "extraction": { "requested": {...}, "timestamp_basis": "header", "complete": true,
                  "start_ns": 1800000000000000000, "stop_ns": 1800000003000000000 },
  "streams": {
    "rgb":   [ { "timestamp_ns": 1800000000000000000, "path": "rgb/000000_1800000000000000000.npy",
                 "sha256": "…", "width": 160, "height": 120, "normalized_encoding": "rgb8",
                 "frame_id": "camera_color_optical_frame", "topic": "/camera/color/image_raw", "record_ns": … } ],
    "depth": [],
    "accel": [ { "timestamp_ns": …, "value": [0.0, -9.81, 0.0], "frame_id": "…", "topic": "…" } ],
    "gyro":  [ { "timestamp_ns": …, "value": [0.0, 0.0, 0.0] } ]
  }
}
```

### 필수 규칙 (검사기가 확인)

| 항목 | 규칙 |
| :--- | :--- |
| `format` | 정확히 `"fire-vision-normalized-v1"` |
| `extraction.complete` | `true` — 추출이 끝난 세션만 넘긴다 |
| `streams.rgb` · `depth` · `accel` · `gyro` | 모두 배열로 존재 (없으면 `[]`). `rgb`는 1개 이상 |
| 모든 항목의 `timestamp_ns` | 0 이상 **정수**(나노초, 센서 header 시각). 스트림 안에서 시간순 |
| `rgb[].path` · `depth[].path` | 세션 폴더 기준 상대경로, 폴더 밖을 가리키면 안 됨, 파일이 실제로 있어야 함 |
| `rgb[].sha256` | 있으면 파일 해시와 일치해야 함 (서버도 가져올 때 검증) |
| RGB 프레임 파일 | `.npy`, `uint8`, shape `(H, W, 3)`, **RGB 순서** (`normalized_encoding` = `rgb8`). `width`/`height`가 있으면 배열 크기와 일치 |
| `accel[].value` · `gyro[].value` | 숫자 3개 `[x, y, z]` |

### 참고 사항 (검사하지 않음)

- 녹화 토픽 인코딩이 `rgb8`/`bgr8`이어야 `extract-bag`이 변환할 수 있다 (압축 이미지 미지원).
- 서버는 각 프레임에 가장 가까운 `accel`/`gyro` 값을 원본 기록에 함께 저장한다. 단위·축 해석은 아직 하지 않는다.
- 서버는 `manifest.json` 바이트의 해시로 세션을 식별한다. **같은 세션을 다시 넣어도 중복 저장되지 않으려면 넘긴 뒤 manifest를 고치지 않는다.**
- 탐지 좌표는 프레임 픽셀값이다. 위치(pose)·공간 좌표 필드는 아직 규격에 없다.

## 3. 파트별 사용법

**임베디드 — 내 출력이 규격에 맞는지 확인** (`edge/fire_vision/`에서)
```bash
python -m fire_vision extract-bag <bag 경로> --config configs/<세션>.json --out <SSD>/session_01
python ../../docs/contracts/ssd_session/check_session.py <SSD>/session_01
```

**서버 — Jetson 없이 가져오기 시험** (`server/`에서)
```bash
python ../docs/contracts/ssd_session/check_session.py ../docs/contracts/ssd_session/sample
python app/scripts/import_fire_vision_session.py ../docs/contracts/ssd_session/sample --mission 1
```

검사기 종료 코드: `0` 통과 · `1` 규격 위반 · `2` 사용법 오류. 큰 세션은 `--no-hash`로 해시 재계산을 건너뛸 수 있다.

## 4. 규격을 바꿀 때

- 이 폴더(README·검사기·샘플)를 **먼저** 고치고, 같은 커밋 또는 PR에서 서버·임베디드 담당자 모두에게 알린다.
- 호환되지 않게 바꾸면 `format` 이름의 버전을 올린다 (`fire-vision-normalized-v2`).
