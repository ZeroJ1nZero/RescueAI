# 연암소방대 RescueAI — 타 임베디드 보드 & Python 연동 가이드

본 문서는 `Orbbec Gemini 2` 외의 **다른 임베디드 장비(Raspberry Pi, Jetson, mmWave 보드, 열화상 카메라, ROS2 로봇 등)** 또는 **외부 Python 프로그램**을 `ZeroJ1nZero/RescueAI` 서버(`server/`) 및 안드로이드 관제 앱(`android/`)과 연동하는 표준 절차를 정리합니다.

---

## 1. 연동 아키텍처 개요 (2가지 공식 경로)

현재 서버에서는 기존 `POST /api/v1/missions/{id}/telemetry/raw` 및 `/batch` 엔드포인트가 **제거(404)**되었으며, 데이터 유입과 조회는 아래 두 가지 공식 경로로 동작합니다.

| 연동 목적 | 사용 경로 | 대상 |
| :--- | :--- | :--- |
| **① 현장 센서·영상 데이터 적재 (표준 파이프라인)** | `map.json` + `session.h5` 생성 → `import_fire_vision_session.py` 실행 | Jetson, Raspberry Pi, USB 카메라, mmWave/LiDAR 보드 |
| **② 관제 조회 · 실시간 이벤트 수신 · 외부 알림** | REST API (`Bearer JWT`) + WebSocket (`"type"` 키 분기) | Python 관제 툴, 외부 AI 서버, 알림 중계 스크립트 |

---

## 2. [방식 A] 다른 임베디드 장비 데이터를 서버·앱에 연동하기 (SSD 세션 규격)

장비 종류와 무관하게 **세션 폴더 안에 `map.json`과 `session.h5` 두 파일만 규격대로 저장**하면, 서버가 자동으로 아래 4단계를 일괄 처리합니다.

1. **세션 지도 저장**: 이동 경로(`trajectory`) 및 레이더 점군(`radar_points`) → `session_maps` 테이블 저장
2. **Save-First 원시 선저장**: 목표 간격(기본 1초) RGB 프레임을 JPEG(`static/snapshots/`)로 추출하고 `raw_telemetry_logs`에 즉시 커밋
3. **Gemma 3 4B 분석**: 미처리 프레임을 Ollama(`gemma3:4b`)로 추론하여 `ai_assessments` 및 `detection_events` 저장
4. **앱 실시간 푸시**: `POST /api/v1/missions/{id}/notify/assessments` 호출 → 접속 중인 안드로이드 앱에 WebSocket(`AI_MARKER_ALERT`, `ASSESSMENTS_IMPORTED`) 방송

### 2.1 폴더 구조
```text
<session_id>/                  # 예: 20261212T103000-custom01
├── map.json                   # 세션 메타데이터, 좌표계, session.h5 sha256 해시
└── session.h5                 # HDF5 바이너리 (RGB 프레임, 이동 궤적, 레이더/공간 점군)
```

### 2.2 필수 좌표계 및 단위 규칙 (반드시 준수)
* **좌표계 (`map_local`)**: 원점 `(0, 0, 0)` = 진입 지점, **X 앞(Forward) · Y 왼쪽(Left) · Z 위(Up)**
* **단위**: 길이 `m`, 각도 `rad` (`yaw_rad`는 +X에서 +Y 방향 반시계 `+`), 시간 `us` (`int64`, 세션 시작 기준)
* **서브맵 분리**: 오도메트리가 끊기거나 좌표 정합이 안 되는 구간은 반드시 `submap_id`를 증가(`0`, `1`, ...)시켜 분리해야 합니다.
* **출처 표시**: 공개 데이터셋이나 시험용 합성 데이터인 경우 `source.kind`를 `"public_dataset"` 또는 `synthetic: true`로 명시해야 합니다.

### 2.3 `map.json` 최소 필수 스키마 예시
```json
{
  "schema_version": "1.1.0",
  "session_id": "20261212T103000-custom01",
  "result_revision": 1,
  "status": "partial",
  "synthetic": false,
  "source": {
    "kind": "onboard_sensors",
    "name": "Custom Embedded Board (RPi + mmWave + USB Cam)",
    "device_note": "USB RGB Camera + TI IWR6843 mmWave + IMU"
  },
  "hdf5": {
    "path": "session.h5",
    "size_bytes": 1048576,
    "sha256": "<session.h5의 SHA-256 해시값>"
  },
  "coordinates": {
    "length_unit": "m",
    "angle_unit": "rad",
    "map_local": "X forward, Y left, Z up",
    "origin": "entry point (0, 0, 0)"
  },
  "time": {
    "unit": "us",
    "dtype": "int64",
    "basis": "session_start"
  }
}
```

### 2.4 가장 빠른 시험 방법: 이미지 폴더를 세션으로 자동 변환하기
별도로 `session.h5`를 직접 패킹하기 전에, 외부 임베디드 보드에서 찍은 사진 폴더(`.jpg`/`.png`)만 있다면 서버 기본 스크립트로 규격 세션을 바로 생성해 테스트할 수 있습니다.

```bash
cd server

# 1) 임베디드 보드에서 찍은 사진 폴더를 공식 세션(map.json + session.h5)으로 변환
python app/scripts/make_sample_fire_vision_session.py ./output_sessions --images ./my_board_photos

# 2) 서버 DB 적재 + Gemma 3 4B 분석 + 안드로이드 앱 실시간 WebSocket 푸시
python app/scripts/import_fire_vision_session.py ./output_sessions/<생성된_세션_폴더> \
  --mission 1 \
  --interval 1.0 \
  --server http://127.0.0.1:8000
```

> **주요 CLI 옵션**
> * `--save-only`: Gemma(Ollama)가 꺼져 있을 때 원본 프레임과 경로·점군만 선저장
> * `--skip-map`: 경로/레이더 점군 없이 RGB 프레임 분석만 수행
> * `--no-hash`: `session.h5` SHA-256 재계산 생략 (대용량 빠른 테스트용)
> * `--no-notify`: 서버가 꺼져 있을 때 웹소켓 푸시 생략

---

## 3. [방식 B] 외부 Python 프로그램에서 REST API & WebSocket 연동하기

외부 Python 클라이언트(관제 PC, 자동화 스크립트, ROS2 노드 등)에서 서버에 로그인하고 지도·AI 분석 결과를 읽거나 실시간 경보를 수신하는 방법입니다.

### 3.1 필수 패키지 설치
```bash
pip install requests websocket-client
```

### 3.2 Python REST API 연동 예제 (인증 → 작전/지도/분석 이력/세션 지도 조회)
```python
import requests

SERVER_URL = "http://127.0.0.1:8000"   # 같은 Wi-Fi 다른 PC면 http://<서버IP>:8000
TERMINAL_ID = "TAB-HQ-001"             # 시드 인가 단말: TAB-HQ-001, TAB-RESCUE-002
SERVICE_NUMBER = "FIRE-CMD-101"        # 시드 계정: FIRE-CMD-101 / FIRE-ADMIN-001 / FIRE-OP-201
PIN = "123456"

# 1. MDM 단말 인가 확인
chk = requests.get(
    f"{SERVER_URL}/api/v1/auth/terminal/check",
    headers={"X-Terminal-Id": TERMINAL_ID},
    timeout=5,
)
chk.raise_for_status()
print("단말 확인:", chk.json())

# 2. 3단계 보안 로그인 및 JWT 발급
login_res = requests.post(
    f"{SERVER_URL}/api/v1/auth/login",
    headers={"X-Terminal-Id": TERMINAL_ID},
    json={"service_number": SERVICE_NUMBER, "pin": PIN},
    timeout=5,
)
login_res.raise_for_status()
login_data = login_res.json()
token = login_data["access_token"]
auth_headers = {"Authorization": f"Bearer {token}"}
print("로그인 완료:", login_data["officer"]["full_name"], login_data["officer"]["role"])

# 3. 진행 중인 작전 조회
missions = requests.get(f"{SERVER_URL}/api/v1/missions/active", headers=auth_headers).json()
mission_id = missions[0]["mission_id"] if missions else 1

# 4. 지도 초기 상태(/map-state) & AI 분석 이력(/ai-assessments) 조회
map_state = requests.get(
    f"{SERVER_URL}/api/v1/missions/{mission_id}/map-state",
    headers=auth_headers,
).json()
assessments = requests.get(
    f"{SERVER_URL}/api/v1/missions/{mission_id}/ai-assessments?limit=50",
    headers=auth_headers,
).json()

print(f"활성 마커 수: {len(map_state.get('active_markers', []))}")
print(f"전체 분석 이력 수: {len(assessments)}")

# 5. 세션 지도(이동 경로 + 레이더 점군) 조회
session_maps = requests.get(
    f"{SERVER_URL}/api/v1/missions/{mission_id}/session-maps",
    headers=auth_headers,
).json()
if session_maps:
    map_id = session_maps[-1]["session_map_id"]
    detail = requests.get(
        f"{SERVER_URL}/api/v1/missions/{mission_id}/session-maps/{map_id}?max_points=20000&min_hits=2",
        headers=auth_headers,
    ).json()
    print(f"경로 길이: {detail['trajectory_length_m']:.1f}m / 레이더 격자: {detail['radar_points_returned']}개")
```

### 3.3 Python 실시간 WebSocket 수신 예제 (`"type"` 키 분기)
> **주의**: 메시지 구분 키는 `"event"`가 아니라 반드시 **`"type"`**을 사용해야 하며, 토큰이 없거나 만료되면 코드 `1008`로 연결이 종료됩니다.

```python
import json
import threading
import time
import websocket

WS_URL = f"ws://127.0.0.1:8000/ws/missions/1/dashboard?token={token}"

def on_open(ws):
    print("WebSocket 연결됨")
    # 20초마다 PING 텍스트를 전송해 연결 유지
    def keep_alive():
        while ws.sock and ws.sock.connected:
            ws.send("PING")
            time.sleep(20)
    threading.Thread(target=keep_alive, daemon=True).start()

def on_message(ws, message):
    if message == "PONG":
        return
    data = json.loads(message)
    msg_type = data.get("type")

    if msg_type == "CONNECTION_ESTABLISHED":
        print(f"[접속 완료] {data.get('officer')} ({data.get('role')})")

    elif msg_type == "AI_MARKER_ALERT":
        coord = data.get("coord") or {}
        print(
            f"[긴급 경보 #{data.get('assessment_id')}] {data.get('hazard_level')} | "
            f"{data.get('poi_type')} | 화면 위치 X:{coord.get('x')}, Y:{coord.get('y')} (2D 프레임 기준)"
        )
        print(f"  요약: {data.get('summary')}")
        print(f"  권고: {data.get('action_recommendation')}")

    elif msg_type == "ASSESSMENTS_IMPORTED":
        print(f"[새 분석 저장됨] {data.get('count')}건 -> /map-state 및 /ai-assessments 재조회 필요")

    elif msg_type == "LOCATION_UPDATE":
        # yaw, max_temperature는 null일 수 있으므로 기본값 강제 대입 금지
        print(f"[위치 이동] x={data.get('x')}, y={data.get('y')}, yaw={data.get('yaw')}")

ws = websocket.WebSocketApp(
    WS_URL,
    header={"X-Terminal-Id": TERMINAL_ID},
    on_open=on_open,
    on_message=on_message,
)
ws.run_forever()
```

---

## 4. 다른 임베디드 보드에서 실시간 무선(Wi-Fi/LTE) 전송이 필요할 때

현재 구조는 현장 통신 단절에 대비한 **SSD 사후/배치 반입(`import_fire_vision_session.py`)**이 기본입니다. 만약 Raspberry Pi·Jetson 등 다른 보드에서 **촬영 즉시 실시간으로 서버에 밀어 넣고 싶다면** 다음 두 가지 패턴 중 하나를 선택하면 됩니다.

1. **서버 무수정 방식 (네트워크 공유/SSH 자동 감시)**
   * 임베디드 보드가 1~5초 단위로 미니 세션 폴더(`map.json` + `session.h5`)를 생성해 서버 PC로 `scp` / `rsync` 전송합니다.
   * 서버 PC의 Python 감시 스크립트(`watchdog`)가 새 폴더를 감지하면 즉시 `import_fire_vision_session.py`를 실행해 DB 저장과 앱 WebSocket 푸시를 자동 완료합니다.
2. **직접 HTTP 업로드 확장 (서버 엔드포인트 1개 추가)**
   * 이미 DB에 등록된 엣지 인증 헤더(`X-Device-Id: EDGE-CAM-01`, `X-Device-Key: rescue-edge-secret-key-01`)를 그대로 사용해, 서버(`server/app/api/v1/endpoints/`)에 `POST /api/v1/missions/{id}/edge/frame` 엔드포인트를 추가합니다.
   * 엔드포인트 내부에서 이미지를 `static/snapshots/`에 저장한 뒤 기존 `fire_vision_importer`와 `POST /notify/assessments` 방송 함수를 그대로 호출하면 **안드로이드 앱 코드는 단 한 줄도 수정하지 않고** 실시간 연동됩니다.

---

## 5. 연동 시 자주 발생하는 실수 체크리스트

* **외부 기기 접속 불가**: 서버 실행 시 반드시 `uvicorn app.main:app --host 0.0.0.0 --port 8000`으로 실행하고 Windows 방화벽 8000 포트를 허용해야 합니다.
* **401 Unauthorized**: `login` 응답의 `access_token` 유효시간은 기본 `43200초(12시간)`이며, `Authorization: Bearer <token>` 헤더 형식을 지켜야 합니다.
* **좌표 단위 혼동 금지**:
  * `/map-state` · `/ai-assessments`의 `coord` / `coord_x, coord_y`는 **2D 카메라 프레임 픽셀 좌표**입니다(`m` 단위로 표기 금지).
  * 실제 미터(`m`) 단위 이동 경로와 레이더 점군은 **`/api/v1/missions/{id}/session-maps/{session_map_id}`**에서만 가져옵니다.
* **알림 푸시 API 인증**: `POST /api/v1/missions/{id}/notify/assessments`는 공무원 JWT가 아닌 엣지 헤더(`X-Device-Id`, `X-Device-Key`)로 인증합니다.
