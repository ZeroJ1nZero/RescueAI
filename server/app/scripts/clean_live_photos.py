"""
시연용: 실시간 촬영에서 서버에 저장된 사진(.jpg)과 거리 파일(.npy)을 일정 간격으로 삭제

지우는 것:  --mission 작전의 고정 장치(pose_backend=static) 세션 중 --since 이후 시작한 세션의 파일, --keep-min 분보다 오래된 것
남기는 것:  최근 --keep-min 분의 사진, 이전 날짜·이동 촬영 세션의 자료, DB의 마커·레이더·위치 기록
미분석 사진을 지우면 그 기록은 처리됨으로 바꿉니다 (없는 사진을 분석하려고 하지 않게).

사용 (server/ 폴더):
  python app/scripts/clean_live_photos.py --since 2026-12-23 --dry-run      # 지울 대상만 세기
  python app/scripts/clean_live_photos.py --since 2026-12-23 --every-min 10  # 10분마다 반복 (Ctrl+C로 끝냄)
"""
import argparse
import sys
import time
from datetime import datetime, timezone
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[2]))

from app.core.config import settings  # noqa: E402
from app.core.database import SessionLocal, engine  # noqa: E402
from app.models.live_map import LiveFrame, LiveSession  # noqa: E402
from app.models.raw_telemetry import RawTelemetryLog  # noqa: E402


def clean(mission: int, since_utc: datetime, keep_min: float, dry_run: bool) -> str:
    snapshots, live_root = Path("static/snapshots").resolve(), Path(settings.LIVE_DATA_DIR).resolve()
    limit_ms = (time.time() - keep_min * 60) * 1000
    files = size = skipped = 0
    sessions = set()
    db = SessionLocal()
    try:
        rows = db.query(LiveFrame, RawTelemetryLog, LiveSession).join(
            RawTelemetryLog, RawTelemetryLog.log_id == LiveFrame.log_id).join(
            LiveSession, LiveSession.live_session_id == LiveFrame.live_session_id).filter(
            LiveSession.mission_id == mission, LiveSession.pose_backend == "static",
            LiveSession.started_at >= since_utc, LiveFrame.timestamp < limit_ms).all()
        for frame, raw, s in rows:
            targets = []
            if raw.snapshot_path:
                p = (Path("static") / raw.snapshot_path).resolve()
                if p.parent == snapshots and p.name.startswith(f"live_m{mission}_s{s.live_session_id}_"):
                    targets.append(p)
                else:
                    skipped += 1
            if frame.points_path:
                p = Path(frame.points_path).resolve()
                if p.parent == live_root / s.session_key and p.suffix == ".npy":
                    targets.append(p)
                else:
                    skipped += 1
            gone = True
            for p in targets:
                if not p.is_file():
                    continue
                n = p.stat().st_size
                if not dry_run:
                    try:
                        p.unlink()
                    except OSError:  # 지금 분석 중인 파일: 다음 번에
                        gone = False
                        continue
                files, size = files + 1, size + n
                sessions.add(s.live_session_id)
            if gone and not dry_run and not raw.is_processed:
                raw.is_processed, raw.processed_at = True, datetime.utcnow()
        db.commit()
    finally:
        db.close()
    return (f"{datetime.now():%H:%M:%S} {'지울 대상' if dry_run else '삭제'} {files}개 {size / 1e6:.1f} MB, "
            f"세션 {sorted(sessions)}, 범위 밖이라 건너뜀 {skipped}")


if __name__ == "__main__":
    ap = argparse.ArgumentParser()
    ap.add_argument("--mission", type=int, default=1)
    ap.add_argument("--since", required=True, help="이 날짜(노트북 시각, YYYY-MM-DD) 이후 시작한 세션만")
    ap.add_argument("--keep-min", type=float, default=10.0)
    ap.add_argument("--every-min", type=float, default=0.0, help="0이면 한 번만")
    ap.add_argument("--dry-run", action="store_true")
    a = ap.parse_args()
    engine.echo = False
    since = datetime.strptime(a.since, "%Y-%m-%d").astimezone(timezone.utc).replace(tzinfo=None)
    while True:
        try:
            print(clean(a.mission, since, a.keep_min, a.dry_run), flush=True)
        except Exception as e:  # DB가 잠깐 끊겨도 다음 번에 계속
            print(f"{datetime.now():%H:%M:%S} 실패, 다음에 다시: {e}", flush=True)
            if not a.every_min:
                sys.exit(1)
        if not a.every_min or a.dry_run:
            break
        time.sleep(a.every_min * 60)
