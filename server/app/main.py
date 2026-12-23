import os
from pathlib import Path
from fastapi import FastAPI
from fastapi.responses import HTMLResponse
from fastapi.middleware.cors import CORSMiddleware
from fastapi.staticfiles import StaticFiles
from app.core.config import settings
from app.api.v1.api import api_router
from app.api.v1.endpoints import websocket

# 3D 맵 파일 및 스냅샷 저장 디렉토리 자동 생성
os.makedirs("static/maps", exist_ok=True)
os.makedirs("static/snapshots", exist_ok=True)

app = FastAPI(
    title="연암소방대 (Yeonam Fire Brigade) 관제 백엔드 API",
    description="영상 객체 분석 기반 실내 공간지도 관제 시스템 백엔드 API",
    version="1.0.0",
    docs_url="/docs",
    redoc_url="/redoc"
)

@app.on_event("startup")
async def _start_live_analyzer():
    """실시간 스냅샷 Gemma 분석 작업자 (GEMMA_API_URL 없으면 원본만 저장)"""
    from app.services.live_map import live_analyzer
    live_analyzer.start()


@app.on_event("shutdown")
async def _stop_live_analyzer():
    from app.services.live_map import live_analyzer
    await live_analyzer.stop()


# CORS 설정 (현장 안드로이드 태블릿 및 로컬 통제망 허용)
app.add_middleware(
    CORSMiddleware,
    allow_origins=["*"],
    allow_credentials=True,
    allow_methods=["*"],
    allow_headers=["*"],
)

# 정적 파일 서빙 (.glb 3D 맵 파일, 현장 스냅샷)
app.mount("/static", StaticFiles(directory="static"), name="static")

# API v1 라우터 등록 (REST API: /api/v1/...)
app.include_router(api_router)
# 실시간 관제 WebSocket 라우터 등록 (/ws/missions/{mission_id}/dashboard)
app.include_router(websocket.router)


@app.get("/", tags=["시스템 상태"])
def root():
    return {
        "system": "연암소방대 관제 백엔드 시스템",
        "status": "OPERATIONAL",
        "environment": settings.ENVIRONMENT,
        "security_level": "GOVERNMENT_TACTICAL"
    }


_PREVIEW_HTML = Path(__file__).parent / "preview" / "session_map.html"


@app.get("/preview/session-map", response_class=HTMLResponse, tags=["웹 미리보기"],
         summary="세션 지도 웹 미리보기 (경로·레이더 점군)")
def session_map_preview():
    """데이터 없이 화면만 돌려줌. 페이지에서 로그인한 뒤 /api/v1/missions/{id}/session-maps를 호출해 그림."""
    return HTMLResponse(_PREVIEW_HTML.read_text(encoding="utf-8"))


@app.get("/health", tags=["시스템 상태"])
def health_check():
    return {"status": "healthy"}
