import os
from pydantic_settings import BaseSettings, SettingsConfigDict


class Settings(BaseSettings):
    # MariaDB 설정
    DB_HOST: str = "localhost"
    DB_PORT: int = 3306
    DB_USER: str = "root"
    DB_PASSWORD: str = "rootpassword"
    DB_NAME: str = "rescue_ai"

    # JWT 및 보안 설정
    SECRET_KEY: str = "change-this-to-a-super-secret-key-in-production-123456789"
    ALGORITHM: str = "HS256"
    ACCESS_TOKEN_EXPIRE_MINUTES: int = 720  # 12시간

    ENVIRONMENT: str = "development"
    LOG_LEVEL: str = "INFO"

    # Gemma 3 4B (Ollama /api/generate 호환). 비어 있으면 실시간 스냅샷은 원본만 저장(Save-First)
    GEMMA_API_URL: str = ""
    GEMMA_MODEL_NAME: str = "gemma3:4b"

    # 실시간 공간지도
    LIVE_DATA_DIR: str = "data/live"            # 스냅샷 깊이 점(.npy) 저장 위치 (공개 /static 밖)
    LIVE_FLOOR_HINT_DZ_M: float = 2.0           # 층 기준 높이에서 이만큼 벗어나면 "층이 바뀐 것 같습니다" 알림
    LIVE_FLOOR_HINT_MIN_POINTS: int = 5         # 연속으로 벗어난 경로 점 수 (순간 튐 무시)
    LIVE_LOST_AFTER_S: float = 1.0              # 위치 추정 실패가 이 시간 이상 이어지면 TRACKING_STATE lost 방송
    LIVE_GEMMA_KEEP_ALIVE: str = "30m"          # 실시간 세션 중 Gemma 모델을 GPU에 상주시키는 시간 (Ollama keep_alive)
    LIVE_ANALYZE_MAX_AGE_S: float = 15.0        # 이보다 오래 기다린 실시간 스냅샷은 메우기로 넘김 (원본은 남음)
    LIVE_BACKFILL: bool = True                  # 실시간 대기가 없을 때 미분석 스냅샷을 새 것부터 분석 (통신 끊김 동안 쌓인 것 포함)
    LIVE_RADAR_MERGE_M: float = 1.0              # 레이더 감지가 직전 레이더 마커에서 이 거리 안이면 같은 마커로 갱신
    LIVE_RADAR_MERGE_S: float = 3.0              # ... 그리고 직전 감지에서 이 시간 안일 때 (그보다 쉬면 새 마커)
    LIVE_RADAR_NOTIFY_S: float = 1.0             # 같은 레이더 마커 갱신을 앱에 다시 알리는 최소 간격 (새 마커는 즉시)
    LIVE_RADAR_SHOW_S: float = 8.0               # 고정 장치 세션: 마지막 감지 뒤 이 시간이 지난 레이더 마커는 지도에서 숨김 (기록은 남음)
    LIVE_SEEN_SHOW_S: float = 30.0               # 고정 장치 세션: 카메라에 이 시간 동안 다시 안 보인 마커는 stale (앱 '최신만'에서 숨김)
    LIVE_RESOLVE_RADIUS_M: float = 1.5           # 구조 완료: 이 거리 안의 같은 종류 마커를 함께 숨김
    LIVE_RESOLVE_QUIET_S: float = 30.0           # 구조 완료 뒤 이 시간 동안 같은 자리의 새 감지도 숨김 (바로 다시 뜨지 않게)
    LIVE_BACKFILL_WINDOW_S: float = 600.0       # 마지막 수신이 이 시간 안인 세션만 메우기 (예전 시험 세션까지 분석하지 않게)

    @property
    def database_url(self) -> str:
        """SQLAlchemy MariaDB/MySQL PyMySQL 연결 URL 생성"""
        return f"mysql+pymysql://{self.DB_USER}:{self.DB_PASSWORD}@{self.DB_HOST}:{self.DB_PORT}/{self.DB_NAME}?charset=utf8mb4"

    model_config = SettingsConfigDict(
        env_file=".env",
        env_file_encoding="utf-8",
        extra="ignore"
    )


settings = Settings()
