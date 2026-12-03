# SSD 세션 폴더 규격 (임베디드 → 서버) · `session.h5` + `map.json`

현장 데이터는 HTTP가 아니라 **외장 SSD의 세션 폴더**로 서버에 들어옵니다.
이 문서는 임베디드(`edge/`)가 만들고 서버(`server/`)가 읽는 세션 폴더 중 **서버가 읽는 부분**의 기준입니다.
두 파트는 서로의 코드를 보지 않고 이 문서·검사기·샘플만으로 개발하고 확인합니다.

형식 전체의 원본 규격은 임베디드 문서입니다. 이 문서는 그중 서버가 의존하는 항목만 추립니다.
- HDF5: `edge/fire_vision/docs/spatial-system.md` "HDF5 데이터 규격 v1.0.0"
- map.json: `edge/fire_vision/fire_vision/spatial/map.schema.json` (`schema_version` 1.0.0)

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
| `schema_version` | 정확히 `"1.0.0"` |
| `session_id` | 비어 있지 않은 문자열. **서버는 이 값으로 세션을 식별**한다 (같은 세션 중복 가져오기 방지) |
| `status` | `complete` 또는 `partial`. `failed`이면 서버가 거부 |
| `result_revision` | 1 이상의 정수 |
| `synthetic` | `true`/`false`. `true`면 실측이 아님 (서버 원시 기록에 함께 저장) |
| `hdf5.path` | 세션 폴더 기준 상대 경로, 폴더 밖을 가리키면 안 됨, 파일이 있어야 함 |
| `hdf5.size_bytes` · `hdf5.sha256` | 실제 `session.h5`와 일치해야 함 (서버도 가져올 때 검증) |
| JSON 값 | `NaN`/`Infinity` 금지 |

`coordinates`·`time`·`submaps`·`datasets`·`objects`·`features`·`quality`는 임베디드 규격대로 있어야 하지만,
**서버는 현재 읽지 않습니다** (지도 좌표·물체 위치·임베디드 탐지 결과는 아직 서버 범위 밖).

## 3. `session.h5` — 서버가 읽는 데이터셋

| 경로 | dtype / shape | 규칙 |
| :--- | :--- | :--- |
| `/raw/color/data` | `uint8 [N,H,W,3]` | **RGB 순서** (attrs `channel_order=RGB`). N ≥ 1 |
| `/raw/color/time_us` | `int64 [N]` | 세션 시작 기준 마이크로초. 시간순 |
| `/raw/color/frame_id` | `int64 [N]` | 선택. 있으면 서버 원시 기록에 `camera_frame_id`로 저장 |
| `/raw/imu/{accel,gyro}/data` | `float64 [M,3]` | 선택 (비활성이면 빈 배열). m/s², rad/s |
| `/raw/imu/{accel,gyro}/time_us` | `int64 [M]` | data와 함께 있어야 함. 시간순 |

그 밖의 데이터셋(`/raw/depth/*`, `/sync/*`, `/derived/*`, `/map/*`, `/quality/*`, `/meta/*`)은 서버가 읽지 않습니다.

### 서버가 하는 일 (참고)

- RGB 프레임을 `--interval`(기본 1초) 간격으로 골라 JPEG로 저장 → Gemma 3 4B 분석 → DB 저장 → 앱 푸시.
- 각 프레임에 가장 가까운 `accel`/`gyro` 값을 원본 기록에 함께 저장한다. 단위·축 해석은 아직 하지 않는다.
- **절대 시각**: HDF5 시간은 세션 시작 기준 상대값이라, 서버는 `session_id` 앞 15자(`YYYYMMDDTHHMMSS`, UTC 시작 시각)에
  `time_us`를 더해 Unix ms로 저장한다. 이 형태가 아니면 `session.h5` 수정 시각을 쓰고, 근거를 `timestamp_basis`에 남긴다.
  → 임베디드는 **session_id 형식(UTC 시작 시각 접두어)을 유지**해 주세요.
- 같은 `session_id`를 다시 넣으면 이미 저장된 프레임은 건너뛰고, 다른 작전으로 이미 가져온 세션은 거부한다.
  재분석으로 결과를 다시 만들 때는 새 `session_id`를 쓴다(예시 `spatial-replay`처럼).
- 탐지 좌표는 프레임 픽셀값이다. 지도 좌표(`position_m`)·궤적·점군은 아직 DB에 저장하지 않는다.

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

## 5. 규격을 바꿀 때

- 이 폴더(README·검사기·샘플)를 **먼저** 고치고, 같은 커밋 또는 PR에서 서버·임베디드 담당자 모두에게 알린다.
- `sample/`은 임베디드 예시의 복사본이다. 임베디드 예시가 바뀌면 `edge/fire_vision/examples/spatial-synthetic/`의 두 파일을 다시 복사한다.
- 호환되지 않게 바꾸면 `schema_version`(map.json)·HDF5 규격 버전을 올린다.
