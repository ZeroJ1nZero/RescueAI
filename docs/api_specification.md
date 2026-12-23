# 연암소방대 시스템 데이터 입출력(I/O) 및 API 상세 명세서

> **문서 버전**: v4.2 (10장 실시간 공간지도 추가 — 건물 외곽선 위 경로·Gemma 마커, 층 레이어)  
> **최종 수정일**: 2026-12-14  
> **대상 독자**: 임베디드/데이터(신경준·rinaeshin), 인프라(공진영), 안드로이드/UI(정세빈·이세이·Dies0101)  
> **개정 배경**: 임베디드는 SSD에 원본(ROS2 bag)만 기록하고, AI 분석(Gemma 3 4B)은 서버에서만 수행하기로 확정(2026-11-16). 이에 따라 HTTP 수집 API(`/telemetry`, `/telemetry/raw`, `/telemetry/batch`)를 **삭제**하고, 현장 데이터는 **SSD 세션 가져오기 스크립트 하나로만** 들어오도록 단일화함.
> **v4.2 추가**: 실시간 공간지도(10장)를 위해 PC(나중에 보드)가 경로·스냅샷을 서버로 보내는 실시간 송신 API(`/missions/{id}/live/...`, 10.6)를 추가함. 녹화(SSD 세션)는 그대로이며 원본의 기준입니다.

---

## 1. 시스템 데이터 흐름 및 역할 분담 (Architecture Overview)

```text
[임베디드: Jetson Orin + Orbbec Gemini 2]
  ① fire-vision spatial serve → RGB·깊이·IMU 수집 (버튼으로 시작·종료)
  ② SSD에 세션 폴더 기록      → session.h5 + map.json (map.json이 마지막에 생기면 완료)
        │  외장 SSD를 서버 노트북에 유선 연결
        ▼
[서버: import_fire_vision_session.py]                       (서버 uvicorn과 별도 프로세스)
  ③ Save-First: 프레임 JPEG + 원본 메타 → raw_telemetry_logs (프레임마다 즉시 커밋)
  ④ Gemma 3 4B(Ollama) 물체 탐지 → 규칙 엔진 위험도 판정 → ai_assessments, detection_events
  ⑤ 결과마다 POST /missions/{id}/notify/assessments ──┐
        ▼                                              │
[서버: FastAPI(uvicorn)]  ◄────────────────────────────┘
  ⑥ WebSocket 방송 (AI_MARKER_ALERT, ASSESSMENTS_IMPORTED)
  ⑦ REST 조회 (/map-state, /ai-assessments, /replay, /session-maps — 이동 경로·레이더 점군)
        ▼
[안드로이드 관제 앱]  로그인 → 작전 선택 → 지도·탐지 목록·스냅샷 표시 (조회 전용)
```

| 담당 | 하는 일 | 주고받는 것 |
| :--- | :--- | :--- |
| 임베디드 | 공간 수집 서비스로 세션 폴더(session.h5 + map.json) 생성 | **세션 폴더** (3장 규격) |
| 서버 | Save-First 저장, Gemma 분석, 저장·방송·조회 | DB, REST, WebSocket |
| 안드로이드 | 로그인, 결과 조회·표시 | **REST·WebSocket** (5·6·9장). 데이터를 서버로 보내지 않음 |

### 담당 팀원별 참고 가이드
- **임베디드 / 데이터 (신경준 님, rinaeshin 님)**: [3. SSD 세션 인계 규격](#3-임베디드--서버-ssd-세션-인계-규격) 및 [8.3 세션 가져오기](#83-임베디드-ssd-세션-가져오기import_fire_vision_sessionpy)
- **인프라 / 클라우드 (공진영 님)**: [1. 시스템 데이터 흐름](#1-시스템-데이터-흐름-및-역할-분담-architecture-overview) 및 [8. 서버 실행·시험 가이드](#8-서버-실행-및-시험-가이드)
- **안드로이드 / UI (정세빈 님, 이세이 님, Dies0101 님)**: [5. REST API](#5-서버--모바일-지도-앱-rest-api-명세), [6. WebSocket](#6-서버--모바일-지도-앱-실시간-websocket-명세), **[9. 안드로이드 앱 연동 가이드](#9-안드로이드-앱-연동-가이드-android-폴더-기준)**, **[10. 실시간 공간지도](#10-실시간-공간지도-건물-외곽선-위-경로gemma-마커-층-레이어)**

---

## 2. 공통 인증 규격 (Authentication)

### 2.1 관제 앱 인증 (3단계)
1. **인가 단말 확인**: `X-Terminal-Id` 헤더가 등록·활성 단말인지 확인 (시드: `TAB-HQ-001`, `TAB-RESCUE-002`)
2. **로그인**: `POST /api/v1/auth/login` — `X-Terminal-Id` 헤더 + 사번(`FIRE-CMD-101`) + PIN(`123456`, bcrypt 검증) → JWT 발급
3. **역할 권한(RBAC)**: `ADMIN`(1급) / `COMMANDER`(2급, 작전 개시·종료) / `OPERATOR`(3급, 조회)

- **REST API 헤더**: `Authorization: Bearer <JWT_TOKEN>`
- **WebSocket 쿼리 스트링**: `ws://<server-ip>:8000/ws/missions/{mission_id}/dashboard?token=<JWT_TOKEN>`

### 2.2 가져오기 스크립트 → 서버 알림 인증
`POST /api/v1/missions/{id}/notify/assessments`는 장비 키 헤더를 사용합니다. 가져오기 스크립트가 자동으로 붙입니다.
```http
X-Device-Id: EDGE-CAM-01
X-Device-Key: rescue-edge-secret-key-01
```
(`X-Terminal-Id` 헤더도 허용. 키는 `--device-id`/`--device-key` 옵션 또는 환경변수 `RESCUE_DEVICE_ID`/`RESCUE_DEVICE_KEY`로 변경)

---

## 3. [임베디드 → 서버] SSD 세션 인계 규격

현장 데이터는 **HTTP API가 아니라 SSD 세션 폴더**로 서버에 들어옵니다. 서버는 임베디드 `edge/fire_vision` 공간 수집 서비스의 결과 폴더(`session.h5` + `map.json`)를 그대로 읽습니다. 두 파트는 서로의 코드 없이 공용 규격(3.1)으로만 맞춥니다.

### 3.1 세션 폴더 규격 → [`contracts/ssd_session/`](contracts/ssd_session/README.md)

세션 폴더 규격(`session.h5` HDF5 v1.0.0 + `map.json` 1.0.0, 이전 `manifest.json` + `rgb/*.npy` 형식을 대체) 중 서버가 읽는 부분은 공용 규격 문서 **[`docs/contracts/ssd_session/README.md`](contracts/ssd_session/README.md)** 가 유일한 기준입니다. 같은 폴더에 다음이 있습니다.

- `check_session.py`: 규격 검사기 (map.json은 표준 라이브러리, session.h5 내부는 `h5py`가 있을 때). 임베디드는 자기 출력을, 서버는 받은 세션을 검사합니다.
- `sample/`: 임베디드 예시 `examples/spatial-synthetic` 복사본(합성, 실측 아님). 서버는 Jetson 없이 가져오기를 시험할 수 있습니다.

### 3.2 임베디드 작업 순서
```bash
# Jetson (edge/fire_vision/ 에서): 공간 수집 서비스 실행 → 세션마다 SSD에 <session_id>/ 폴더 생성
fire-vision spatial serve --config /etc/rescueai/spatial.json
# 규격 검사
python ../../docs/contracts/ssd_session/check_session.py /mnt/rescue-ssd/rescue-sessions/<session_id>
```
그다음 SSD를 서버 노트북에 연결하고 8.3의 가져오기를 실행합니다.

### 3.3 서버가 원본 기록(`raw_telemetry_logs.raw_payload`)에 남기는 것
```json
{
  "source_format": "rescueai-spatial-h5", "schema_version": "1.0.0",
  "session_key": "20261117T020739-371ecd3efa2f",
  "session_dir": "E:\rescue-sessions\20261117T020739-371ecd3efa2f",
  "result_revision": 1, "session_status": "partial", "synthetic": true,
  "data_source": { "kind": "onboard_sensors", "name": null, "license": null, "url": null, "device_note": null },
  "hdf5_sha256": "0b4b46ff…",
  "frame_index": 15, "frame_id": 15, "camera_frame_id": 15,
  "time_us": 1001000, "timestamp": 1794881260001, "timestamp_basis": "session_id_utc_start",
  "width": 64, "height": 48,
  "imu_raw": { "accel": {"value": [0.0, 9.80665, 0.0], "time_us": 1000000, "dt_ms": -1.0}, "gyro": { … } }
}
```
- `session_key`는 `map.json`의 `session_id`입니다. 같은 세션을 다시 넣어도 이미 저장된 프레임(`frame_index`)은 건너뛰고, 다른 작전으로 이미 가져온 세션은 거부합니다.
- `timestamp`(Unix ms) = `session_id` 앞부분의 UTC 시작 시각 + `time_us`. 그 형식이 아니면 `session.h5` 수정 시각 기준이며 `timestamp_basis`로 구분합니다.
- `data_source`: 공개 데이터셋 세션(map.json `source.kind=public_dataset`)이면 이름·라이선스·URL·장비 설명(예: "Gemini 2 데이터 아님")이 들어갑니다.
- 이동 경로·레이더 점군은 프레임 기록과 별도로 세션 지도 테이블에 저장되고 5.4 API로 조회합니다. 임베디드 탐지 결과(`map.json objects`, `/derived/observations`)는 사용하지 않습니다.

> **화면상 위치(Screen Coords) ≠ 실제 공간 좌표(World Coords)**: 임베디드 E1(SLAM)이 구현되어 위치가 생기기 전까지 탐지 좌표는 프레임 픽셀값입니다. 이동 궤적(`sensor_logs`)도 만들지 않습니다.

---

## 4. AI 분석 (서버 Gemma 3 4B)

분석은 **역할을 둘로 나눕니다.** Gemma는 "무엇이 보이는가"만 답하고, 위험도는 규칙 엔진이 일관되게 정합니다.

| 단계 | 담당 | 입력 → 출력 |
| :--- | :--- | :--- |
| 물체 탐지 | Gemma 3 4B (Ollama `/api/generate`, 긴 변 896px로 축소 전송) | 프레임 이미지 → `detected_objects`, `scene_summary` |
| 위험도 판정 | 규칙 엔진 `app/services/ai_assessor.py` | `detected_objects` → `hazard_level`, `poi_type`, `human_detected`, `action_recommendation` |

### 4.1 Gemma 출력 규격 (서버가 검증)
```json
{
  "detected_objects": [
    { "class": "person", "screen_box": [143, 286, 429, 714], "description": "바닥에 쓰러진 사람 형태" }
  ],
  "scene_summary": "복도 바닥에 사람이 쓰러져 있습니다."
}
```
- `class` 허용값: `person, fire, smoke, obstacle, door, stairs, fire_extinguisher, other` — 그 외는 버림
- `screen_box`: 숫자 4개가 아니면 버림, 이미지 밖은 경계로 자름, 원본 해상도로 환산해 저장
- 응답이 JSON이 아니면 그 프레임은 실패로 남기고(원본 보존) 다음 프레임 진행

### 4.2 위험도 규칙
| 탐지 | `hazard_level` | `poi_type` |
| :--- | :--- | :--- |
| `person` 포함 | `CRITICAL` (인명 발견) | `PERSON_RESCUE` |
| `fire` / `smoke` 포함 | `CRITICAL` | `FIRE_HOTSPOT` |
| 그 외 물체 | `WARNING` | `OBSTACLE_HAZARD` |
| 물체 없음 | `NORMAL` | `SAFE_PATH` |

> ⚠️ **정확도 미검증**: 단순 도형 시험 이미지에서 Gemma 3 4B가 사각형을 불·연기로 판단하는 오탐이 있었습니다. 실제 현장 영상으로 평가하기 전까지 결과를 확정 정보로 표시하지 마세요.

---

## 5. [서버 $\rightarrow$ 모바일 지도 앱] REST API 명세

모바일 지도 앱은 무거운 이미지 다운로드 없이 경량 텍스트/좌표 데이터만 빠르게 수신하여 즉각 화면에 표출합니다.

### 5.1 건물 정보 및 2D 평면도 도면 정보 조회
- **Method**: `GET`
- **URL**: `/api/v1/buildings/{building_id}`
- **응답 (200 OK)**:
```json
{
  "building_id": 1,
  "name": "소방방재 테스트빌딩 A동",
  "address": "서울특별시 종로구 세종대로 175",
  "floors_count": 2,
  "latitude": 37.5724,
  "longitude": 126.9769,
  "spatial_maps": [
    {
      "map_id": 1,
      "building_id": 1,
      "floor": 1,
      "floor_plan_image": "maps/floorplans/building_a_floor_1_2d.png",
      "width_meter": 30.0,
      "height_meter": 20.0
    }
  ]
}
```

---

### 5.2 지도 화면 초기화용 전체 레이어 조회 (초기 로딩)
- **Method**: `GET`
- **URL**: `/api/v1/missions/{mission_id}/map-state`
- **응답 (200 OK)**:
```json
{
  "mission_id": 1,
  "title": "테스트 작전 1호",
  "status": "ACTIVE",
  "building_id": 1,
  "device_id": "EDGE-CAM-01",
  "current_location": {
    "x": 10.0,
    "y": 5.0,
    "z": 0.0
  },
  "current_yaw": 45.0,
  "trajectory": [
    { "x": 2.0, "y": 1.0, "z": 0.0 },
    { "x": 5.0, "y": 2.5, "z": 0.0 },
    { "x": 10.0, "y": 5.0, "z": 0.0 }
  ],
  "active_markers": [
    {
      "type": "AI_MARKER_ALERT",
      "mission_id": 1,
      "assessment_id": 1,
      "timestamp": 1728028800000,
      "hazard_level": "CRITICAL",
      "poi_type": "FIRE_HOTSPOT",
      "title": "[CRITICAL] 🔥 화재 위험",
      "summary": "전방 고온 발화 위험 감지 (최고온도 78.5℃). 플래시오버 우려.",
      "action_recommendation": "대원 즉시 살수 방수 실시 및 후퇴 권고",
      "coord": {
        "x": 10.0,
        "y": 5.0,
        "z": 0.0
      },
      "snapshot_url": null
    }
  ]
}
```

---

### 5.3 AI 상황 판단 이력 타임라인 조회
- **Method**: `GET`
- **URL**: `/api/v1/missions/{mission_id}/ai-assessments?limit=50`
- **응답 (200 OK)**:
```json
[
  {
    "assessment_id": 1,
    "mission_id": 1,
    "device_id": "EDGE-CAM-01",
    "timestamp": 1728028800000,
    "hazard_level": "CRITICAL",
    "situation_summary": "전방 고온 발화 위험 감지 (최고온도 78.5℃)",
    "human_detected": false,
    "human_status": null,
    "action_recommendation": "대원 즉시 살수 방수 실시 및 후퇴 권고",
    "poi_type": "FIRE_HOTSPOT",
    "coord_x": 10.0,
    "coord_y": 5.0,
    "coord_z": 0.0,
    "snapshot_url": null,
    "created_at": "2026-10-04T16:34:24"
  }
]
```

---

### 5.4 세션 지도: 이동 경로 + 레이더 점군 (세션 좌표)

임베디드 세션(`session.h5` v1.1.0)에서 가져온 **이동 경로**와 **레이더 점군**입니다. 앱 지도 화면은 이 API로 구현합니다.

**좌표 규칙 (반드시 지킬 것)**
- **세션 자체 좌표**: 원점 = 세션 시작 지점(진입 지점), 단위 m. 축은 X 앞 · Y 왼쪽 · Z 위 (위에서 내려다보면 X 오른쪽, Y 위로 그리면 됩니다).
- GPS·건물 좌표가 아닙니다. 건물 외곽선 위에 겹치는 정렬 정보는 `alignment`에 따로 있고, **현재는 항상 `status: "unset"`**(정렬 없음)입니다. 정렬이 생겨도 원본 좌표는 바뀌지 않습니다.
- `submap_id`가 다르면 서로 정합되지 않은 독립 좌표입니다. 같은 좌표로 겹쳐 그리지 말고 경로를 끊어서 그리세요.
- `result_status: "partial"`이면 일부 센서·기능이 없습니다(`features`, `warnings` 참고). `source.kind: "public_dataset"`이면 화면에 **출처·라이선스를 표시**해야 합니다(예: UPO 데이터 CC BY-NC-SA 3.0, 비상업).
- 레이더 점은 반사·다중경로 잡음이 많고, 휠 오도메트리 경로는 누적 오차가 있습니다(loop closure 없음). 점군으로 통행 가능 여부를 판단하지 마세요.

#### 5.4.1 작전의 세션 지도 목록
- **Method**: `GET` · **URL**: `/api/v1/missions/{mission_id}/session-maps` · 인증: Bearer
- **응답 (200 OK)**:
```json
[
  {
    "session_map_id": 1, "mission_id": 2,
    "session_key": "20201127T112427-8ba7bbb506d1",
    "schema_version": "1.1.0", "result_status": "partial", "synthetic": false,
    "source": {
      "kind": "public_dataset", "name": "UPO Into the smoke",
      "url": "https://robotics.upo.es/datasets/smoke", "license": "CC BY-NC-SA 3.0",
      "citation": "D. Alejo, R. Rey, … ROBOT2022 … Springer, 2023.",
      "device_note": "UPO ground robot with TI IWR6843 AOP radars, …; not Orbbec Gemini 2 data (no depth, no camera IMU)"
    },
    "trajectory_source": "wheel_odometry", "trajectory_count": 3320, "trajectory_length_m": 30.208,
    "radar_point_count": 9824, "radar_raw_point_count": 16471, "radar_voxel_m": 0.1,
    "bounds": { "min": [-4.444, -9.037, -0.938], "max": [8.424, 4.707, 1.666] },
    "created_at": "2026-12-03T08:55:36Z"
  }
]
```
- `source.kind`: `onboard_sensors`(현장 장비) / `public_dataset`(공개 데이터셋 시험)
- `radar_point_count`: DB에 저장된 레이더 격자 수 (`radar_voxel_m` 격자마다 점들의 평균 위치 1개). `radar_raw_point_count`: 원본 지도 점 수
- `bounds`: 경로와 레이더 격자를 모두 포함하는 범위 (지도 초기 확대·이동에 사용)

#### 5.4.2 세션 지도 상세 (경로 + 점군)
- **Method**: `GET` · **URL**: `/api/v1/missions/{mission_id}/session-maps/{session_map_id}?max_points=20000&min_hits=1` · 인증: Bearer
- `max_points`(0~200000, 기본 20000): 레이더 격자 최대 개수. 넘으면 `hit_count`가 큰 격자부터 돌려줍니다.
- `min_hits`(기본 1): 이 값 이상 관측된 격자만 (2~3으로 올리면 잡음이 줄어듭니다)
- **응답 (200 OK)**: 5.4.1의 항목 + 아래 필드
```json
{
  "session_map_id": 1, "…": "5.4.1과 같음",
  "coordinates": {
    "frame": "session map_local (X forward, Y left, Z up), m",
    "origin": "platform pose at session start (entry point); wheel odometry",
    "unit": "m",
    "submaps_note": "submap_id가 다르면 서로 정합되지 않은 독립 좌표 — 같은 좌표로 겹쳐 그리지 말 것"
  },
  "features": { "radar": {"status": "success"}, "depth": {"status": "disabled", "reason": "no_depth_camera_in_public_dataset"}, "…": "…" },
  "warnings": ["public_dataset_not_gemini2", "wheel_odometry_drift_no_loop_closure", "radar_points_include_noise_and_multipath", "…"],
  "trajectory": [
    { "seq": 0, "submap_id": 0, "time_us": 19916, "timestamp": 1606476267019, "x": 0.0, "y": 0.0, "z": 0.0, "yaw_rad": 0.0 },
    { "seq": 3319, "submap_id": 0, "time_us": 168020459, "timestamp": 1606476435020, "x": 1.7833, "y": -5.9139, "z": 0.057, "yaw_rad": -1.06435 }
  ],
  "radar_points": [
    { "submap_id": 0, "x": 4.752, "y": -3.359, "z": 0.14, "hit_count": 58, "mean_intensity": 22.181 }
  ],
  "radar_points_returned": 9824,
  "radar_points_note": "0.1 m 격자 평균 위치. 원본 점 전체는 session.h5 /map/radar_points",
  "alignment": { "status": "unset", "entry_latitude": null, "entry_longitude": null, "entry_heading_deg": null,
                 "offset_east_m": null, "offset_north_m": null, "building_id": null, "outline_source": null,
                 "note": "건물 외곽선 정렬 미구현 — 세션 좌표만 사용" }
}
```
- `trajectory`: 시간순 전체(약 20Hz). `yaw_rad`는 진행 방향(+X에서 +Y로 반시계 +). `timestamp`는 Unix ms라 `/ai-assessments`의 `timestamp`와 시각으로 맞춰 볼 수 있습니다.
- `hit_count`: 격자에 들어간 원본 점 수. 색 농도·점 크기에 쓰면 반복 관측된 벽·물체가 잘 보입니다.
- 없는 지도 → `404`, 토큰 없음 → `401`

#### 5.4.3 건물 외곽선 정렬 정보 (자리만 마련)
- **Method**: `GET` · **URL**: `/api/v1/missions/{mission_id}/session-maps/{session_map_id}/alignment` · 인증: Bearer
- **응답**: 5.4.2의 `alignment`와 같음. 현재는 항상 `status: "unset"`.
- 앞으로의 값 의미(논의안 `docs/논의_건물외곽선_공간지도.md`): `entry_latitude/longitude` = 진입 지점(세션 원점) GPS, `entry_heading_deg` = 세션 +X 방향의 방위(진북 기준 시계 방향), `offset_east_m/north_m` = 손 보정. `status`: `unset` / `estimated` / `confirmed`.

#### 5.4.4 웹 미리보기 (개발·확인용)
- 브라우저에서 `http://<서버>:8000/preview/session-map` → 단말 ID·공무원 식별번호·PIN으로 로그인 → 작전 ID 입력 → 세션 지도 선택
- 경로(진입·마지막 위치, 진행 방향)와 레이더 점(반복 관측일수록 진하게), 출처·라이선스·경고를 표시합니다. 앱 지도 구현의 참고 화면입니다.

---

## 6. [서버 $\rightarrow$ 모바일 지도 앱] 실시간 WebSocket 명세

초경량 센서 데이터만을 송수신하므로, 무선망 환경에서도 지연 시간(Latency) 100ms 미만으로 극초저지연 렌더링이 보장됩니다.

- **연결 URL**: `ws://<server-ip>:8000/ws/missions/{mission_id}/dashboard?token=<JWT_TOKEN>`

### 6.1 대원 실시간 위치 이동 이벤트 (`LOCATION_UPDATE`)

> **발생하지 않음 — 10장 `LIVE_POSE`로 대체**: 실시간 위치는 10장 실시간 공간지도의 `LIVE_POSE`(외곽선 위경도·층 포함)로 옵니다.

- **전송 주기**: 1초 주기 (1Hz)
- **용도**: 대원 핀 이동 및 헤딩각 화살표 회전
```json
{
  "type": "LOCATION_UPDATE",
  "mission_id": 1,
  "device_id": "EDGE-CAM-01",
  "timestamp": 1728028801000,
  "x": 10.8,
  "y": 5.3,
  "z": 0.0,
  "yaw": 52.0,
  "max_temperature": 78.5
}
```

### 6.2 AI 긴급 경보 & POI 마커 이벤트 (`AI_MARKER_ALERT`)
- **전송 조건**: `CRITICAL` / `WARNING` 이상치 또는 인명 발견 시
- **용도**: 지도 위 POI 마커(불꽃, 사람) 생성 및 하단 전술 브리핑 카드 표출
```json
{
  "type": "AI_MARKER_ALERT",
  "mission_id": 1,
  "assessment_id": 105,
  "timestamp": 1728028801000,
  "hazard_level": "CRITICAL",
  "poi_type": "FIRE_HOTSPOT",
  "title": "[CRITICAL] 🔥 화재 위험",
  "summary": "전방 고온 발화 위험 감지 (최고온도 78.5℃)",
  "action_recommendation": "대원 즉시 살수 방수 실시 및 안전거리 5m 이상 확보 후 후퇴 권고.",
  "coord": {
    "x": 10.8,
    "y": 5.3,
    "z": 0.0
  },
  "snapshot_url": null
}
```

---

## 7. 지도 앱 개발자를 위한 UI/UX 시나리오 가이드

1. **건물 2D 도면 오버레이**:
   - `GET /api/v1/buildings/{id}`의 `floor_plan_image`를 지도 위에 오버레이.
2. **실시간 위치 추적**:
   - WebSocket의 `LOCATION_UPDATE`로 대원 핀 위치와 방향 화살표를 즉시 업데이트하고 Polyline 궤적을 연장.
3. **AI 전술 마커 & 브리핑 카드 표출**:
   - `AI_MARKER_ALERT` 수신 시 해당 `coord`에 POI 핀 생성.
   - 마커 터치 시 하단에 **위험 등급 배지**, **Gemma 3 4B 현장 요약**, **지휘관 행동 권고**가 담긴 텍스트 전술 카드 표출 (이미지 로딩 대기시간 없이 즉시 반응).

---

## 8. 서버 실행 및 시험 가이드

> 아래 명령은 모두 저장소의 **`server/` 폴더에서** 실행합니다 (`cd server`). `.env`도 `server/.env`에 둡니다.

### 8.1 백엔드 서버 실행 및 Swagger UI 공유 방법
다른 팀원(같은 Wi-Fi/네트워크망)이 웹 브라우저에서 바로 API 문서를 보고 테스트할 수 있도록 `--host 0.0.0.0` 옵션으로 서버를 띄웁니다.

1. **초기 DB 테이블 및 기본 시드 데이터(단말기/계정/건물) 생성** (최초 1회)
   ```bash
   python app/scripts/init_db.py
   ```
2. **FastAPI 서버 외부 접속 허용 실행**
   ```bash
   uvicorn app.main:app --host 0.0.0.0 --port 8000 --reload
   ```
3. **내 PC의 IP 주소 확인 후 팀원에게 공유**
   - Windows 파워셸/터미널에서 `ipconfig` 실행 후 **IPv4 주소**(예: `192.168.0.x`) 확인
   - 팀원 공유 링크:
     - **Swagger UI (인터랙티브 테스트)**: `http://<서버PC_IP>:8000/docs`
     - **ReDoc (문서 뷰어)**: `http://<서버PC_IP>:8000/redoc`

### 8.2 Swagger UI(`/docs`)에서 조회 API 시험
1. 브라우저에서 `http://<서버PC_IP>:8000/docs` 접속
2. `POST /api/v1/auth/login` → **[Try it out]** → `X-Terminal-Id: TAB-HQ-001`, Body 기본값(`FIRE-CMD-101` / `123456`) → **[Execute]**
3. 응답의 `access_token`을 우측 상단 **[Authorize]**에 입력
4. (작전이 없으면) `POST /api/v1/missions`로 `building_id: 1`, `device_id: "EDGE-CAM-01"` 작전 생성
5. 8.3으로 세션을 가져온 뒤 `GET /api/v1/missions/{id}/map-state`, `GET /api/v1/missions/{id}/ai-assessments`로 결과 확인

> 현장 데이터를 넣는 HTTP API는 없습니다. 데이터는 8.3의 가져오기 스크립트로만 들어옵니다.

### 8.3 임베디드 SSD 세션 가져오기(`import_fire_vision_session.py`)
3장 규격의 세션 폴더를 서버에서 직접 읽습니다. 서버(uvicorn)가 꺼져 있어도 가져오기·분석은 됩니다(앱 실시간 푸시만 생략).

```bash
# SSD를 노트북에 연결한 뒤 (server/ 폴더에서)
python app/scripts/import_fire_vision_session.py E:/rescue-sessions/<session_id> --mission 1
# 옵션: --interval 2 (샘플링 간격 초, 기본 1) / --max-frames 10 / --save-only (저장만) / --no-hash (sha256 재계산 생략)
#       --server http://<서버>:8000 (앱 푸시 대상) / --no-notify
```

| 단계 | 내용 |
| :--- | :--- |
| 1. Save-First | `map.json` 검증(status≠failed, session.h5 크기·sha256 일치) → 목표 시각(0, 1, 2…초)에 가장 가까운 RGB 프레임을 골라 JPEG(`static/snapshots/`) 저장 → 원본 메타(3.3)를 `raw_telemetry_logs`에 **프레임마다 즉시 커밋** (`is_processed=false`) |
| 2. 분석 | 미처리 프레임을 Gemma 3 4B로 분석(4장) → `ai_assessments`, `detection_events` 저장 |
| 3. 앱 푸시 | 결과가 확정될 때마다 `POST /missions/{id}/notify/assessments` → 서버가 `AI_MARKER_ALERT`·`ASSESSMENTS_IMPORTED` 방송 (6·9.7장) |

- **Gemma 미연결 시**: 1단계만 수행하고 원본을 미처리로 남깁니다(가짜 결과 생성 안 함). Gemma를 켠 뒤 같은 명령을 다시 실행하면 분석만 이어서 합니다.
- **중복 방지**: 같은 `session_id`를 다시 넣어도 이미 저장된 프레임은 건너뜁니다. 다른 작전으로 이미 가져온 세션은 거부합니다.
- **서버 꺼짐·키 오류**: 경고만 출력하고 분석·저장은 계속합니다. 앱은 `/map-state` 새로고침으로 확인합니다.
- **Gemma 준비**: Ollama 설치 → `ollama pull gemma3:4b` → `.env`에 `GEMMA_API_URL=http://127.0.0.1:11434/api/generate` (GPU 8GB에서 프레임당 약 9초, 첫 로드 약 70초)

### 8.4 Jetson 없이 시험 세션 만들기(`make_sample_fire_vision_session.py`)
3장과 같은 구조의 시험 세션을 만듭니다. 안드로이드 화면 개발·서버 시험용입니다(**실측 데이터 아님**).

```bash
# 실제 사진 폴더로 (사진 1장 = 1초 프레임, Gemma 실제 성능 확인용)
python app/scripts/make_sample_fire_vision_session.py D:/test_sessions --images D:/photos
# 사진 없이 합성 영상 (5초, 15fps, 이동하는 주황 사각형 — 동작 확인용)
python app/scripts/make_sample_fire_vision_session.py D:/test_sessions

python app/scripts/import_fire_vision_session.py D:/test_sessions/<session_id> --mission 1

# 바로 쓸 수 있는 공용 샘플 세션 (3.1)
python app/scripts/import_fire_vision_session.py ../docs/contracts/ssd_session/sample --mission 1
```

---

## 9. 안드로이드 앱 연동 가이드 (`android/` 폴더 기준)

> 2026-11-16 `android` 브랜치(커밋 `648a94c`, 추가 후 `android/` 폴더)와 서버 코드를 대조해 작성했습니다. 아래 JSON은 **서버가 실제로 보내는 형식**이며, 앱 DTO를 이 형식에 맞춰야 합니다.

### 9.1 현재 연동 상태 요약

| 기능 | 앱 현재 상태 | 해야 할 일 |
| :--- | :--- | :--- |
| 로그인 | `login()` 정의만 있고 호출하는 곳 없음 → 토큰 없음 | 앱 시작 시 로그인 호출, 토큰 저장 (9.3) |
| `/map-state` | 토큰 없이 호출 → 401. 필드명 불일치, 응답을 쓰지 않음 | DTO 수정, `active_markers`로 지도 마커 생성 (9.5) |
| `/ai-assessments` | 필드명 불일치 | DTO 수정 (9.6) |
| WebSocket | 토큰 없음 → 연결 거부. `"event"` 키로 분기(서버는 `"type"`) | 9.7 |
| `/telemetry/raw`·`/batch` 전송 | 카메라 탭이 고정 샘플 3건을 서버로 전송 | **서버에서 API 삭제됨(404).** 전송 코드 제거, 카메라 탭은 스냅샷+박스 표시로 변경 (9.9) |
| 지도 마커 | `SpatialMapCanvasView`에 고정 샘플 5개 | 서버 응답으로 교체 |
| 서버 주소·단말·작전 | `10.0.2.2:8000`, `TAB-HQ-001`, 작전 1 고정 | 설정 화면에서 입력 (9.2) |

### 9.2 호출 순서와 설정값

```text
① 설정: 서버 주소 / 단말 ID 입력 (저장)
② GET  /api/v1/auth/terminal/check        헤더 X-Terminal-Id            → 인가 단말인지 확인
③ POST /api/v1/auth/login                 헤더 X-Terminal-Id + 사번/PIN → access_token 저장
④ GET  /api/v1/missions/active            헤더 Authorization: Bearer    → 작전 선택
⑤ GET  /api/v1/missions/{id}/map-state    → 지도 초기 표시
⑥ WS   /ws/missions/{id}/dashboard?token=<access_token>  → 실시간 갱신
⑦ (재연결·화면 복귀·새로고침 시) ⑤ 다시 호출
```

| 설정 | 값 |
| :--- | :--- |
| 서버 주소 | 에뮬레이터: `http://10.0.2.2:8000` / 실제 기기: `http://<서버PC_IPv4>:8000` (같은 Wi-Fi, 서버는 `--host 0.0.0.0`으로 실행) |
| 단말 ID | 시드 데이터: `TAB-HQ-001`, `TAB-RESCUE-002` |
| 테스트 계정 | 사번 `FIRE-CMD-101` / PIN `123456` |
| 토큰 유효시간 | 응답의 `expires_in`(초), 기본 43200초(12시간). 401을 받으면 로그인 화면으로 |

> **SSD 가져오기(8.3) 결과도 WebSocket으로 푸시됩니다.** 가져오기 스크립트가 프레임 하나를 분석해 저장할 때마다 서버(`POST /missions/{id}/notify/assessments`)에 알리고, 서버가 `AI_MARKER_ALERT`(위험·인명)와 `ASSESSMENTS_IMPORTED`(새 결과 알림)를 방송합니다(9.7). 단, 가져오기 중 서버가 꺼져 있었다면 푸시가 없으므로, 앱은 화면 진입·재연결 시 `/map-state`를 다시 불러와야 합니다.

### 9.3 로그인

**요청** `POST /api/v1/auth/login` · 헤더 `X-Terminal-Id: TAB-HQ-001`
```json
{ "service_number": "FIRE-CMD-101", "pin": "123456" }
```

**응답 200**
```json
{
  "access_token": "eyJhbGciOi...",
  "token_type": "bearer",
  "expires_in": 43200,
  "officer": {
    "user_id": 1, "service_number": "FIRE-CMD-101", "full_name": "이지휘",
    "rank": "소방경", "department": "...", "role": "COMMANDER", "security_clearance": 2
  },
  "terminal_id": "TAB-HQ-001"
}
```

**오류**: 401 미등록 사번 또는 PIN 불일치 / 403 비활성 계정 / 403 미등록·차단 단말. 본문은 `{"detail": "..."}`.

**앱 DTO 수정** — `role`, `full_name`은 최상위가 아니라 `officer` 안에 있습니다.
```java
public static class LoginResponse {
    @SerializedName("access_token") public String accessToken;
    @SerializedName("token_type")   public String tokenType;
    @SerializedName("expires_in")   public int expiresIn;
    @SerializedName("officer")      public OfficerInfo officer;
    @SerializedName("terminal_id")  public String terminalId;
}
public static class OfficerInfo {
    @SerializedName("user_id")            public int userId;
    @SerializedName("service_number")     public String serviceNumber;
    @SerializedName("full_name")          public String fullName;
    @SerializedName("rank")               public String rank;
    @SerializedName("department")         public String department;
    @SerializedName("role")               public String role;          // ADMIN / COMMANDER / OPERATOR
    @SerializedName("security_clearance") public int securityClearance;
}
```

**단말 확인** `GET /api/v1/auth/terminal/check` 응답: `{"terminal_id": "TAB-HQ-001", "terminal_name": "...", "is_authorized": true}`

### 9.4 작전 목록

`GET /api/v1/missions/active` 응답 (배열)
```json
[{ "mission_id": 1, "title": "테스트 작전 1호", "building_id": 1, "device_id": "EDGE-CAM-01",
   "commander_id": 1, "start_time": "2026-10-04T16:30:00", "end_time": null, "status": "ACTIVE" }]
```

### 9.5 지도 초기 데이터 `/map-state`

**응답 200**
```json
{
  "mission_id": 1,
  "title": "테스트 작전 1호",
  "status": "ACTIVE",
  "building_id": 1,
  "device_id": "EDGE-CAM-01",
  "current_location": { "x": 10.0, "y": 5.0, "z": 0.0 },
  "current_yaw": 45.0,
  "trajectory": [ { "x": 2.0, "y": 1.0, "z": 0.0 } ],
  "active_markers": [
    {
      "type": "AI_MARKER_ALERT",
      "mission_id": 1,
      "assessment_id": 39,
      "timestamp": 1763280000000,
      "hazard_level": "CRITICAL",
      "poi_type": "PERSON_RESCUE",
      "title": "[CRITICAL] 🚨 구조 대상자 발견",
      "summary": "바닥에 쓰러진 사람 형태",
      "action_recommendation": "구조 대상 후보 식별됨. ...",
      "coord": { "x": 286.0, "y": 500.0, "z": 0.0 },
      "snapshot_url": "/static/snapshots/snapshot_m1_1763280000000_d79ae196.jpg",
      "frame_id": 15,
      "detected_objects": [
        { "class": "person", "screen_box": [143, 286, 429, 714], "description": "바닥에 쓰러진 사람 형태" }
      ]
    }
  ]
}
```
- `active_markers`에는 `CRITICAL`·`WARNING`이거나 인명이 발견된 판단만 들어갑니다. 전체 이력은 9.6을 쓰세요.
- `current_location`은 위치 데이터가 없으면 `null`, `trajectory`는 빈 배열일 수 있습니다.
- `snapshot_url`은 서버 주소 뒤에 붙여서 이미지를 받습니다(`http://<서버>:8000/static/...`). `null`일 수 있습니다.

**앱 DTO 필드 대조**

| 앱 현재 (`MapStateResponse`/`PoiMarkerDto`) | 서버 실제 | 비고 |
| :--- | :--- | :--- |
| `building_name` | (없음) → `title` | 건물명이 필요하면 `building_id`로 별도 조회 |
| `markers` | `active_markers` | |
| `marker_id` | `assessment_id` (int) | 화면 표시용 ID(R-01 등)는 앱에서 생성 |
| `situation_summary` | `summary` | |
| `coord_x`, `coord_y` | `coord.x`, `coord.y` (중첩 객체) | 단위 주의 (9.8) |
| `distance_m`, `ambient_temp` | (없음) | 센서 미연결. 화면에 "—"로 표시, 가짜 기본값 금지 |
| `observed_at` | `timestamp` (Unix ms) | 앱에서 `HH:mm:ss`로 변환 |
| (없음) | `title`, `action_recommendation`, `snapshot_url` | 상세 카드에 활용 |
| (없음) | `frame_id`, `detected_objects[]` | 스냅샷 위에 `screen_box` 박스를 그릴 때 사용 (9.9) |

```java
public static class Coordinate { public float x; public float y; public float z; }

public static class MapStateResponse {
    @SerializedName("mission_id")       public int missionId;
    @SerializedName("title")            public String title;
    @SerializedName("status")           public String status;
    @SerializedName("building_id")      public int buildingId;
    @SerializedName("device_id")        public String deviceId;
    @SerializedName("current_location") public Coordinate currentLocation;   // null 가능
    @SerializedName("current_yaw")      public Float currentYaw;             // null 가능
    @SerializedName("trajectory")       public List<Coordinate> trajectory;
    @SerializedName("active_markers")   public List<MapMarker> activeMarkers;
}
public static class MapMarker {
    @SerializedName("assessment_id")         public int assessmentId;
    @SerializedName("timestamp")             public long timestamp;          // Unix ms
    @SerializedName("hazard_level")          public String hazardLevel;
    @SerializedName("poi_type")              public String poiType;
    @SerializedName("title")                 public String title;
    @SerializedName("summary")               public String summary;
    @SerializedName("action_recommendation") public String actionRecommendation;
    @SerializedName("coord")                 public Coordinate coord;
    @SerializedName("snapshot_url")          public String snapshotUrl;      // null 가능
    @SerializedName("frame_id")              public Integer frameId;         // null 가능
    @SerializedName("detected_objects")      public List<DetectedObject> detectedObjects;
}
public static class DetectedObject {
    @SerializedName("class")       public String objectClass;       // person, fire, smoke, obstacle, door, stairs, fire_extinguisher, other
    @SerializedName("screen_box")  public List<Integer> screenBox;  // [x1, y1, x2, y2] 스냅샷 원본 픽셀
    @SerializedName("description") public String description;
}
```

**`poi_type` → 앱 표시 대응** (UI 디자인 가이드 시맨틱 컬러)

| `poi_type` | 앱 `SpatialNode.NodeType` | 색 |
| :--- | :--- | :--- |
| `PERSON_RESCUE` | `RESCUE_TARGET` | Red `#FF4D4F` |
| `FIRE_HOTSPOT` | `HIGH_TEMP_ZONE` | Orange `#FF8A3D` |
| `OBSTACLE_HAZARD` | `OBSTACLE_WARN` | Yellow `#F5C542` |
| `SAFE_PATH` | (경로 표시) | Green `#4CAF78` |

`hazard_level`: `CRITICAL` / `WARNING` / `NORMAL` / `UNKNOWN`

### 9.6 AI 분석 이력 `/ai-assessments?limit=50`

응답은 배열이며 **최신순**입니다.
```json
[{
  "assessment_id": 39, "mission_id": 1, "device_id": "EDGE-CAM-01",
  "timestamp": 1763280000000, "hazard_level": "CRITICAL",
  "situation_summary": "바닥에 쓰러진 사람 형태",
  "human_detected": true, "human_status": "바닥에 쓰러진 사람 형태",
  "action_recommendation": "구조 대상 후보 식별됨. ...", "poi_type": "PERSON_RESCUE",
  "coord_x": 286.0, "coord_y": 500.0, "coord_z": 0.0,
  "snapshot_url": "/static/snapshots/...jpg", "frame_id": 15,
  "detected_objects": [ { "class": "person", "screen_box": [143, 286, 429, 714], "description": "바닥에 쓰러진 사람 형태" } ],
  "created_at": "2026-11-16T20:10:00"
}]
```
여기는 `/map-state`와 달리 좌표가 `coord_x/coord_y` 평면 필드입니다. `NORMAL` 판단도 포함되므로 탐지 목록 화면에 적합합니다. 앱 `PoiMarkerDto`를 이 형식으로 바꾸거나 이력 전용 DTO를 따로 두세요 (`marker_id` → `assessment_id`, `observed_at` → `timestamp`/`created_at`, `distance_m`·`ambient_temp` 제거).

### 9.7 실시간 WebSocket

- 연결: `ws://<서버>:8000/ws/missions/{id}/dashboard?token=<access_token>` (토큰이 없거나 틀리면 코드 1008로 끊김)
- **메시지 종류는 `"type"` 키로 구분합니다.** 앱은 현재 `"event"`를 읽고 있어 모든 메시지를 무시합니다.
- 연결 유지: 앱이 `"PING"` 텍스트를 보내면 서버가 응답합니다. OkHttp `pingInterval`도 유지하세요.
- 재연결 후에는 끊긴 동안의 경보를 받지 못하므로 `/map-state`를 다시 호출하세요.

```json
{ "type": "CONNECTION_ESTABLISHED", "mission_id": 1, "officer": "이지휘", "role": "COMMANDER", "message": "..." }

// LOCATION_UPDATE — 현재 발생하지 않음 (위치 데이터 생성 이후 사용)
{ "type": "LOCATION_UPDATE", "mission_id": 1, "device_id": "EDGE-CAM-01", "timestamp": 1763280000000,
  "frame_id": 1042, "x": 8.5, "y": 4.3, "z": 0.0, "yaw": null, "max_temperature": null }

{ "type": "AI_MARKER_ALERT", "mission_id": 1, "assessment_id": 105, "timestamp": 1763280000000,
  "frame_id": 1042, "hazard_level": "CRITICAL", "poi_type": "FIRE_HOTSPOT",
  "title": "[CRITICAL] 🔥 화재 위험", "summary": "...", "action_recommendation": "...",
  "coord": { "x": 8.5, "y": 4.3, "z": 0.0 },
  "detected_objects": [ { "class": "fire", "screen_box": [410, 100, 590, 390], "description": "..." } ],
  "snapshot_url": null }

{ "type": "ASSESSMENTS_IMPORTED", "mission_id": 1, "source": "fire_vision_import",
  "count": 1, "alert_count": 1, "assessment_ids": [52], "latest_timestamp": 1763280000000,
  "message": "새 분석 결과 1건이 저장되었습니다. 전체 상태는 /map-state를 다시 조회하세요." }
```

- `ASSESSMENTS_IMPORTED`: SSD 가져오기 등 서버 밖에서 저장된 결과가 생겼다는 알림입니다. 위험이 아닌(`NORMAL`) 결과도 포함되므로, 탐지 목록·이력 화면은 이 메시지를 받으면 `/ai-assessments`를 다시 불러오면 됩니다. 위험·인명 판단은 이 메시지 **앞에** `AI_MARKER_ALERT`로 먼저 옵니다.

**`MissionWebSocketClient.parseRealtimeMessage` 수정 대조**

| 앱 현재 | 서버 실제 |
| :--- | :--- |
| `root.optString("event")` | `root.optString("type")` |
| `marker_id` | `assessment_id` |
| `description` | `summary` (물체별 설명은 `detected_objects[].description`) |
| `coord_x`, `coord_y` | `root.getJSONObject("coord").optDouble("x")` / `"y"` |
| `distance_m`, `ambient_temp` | 없음 |
| `yaw`, `max_temperature` | 키는 있지만 값이 `null`일 수 있음 → `isNull()` 확인 |

`optDouble("x", 1.10)`, `optDouble("ambient_temp", 82.0)`처럼 **그럴듯한 기본값을 넣지 마세요.** 값이 없을 때 가짜 위치·온도가 화면에 표시됩니다. 없으면 표시하지 않거나 "—"로 두세요.

### 9.8 좌표 단위 주의

마커 좌표(`coord`, `coord_x/y`)는 **카메라 화면의 픽셀값**(예: 286, 500)입니다. 실제 공간의 미터 좌표가 아닙니다.
(이동 경로·레이더 점군의 m 좌표는 5.4 세션 지도 API에 따로 있습니다. 마커의 공간 위치는 깊이 카메라가 생긴 뒤에 붙습니다.)
- 앱에서 `"위치 X 3.52m"`처럼 m 단위로 표시하지 마세요. 발표자료 8쪽처럼 **"화면 위치 X:286, Y:500 (2D 프레임 기준)"** 으로 표시하세요.
- 지도 위 배치는 임베디드 E1(SLAM)으로 실제 좌표가 생긴 뒤에 합니다. 그 전까지는 탐지 목록과 카메라 화면(스냅샷 + `screen_box` 박스) 위주로 보여 주는 것을 권장합니다.

### 9.9 카메라 탭: 서버로 보내지 말고 결과를 보여 주세요

현장 데이터는 SSD → 서버 가져오기(8.3)로만 들어오며, **앱이 서버로 데이터를 보내는 API는 없습니다** (`/telemetry/raw`, `/telemetry/batch` 삭제 → 404).

- `RescueApiService`의 `sendRawTelemetry`, `sendBatchTelemetry`와 `ApiModels.TelemetryPayload`·`TelemetryResponse`를 제거하세요.
- 카메라 탭의 "공간지도 생성 요청" 버튼(고정 샘플 전송)은 제거하거나 "새로고침"(`/map-state`·`/ai-assessments` 재조회)으로 바꾸세요.
- 카메라 탭은 발표자료 8쪽 설계대로 **분석된 프레임을 보여 주는 화면**으로 쓰는 것을 권장합니다.
  1. `/ai-assessments`에서 판단 하나를 고름 (최신순)
  2. `snapshot_url` 이미지를 표시 (`http://<서버>:8000` + `snapshot_url`)
  3. `detected_objects[].screen_box`를 이미지 위에 박스로 그림 — 좌표는 **원본 이미지 픽셀** 기준이므로 화면 크기에 맞게 비율 변환
  4. 박스 색은 `class` 기준: `person` Red, `fire`·`smoke` Orange, 그 외 Yellow
  5. 관측 시각(`timestamp`)과 "세션 분석 결과"를 표시 (실시간 영상이 아님을 명확히)
- 시험 데이터가 필요하면 8.4로 시험 세션을 만들어 가져오세요.

### 9.10 저장소 구조

- 2026-12-02부터 저장소는 `server/` · `edge/` · `android/` 폴더로 나뉩니다. 안드로이드 프로젝트 전체를 **`android/` 폴더**에 넣어 주세요 (`android/app/`, `android/build.gradle.kts`, `android/settings.gradle.kts`, `android/gradle/` …). Android Studio에서는 `android/` 폴더를 프로젝트로 엽니다.
- 안드로이드 `.gitignore`는 `android/.gitignore`에 둡니다. 루트 `.gitignore`는 바꾸지 않습니다 (서버의 `.env`·`.venv` 규칙은 `server/.gitignore`에 있음).
- 서버 코드 없이 개발합니다. 서버와의 규격은 이 문서(5·6·9장)가 유일한 기준입니다.
- 녹음 기능을 쓰지 않으므로 `RECORD_AUDIO` 권한은 제거를 권장합니다.



---

## 10. 실시간 공간지도: 건물 외곽선 위 경로·Gemma 마커 (층 레이어)

> 2026-12-14 추가. 의도 문서: [`docs/intent/실시간_공간지도.md`](intent/실시간_공간지도.md). 이 장만 보고 안드로이드 화면(건물 선택, 진입점 찍기, 층 레이어, 표시)을 만들 수 있게 썼습니다.

### 10.1 흐름

```text
[Orbbec Gemini 2] ─USB─▶ [PC: fire-vision spatial serve --config configs/spatial-pc-live.json]
                           Open3D 위치 추정(약 8 Hz) + 녹화(session.h5, 기존과 같음)
                           │ HTTP (10.6 송신 규격)  ─ 나중에 Jetson으로 옮길 때 이 구간만 바뀜
                           ▼
                         [서버]  경로 저장·방송 (0.2초 묶음) / 스냅샷 1초마다 → Gemma 3 4B → 마커 위치(m)
                           │ WebSocket (Wi-Fi)
                           ▼
                         [안드로이드]  외곽선 위 경로·마커, 층 레이어, 진입점·방향·층 찍기
```

| 무엇 | 지연 (PC 시험값) |
| :--- | :--- |
| 경로 (`LIVE_POSE`) | 카메라 → 앱 1초 미만 (0.2초 묶음 + 방송) |
| Gemma 마커 (`AI_MARKER_ALERT`) | 스냅샷 → 앱 4~6초 (RTX 5060 Laptop, gemma3:4b 상주 시) |
| 레이더 마커 (`AI_MARKER_ALERT`, `source: "radar"`) | 서버 수신 → 방송 약 20 ms (같은 PC 모의 실행). 송신 측은 감지 즉시 보냄 (10.8) |

점군은 실시간으로 보내지 않습니다.

### 10.2 좌표 — 앱은 `geo`만 쓰면 됩니다

- 서버는 **세션 원본 좌표**(m)를 그대로 저장합니다: 원점 = 위치 추정을 시작한 카메라 위치, `x` 앞 · `y` 왼쪽 · `z` 위.
- 위치 추정이 끊겼다 다시 이어지면 **새 `submap_id`**가 생기고 원점도 바뀝니다. submap마다 따로 정렬합니다.
- 현장책임자가 외곽선 위에 찍은 정렬(10.4)이 있으면 서버가 모든 점·마커에 **`geo: {lat, lon, heading_deg}`**(WGS84)를 붙여 보냅니다. 정렬이 없으면 `geo: null` → 앱은 그 점을 외곽선 위에 그리지 않습니다(또는 "정렬 필요" 표시).
- `heading_deg`: 대원(카메라)이 바라보는 방향, 진북 기준 시계 방향(도).
- 층: 정수. 지상 `1, 2, …`, 지하 `-1(B1), -2(B2), …`. 0층은 없습니다.
- `z`(m)는 층 판단 보조용입니다(10.5 `FLOOR_CHANGE_SUSPECTED`). 시작할 때 카메라가 수평이라고 가정하므로 앱은 높이로 층을 정하지 마세요.

### 10.3 화면 흐름 (권장)

```text
① 작전 선택 → GET /missions/{id}/live         (건물·세션·경로·마커 초기화, 재연결·화면 복귀 때도 다시)
② 건물이 없으면: 지도 SDK(VWorld/OSM)에서 건물 선택 → PUT /missions/{id}/live/building
③ WebSocket 연결 (6장과 같은 URL)
④ LIVE_SESSION_STARTED → TRACKING_STATE {state: tracked, needs_alignment: true}
   → "진입 지점·방향·층을 찍어 주세요": 외곽선 위 탭(위치) + 화살표 회전(방향) + 층 선택
   → POST /missions/{id}/live/sessions/{sid}/alignment
⑤ LIVE_POSE 수신마다 현재 층 레이어에 경로 연장, 대원 핀·방향 갱신
⑥ AI_MARKER_ALERT → marker.floor 레이어의 marker.geo 위치에 마커. 누르면 summary·snapshot_url·detected_objects 박스
⑦ 대원 무전 "2층 도착" → 층 선택 → POST .../floor {floor: 2}  (FLOOR_CHANGE_SUSPECTED가 오면 확인 팝업으로 유도)
⑧ TRACKING_STATE {state: lost} → "위치 추정 끊김" 표시
   TRACKING_STATE {state: tracked, needs_alignment: true, submap_changed: true} → 무전으로 대원 위치 확인 후 ④처럼 다시 찍기
⑨ ALIGNMENT_UPDATED → GET /missions/{id}/live?session_id={sid} 로 다시 받기 (정렬 전 점의 geo가 새로 계산됨)
```

- 층 레이어: 같은 외곽선을 층마다 하나씩 두고, 경로 점·마커의 `floor`로 나눠 그립니다. 다른 층 레이어로 바꿔도 이전 층 데이터는 그대로 있습니다(`GET /live?floor=1`로 그 층만 받을 수도 있음).
- 대원 핀은 마지막 경로 점(`geo`)과 `heading_deg`로 그립니다.

### 10.4 REST (앱 → 서버)

인증: `Authorization: Bearer <access_token>`. 바꾸는 요청(PUT/POST)은 보안 2급 이상(지휘관 `FIRE-CMD-101` 등), 조회는 모두.

#### 10.4.1 건물 외곽선 등록 `PUT /api/v1/missions/{mission_id}/live/building`
```json
{
  "source": "vworld",
  "source_ref": "1168010100108250000",
  "name": "○○빌딩",
  "outline": [[37.56645, 126.97797], [37.56645, 126.97831], [37.56663, 126.97831], [37.56663, 126.97797]],
  "floors_above": 5,
  "floors_below": 1
}
```
- `outline`: 위에서 본 외곽선 꼭짓점 `[위도, 경도]` 목록(3개 이상, 닫지 않아도 됨). 외곽선 조회(VWorld 건물 레이어, OSM `building=*` 등)는 앱이 합니다.
- 응답: 저장된 건물 + `floors: [-1, 1, 2, 3, 4, 5]`(층 선택 목록). 접속 중인 앱에 `BUILDING_UPDATED` 방송.

#### 10.4.2 진입 지점·방향·층 찍기 `POST /api/v1/missions/{mission_id}/live/sessions/{sid}/alignment`
```json
{ "latitude": 37.56650, "longitude": 126.97801, "heading_deg": 90, "floor": 1 }
```
- **찍은 점 = 지금 대원이 있는 곳, 화살표 = 지금 대원이 바라보는 방향** (`anchor: "current"`, 기본). 진입 직전 문 앞에서 찍어도, 끊김 뒤 무전으로 위치를 듣고 찍어도 같은 방식입니다.
  (`anchor: "origin"`을 주면 submap 원점 기준 — 보통 쓰지 않음)
- 현재 submap에 적용합니다. 위치 추정이 아직 없으면(`current_submap_id` null) **409**.
- `floor`가 현재 층과 다르면 층도 바뀌고(`FLOOR_CHANGED`), 이 submap에서 정렬 전에 쌓인 점도 이 층으로 바로잡습니다(응답·방송의 `relabeled_points`).
- 응답: `{alignment, session}`. 방송: `ALIGNMENT_UPDATED`.

#### 10.4.3 층 전환 `POST /api/v1/missions/{mission_id}/live/sessions/{sid}/floor`
```json
{ "floor": 2, "note": "무전: 2층 도착" }
```
- 이후 들어오는 경로·스냅샷은 새 층에 쌓입니다. 방송: `FLOOR_CHANGED`.

#### 10.4.4 전체 상태 `GET /api/v1/missions/{mission_id}/live`
쿼리: `session_id`(생략 시 작전의 모든 실시간 세션), `floor`(그 층만), `since_seq`(`session_id`와 함께, 그 이후 점만), `max_points`(기본 20000, 넘으면 고르게 줄임)
```json
{
  "mission_id": 1,
  "building": { "source": "manual", "name": "○○빌딩", "outline": [[37.56645, 126.97797], "..."],
                "floors_above": 5, "floors_below": 1, "floors": [-1, 1, 2, 3, 4, 5], "updated_at": "2026-12-14T08:01:08Z" },
  "active_session_id": 6,
  "sessions": [{
    "live_session_id": 6, "session_key": "20261214T080137-25acbc1638d9", "device_id": "EDGE-CAM-01",
    "status": "ACTIVE", "pose_backend": "open3d",
    "tracking_state": "tracked", "tracking_reason": null,
    "current_submap_id": 1, "current_floor": 2, "needs_alignment": false, "trajectory_count": 157,
    "alignments": [{ "alignment_id": 7, "submap_id": 0, "entry_latitude": 37.5665, "entry_longitude": 126.978,
                     "heading_deg": 90.0, "floor": 1, "anchor": "current", "anchor_seq": 9,
                     "input": {"latitude": 37.5665, "longitude": 126.978, "heading_deg": 90.0},
                     "created_at": "2026-12-14T08:01:10Z" }],
    "started_at": "2026-12-14T08:01:08Z", "ended_at": null, "last_seen_at": "2026-12-14T08:01:26Z"
  }],
  "floors_with_data": [1, 2],
  "trajectory_total": 157, "trajectory_step": 1,
  "trajectory": [{ "live_session_id": 6, "seq": 0, "submap_id": 0, "floor": 1, "time_us": 300000,
                   "timestamp": 1797235268674, "x": 0.0, "y": 0.0, "z": 0.0, "yaw_rad": 0.0,
                   "geo": {"lat": 37.5665, "lon": 126.978, "heading_deg": 90.0} }],
  "markers": [ "AI_MARKER_ALERT와 같은 형식 (10.5)" ],
  "analyzer": { "gemma_configured": true, "model": "gemma3:4b", "running": true, "pending": 0,
                "analyzed": 7, "skipped_stale": 5, "last_error": null }
}
```
- `markers`는 경보 수준(CRITICAL·WARNING·인명)만 담습니다. `analyzer.last_error`가 있으면 Gemma가 꺼져 있는 것입니다(마커 없음, 원본은 저장됨).

### 10.5 WebSocket 이벤트 (6장과 같은 연결)

| `type` | 언제 | 앱이 할 일 |
| :--- | :--- | :--- |
| `LIVE_SESSION_STARTED` | PC가 녹화를 시작 | 세션 표시, `session.live_session_id` 저장 |
| `LIVE_POSE` | 0.2초마다 (새 경로 점이 있을 때) | `points[]`를 각 `floor` 레이어에 연장, 핀 갱신 |
| `TRACKING_STATE` | 위치 추정 시작·끊김(1초 이상)·재개 | `needs_alignment`면 찍기 안내 (`message` 그대로 표시 가능) |
| `ALIGNMENT_UPDATED` | 정렬 저장 | `GET /live?session_id=` 다시 받기 |
| `FLOOR_CHANGED` | 층 전환 저장 | 현재 층 레이어 바꾸기 |
| `FLOOR_CHANGE_SUSPECTED` | 높이가 2 m 이상 바뀜 (5점 연속) | "층이 바뀐 것 같습니다" 확인 팝업 → 무전 확인 → 10.4.3 |
| `AI_MARKER_ALERT` | Gemma 경보 / 레이더 감지 (6.2 형식 + 아래 필드) | `floor` 레이어의 `geo`에 마커. `source`가 `radar`면 "레이더 감지" 마커로 따로 그림 (10.8) |
| `BUILDING_UPDATED` | 외곽선 등록 | 외곽선 다시 그리기 |
| `LIVE_SESSION_ENDED` | PC가 녹화를 끝냄 | 세션 종료 표시 |

```json
{ "type": "LIVE_POSE", "mission_id": 1, "live_session_id": 6, "tracking_state": "tracked", "current_floor": 1,
  "points": [{ "live_session_id": 6, "seq": 42, "submap_id": 0, "floor": 1, "time_us": 4500000, "timestamp": 1797235272874,
               "x": 4.2, "y": 0.0, "z": 0.0, "yaw_rad": 0.0, "geo": {"lat": 37.5665, "lon": 126.97804, "heading_deg": 90.0} }] }

{ "type": "TRACKING_STATE", "mission_id": 1, "live_session_id": 6, "state": "tracked", "reason": null,
  "submap_id": 1, "submap_changed": true, "needs_alignment": true, "current_floor": 1,
  "message": "위치 추정이 다시 시작되었습니다. 대원의 현재 위치와 방향을 외곽선 위에 다시 찍어 주세요." }

{ "type": "FLOOR_CHANGE_SUSPECTED", "mission_id": 1, "live_session_id": 6, "current_floor": 1,
  "direction": "up", "dz_m": 2.7, "suggested_floor": 2,
  "message": "높이가 2.7 m 올라갔습니다. 층이 바뀐 것 같습니다 — 무전으로 확인 후 층을 바꿔 주세요." }

{ "type": "FLOOR_CHANGED", "mission_id": 1, "live_session_id": 6, "floor": 2, "previous_floor": 1,
  "from_seq": 120, "source": "commander", "message": "층을 1F → 2F(으)로 바꿨습니다. ..." }

{ "type": "AI_MARKER_ALERT", "mission_id": 1, "assessment_id": 4, "timestamp": 1797235276674, "frame_id": 249,
  "hazard_level": "CRITICAL", "poi_type": "PERSON_RESCUE", "title": "[CRITICAL] 🚨 구조 대상자 발견",
  "summary": "밝은 색 의자, 테이블, 소화기 랙, 그리고 사람의 다리가 보인다.",
  "action_recommendation": "구조 대상 후보 식별됨. ...",
  "coord": {"x": 11.0, "y": 1.32, "z": -0.61},
  "detected_objects": [{"class": "person", "screen_box": [0, 180, 128, 480], "description": "..."}],
  "snapshot_url": "/static/snapshots/live_m1_s6_0000249.jpg",
  "live_session_id": 6, "floor": 1,
  "map_position": {"x": 11.0, "y": 1.32, "z": -0.61, "range_m": 3.33, "source": "object_depth", "submap_id": 0},
  "geo": {"lat": 37.56651, "lon": 126.97812},
  "coord_meaning": "세션 원본 좌표 m (submap 0, X 앞·Y 왼쪽·Z 위)" }
```
- 실시간 마커의 `coord`는 **세션 좌표(m)** 입니다(SSD 가져오기 마커의 `coord`는 픽셀 — 9.8). 앱은 `geo`를 쓰세요.
- `map_position.source`: `object_depth`(물체 상자 안 깊이로 계산한 물체 표면 위치) / `camera_position`(깊이가 없어 대원 위치로 대신). 스냅샷 때 위치 추정이 끊겨 있었으면 `map_position`·`geo`가 null → 목록에만 표시.
- 스냅샷은 `http://<서버>:8000` + `snapshot_url`.
- `source`: `gemma`(사진 분석, 기본) / `radar`(레이더 움직임 감지, 10.8). `/map-state`의 `active_markers`와 `GET /live`의 `markers`에도 같은 필드가 있습니다.

### 10.6 [송신 측 → 서버] 실시간 송신 규격 (PC·나중에 보드)

인증 헤더 `X-Device-Id` / `X-Device-Key`(시드: `EDGE-CAM-01` / `rescue-edge-secret-key-01`). 작전이 ACTIVE이고 작전의 `device_id`와 같아야 합니다(아니면 409/403).

| 요청 | 본문 | 비고 |
| :--- | :--- | :--- |
| `POST /missions/{id}/live/sessions` | `{session_key, pose_backend, session_start_ms, info}` | `session_key` = 임베디드 세션 폴더 이름. 같은 키면 기존 세션 반환 |
| `POST .../sessions/{sid}/poses` | `{poses: [{time_us, timestamp, status, reason, submap_id, position[3], yaw_rad}]}` (최대 500) | `status=tracked`면 `submap_id`·`position`·`yaw_rad` 필수 |
| `POST .../sessions/{sid}/frames` | `{frame_index, time_us, timestamp, jpeg, pose, points, points_stride}` | 202. 원본 먼저 저장(Save-First) 후 Gemma |
| `POST .../sessions/{sid}/radar` | `{detections: [{time_us, timestamp, position[3], position_frame, submap_id, ...}]}` (최대 50) | 레이더 움직임 감지 (10.8) |
| `POST .../sessions/{sid}/end` | `{}` | |

- `pose`: `{submap_id, T_map_from_depth(4×4)}` 또는 null. `yaw_rad` = 깊이 카메라 광축(+Z)의 지도 XY 방향(+X에서 반시계 +).
- `points`: 스냅샷 픽셀 `(c·stride, r·stride)`에 맞춰 놓은 **깊이 카메라 좌표 3D 점** `[행, 열, 3]` float16 little-endian → zlib → base64 (`{shape, dtype: "float16", encoding: "zlib+base64", data}`), 깊이 없음은 NaN. 격자 크기 = `ceil(H/stride) × ceil(W/stride)`.
- 서버는 Gemma `screen_box` 가운데 50% 안의 점 중앙값을 `T_map_from_depth`로 옮겨 마커 위치를 만듭니다.
- Gemma 분석은 세션마다 **가장 최근 스냅샷 하나**만 기다립니다. 밀린 스냅샷은 미처리 원본(`raw_telemetry_logs.is_processed=false`)으로 남습니다.

### 10.7 시험 (카메라 없이)

```bash
# server/ 폴더, 서버 실행 중. 모의 대원이 복도 8 m → 끊김 → 계단 → 2층을 걷고, 사진 한 장을 Gemma에 보냄 (시험 데이터)
python app/scripts/simulate_live_session.py --server http://127.0.0.1:8000 --mission 1 \
    --image ../../handoff/android_gemma_20261213/snapshots/snapshot_m1_1797147131029_e4708cb2_0.jpg
```
안드로이드 개발 중에는 이 스크립트를 켜 두고 앱 화면을 확인하면 됩니다(`--speed 0.5`로 느리게).

실제 녹화 세션으로 확인 (12-13 Gemini 2 세션, 임의 외곽선·진입점, 15초에 2층으로 전환):
```bash
python app/scripts/replay_session_live.py <pc-sessions/세션>/session.h5 --mission 1 --floor-at 15:2
```
안드로이드 `app/` 지도 화면(`MapFragment`)은 작전 1을 열고, 층별 캐시로 이 장의 흐름을 따릅니다. Android 17(API 37)부터는 사설 IP 서버 접속에 `ACCESS_LOCAL_NETWORK` 권한이 필요합니다(앱이 실행 중에 요청). 실제 카메라는 `edge/fire_vision/README.md`의 "실시간 공간지도 (PC)"를 보세요.

### 10.8 레이더 감지 마커 (시연)

> 2026-12-21 추가. 의도 문서: [`docs/intent/레이더_실시간_마커_시연.md`](intent/레이더_실시간_마커_시연.md). 연기로 카메라·Gemma가 사람을 못 찾을 때 레이더(TI IWR6843LEVM)로 찾은 움직임을 지도에 띄웁니다. 움직임이 있으면 사람 후보로 봅니다 (사람·물체 구분, 움직이지 않는 사람, 호흡 감지는 하지 않음).

```text
[IWR6843LEVM] ─USB(CLI+데이터)─▶ [Jetson: fire-vision spatial serve --config configs/spatial-jetson-radar-demo.json]
   움직이는 점만 (clutterRemoval)     최근 0.35초 안의 점 무리(3점·2프레임 이상) → 최근 카메라 자세로 세션 좌표(m)
                                     → POST .../radar (감지 즉시, 최대 초당 4건, 스냅샷보다 먼저)
                                   [서버] Save-First → 가까운(1 m)·이어지는(3초) 감지는 한 마커로 갱신 → AI_MARKER_ALERT(source=radar)
                                   [앱] 레이더 알림이면 0.1초 뒤 다시 조회 → 보라색 "RD-01" 마커 + 카드 선택 + "📡 레이더 감지" 알림
```

송신 본문 (`detections[]` 한 건):

| 필드 | 뜻 |
| :--- | :--- |
| `time_us`, `timestamp` | 세션 시작 기준 µs, Unix ms |
| `position` | `[x, y, z]` m. 움직이는 점 무리 중심을 최근 **추적된** 카메라 자세로 옮긴 값 |
| `position_frame` | `session`(세션 좌표, `submap_id` 필수) / `device`(아직 위치 추정이 없어 장치 기준, `submap_id` null) |
| `pose_age_ms` | 사용한 카메라 자세가 감지보다 얼마나 오래됐는지 (연기로 위치 추정이 끊기면 커짐) |
| `position_radar`, `range_m`, `azimuth_deg`, `elevation_deg` | 레이더 기준 위치 (x 오른쪽·y 앞·z 위), 거리, 방위(+ 오른쪽), 고각 |
| `num_points`, `num_frames`, `doppler_mps`, `snr_db`, `points` | 점 무리 크기·프레임 수·속도 중앙값·최대 SNR·점 (최대 64개, `[x, y, z, doppler, snr]`) |

서버 처리:
- 감지마다 `raw_telemetry_logs`(`source_format: rescueai-live-radar/1`, `is_processed=true`) + `live_radar_detections`에 먼저 저장합니다. 같은 `time_us` 이하 재전송은 건너뜁니다.
- 직전 레이더 마커에서 `LIVE_RADAR_MERGE_M`(1 m) 안이고 `LIVE_RADAR_MERGE_S`(3초) 안에 이어진 감지는 **같은 마커**(`ai_assessments` 한 행)의 위치·시각·`hits`만 바꿉니다. 그보다 쉬었다가 다시 감지하면 새 마커입니다.
- 마커: `analyzer: radar_live`, `hazard_level: WARNING`, `poi_type: PERSON_RESCUE`, `human_status: "움직임 감지 (레이더)"`, 스냅샷 없음. 새 마커는 바로, 같은 마커 갱신은 `LIVE_RADAR_NOTIFY_S`(1초)마다 방송합니다(`updated: true`).

```json
{ "type": "AI_MARKER_ALERT", "source": "radar", "updated": false, "mission_id": 1, "assessment_id": 649,
  "timestamp": 1797837575000, "hazard_level": "WARNING", "poi_type": "PERSON_RESCUE",
  "title": "[WARNING] 📡 레이더 감지",
  "summary": "레이더가 움직임을 감지했습니다 (장치에서 1.5 m 정면, 감지 1회). 연기로 카메라가 가려져도 ...",
  "coord": {"x": 1.5, "y": 0.6, "z": 0.1}, "snapshot_url": null, "detected_objects": [],
  "live_session_id": 12, "floor": 1,
  "map_position": {"x": 1.5, "y": 0.6, "z": 0.1, "submap_id": 0, "source": "radar", "range_m": 1.62},
  "geo": {"lat": 37.56654, "lon": 126.97825},
  "radar": {"hits": 1, "range_m": 1.62, "azimuth_deg": -21.8, "num_points": 5, "position_frame": "session", ...} }
```
- `map_position.source`: `radar` / `radar_device_frame`(장치 기준, `geo` null — 정렬 전 앱은 진입점 기준으로 그림).
- 시연 장치는 움직이지 않으므로 `pose.backend: "static"`(항상 원점, 연기 속에서도 끊기지 않음)을 씁니다. Open3D를 쓰면 위치 추정이 끊긴 동안 마지막 추적 자세를 씁니다.

시험 (레이더 없이, 서버 실행 중 — 앱을 켜 두면 마커가 뜨는 것을 볼 수 있음):
```bash
python app/scripts/simulate_radar_demo.py --server http://127.0.0.1:8000 --mission 1 --keep-session
```
