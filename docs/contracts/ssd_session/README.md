# SSD 세션 폴더 규격 (임베디드 → 서버) · `session.h5` + `map.json`

현장 데이터는 HTTP가 아니라 **외장 SSD의 세션 폴더**로 서버에 들어옵니다.
이 문서는 임베디드(`edge/`)가 만들고 서버(`server/`)가 읽는 세션 폴더 중 **서버가 읽는 부분**의 기준입니다.
두 파트는 서로의 코드를 보지 않고 이 문서·검사기·샘플만으로 개발하고 확인합니다.

형식 전체의 원본 규격은 임베디드 문서입니다. 이 문서는 그중 서버가 의존하는 항목만 추립니다.
- HDF5: `edge/fire_vision/docs/spatial-system.md` "HDF5 데이터 규격 v1.0.0" + "v1.1.0 확장 (플랫폼 경로·레이더)"
- map.json: `edge/fire_vision/fire_vision/spatial/map.schema.json` (`schema_version` 1.0.0 또는 1.1.0)

> **v1.1.0 (2026-12-03)**: v1.0.0에 **추가만** 한 버전입니다. 플랫폼(로봇·드론 몸체) 이동 경로와 레이더 점군,
> 데이터 출처(`source`)가 생겼습니다. v1.0.0 세션은 그대로 유효하고 서버도 계속 읽습니다. → 6절

> 이전 형식(`fire-vision-normalized-v1`, `manifest.json` + `rgb/*.npy`)은 이 형식으로 **대체**되었고 서버는 더 이상 읽지 않습니다.

| 파일 | 용도 |
| :--- | :--- |
| `README.md` | 이 규격 |
| `check_session.py` | 규격 검사기. map.json은 표준 라이브러리만으로, session.h5 내부는 `h5py`가 있을 때 검사 (Python 3.10+) |
| `sample/` | 임베디드 예시 `edge/fire_vision/examples/spatial-synthetic`의 복사본 (RGB 30프레임 64×48, 15fps, 2초, IMU 100Hz). **합성 데이터, 실측 아님** |

## 1. 폴더 구조

```text
<세션 폴더>/                 ← 임베디드 공간 수집 서비스가 SSD에 만든 폴더 (이름 = session_id)
  map.json                   필수. 준비 신호 — 마지막에 rename으로 생기므로, 있으면 session.h5가 확정된 것
  session.h5                 필수. map.json hdf5.path가 가리키는 파일
  *.partial                  중단·오류 세션의 미완성 파일. 서버는 가져오지 않음
```

두 파일은 상대 경로로 서로를 참조하므로 **항상 함께 옮깁니다.**

## 2. `map.json` — 서버는 준비 신호·검증으로만 사용

```json
{
  "schema_version": "1.0.0",
  "session_id": "20261117T020739-371ecd3efa2f",
  "result_revision": 1,
  "status": "partial",
  "synthetic": true,
  "hdf5": { "path": "session.h5", "size_bytes": 477585, "sha256": "0b4b46ff…" },
  "coordinates": {…}, "time": {…}, "submaps": […], "datasets": {…},
  "objects": […], "features": {…}, "quality": {…}
}
```

| 항목 | 규칙 (검사기·서버가 확인) |
| :--- | :--- |
| `schema_version` | `"1.0.0"` 또는 `"1.1.0"` |
| `session_id` | 비어 있지 않은 문자열. **서버는 이 값으로 세션을 식별**한다 (같은 세션 중복 가져오기 방지) |
| `status` | `complete` 또는 `partial`. `failed`이면 서버가 거부 |
| `result_revision` | 1 이상의 정수 |
| `synthetic` | `true`/`false`. `true`면 실측이 아님 (서버 원시 기록에 함께 저장) |
| `hdf5.path` | 세션 폴더 기준 상대 경로, 폴더 밖을 가리키면 안 됨, 파일이 있어야 함 |
| `hdf5.size_bytes` · `hdf5.sha256` | 실제 `session.h5`와 일치해야 함 (서버도 가져올 때 검증) |
| JSON 값 | `NaN`/`Infinity` 금지 |

`coordinates`·`time`·`submaps`·`datasets`·`objects`·`features`·`quality`는 임베디드 규격대로 있어야 합니다.
서버는 지도 저장 때 `coordinates.origin`, `features`, `quality.warnings`, (1.1.0) `source`를 함께 저장합니다.
물체 위치·임베디드 탐지 결과(`objects`)는 읽지 않습니다.

## 3. `session.h5` — 서버가 읽는 데이터셋

| 경로 | dtype / shape | 규칙 |
| :--- | :--- | :--- |
| `/raw/color/data` | `uint8 [N,H,W,3]` | **RGB 순서** (attrs `channel_order=RGB`). N ≥ 1 |
| `/raw/color/time_us` | `int64 [N]` | 세션 시작 기준 마이크로초. 시간순 |
| `/raw/color/frame_id` | `int64 [N]` | 선택. 있으면 서버 원시 기록에 `camera_frame_id`로 저장 |
| `/raw/imu/{accel,gyro}/data` | `float64 [M,3]` | 선택 (비활성이면 빈 배열). m/s², rad/s |
| `/raw/imu/{accel,gyro}/time_us` | `int64 [M]` | data와 함께 있어야 함. 시간순 |

지도용으로 서버가 읽는 데이터셋 (있을 때만):

| 경로 | dtype / shape | 서버 사용 |
| :--- | :--- | :--- |
| `/derived/platform_poses` (v1.1.0) | compound `[M]` | 이동 경로. 없으면 `/derived/poses`의 `tracked` 카메라 자세를 씀 |
| `/derived/poses` | compound `[M]` | 위와 같음 (v1.0.0 카메라 자세, `T_map_from_depth`의 이동 성분) |
| `/map/radar_points/{positions,submap_id,scan_index,intensity}` (v1.1.0) | `float32 [Q,3]`, `int64 [Q]`, `int64 [Q]`, `float32 [Q]` | 레이더 점군 (세션 좌표) |
| `/raw/radar/scans` (v1.1.0) | compound `[S]` | 레이더 점의 관측 시각 (`scan_index`로 참조) |

그 밖의 데이터셋(`/raw/depth/*`, `/sync/*`, `/derived/observations` 등, `/map/points`, `/quality/*`, `/meta/*`)은 서버가 읽지 않습니다.

### 서버가 하는 일 (참고)

- RGB 프레임을 `--interval`(기본 1초) 간격으로 골라 JPEG로 저장 → Gemma 3 4B 분석 → DB 저장 → 앱 푸시.
- 각 프레임에 가장 가까운 `accel`/`gyro` 값을 원본 기록에 함께 저장한다. 단위·축 해석은 아직 하지 않는다.
- **절대 시각**: HDF5 시간은 세션 시작 기준 상대값이라, 서버는 `session_id` 앞 15자(`YYYYMMDDTHHMMSS`, UTC 시작 시각)에
  `time_us`를 더해 Unix ms로 저장한다. 이 형태가 아니면 `session.h5` 수정 시각을 쓰고, 근거를 `timestamp_basis`에 남긴다.
  → 임베디드는 **session_id 형식(UTC 시작 시각 접두어)을 유지**해 주세요.
- 같은 `session_id`를 다시 넣으면 이미 저장된 프레임은 건너뛰고, 다른 작전으로 이미 가져온 세션은 거부한다.
  재분석으로 결과를 다시 만들 때는 새 `session_id`를 쓴다(예시 `spatial-replay`처럼).
- 탐지 좌표는 프레임 픽셀값이다. 물체 지도 좌표(`position_m`)는 저장하지 않는다.
- **지도**: 이동 경로와 레이더 점군을 **세션 좌표 그대로**(진입 지점 원점, m) DB에 저장한다(`session_maps` 계열 테이블).
  레이더 점은 0.1 m 격자로 묶어 저장한다(원본은 session.h5에 그대로). 건물 외곽선 정렬은 별도 테이블에 자리만 있다.
  조회: `docs/api_specification.md` 5.4

## 4. 파트별 사용법

**임베디드 — 내 출력이 규격에 맞는지 확인** (`edge/fire_vision/`에서)
```bash
python ../../docs/contracts/ssd_session/check_session.py <SSD>/rescue-sessions/<session_id>
```

**서버 — Jetson 없이 가져오기 시험** (`server/`에서)
```bash
python ../docs/contracts/ssd_session/check_session.py ../docs/contracts/ssd_session/sample
python app/scripts/import_fire_vision_session.py ../docs/contracts/ssd_session/sample --mission 1
```

검사기 종료 코드: `0` 통과 · `1` 규격 위반 · `2` 사용법 오류. 큰 세션은 `--no-hash`로 해시 재계산을 건너뛸 수 있다(크기는 확인).
`h5py`가 없는 환경에서는 map.json만 검사하고 `[주의]`로 알린다.

**공개 데이터(UPO 연기·레이더)로 시험 세션 만들기** — 6.3절

## 5. 규격을 바꿀 때

- 이 폴더(README·검사기·샘플)를 **먼저** 고치고, 같은 커밋 또는 PR에서 서버·임베디드 담당자 모두에게 알린다.
- `sample/`은 임베디드 예시의 복사본이다. 임베디드 예시가 바뀌면 `edge/fire_vision/examples/spatial-synthetic/`의 두 파일을 다시 복사한다.
- 호환되지 않게 바꾸면 `schema_version`(map.json)·HDF5 규격 버전을 올린다.

## 6. v1.1.0 확장: 플랫폼 경로 · 레이더 점군 · 데이터 출처

v1.0.0의 모든 항목은 그대로이고, 아래만 **추가**됩니다. 1.0.0 map.json에는 이 항목들을 넣을 수 없습니다.
원본 규격은 `edge/fire_vision/docs/spatial-system.md` "HDF5 v1.1.0 확장"입니다.

### 6.1 좌표 — 세션 자체 좌표

- 지도 좌표는 `map_local` 축(X 앞 · Y 왼쪽 · Z 위, m)이고, **원점은 세션 시작 시점의 플랫폼 자세(진입 지점)**입니다.
- GPS·건물 외곽선에 맞추는 변환은 이 파일에 넣지 않습니다(서버가 따로 보관, 현재 미구현).
- `submaps[].origin_pose_dataset`: submap 원점이 어느 자세 테이블의 행인지 (`/derived/poses` 기본, `/derived/platform_poses`)

### 6.2 HDF5 추가 데이터셋

| 경로 | dtype / shape | 규칙 |
| :--- | :--- | :--- |
| `/derived/platform_poses` | compound `[M]`: `time_us` int64, `submap_id` int64, `status` S48, `T_map_from_base` float64[4,4], `source` S48 | 엄격한 시간순. `tracked`이면 강체 변환, 아니면 T는 NaN. `source` 예: `wheel_odometry` |
| `/raw/radar/sensors_json` | UTF-8 scalar | `[{index, name, topic, frame_id, model, base_frame, T_base_from_sensor}]` 장착 위치 |
| `/raw/radar/scans` | compound `[S]`: `sensor_index`, `time_us`, `sensor_timestamp`(ns), `host_monotonic_ns`, `point_start`, `point_count` (모두 int64) | 시간순. 점 배열을 빈틈없이 순서대로 나눔 |
| `/raw/radar/points/{positions,intensity,velocity}` | float32 `[P,3]`, `[P]`, `[P]` | **센서 좌표** 원본. 없는 값은 NaN |
| `/map/radar_points/{positions,scan_index,point_index,submap_id,intensity}` | float32 `[Q,3]`, int64, int64, int64, float32 `[Q]` | **세션 좌표**. `p = T_map_from_base(스캔 시각) @ T_base_from_sensor @ p_sensor` |

- 스캔 시각의 자세는 앞뒤 `tracked` 플랫폼 자세 사이를 보간합니다(이동 = 선형, 회전 = slerp, 간격 0.2 s 초과면 지도에서 제외).
- HDF5 루트 attrs `schema_version`은 `"1.1.0"`.

### 6.3 map.json 추가 항목

```json
{
  "schema_version": "1.1.0",
  "submaps": [{"id": 0, "alignment_status": "local_only", "aligned_to": null, "origin_pose_index": 0,
               "origin_pose_dataset": "/derived/platform_poses"}],
  "datasets": { "…v1.0.0 항목…": "…", "platform_trajectory": "/derived/platform_poses", "radar_scans": "/raw/radar/scans",
                "radar_points": "/map/radar_points/positions", "radar_point_submap_id": "/map/radar_points/submap_id" },
  "source": { "kind": "public_dataset", "name": "UPO Into the smoke", "url": "https://robotics.upo.es/datasets/smoke",
              "license": "CC BY-NC-SA 3.0", "citation": "…", "recording": "experiment_7.bag",
              "non_commercial_only": true, "device_note": "… not Orbbec Gemini 2 data (no depth, no camera IMU)" }
}
```

- `source.kind`: `onboard_sensors`(현장 장비) / `public_dataset`. 공개 데이터셋이면 `license`·`url` 필수 (검사기가 확인).
- 검사기는 v1.1.0 데이터셋의 모양·시간순·NaN을 확인합니다. 전체 참조 검증(점 ↔ 스캔 ↔ 자세 재계산)은 임베디드 Reader가 합니다.

### 6.4 공개 데이터 시험 세션: UPO "Into the smoke"

실물 IWR6843 보드·Gemini 2가 오기 전, 실측 연기·레이더 공개 데이터로 임베디드 → SSD 세션 → 서버 흐름을 시험합니다.

- 데이터: https://robotics.upo.es/datasets/smoke (인공 연기 실험 7개, ROS1 bag). **CC BY-NC-SA 3.0 — 출처 표기, 비상업 시험용으로만**.
  인용: D. Alejo, R. Rey, J. A. Cobano, F. Caballero, L. Merino, "Data Fusion of RADAR and LIDAR for Robot Localization Under
  Low-Visibility Conditions in Structured Environments", ROBOT2022, Springer, 2023.
- 지상 로봇 데이터입니다(IWR6843 AOP 레이더, USB RGB 카메라, 바퀴 오도메트리). **Gemini 2 데이터가 아니며 깊이·카메라 IMU가 없어** 해당 항목은 비어 있고 결과는 항상 `partial`입니다.
- 변환 결과(bag 2 GB → session.h5 약 1 GB)는 저장소에 넣지 않습니다. 각자 받아서 만듭니다.

```bash
# 1) bag 받기 (예: 가장 짧은 experiment_7, 2.2 GB, 168초) — 저장소 밖 폴더에
#    https://robotics.upo.es/datasets/smoke/experiment_7.bag
# 2) 변환 (edge/fire_vision 에서, .venv에 pip install -e '.[spatial]')
python -m fire_vision spatial import-upo <bag 경로> --out <출력 폴더>   # 옵션: --color-hz 2 --max-seconds 30
# 3) 검사 → 서버 가져오기 (server/ 에서)
python ../docs/contracts/ssd_session/check_session.py <출력 폴더>/<session_id>
python app/scripts/import_fire_vision_session.py <출력 폴더>/<session_id> --mission <작전 ID>
# 4) 웹 미리보기: http://127.0.0.1:8000/preview/session-map
```

experiment_7 결과 (2026-12-03): RGB 336프레임(1280×1024, 2 Hz), 바퀴 오도메트리 경로 3,320점(30.2 m),
레이더 2개(좌·우) 5,475스캔 · 16,471점 → 0.1 m 격자 9,824개. 레이더 점은 스캔당 1~6개로 성기고 잡음이 많으며,
오도메트리 누적 오차 때문에 벽이 또렷한 선으로 모이지 않습니다(loop closure 없음).
