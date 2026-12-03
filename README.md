# 🚒 연암소방대 - 영상 객체 분석 및 실내 공간지도 기반 소방 관제 시스템

> 화재·재난 현장에서 수집한 영상 프레임과 센서 데이터를 구조화해 실내 공간지도 위에 시각화하고 작전 의사결정을 지원합니다.

## 저장소 구조

저장소 하나, `main` 브랜치 하나에 **파트별 폴더 3개**를 둡니다 (`android/`는 안드로이드 담당자가 추가 예정). 각 폴더는 독립된 프로젝트입니다.

```text
RescueAI/
  server/    서버 — FastAPI · MariaDB · Gemma 3 4B 분석 · SSD 세션 가져오기      → server/README.md
  edge/      임베디드 — Jetson Orin · Orbbec Gemini 2 · 녹화와 세션 추출 (fire_vision) → edge/fire_vision/README.md
  android/   안드로이드 관제 앱 (담당자가 추가 예정) — Android Studio로 android/ 폴더를 연다
  docs/      파트 사이의 공용 규격
    api_specification.md        서버 → 안드로이드 (REST · WebSocket)
    contracts/ssd_session/      임베디드 → 서버 (SSD 세션 폴더 규격 · 검사기 · 샘플 세션)
```

```text
[edge]  공간 수집 → SSD 세션 폴더(session.h5 + map.json) ──(SSD)──▶ [server]  가져오기 · 분석 · 저장 ──(REST/WebSocket)──▶ [android]  조회·표시
                     규격: docs/contracts/ssd_session/                      규격: docs/api_specification.md
```

## 파트 규칙

1. **폴더 간 코드 import 금지.** 각 폴더는 자기 코드·의존성·가상환경만 사용합니다 (`server/.venv`, `edge/fire_vision/.venv`, Gradle). `.gitignore`도 폴더마다 따로 둡니다 (`android/.gitignore` 포함).
2. **파트 사이는 `docs/`의 공용 규격으로만 맞춥니다.** 다른 파트의 코드를 받지 않아도 규격·검사기·샘플로 혼자 확인하고 구현할 수 있습니다.
   - 임베디드: 자기 출력 검사 → `python ../../docs/contracts/ssd_session/check_session.py <세션 폴더>`
   - 서버: Jetson 없이 시험 → `python app/scripts/import_fire_vision_session.py ../docs/contracts/ssd_session/sample --mission 1`
   - 안드로이드: 서버 코드 없이 `docs/api_specification.md`(5·6·9장)만 보고 개발
3. **브랜치는 파트별로 (`server` · `embedded` · `android`), 각 브랜치는 자기 폴더만 수정하고 `main`으로 머지합니다.** 규격(`docs/`)을 바꿀 때는 관련 파트 담당자 모두에게 알립니다.

## 팀원 구성

| 이름 | 담당 파트 | 주요 역할 | 폴더 |
| :--- | :--- | :--- | :--- |
| **공진영** | Infra & Cloud | 인프라 아키텍처 설계, 서버 파이프라인 구축 | `server/` |
| **신경준** | Data Engineering | 데이터 엔지니어링, 임베디드 세션 인계 | `edge/`, `docs/contracts/` |
| **정세빈** | Frontend & UI | 앱 프론트엔드 디자인, 공간지도 UI 설계 | `android/` |
| **이세이** | Frontend & UI | 앱 프론트엔드 연동, 관제 인터페이스 구현 | `android/` |
