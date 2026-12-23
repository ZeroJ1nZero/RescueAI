"""
실시간 공간지도 서비스 — 송신 측(PC/보드) 자료 받기, 외곽선 정렬, 층, 위치 추정 끊김, Gemma 마커 위치

  [송신 측] POST /live/sessions → /poses (경로, 수 Hz) → /frames (스냅샷 + 깊이 점, 약 1초) → /end
            /radar (레이더 움직임 감지, 감지할 때마다 최대 초당 4건)
  [서버]    경로: 세션 원본 좌표 저장 → 정렬이 있으면 위경도로 바꿔 LIVE_POSE 방송
            스냅샷: Save-First 저장 → LiveAnalyzer가 최신 것부터 Gemma 분석 → screen_box 깊이로 마커 위치(m) → AI_MARKER_ALERT
            레이더: Save-First 저장 → 가까운 곳에서 이어지는 감지는 한 마커로 묶음 → AI_MARKER_ALERT (source=radar, 즉시)
  [앱]      PUT /live/building, POST /live/sessions/{id}/alignment, POST /live/sessions/{id}/floor, GET /live

좌표 (세션 원본 좌표): submap 원점 = 그 submap 위치 추정을 시작한 카메라 위치, X 앞·Y 왼쪽·Z 위, m.
정렬: 현장책임자가 외곽선 위에 찍은 진입점(위경도)과 진입 방향(+X 방위, 진북 기준 시계 방향).
"""
from __future__ import annotations

import asyncio
import base64
import binascii
import io
import logging
import math
import threading
import time
import zlib
from dataclasses import dataclass, field
from datetime import datetime, timedelta
from pathlib import Path
from typing import Any, Dict, Iterable, List, Optional, Tuple

import numpy as np
from PIL import Image
from sqlalchemy import func
from sqlalchemy.orm import Session

from app.core.config import settings
from app.core.database import SessionLocal
from app.models.ai_assessment import AIAssessment, HazardLevel, POIType
from app.models.detection import DetectionEvent, EventType
from app.models.live_map import (
    LiveAlignment,
    LiveFloorEvent,
    LiveFrame,
    LiveRadarDetection,
    LiveSession,
    LiveTrajectoryPoint,
    MissionBuildingOutline,
)
from app.models.mission import Mission
from app.models.raw_telemetry import RawTelemetryLog
from app.schemas.telemetry import DetectedObjectItem, RawTelemetryIngest
from app.services import fire_vision_importer as fvi
from app.services.ai_assessor import ai_assessor
from app.services.markers import RADAR_ANALYZER, marker_message
from app.services.mission_manager import mission_manager

log = logging.getLogger("live_map")

SOURCE_FORMAT = "rescueai-live/1"
RADAR_SOURCE_FORMAT = "rescueai-live-radar/1"
SNAPSHOT_DIR = Path("static/snapshots")
EARTH_RADIUS_M = 6378137.0
TRACKED = "tracked"


# ----------------------------------------------------------------------------
# 좌표 변환 (세션 → 외곽선 위경도)
# ----------------------------------------------------------------------------
def to_geo(x: float, y: float, al: LiveAlignment) -> Tuple[float, float]:
    """submap 좌표 (x 앞, y 왼쪽) → (위도, 경도). 지역 평면 근사 (건물 규모에서 오차 무시 가능)"""
    h = math.radians(al.heading_deg)
    east = x * math.sin(h) - y * math.cos(h)
    north = x * math.cos(h) + y * math.sin(h)
    lat = al.entry_latitude + math.degrees(north / EARTH_RADIUS_M)
    lon = al.entry_longitude + math.degrees(east / (EARTH_RADIUS_M * math.cos(math.radians(al.entry_latitude))))
    return lat, lon


def geo_of(x: float, y: float, yaw_rad: Optional[float], al: Optional[LiveAlignment]) -> Optional[Dict[str, float]]:
    if al is None:
        return None
    lat, lon = to_geo(x, y, al)
    out = {"lat": round(lat, 8), "lon": round(lon, 8)}
    if yaw_rad is not None:
        # yaw는 +X에서 반시계 +, 방위는 진북에서 시계 + → 빼기
        out["heading_deg"] = round((al.heading_deg - math.degrees(yaw_rad)) % 360.0, 2)
    return out


def latest_alignments(db: Session, session_ids: Iterable[int]) -> Dict[Tuple[int, int], LiveAlignment]:
    """(live_session_id, submap_id) → 마지막 정렬"""
    ids = list(session_ids)
    if not ids:
        return {}
    out: Dict[Tuple[int, int], LiveAlignment] = {}
    for a in db.query(LiveAlignment).filter(LiveAlignment.live_session_id.in_(ids)).order_by(
            LiveAlignment.alignment_id.asc()).all():
        out[(a.live_session_id, a.submap_id)] = a
    return out


def alignment_dict(a: LiveAlignment) -> Dict[str, Any]:
    return {"alignment_id": a.alignment_id, "submap_id": a.submap_id, "entry_latitude": a.entry_latitude,
            "entry_longitude": a.entry_longitude, "heading_deg": a.heading_deg, "floor": a.floor,
            "anchor": a.anchor, "anchor_seq": a.anchor_seq, "input": {"latitude": a.input_latitude,
            "longitude": a.input_longitude, "heading_deg": a.input_heading_deg},
            "created_at": a.created_at.isoformat() + "Z"}


def point_dict(p: LiveTrajectoryPoint, al: Optional[LiveAlignment]) -> Dict[str, Any]:
    return {"live_session_id": p.live_session_id, "seq": p.seq, "submap_id": p.submap_id, "floor": p.floor,
            "time_us": p.time_us, "timestamp": p.timestamp,
            "x": round(p.x, 4), "y": round(p.y, 4), "z": round(p.z, 4), "yaw_rad": round(p.yaw_rad, 5),
            "geo": geo_of(p.x, p.y, p.yaw_rad, al)}


def needs_alignment(db: Session, s: LiveSession) -> bool:
    if s.current_submap_id is None:
        return False  # 아직 위치가 없음 (찍을 원점이 없음)
    return db.query(LiveAlignment.alignment_id).filter(
        LiveAlignment.live_session_id == s.live_session_id,
        LiveAlignment.submap_id == s.current_submap_id).first() is None


def session_dict(db: Session, s: LiveSession, aligns: Optional[Dict[Tuple[int, int], LiveAlignment]] = None) -> Dict[str, Any]:
    if aligns is None:
        aligns = latest_alignments(db, [s.live_session_id])
    mine = [alignment_dict(a) for (sid, _), a in sorted(aligns.items()) if sid == s.live_session_id]
    return {
        "live_session_id": s.live_session_id, "mission_id": s.mission_id, "session_key": s.session_key,
        "device_id": s.device_id, "status": s.status, "pose_backend": s.pose_backend,
        "tracking_state": s.tracking_state, "tracking_reason": s.tracking_reason,
        "current_submap_id": s.current_submap_id, "current_floor": s.current_floor,
        "needs_alignment": s.current_submap_id is not None and (s.live_session_id, s.current_submap_id) not in aligns,
        "trajectory_count": s.trajectory_count, "alignments": mine,
        "frame_count": db.query(func.count(LiveFrame.log_id)).filter(
            LiveFrame.live_session_id == s.live_session_id).scalar(),
        "frames_analyzed": db.query(func.count(LiveFrame.log_id)).join(
            RawTelemetryLog, RawTelemetryLog.log_id == LiveFrame.log_id).filter(
            LiveFrame.live_session_id == s.live_session_id, RawTelemetryLog.is_processed.is_(True)).scalar(),
        "started_at": s.started_at.isoformat() + "Z",
        "ended_at": s.ended_at.isoformat() + "Z" if s.ended_at else None,
        "last_seen_at": s.last_seen_at.isoformat() + "Z" if s.last_seen_at else None,
    }


def building_dict(b: Optional[MissionBuildingOutline]) -> Optional[Dict[str, Any]]:
    if b is None:
        return None
    return {"source": b.source, "source_ref": b.source_ref, "name": b.name, "outline": b.outline,
            "floors_above": b.floors_above, "floors_below": b.floors_below,
            "floors": floor_list(b.floors_above, b.floors_below),
            "updated_at": b.updated_at.isoformat() + "Z"}


def floor_list(above: int, below: int) -> List[int]:
    """지하 B2,B1 → -2,-1 / 지상 1F.. → 1.. (0층 없음)"""
    return [-i for i in range(below, 0, -1)] + list(range(1, above + 1))


def validate_floor(floor: int) -> None:
    if floor == 0 or not -20 <= floor <= 200:
        raise ValueError("floor는 0이 아닌 정수입니다 (지상 1, 2, ... / 지하 -1, -2, ...)")


# ----------------------------------------------------------------------------
# 실행 중 상태 (프로세스 메모리) — 위치 끊김 판정·층 알림의 연속 카운터
# ----------------------------------------------------------------------------
@dataclass
class _Runtime:
    bad_since_us: Optional[int] = None   # 연속 실패 시작 시각
    lost_announced: bool = False
    off_floor_count: int = 0
    last_time_us: Optional[int] = None   # 마지막으로 처리한 자세 시각 (송신 측 재전송 중복 거르기)
    radar_last_time_us: Optional[int] = None  # 마지막으로 처리한 레이더 감지 시각 (재전송 중복 거르기)
    radar_markers: List[Dict[str, Any]] = field(default_factory=list)  # 지금 묶고 있는 레이더 마커들 {assessment_id, timestamp, x, y, submap_id, frame, floor}
    radar_notified: Dict[int, int] = field(default_factory=dict)  # assessment_id → 마지막으로 앱에 알린 감지 시각 (ms)


_runtime: Dict[int, _Runtime] = {}


def _rt(session_id: int) -> _Runtime:
    return _runtime.setdefault(session_id, _Runtime())


# ----------------------------------------------------------------------------
# 송신 측 → 서버
# ----------------------------------------------------------------------------
def open_session(db: Session, mission: Mission, device_id: str, session_key: str,
                 pose_backend: Optional[str], session_start_ms: Optional[int], info: Dict[str, Any]) -> Tuple[LiveSession, bool]:
    s = db.query(LiveSession).filter(LiveSession.session_key == session_key).first()
    if s is not None:
        if s.mission_id != mission.mission_id:
            raise PermissionError(f"이 세션은 이미 작전 #{s.mission_id}에 등록되어 있습니다")
        return s, False
    # 같은 장비의 이전 ACTIVE 세션은 끝난 것으로 처리 (송신 측이 비정상 종료한 경우)
    for old in db.query(LiveSession).filter(LiveSession.mission_id == mission.mission_id,
                                            LiveSession.device_id == device_id,
                                            LiveSession.status == "ACTIVE").all():
        old.status = "ENDED"
        old.ended_at = datetime.utcnow()
    # 층은 같은 작전의 직전 세션 층을 이어받음 (없으면 1층)
    prev = db.query(LiveSession).filter(LiveSession.mission_id == mission.mission_id).order_by(
        LiveSession.live_session_id.desc()).first()
    s = LiveSession(mission_id=mission.mission_id, device_id=device_id, session_key=session_key,
                    pose_backend=pose_backend, session_start_ms=session_start_ms, status="ACTIVE",
                    tracking_state="initializing", current_floor=prev.current_floor if prev else 1,
                    info=info, last_seen_at=datetime.utcnow())
    db.add(s)
    db.commit()
    db.refresh(s)
    return s, True


@dataclass
class PoseIn:
    time_us: int
    timestamp: int
    status: str
    reason: Optional[str]
    submap_id: Optional[int]
    x: Optional[float]
    y: Optional[float]
    z: Optional[float]
    yaw_rad: Optional[float]


def ingest_poses(db: Session, s: LiveSession, poses: List[PoseIn]) -> Tuple[List[Dict[str, Any]], int]:
    """경로 저장 + 방송할 메시지 목록, 중복으로 건너뛴 자세 수 (DB 커밋까지 끝낸 뒤 방송)

    송신 측은 디스크 버퍼의 자세를 시간 순서대로 보내고, 서버 응답을 못 받으면 같은 묶음을 다시 보냅니다.
    이미 처리한 시각 이하의 자세는 건너뛰어 경로 점이 두 번 쌓이지 않게 합니다.
    """
    rt = _rt(s.live_session_id)
    if rt.last_time_us is None:  # 서버 재시작 후: 저장된 마지막 경로 점 시각부터
        rt.last_time_us = db.query(func.max(LiveTrajectoryPoint.time_us)).filter(
            LiveTrajectoryPoint.live_session_id == s.live_session_id).scalar()
    messages: List[Dict[str, Any]] = []
    new_points: List[LiveTrajectoryPoint] = []
    aligns = latest_alignments(db, [s.live_session_id])
    lost_after_us = int(settings.LIVE_LOST_AFTER_S * 1e6)
    dz_limit = settings.LIVE_FLOOR_HINT_DZ_M
    duplicates = 0

    for p in sorted(poses, key=lambda q: q.time_us):
        if rt.last_time_us is not None and p.time_us <= rt.last_time_us:
            duplicates += 1
            continue
        rt.last_time_us = p.time_us
        if p.status == TRACKED:
            submap_changed = s.current_submap_id is not None and p.submap_id != s.current_submap_id
            was_lost = s.tracking_state != TRACKED
            if s.current_submap_id is None or submap_changed:
                s.current_submap_id = p.submap_id
                s.floor_baseline_z, s.floor_baseline_submap, s.floor_hint_sent = p.z, p.submap_id, False
                rt.off_floor_count = 0
            s.tracking_state, s.tracking_reason = TRACKED, None
            if was_lost or submap_changed:
                aligned = (s.live_session_id, p.submap_id) in aligns
                messages.append({
                    "type": "TRACKING_STATE", "mission_id": s.mission_id, "live_session_id": s.live_session_id,
                    "state": TRACKED, "reason": None, "submap_id": p.submap_id, "submap_changed": submap_changed,
                    "needs_alignment": not aligned, "current_floor": s.current_floor,
                    "message": ("위치 추정이 다시 시작되었습니다. 대원의 현재 위치와 방향을 외곽선 위에 다시 찍어 주세요."
                                if not aligned and (submap_changed or rt.lost_announced) else
                                "위치 추정 중입니다. 외곽선 위에 진입 지점·방향·층을 찍어 주세요." if not aligned else
                                "위치 추정이 이어졌습니다."),
                })
            rt.bad_since_us, rt.lost_announced = None, False
            pt = LiveTrajectoryPoint(live_session_id=s.live_session_id, seq=s.trajectory_count,
                                     submap_id=p.submap_id, floor=s.current_floor, time_us=p.time_us,
                                     timestamp=p.timestamp, x=p.x, y=p.y, z=p.z, yaw_rad=p.yaw_rad)
            s.trajectory_count += 1
            db.add(pt)
            new_points.append(pt)
            # 높이 변화 → 층 전환 의심 (보조 알림, 층은 바꾸지 않음)
            if s.floor_baseline_z is not None and s.floor_baseline_submap == p.submap_id:
                dz = p.z - s.floor_baseline_z
                rt.off_floor_count = rt.off_floor_count + 1 if abs(dz) >= dz_limit else 0
                if rt.off_floor_count >= settings.LIVE_FLOOR_HINT_MIN_POINTS and not s.floor_hint_sent:
                    s.floor_hint_sent = True
                    messages.append({
                        "type": "FLOOR_CHANGE_SUSPECTED", "mission_id": s.mission_id,
                        "live_session_id": s.live_session_id, "current_floor": s.current_floor,
                        "direction": "up" if dz > 0 else "down", "dz_m": round(dz, 2),
                        "suggested_floor": _step_floor(s.current_floor, 1 if dz > 0 else -1),
                        "message": f"높이가 {abs(dz):.1f} m {'올라' if dz > 0 else '내려'}갔습니다. 층이 바뀐 것 같습니다 — 무전으로 확인 후 층을 바꿔 주세요.",
                    })
        else:
            if rt.bad_since_us is None:
                rt.bad_since_us = p.time_us
            if s.tracking_state == TRACKED and p.status != "disabled":
                s.tracking_reason = p.reason
            if not rt.lost_announced and p.time_us - rt.bad_since_us >= lost_after_us and s.tracking_state != "lost":
                had_position = s.current_submap_id is not None
                s.tracking_state, s.tracking_reason = "lost", p.reason or p.status
                rt.lost_announced = True
                messages.append({
                    "type": "TRACKING_STATE", "mission_id": s.mission_id, "live_session_id": s.live_session_id,
                    "state": "lost", "reason": s.tracking_reason, "submap_id": s.current_submap_id,
                    "submap_changed": False, "needs_alignment": had_position, "current_floor": s.current_floor,
                    "message": ("위치 추정이 끊겼습니다. 다시 이어지면 대원의 현재 위치·방향을 외곽선 위에 다시 찍어야 합니다."
                                if had_position else
                                "위치 추정을 시작하지 못하고 있습니다. 카메라를 벽·물체가 보이게 천천히 움직여 주세요."),
                })
    s.last_seen_at = datetime.utcnow()
    db.commit()
    if new_points:
        messages.insert(0, {
            "type": "LIVE_POSE", "mission_id": s.mission_id, "live_session_id": s.live_session_id,
            "tracking_state": s.tracking_state, "current_floor": s.current_floor,
            "points": [point_dict(pt, aligns.get((s.live_session_id, pt.submap_id))) for pt in new_points],
        })
    return messages, duplicates


def _step_floor(floor: int, step: int) -> int:
    f = floor + step
    return f + step if f == 0 else f


def _decode_points(blob: Dict[str, Any]) -> np.ndarray:
    shape = blob.get("shape")
    if blob.get("dtype") != "float16" or blob.get("encoding") != "zlib+base64":
        raise ValueError("points는 dtype=float16, encoding=zlib+base64만 지원합니다")
    if not (isinstance(shape, list) and len(shape) == 3 and shape[2] == 3 and all(isinstance(v, int) and v > 0 for v in shape)):
        raise ValueError("points.shape는 [행, 열, 3]입니다")
    if shape[0] * shape[1] > 400_000:
        raise ValueError("points가 너무 큽니다")
    try:
        raw = zlib.decompress(base64.b64decode(blob["data"], validate=True))
    except (binascii.Error, zlib.error, KeyError) as e:
        raise ValueError(f"points 해석 실패: {e}") from e
    arr = np.frombuffer(raw, dtype="<f2")
    if arr.size != shape[0] * shape[1] * 3:
        raise ValueError("points 크기가 shape와 다릅니다")
    return arr.reshape(shape)


def _rigid(m: Any) -> np.ndarray:
    a = np.asarray(m, dtype=float)
    if a.shape != (4, 4) or not np.isfinite(a).all() or not np.allclose(a[3], [0, 0, 0, 1], atol=1e-6):
        raise ValueError("T_map_from_depth는 4x4 강체 변환이어야 합니다")
    r = a[:3, :3]
    if not np.allclose(r @ r.T, np.eye(3), atol=1e-3):
        raise ValueError("T_map_from_depth 회전 행렬이 올바르지 않습니다")
    return a


def ingest_frame(db: Session, s: LiveSession, frame_index: int, time_us: int, timestamp: int,
                 jpeg_b64: str, pose: Optional[Dict[str, Any]], points: Optional[Dict[str, Any]],
                 points_stride: Optional[int]) -> Tuple[RawTelemetryLog, bool]:
    """Save-First: JPEG·깊이 점 파일 → raw_telemetry_logs + live_frames 커밋 (분석은 나중)

    (원본 행, 새로 저장했는지). 같은 세션·frame_index를 다시 받으면(송신 측 재전송) 기존 행을 돌려줍니다.
    """
    dup = db.query(LiveFrame).filter(LiveFrame.live_session_id == s.live_session_id,
                                     LiveFrame.frame_index == frame_index).first()
    if dup is not None:
        return db.get(RawTelemetryLog, dup.log_id), False
    try:
        jpeg = base64.b64decode(jpeg_b64, validate=True)
        img = Image.open(io.BytesIO(jpeg))
        img.verify()
        width, height = Image.open(io.BytesIO(jpeg)).size
    except Exception as e:
        raise ValueError(f"JPEG 해석 실패: {e}") from e
    T = None
    submap_id = None
    if pose is not None:
        T = _rigid(pose.get("T_map_from_depth"))
        submap_id = int(pose["submap_id"])
    pts = _decode_points(points) if points is not None else None
    if pts is not None:
        if not points_stride or points_stride < 1:
            raise ValueError("points가 있으면 points_stride가 필요합니다")
        if pts.shape[0] != math.ceil(height / points_stride) or pts.shape[1] != math.ceil(width / points_stride):
            raise ValueError("points 격자 크기가 스냅샷 크기/points_stride와 다릅니다")

    SNAPSHOT_DIR.mkdir(parents=True, exist_ok=True)
    name = f"live_m{s.mission_id}_s{s.live_session_id}_{frame_index:07d}"
    (SNAPSHOT_DIR / f"{name}.jpg").write_bytes(jpeg)
    points_path = None
    if pts is not None:
        d = Path(settings.LIVE_DATA_DIR) / s.session_key
        d.mkdir(parents=True, exist_ok=True)
        np.save(d / f"{name}.npy", pts)
        points_path = str(d / f"{name}.npy")
    payload = {
        "source_format": SOURCE_FORMAT, "session_key": s.session_key, "live_session_id": s.live_session_id,
        "frame_index": frame_index, "frame_id": frame_index, "time_us": time_us, "timestamp": timestamp,
        "width": width, "height": height, "floor": s.current_floor,
        "pose": {"submap_id": submap_id, "T_map_from_depth": T.tolist() if T is not None else None},
        "points": {"path": points_path, "stride": points_stride, "shape": list(pts.shape) if pts is not None else None},
    }
    raw = RawTelemetryLog(mission_id=s.mission_id, device_id=s.device_id, timestamp=timestamp,
                          raw_payload=payload, snapshot_path=f"snapshots/{name}.jpg", is_processed=False)
    db.add(raw)
    db.flush()
    db.add(LiveFrame(log_id=raw.log_id, live_session_id=s.live_session_id, frame_index=frame_index,
                     time_us=time_us, timestamp=timestamp, floor=s.current_floor, submap_id=submap_id,
                     T_map_from_depth=T.tolist() if T is not None else None, points_path=points_path,
                     points_stride=points_stride if pts is not None else None))
    s.last_seen_at = datetime.utcnow()
    db.commit()
    return raw, True


# ----------------------------------------------------------------------------
# 레이더 움직임 감지 → 레이더 마커
# ----------------------------------------------------------------------------
def _direction_ko(azimuth_deg: Optional[float]) -> str:
    if azimuth_deg is None:
        return ""
    if abs(azimuth_deg) < 10:
        return " 정면"
    return f" {'오른쪽' if azimuth_deg > 0 else '왼쪽'} {abs(azimuth_deg):.0f}°"


def _radar_summary(d: Dict[str, Any], hits: int) -> str:
    rng = d.get("range_m")
    where = f"장치에서 {rng:.1f} m{_direction_ko(d.get('azimuth_deg'))}" if rng is not None else "장치 앞"
    return (f"레이더가 움직임을 감지했습니다 ({where}, 감지 {hits}회). "
            "연기로 카메라가 가려져도 레이더는 움직이는 사람을 찾을 수 있습니다.")


def _radar_map_position(d: Dict[str, Any]) -> Dict[str, Any]:
    x, y, z = (round(float(v), 4) for v in d["position"])
    device = d["position_frame"] == "device"
    return {"x": x, "y": y, "z": z, "submap_id": None if device else d.get("submap_id"),
            "source": "radar_device_frame" if device else "radar", "range_m": d.get("range_m")}


def ingest_radar(db: Session, s: LiveSession, detections: List[Dict[str, Any]]) -> Tuple[List[Dict[str, Any]], Dict[str, int]]:
    """Save-First 저장 + 레이더 마커 만들기/갱신. (방송할 메시지, 통계)

    같은 세션에서 최근 레이더 마커와 가깝고(LIVE_RADAR_MERGE_M) 곧바로 이어지는(LIVE_RADAR_MERGE_S) 감지는
    그 마커의 위치·시각만 바꿉니다 (손을 흔드는 동안 마커가 쌓이지 않게). 원본은 감지마다 남습니다.
    """
    rt = _rt(s.live_session_id)
    if rt.radar_last_time_us is None:  # 서버 재시작 후
        rt.radar_last_time_us = db.query(func.max(LiveRadarDetection.time_us)).filter(
            LiveRadarDetection.live_session_id == s.live_session_id).scalar()
    merge_ms = settings.LIVE_RADAR_MERGE_S * 1000.0
    touched: Dict[int, Tuple[AIAssessment, bool]] = {}
    stats = {"accepted": 0, "duplicates": 0, "new_markers": 0, "updated_markers": 0}
    now = datetime.utcnow()

    for d in sorted(detections, key=lambda q: q["time_us"]):
        if rt.radar_last_time_us is not None and d["time_us"] <= rt.radar_last_time_us:
            stats["duplicates"] += 1
            continue
        rt.radar_last_time_us = d["time_us"]
        stats["accepted"] += 1
        pos = _radar_map_position(d)
        raw = RawTelemetryLog(mission_id=s.mission_id, device_id=s.device_id, timestamp=d["timestamp"],
                              raw_payload={"source_format": RADAR_SOURCE_FORMAT, "session_key": s.session_key,
                                           "live_session_id": s.live_session_id, "floor": s.current_floor, **d},
                              snapshot_path=None, is_processed=True, processed_at=now)
        db.add(raw)
        db.flush()

        # 여러 사람이 번갈아 감지돼도 각자의 마커를 갱신: 아직 이어지는 마커 중 가장 가까운 것
        rt.radar_markers = [c for c in rt.radar_markers if d["timestamp"] - c["timestamp"] <= merge_ms]
        near = [(math.hypot(pos["x"] - c["x"], pos["y"] - c["y"]), i) for i, c in enumerate(rt.radar_markers)
                if c["floor"] == s.current_floor and c["frame"] == d["position_frame"]
                and c["submap_id"] == pos["submap_id"]]
        cur = min(near, default=None)
        a: Optional[AIAssessment] = None
        if cur is not None and cur[0] <= settings.LIVE_RADAR_MERGE_M:
            a = db.get(AIAssessment, rt.radar_markers.pop(cur[1])["assessment_id"])
        if a is None:
            a = AIAssessment(
                mission_id=s.mission_id, device_id=s.device_id, raw_log_id=raw.log_id, timestamp=d["timestamp"],
                hazard_level=HazardLevel.WARNING, situation_summary=_radar_summary(d, 1), human_detected=True,
                human_status="움직임 감지 (레이더)", poi_type=POIType.PERSON_RESCUE,
                action_recommendation="레이더 감지 위치에 구조 대상자가 있는지 확인하세요. 움직임이 있으면 사람 후보로 표시합니다.",
                coord_x=pos["x"], coord_y=pos["y"], coord_z=pos["z"], snapshot_path=None,
                assessment_json={
                    "analyzer": RADAR_ANALYZER, "sensor": "TI IWR6843LEVM (mmWave SDK 3.5 OOB)",
                    "session_key": s.session_key, "live_session_id": s.live_session_id, "floor": s.current_floor,
                    "map_position": pos, "hits": 1, "first_timestamp": d["timestamp"], "last_timestamp": d["timestamp"],
                    "last_detection": {k: v for k, v in d.items() if k != "points"},
                    "coord_meaning": (f"세션 원본 좌표 m (submap {pos['submap_id']}, X 앞·Y 왼쪽·Z 위)"
                                      if d["position_frame"] == "session" else
                                      "장치 기준 좌표 m (위치 추정 전, X 앞·Y 왼쪽·Z 위)"),
                })
            db.add(a)
            db.flush()
            db.add(DetectionEvent(mission_id=s.mission_id, device_id=s.device_id, timestamp=d["timestamp"],
                                  event_type=EventType.PERSON, confidence=None, coord_x=pos["x"], coord_y=pos["y"],
                                  coord_z=pos["z"], max_temperature=None, snapshot_path=None))
            touched[a.assessment_id] = (a, True)
            stats["new_markers"] += 1
        else:
            aj = dict(a.assessment_json or {})
            hits = int(aj.get("hits", 1)) + 1
            aj.update(hits=hits, last_timestamp=d["timestamp"], map_position=pos,
                      last_detection={k: v for k, v in d.items() if k != "points"})
            a.assessment_json = aj  # 새 dict로 바꿔야 JSON 열 변경이 저장됨
            a.timestamp = d["timestamp"]
            a.coord_x, a.coord_y, a.coord_z = pos["x"], pos["y"], pos["z"]
            a.situation_summary = _radar_summary(d, hits)
            if a.assessment_id not in touched:
                touched[a.assessment_id] = (a, False)
                stats["updated_markers"] += 1
        rt.radar_markers.append({"assessment_id": a.assessment_id, "timestamp": d["timestamp"], "x": pos["x"], "y": pos["y"],
                                 "submap_id": pos["submap_id"], "frame": d["position_frame"], "floor": s.current_floor})
        db.add(LiveRadarDetection(log_id=raw.log_id, live_session_id=s.live_session_id, assessment_id=a.assessment_id,
                                  time_us=d["time_us"], timestamp=d["timestamp"], floor=s.current_floor,
                                  submap_id=pos["submap_id"], position_frame=d["position_frame"],
                                  x=pos["x"], y=pos["y"], z=pos["z"], range_m=d.get("range_m"),
                                  num_points=d.get("num_points")))
    s.last_seen_at = now
    db.commit()

    messages: List[Dict[str, Any]] = []
    aligns = latest_alignments(db, [s.live_session_id]) if touched else {}
    for aid, (a, new) in touched.items():
        last = rt.radar_notified.get(aid)
        if not new and last is not None and a.timestamp - last < settings.LIVE_RADAR_NOTIFY_S * 1000.0:
            continue
        rt.radar_notified[aid] = a.timestamp
        pos = (a.assessment_json or {}).get("map_position") or {}
        al = aligns.get((s.live_session_id, pos.get("submap_id"))) if pos.get("submap_id") is not None else None
        msg = live_marker_message(a, al, (a.assessment_json or {}).get("floor"))
        msg["updated"] = not new
        messages.append(msg)
    return messages, stats


def end_session(db: Session, s: LiveSession) -> Dict[str, Any]:
    s.status = "ENDED"
    s.ended_at = datetime.utcnow()
    db.commit()
    _runtime.pop(s.live_session_id, None)
    return {"type": "LIVE_SESSION_ENDED", "mission_id": s.mission_id, "live_session_id": s.live_session_id,
            "trajectory_count": s.trajectory_count}


# ----------------------------------------------------------------------------
# 앱(현장책임자) → 서버
# ----------------------------------------------------------------------------
def origin_from_anchor(lat: float, lon: float, cam_heading_deg: float, x: float, y: float, yaw_rad: float) -> Tuple[float, float, float]:
    """'지금 (x, y, yaw) 자세가 외곽선 위 (lat, lon)에서 cam_heading 방향을 보고 있다' → submap 원점의 (위도, 경도, +X 방위)"""
    heading = (cam_heading_deg + math.degrees(yaw_rad)) % 360.0
    h = math.radians(heading)
    east = x * math.sin(h) - y * math.cos(h)
    north = x * math.cos(h) + y * math.sin(h)
    lat0 = lat - math.degrees(north / EARTH_RADIUS_M)
    lon0 = lon - math.degrees(east / (EARTH_RADIUS_M * math.cos(math.radians(lat0))))
    return lat0, lon0, heading


def set_alignment(db: Session, s: LiveSession, lat: float, lon: float, heading_deg: float, floor: int,
                  anchor: str, user_id: Optional[int]) -> Tuple[LiveAlignment, List[Dict[str, Any]]]:
    """현재 submap 정렬. anchor=current면 가장 최근 경로 점을 찍은 위치·방향에 맞춤"""
    validate_floor(floor)
    submap_id = s.current_submap_id
    if submap_id is None:
        raise LookupError("아직 위치 추정이 시작되지 않았습니다. 카메라 위치가 잡힌 뒤(TRACKING_STATE tracked) 찍어 주세요.")
    anchor_seq = None
    if anchor == "current":
        last = db.query(LiveTrajectoryPoint).filter(
            LiveTrajectoryPoint.live_session_id == s.live_session_id,
            LiveTrajectoryPoint.submap_id == submap_id).order_by(LiveTrajectoryPoint.seq.desc()).first()
        if last is None:
            raise LookupError("현재 submap의 경로 점이 아직 없습니다.")
        lat0, lon0, h0 = origin_from_anchor(lat, lon, heading_deg % 360.0, last.x, last.y, last.yaw_rad)
        anchor_seq = last.seq
    else:
        lat0, lon0, h0 = lat, lon, heading_deg % 360.0
    a = LiveAlignment(live_session_id=s.live_session_id, submap_id=submap_id, entry_latitude=lat0,
                      entry_longitude=lon0, heading_deg=h0, floor=floor, anchor=anchor, anchor_seq=anchor_seq,
                      input_latitude=lat, input_longitude=lon, input_heading_deg=heading_deg % 360.0, set_by=user_id)
    db.add(a)
    relabeled = _relabel_floor_since_last_change(db, s, submap_id, floor)
    messages: List[Dict[str, Any]] = []
    if floor != s.current_floor:
        messages.append(_change_floor(db, s, floor, "alignment", user_id))
    else:
        _reset_floor_baseline(db, s)
    db.commit()
    db.refresh(a)
    messages.insert(0, {
        "type": "ALIGNMENT_UPDATED", "mission_id": s.mission_id, "live_session_id": s.live_session_id,
        "alignment": alignment_dict(a), "needs_alignment": False, "relabeled_points": relabeled,
        "message": "외곽선 정렬이 바뀌었습니다. GET /live로 경로·마커를 다시 받으세요 (위경도가 다시 계산됨).",
    })
    return a, messages


def _relabel_floor_since_last_change(db: Session, s: LiveSession, submap_id: int, floor: int) -> int:
    """찍은 층은 이 submap의 시작(또는 현장책임자가 마지막으로 층을 바꾼 때)부터 적용.
    정렬 전에 쌓인 점은 직전 세션에서 이어받은 '추측' 층이므로 바로잡는다."""
    last_cmd = db.query(LiveFloorEvent).filter(LiveFloorEvent.live_session_id == s.live_session_id,
                                               LiveFloorEvent.source == "commander").order_by(
        LiveFloorEvent.event_id.desc()).first()
    start_seq = last_cmd.after_seq if last_cmd else 0
    first = db.query(LiveTrajectoryPoint).filter(
        LiveTrajectoryPoint.live_session_id == s.live_session_id, LiveTrajectoryPoint.submap_id == submap_id,
        LiveTrajectoryPoint.seq >= start_seq).order_by(LiveTrajectoryPoint.seq.asc()).first()
    if first is None:
        return 0
    n = db.query(LiveTrajectoryPoint).filter(
        LiveTrajectoryPoint.live_session_id == s.live_session_id, LiveTrajectoryPoint.submap_id == submap_id,
        LiveTrajectoryPoint.seq >= first.seq, LiveTrajectoryPoint.floor != floor).update(
        {LiveTrajectoryPoint.floor: floor}, synchronize_session=False)
    db.query(LiveFrame).filter(LiveFrame.live_session_id == s.live_session_id, LiveFrame.time_us >= first.time_us,
                               LiveFrame.floor != floor).update({LiveFrame.floor: floor}, synchronize_session=False)
    db.query(LiveRadarDetection).filter(LiveRadarDetection.live_session_id == s.live_session_id,
                                        LiveRadarDetection.time_us >= first.time_us,
                                        LiveRadarDetection.floor != floor).update(
        {LiveRadarDetection.floor: floor}, synchronize_session=False)
    return n


def _reset_floor_baseline(db: Session, s: LiveSession) -> None:
    last = db.query(LiveTrajectoryPoint).filter(LiveTrajectoryPoint.live_session_id == s.live_session_id).order_by(
        LiveTrajectoryPoint.seq.desc()).first()
    if last is not None and last.submap_id == s.current_submap_id:
        s.floor_baseline_z, s.floor_baseline_submap = last.z, last.submap_id
    s.floor_hint_sent = False
    _rt(s.live_session_id).off_floor_count = 0


def _change_floor(db: Session, s: LiveSession, floor: int, source: str, user_id: Optional[int],
                  note: Optional[str] = None) -> Dict[str, Any]:
    prev = s.current_floor
    db.add(LiveFloorEvent(live_session_id=s.live_session_id, floor=floor, previous_floor=prev, source=source,
                          after_seq=s.trajectory_count, set_by=user_id, note=note))
    s.current_floor = floor
    _reset_floor_baseline(db, s)
    return {"type": "FLOOR_CHANGED", "mission_id": s.mission_id, "live_session_id": s.live_session_id,
            "floor": floor, "previous_floor": prev, "from_seq": s.trajectory_count, "source": source,
            "message": f"층을 {floor_label(prev)} → {floor_label(floor)}(으)로 바꿨습니다. 이후 경로·마커는 {floor_label(floor)}에 쌓입니다."}


def set_floor(db: Session, s: LiveSession, floor: int, user_id: Optional[int], note: Optional[str]) -> Dict[str, Any]:
    validate_floor(floor)
    msg = _change_floor(db, s, floor, "commander", user_id, note)
    db.commit()
    return msg


def floor_label(f: int) -> str:
    return f"B{-f}" if f < 0 else f"{f}F"


# ----------------------------------------------------------------------------
# Gemma 분석 + 마커 위치 (m)
# ----------------------------------------------------------------------------
_EVENT_TYPE = {"person": EventType.PERSON, "fire": EventType.FIRE, "smoke": EventType.FIRE}
_PRIMARY = {POIType.PERSON_RESCUE: ("person",), POIType.FIRE_HOTSPOT: ("fire", "smoke")}


def box_point(points: np.ndarray, stride: int, box: List[int], shrink: float = 0.25) -> Optional[np.ndarray]:
    """screen_box 가운데 부분의 깊이 점 대표값 (깊이 카메라 좌표, m). 배경이 섞이지 않게 상자를 줄이고 깊이 중앙값 근처만 사용"""
    x1, y1, x2, y2 = box
    dx, dy = (x2 - x1) * shrink, (y2 - y1) * shrink
    c0, c1 = int(math.floor((x1 + dx) / stride)), int(math.ceil((x2 - dx) / stride))
    r0, r1 = int(math.floor((y1 + dy) / stride)), int(math.ceil((y2 - dy) / stride))
    h, w = points.shape[:2]
    c0, r0 = max(0, c0), max(0, r0)
    c1, r1 = min(w, max(c1, c0 + 1)), min(h, max(r1, r0 + 1))
    roi = points[r0:r1, c0:c1].reshape(-1, 3).astype(np.float64)
    roi = roi[np.isfinite(roi).all(1) & (roi[:, 2] > 0)]
    if len(roi) == 0:
        return None
    z = roi[:, 2]
    med = np.median(z)
    mad = np.median(np.abs(z - med))
    keep = np.abs(z - med) <= max(0.05, min(0.15 * med, 3 * 1.4826 * mad))
    return np.median(roi[keep], axis=0) if keep.any() else None


def locate_objects(frame: LiveFrame, objects: List[DetectedObjectItem]) -> Tuple[List[Optional[Dict[str, Any]]], Optional[List[float]]]:
    """(물체별 위치 [x,y,z] 세션 좌표 또는 None, 카메라 위치)"""
    if frame.T_map_from_depth is None:
        return [None] * len(objects), None
    T = np.asarray(frame.T_map_from_depth, float)
    camera = [round(float(v), 4) for v in T[:3, 3]]
    pts = None
    if frame.points_path and Path(frame.points_path).is_file():
        try:
            pts = np.load(frame.points_path)
        except Exception as e:
            log.warning("points 읽기 실패 %s: %s", frame.points_path, e)
    out: List[Optional[Dict[str, Any]]] = []
    for o in objects:
        p = box_point(pts, frame.points_stride or 1, o.screen_box) if pts is not None else None
        if p is None:
            out.append(None)
            continue
        m = T @ np.append(p, 1.0)
        out.append({"x": round(float(m[0]), 4), "y": round(float(m[1]), 4), "z": round(float(m[2]), 4),
                    "range_m": round(float(np.linalg.norm(p)), 3)})
    return out, camera


def _primary_index(objects: List[DetectedObjectItem], poi: Optional[POIType]) -> Optional[int]:
    if not objects:
        return None
    wanted = _PRIMARY.get(poi) if poi else None
    if wanted:
        for i, o in enumerate(objects):
            if o.class_label in wanted:
                return i
    return 0


class GemmaFailed(Exception):
    pass


def analyze_frame(db: Session, log_id: int, endpoint: str, model: str) -> Optional[AIAssessment]:
    """미처리 실시간 스냅샷 하나를 분석·저장. 이미 처리됐으면 None"""
    raw = db.get(RawTelemetryLog, log_id)
    frame = db.get(LiveFrame, log_id)
    if raw is None or frame is None or raw.is_processed:
        return None
    image_path = Path("static") / (raw.snapshot_path or "")
    try:
        resp, orig, sent = fvi.call_gemma(image_path, endpoint, model, timeout_s=60.0,
                                          keep_alive=settings.LIVE_GEMMA_KEEP_ALIVE)
    except fvi.GemmaUnavailable:
        raise
    except Exception as e:
        raise GemmaFailed(f"Gemma 응답 해석 실패: {e}") from e
    try:
        objects = fvi.parse_objects(resp, orig, sent)
    except Exception as e:
        raise GemmaFailed(str(e)) from e

    decision = ai_assessor.assess_situation(
        packet=RawTelemetryIngest(timestamp=raw.timestamp, frame_id=frame.frame_index, detected_objects=objects),
        image_path=raw.snapshot_path)
    positions, camera = locate_objects(frame, objects)
    pi = _primary_index(objects, decision.poi_type)
    if pi is not None and positions[pi] is not None:
        map_pos = dict(positions[pi], source="object_depth")
    elif camera is not None:
        map_pos = {"x": camera[0], "y": camera[1], "z": camera[2], "source": "camera_position"}
    else:
        map_pos = None
    if map_pos is not None:
        map_pos["submap_id"] = frame.submap_id

    for o, pos in zip(objects, positions):
        ref = pos or (map_pos if map_pos else None)
        db.add(DetectionEvent(
            mission_id=raw.mission_id, device_id=raw.device_id, timestamp=raw.timestamp,
            event_type=_EVENT_TYPE.get(o.class_label, EventType.HAZARD), confidence=None,
            coord_x=ref["x"] if ref else 0.0, coord_y=ref["y"] if ref else 0.0, coord_z=ref["z"] if ref else 0.0,
            max_temperature=None, snapshot_path=raw.snapshot_path))
    scene = resp.get("scene_summary")
    a = AIAssessment(
        mission_id=raw.mission_id, device_id=raw.device_id, raw_log_id=raw.log_id, timestamp=raw.timestamp,
        hazard_level=decision.hazard_level,
        situation_summary=scene.strip() if isinstance(scene, str) and scene.strip() else decision.situation_summary,
        human_detected=decision.human_detected, human_status=decision.human_status,
        action_recommendation=decision.action_recommendation, poi_type=decision.poi_type,
        coord_x=map_pos["x"] if map_pos else 0.0, coord_y=map_pos["y"] if map_pos else 0.0,
        coord_z=map_pos["z"] if map_pos else 0.0,
        assessment_json={
            "analyzer": "gemma_server_live", "model": model, "frame_id": frame.frame_index,
            "session_key": (raw.raw_payload or {}).get("session_key"), "live_session_id": frame.live_session_id,
            "floor": frame.floor, "map_position": map_pos,
            "object_positions": positions, "camera_position": camera,
            "detected_objects": [o.model_dump(by_alias=True) for o in objects],
            "rule_decision": decision.model_dump(mode="json"), "gemma_response": resp,
            "coord_meaning": ("세션 원본 좌표 m (submap %s, X 앞·Y 왼쪽·Z 위)" % frame.submap_id) if map_pos
                             else "위치 없음 (스냅샷 시점에 위치 추정 실패)",
        },
        snapshot_path=raw.snapshot_path)
    db.add(a)
    raw.is_processed = True
    raw.processed_at = datetime.utcnow()
    db.commit()
    db.refresh(a)
    return a


def is_alert(a: AIAssessment) -> bool:
    return a.hazard_level in (HazardLevel.CRITICAL, HazardLevel.WARNING) or a.human_detected


def marker_visibility(items: List[AIAssessment], static_sids: set, now_ms: Optional[int] = None) -> Dict[int, str]:
    """assessment_id → "resolved"(구조 완료) / "expired"(지난 레이더 감지) / "stale"(카메라에 다시 안 보임). 없으면 지금 표시할 마커

    expired·stale은 고정 장치(pose_backend=static) 세션만: 이동 세션은 지나온 곳의 마커가 지도 자체라서 남깁니다.
    구조 완료는 사진마다 따로 저장된 같은 사람의 기록까지 가리도록, 같은 세션·층·종류의 가까운 마커에 함께 적용합니다.
    """
    now_ms = int(time.time() * 1000) if now_ms is None else now_ms
    quiet = settings.LIVE_RESOLVE_QUIET_S * 1000.0
    place = lambda a, aj: (aj.get("live_session_id"), aj.get("floor"), a.poi_type)
    resolved: Dict[Any, List[Tuple[float, float, float]]] = {}
    for a in items:
        aj = a.assessment_json or {}
        if aj.get("resolved_at"):
            resolved.setdefault(place(a, aj), []).append((a.coord_x or 0.0, a.coord_y or 0.0, aj["resolved_at"]))
    out: Dict[int, str] = {}
    for a in items:
        aj = a.assessment_json or {}
        if aj.get("resolved_at") or (aj.get("live_session_id") is not None and any(
                a.timestamp <= at + quiet and math.hypot((a.coord_x or 0.0) - x, (a.coord_y or 0.0) - y)
                <= settings.LIVE_RESOLVE_RADIUS_M for x, y, at in resolved.get(place(a, aj), ()))):
            out[a.assessment_id] = "resolved"
        elif aj.get("live_session_id") in static_sids:
            age = now_ms - a.timestamp
            if aj.get("analyzer") == RADAR_ANALYZER:
                if age > settings.LIVE_RADAR_SHOW_S * 1000.0:
                    out[a.assessment_id] = "expired"
            elif age > settings.LIVE_SEEN_SHOW_S * 1000.0:
                out[a.assessment_id] = "stale"
    return out


def current_session(sessions: List[LiveSession]) -> Optional[LiveSession]:
    """앱이 보여 주는 세션: 진행 중인 마지막 세션, 없으면 마지막 세션"""
    return next((s for s in reversed(sessions) if s.status == "ACTIVE"), sessions[-1] if sessions else None)


def static_session_ids(db: Session, mission_id: int) -> set:
    return {r[0] for r in db.query(LiveSession.live_session_id).filter(
        LiveSession.mission_id == mission_id, LiveSession.pose_backend == "static").all()}


def live_marker_message(a: AIAssessment, al: Optional[LiveAlignment], floor: Optional[int] = None) -> Dict[str, Any]:
    """기존 AI_MARKER_ALERT 형식 + 층·지도 위치(세션 좌표, 위경도). floor: 스냅샷의 현재 층 (정렬로 바로잡힌 값)"""
    msg = marker_message(a)
    aj = a.assessment_json or {}
    pos = aj.get("map_position")
    msg.update({
        "live_session_id": aj.get("live_session_id"),
        "floor": floor if floor is not None else aj.get("floor"),
        "map_position": pos,
        "geo": geo_of(pos["x"], pos["y"], None, al) if pos and pos.get("submap_id") is not None else None,
        "coord_meaning": aj.get("coord_meaning"),
    })
    if aj.get("analyzer") == RADAR_ANALYZER:
        last = aj.get("last_detection") or {}
        msg["radar"] = {"hits": aj.get("hits"), "first_timestamp": aj.get("first_timestamp"),
                        "last_timestamp": aj.get("last_timestamp"), "range_m": last.get("range_m"),
                        "azimuth_deg": last.get("azimuth_deg"), "num_points": last.get("num_points"),
                        "position_frame": last.get("position_frame")}
    return msg


class LiveAnalyzer:
    """서버 프로세스 안의 Gemma 분석 작업자 — 최신 스냅샷부터

    1. 실시간: 세션마다 가장 최근(time_us가 가장 큰) 스냅샷 하나만 기다립니다. 더 새 것이 오면 바꿉니다.
    2. 메우기: 기다리는 실시간 스냅샷이 없으면, 최근 세션의 미분석 스냅샷을 **새 것부터 오래된 순서로** 분석합니다.
       통신이 끊긴 동안 송신 측 디스크에 쌓였다가 한꺼번에 들어온 스냅샷도 이렇게 결국 모두 분석됩니다.
       메우는 중에도 새 실시간 스냅샷이 오면 그것을 먼저 분석합니다 (밀린 것 때문에 실시간 경보가 늦어지지 않게).
    """

    def __init__(self) -> None:
        self._pending: Dict[int, Tuple[int, float, int]] = {}  # session_id → (log_id, 받은 시각, time_us)
        self._lock = threading.Lock()
        self._wake: Optional[asyncio.Event] = None
        self._task: Optional[asyncio.Task] = None
        self._failed: set = set()  # 분석에 실패한 log_id (메우기에서 다시 고르지 않음)
        self.last_error: Optional[str] = None
        self.analyzed = 0
        self.backfilled = 0
        self.deferred = 0          # 더 새 스냅샷에 밀려 메우기로 넘긴 수
        self._backoff_until = 0.0

    @property
    def endpoint(self) -> Optional[str]:
        return settings.GEMMA_API_URL or fvi.default_endpoint()

    @property
    def model(self) -> str:
        return settings.GEMMA_MODEL_NAME or fvi.default_model()

    def status(self) -> Dict[str, Any]:
        with self._lock:
            pending = len(self._pending)
        return {"gemma_configured": bool(self.endpoint), "model": self.model, "running": self._task is not None,
                "pending": pending, "analyzed": self.analyzed, "backfilled": self.backfilled,
                "deferred_to_backfill": self.deferred, "backfill": settings.LIVE_BACKFILL,
                "last_error": self.last_error}

    def start(self) -> None:
        if self._task is None:
            self._wake = asyncio.Event()
            self._task = asyncio.get_running_loop().create_task(self._run())
            self._wake.set()  # 서버 재시작 직후: 남아 있는 최근 미분석 스냅샷부터 메우기

    async def stop(self) -> None:
        if self._task is not None:
            self._task.cancel()
            try:
                await self._task
            except asyncio.CancelledError:
                pass
            self._task = None

    def warm_up(self) -> None:
        """실시간 세션이 열리면 Gemma 모델을 미리 올려 둠 (처음 호출의 모델 적재 지연 ~10초 제거)"""
        endpoint = self.endpoint
        if not endpoint or self._task is None:
            return

        def _load():
            import requests
            try:
                requests.post(endpoint, json={"model": self.model, "keep_alive": settings.LIVE_GEMMA_KEEP_ALIVE},
                              timeout=120)
            except requests.RequestException as e:
                self.last_error = f"Gemma 미리 적재 실패: {e}"

        asyncio.get_running_loop().run_in_executor(None, _load)

    def submit(self, session_id: int, log_id: int, time_us: int) -> None:
        """세션마다 가장 최근 스냅샷 하나만 실시간으로 기다림. 밀려난 것·더 오래된 것은 메우기가 나중에 분석"""
        with self._lock:
            cur = self._pending.get(session_id)
            if cur is not None:
                self.deferred += 1
            if cur is None or time_us >= cur[2]:
                self._pending[session_id] = (log_id, time.monotonic(), time_us)
        if self._wake is not None:
            self._wake.set()

    def _next(self) -> Optional[Tuple[int, int, bool]]:
        """(session_id, log_id, 메우기 여부): 가장 오래 기다린 세션의 실시간 스냅샷, 없으면 메우기 대상 없음(None)"""
        now = time.monotonic()
        with self._lock:
            for sid, (_, t, _) in list(self._pending.items()):
                if now - t > settings.LIVE_ANALYZE_MAX_AGE_S:  # 실시간으로는 늦음 → 메우기가 순서대로 처리
                    del self._pending[sid]
                    self.deferred += 1
            if not self._pending:
                return None
            sid = min(self._pending, key=lambda k: self._pending[k][1])
            log_id, _, _ = self._pending.pop(sid)
            return sid, log_id, False

    def _backfill_job(self) -> Optional[Tuple[int, int, bool]]:
        """최근 세션(마지막 수신이 LIVE_BACKFILL_WINDOW_S 안)의 미분석 스냅샷 중 가장 새 것"""
        if not settings.LIVE_BACKFILL:
            return None
        db = SessionLocal()
        try:
            since = datetime.utcnow() - timedelta(seconds=settings.LIVE_BACKFILL_WINDOW_S)
            q = (db.query(LiveFrame.live_session_id, LiveFrame.log_id)
                 .join(RawTelemetryLog, RawTelemetryLog.log_id == LiveFrame.log_id)
                 .join(LiveSession, LiveSession.live_session_id == LiveFrame.live_session_id)
                 .filter(RawTelemetryLog.is_processed.is_(False), LiveSession.last_seen_at >= since))
            if self._failed:
                q = q.filter(LiveFrame.log_id.notin_(list(self._failed)))
            row = q.order_by(LiveFrame.timestamp.desc(), LiveFrame.log_id.desc()).first()
            return (row[0], row[1], True) if row else None
        finally:
            db.close()

    async def _run(self) -> None:
        assert self._wake is not None
        while True:
            await self._wake.wait()
            self._wake.clear()
            while True:
                endpoint = self.endpoint
                if not endpoint:
                    self.last_error = "GEMMA_API_URL이 설정되지 않아 원본만 저장합니다"
                    with self._lock:
                        self._pending.clear()
                    break
                if time.monotonic() < self._backoff_until:
                    await asyncio.sleep(self._backoff_until - time.monotonic())
                job = self._next()
                if job is None:
                    try:
                        job = await asyncio.to_thread(self._backfill_job)
                    except Exception as e:
                        self.last_error = f"메우기 조회 실패: {e}"
                        log.exception("메우기 조회 실패")
                if job is None:
                    break
                session_id, log_id, backfill = job
                try:
                    msg = await asyncio.to_thread(self._analyze_blocking, log_id, endpoint)
                    self.last_error = None
                except fvi.GemmaUnavailable as e:  # 원본은 미처리로 남아 메우기가 다시 고름
                    self.last_error = str(e)
                    self._backoff_until = time.monotonic() + 10.0
                    log.warning("Gemma 연결 실패 — 10초 뒤 다시 시도: %s", e)
                    continue
                except Exception as e:  # 한 장 실패가 작업자를 멈추지 않게
                    self.last_error = f"log {log_id}: {e}"
                    self._failed.add(log_id)
                    log.exception("실시간 분석 실패 log_id=%s", log_id)
                    continue
                if msg is not None:
                    self.analyzed += 1
                    self.backfilled += int(backfill)
                    msg["backfill"] = backfill
                    if msg.pop("_alert", False):
                        await mission_manager.broadcast(msg["mission_id"], msg)

    def _analyze_blocking(self, log_id: int, endpoint: str) -> Optional[Dict[str, Any]]:
        db = SessionLocal()
        try:
            a = analyze_frame(db, log_id, endpoint, self.model)
            if a is None:
                return None
            aj = a.assessment_json or {}
            pos = aj.get("map_position")
            al = None
            if pos and pos.get("submap_id") is not None:
                al = latest_alignments(db, [aj["live_session_id"]]).get((aj["live_session_id"], pos["submap_id"]))
            fr = db.get(LiveFrame, log_id)
            msg = live_marker_message(a, al, fr.floor if fr is not None else None)
            msg["_alert"] = is_alert(a)
            return msg
        except GemmaFailed as e:
            db.rollback()
            raise RuntimeError(str(e)) from e
        finally:
            db.close()


live_analyzer = LiveAnalyzer()
