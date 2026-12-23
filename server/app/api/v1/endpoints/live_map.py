"""
실시간 공간지도 API — 건물 외곽선 위 대원 경로 + Gemma 마커 (층 레이어)

송신 측(PC, 나중에 보드)  X-Device-Id / X-Device-Key, 작전에 지정된 장비만
  POST /missions/{id}/live/sessions                      세션 시작 (같은 session_key면 기존 세션)
  POST /missions/{id}/live/sessions/{sid}/poses          자세 묶음 → LIVE_POSE / TRACKING_STATE / FLOOR_CHANGE_SUSPECTED
  POST /missions/{id}/live/sessions/{sid}/frames         스냅샷 + 깊이 점 → Save-First → Gemma → AI_MARKER_ALERT
  POST /missions/{id}/live/sessions/{sid}/radar          레이더 움직임 감지 → Save-First → 레이더 마커 → AI_MARKER_ALERT (source=radar)
  POST /missions/{id}/live/sessions/{sid}/end            세션 끝
  PUT  /missions/{id}/live/camera                        카메라 화면 최신 1장 (JPEG, 보기 전용, 저장 안 함)

앱(현장책임자)  Bearer JWT (변경은 보안 2급 이상)
  PUT  /missions/{id}/live/building                      대상 건물 외곽선·층수 (VWorld/OSM에서 고른 것)
  POST /missions/{id}/live/sessions/{sid}/alignment      외곽선 위 대원 위치·방향·층 찍기
  POST /missions/{id}/live/sessions/{sid}/floor          층 전환 (무전 보고 후)
  GET  /missions/{id}/live                               화면 초기화·재동기화 (건물, 세션, 경로, 마커)
  GET  /missions/{id}/live/camera                        카메라 화면 최신 1장 (JPEG)
"""
import time
from datetime import datetime
from typing import Optional

from fastapi import APIRouter, Depends, HTTPException, Query, Request, Response, status
from sqlalchemy.orm import Session

from app.api.deps import get_current_officer, require_clearance, verify_edge_device
from app.core.database import get_db
from app.models.ai_assessment import AIAssessment
from app.models.device import Device
from app.models.live_map import LiveFrame, LiveRadarDetection, LiveSession, LiveTrajectoryPoint, MissionBuildingOutline
from app.models.mission import Mission, MissionStatus
from app.models.user import User
from app.schemas.live_map import (
    AlignmentIn,
    BuildingOutlineIn,
    FloorIn,
    LiveFrameIn,
    LivePoseBatch,
    LiveRadarBatch,
    LiveSessionOpen,
)
from app.services import live_map as svc
from app.services.mission_manager import mission_manager

router = APIRouter(prefix="/missions", tags=["실시간 공간지도 (외곽선 위 경로·마커)"])


def _mission(db: Session, mission_id: int) -> Mission:
    m = db.query(Mission).filter(Mission.mission_id == mission_id).first()
    if not m:
        raise HTTPException(status_code=status.HTTP_404_NOT_FOUND, detail="작전을 찾을 수 없습니다.")
    return m


def _device_mission(db: Session, mission_id: int, device: Device) -> Mission:
    m = _mission(db, mission_id)
    if m.status != MissionStatus.ACTIVE:
        raise HTTPException(status_code=status.HTTP_409_CONFLICT, detail="진행 중(ACTIVE)인 작전이 아닙니다.")
    if m.device_id != device.device_id:
        raise HTTPException(status_code=status.HTTP_403_FORBIDDEN,
                            detail=f"이 작전에 지정된 장비({m.device_id})가 아닙니다: {device.device_id}")
    return m


def _session(db: Session, mission_id: int, sid: int) -> LiveSession:
    s = db.query(LiveSession).filter(LiveSession.live_session_id == sid, LiveSession.mission_id == mission_id).first()
    if not s:
        raise HTTPException(status_code=status.HTTP_404_NOT_FOUND, detail="실시간 세션을 찾을 수 없습니다.")
    return s


def _device_session(db: Session, mission_id: int, sid: int, device: Device) -> LiveSession:
    """끝난(ENDED) 세션도 받습니다: 통신이 끊긴 동안 송신 측 디스크 버퍼에 쌓인 것은 나중에라도 모두 저장"""
    _device_mission(db, mission_id, device)
    s = _session(db, mission_id, sid)
    if s.device_id != device.device_id:
        raise HTTPException(status_code=status.HTTP_403_FORBIDDEN, detail="다른 장비의 실시간 세션입니다.")
    return s


async def _broadcast(mission_id: int, messages) -> None:
    for msg in messages:
        await mission_manager.broadcast(mission_id, msg)


# ============================================================ 송신 측 → 서버
@router.post("/{mission_id}/live/sessions", status_code=status.HTTP_201_CREATED,
             summary="[송신 측] 실시간 세션 시작",
             description="PC(나중에 보드)가 녹화를 시작할 때 호출합니다. 같은 session_key로 다시 부르면 기존 세션을 돌려줍니다.")
async def open_live_session(mission_id: int, req: LiveSessionOpen, device: Device = Depends(verify_edge_device),
                            db: Session = Depends(get_db)):
    m = _device_mission(db, mission_id, device)
    try:
        s, created = svc.open_session(db, m, device.device_id, req.session_key, req.pose_backend,
                                      req.session_start_ms, req.info)
    except PermissionError as e:
        raise HTTPException(status_code=status.HTTP_409_CONFLICT, detail=str(e))
    body = svc.session_dict(db, s)
    svc.live_analyzer.warm_up()
    if created:
        await mission_manager.broadcast(mission_id, {
            "type": "LIVE_SESSION_STARTED", "mission_id": mission_id, "session": body,
            "message": "대원 카메라 실시간 세션이 시작되었습니다. 위치가 잡히면 외곽선 위에 진입 지점·방향·층을 찍어 주세요."})
    return {"created": created, "session": body}


@router.post("/{mission_id}/live/sessions/{sid}/poses", summary="[송신 측] 카메라 자세 묶음 (경로)",
             description="수 Hz로 보냅니다. tracked 자세만 경로로 저장하고, 실패가 이어지면 위치 끊김을 앱에 알립니다.")
async def post_live_poses(mission_id: int, sid: int, req: LivePoseBatch, device: Device = Depends(verify_edge_device),
                          db: Session = Depends(get_db)):
    s = _device_session(db, mission_id, sid, device)
    poses = [svc.PoseIn(time_us=p.time_us, timestamp=p.timestamp, status=p.status, reason=p.reason,
                        submap_id=p.submap_id, x=p.position[0] if p.position else None,
                        y=p.position[1] if p.position else None, z=p.position[2] if p.position else None,
                        yaw_rad=p.yaw_rad) for p in req.poses]
    messages, duplicates = svc.ingest_poses(db, s, poses)
    await _broadcast(mission_id, messages)
    return {"accepted": len(poses) - duplicates, "duplicates": duplicates,
            "trajectory_count": s.trajectory_count, "tracking_state": s.tracking_state,
            "current_submap_id": s.current_submap_id, "current_floor": s.current_floor,
            "connected_clients": len(mission_manager.active_connections.get(mission_id, []))}


@router.post("/{mission_id}/live/sessions/{sid}/frames", status_code=status.HTTP_202_ACCEPTED,
             summary="[송신 측] Gemma 분석용 스냅샷 + 깊이 점",
             description="약 1초마다 보냅니다. 원본을 먼저 저장(Save-First)하고, 서버의 Gemma 작업자가 최신 스냅샷부터 분석합니다.")
async def post_live_frame(mission_id: int, sid: int, req: LiveFrameIn, device: Device = Depends(verify_edge_device),
                          db: Session = Depends(get_db)):
    s = _device_session(db, mission_id, sid, device)
    try:
        raw, created = svc.ingest_frame(db, s, req.frame_index, req.time_us, req.timestamp, req.jpeg,
                                        req.pose.model_dump() if req.pose else None,
                                        req.points.model_dump() if req.points else None, req.points_stride)
    except ValueError as e:
        db.rollback()
        raise HTTPException(status_code=status.HTTP_422_UNPROCESSABLE_ENTITY, detail=str(e))
    if created:
        svc.live_analyzer.submit(s.live_session_id, raw.log_id, req.time_us)
    return {"log_id": raw.log_id, "duplicate": not created, "queued_for_analysis": bool(svc.live_analyzer.endpoint),
            "analyzer": svc.live_analyzer.status()}


@router.post("/{mission_id}/live/sessions/{sid}/radar", summary="[송신 측] 레이더 움직임 감지",
             description="레이더가 움직이는 점 무리를 찾을 때마다 보냅니다 (최대 초당 4건). 원본을 먼저 저장하고, "
                         "가까운 곳에서 이어지는 감지는 한 레이더 마커로 묶어 AI_MARKER_ALERT(source=radar)를 바로 방송합니다.")
async def post_live_radar(mission_id: int, sid: int, req: LiveRadarBatch, device: Device = Depends(verify_edge_device),
                          db: Session = Depends(get_db)):
    s = _device_session(db, mission_id, sid, device)
    messages, stats = svc.ingest_radar(db, s, [d.model_dump() for d in req.detections])
    await _broadcast(mission_id, messages)
    return {**stats, "broadcast": len(messages),
            "connected_clients": len(mission_manager.active_connections.get(mission_id, []))}


@router.post("/{mission_id}/live/sessions/{sid}/end", summary="[송신 측] 실시간 세션 끝")
async def end_live_session(mission_id: int, sid: int, device: Device = Depends(verify_edge_device),
                           db: Session = Depends(get_db)):
    _device_mission(db, mission_id, device)
    s = _session(db, mission_id, sid)
    if s.status == "ENDED":
        return {"ended": False, "session": svc.session_dict(db, s)}
    msg = svc.end_session(db, s)
    await mission_manager.broadcast(mission_id, msg)
    return {"ended": True, "session": svc.session_dict(db, s)}


# 카메라 화면: 작전별 최신 1장만 메모리에 둠 (DB·디스크에 남기지 않음)
CAMERA_MAX_BYTES = 1024 * 1024
CAMERA_STALE_S = 3.0
_camera_latest = {}


@router.put("/{mission_id}/live/camera", status_code=status.HTTP_204_NO_CONTENT,
            summary="[송신 측] 카메라 화면 최신 1장 (JPEG 본문)",
            description="앱 카메라 탭의 실시간 화면용. 최신 1장만 메모리에 두고 저장하지 않습니다.")
async def put_live_camera(mission_id: int, request: Request, device: Device = Depends(verify_edge_device),
                          db: Session = Depends(get_db)):
    _device_mission(db, mission_id, device)
    body = bytearray()
    async for chunk in request.stream():
        body += chunk
        if len(body) > CAMERA_MAX_BYTES:
            raise HTTPException(status_code=413, detail="카메라 화면이 너무 큽니다.")
    if body[:3] != b"\xff\xd8\xff":
        raise HTTPException(status_code=422, detail="JPEG 이미지가 아닙니다.")
    seq = _camera_latest.get(mission_id, (0,))[0] + 1
    _camera_latest[mission_id] = (seq, time.monotonic(), bytes(body))
    return Response(status_code=status.HTTP_204_NO_CONTENT)


# ============================================================ 앱 → 서버
@router.get("/{mission_id}/live/camera", summary="[앱] 카메라 화면 최신 1장",
            description="JPEG. 새 화면이 없으면 204 (X-Camera-Live: 1 = 촬영 중이나 after 이후 새 화면 없음, 0 = 촬영 중 아님).")
def get_live_camera(mission_id: int, after: int = Query(0, ge=0), officer: User = Depends(get_current_officer),
                    db: Session = Depends(get_db)):
    _mission(db, mission_id)
    seq, at, jpeg = _camera_latest.get(mission_id, (0, None, b""))
    live = at is not None and time.monotonic() - at <= CAMERA_STALE_S
    headers = {"X-Camera-Seq": str(seq), "X-Camera-Live": "1" if live else "0", "Cache-Control": "no-store"}
    if not live or seq == after:
        return Response(status_code=status.HTTP_204_NO_CONTENT, headers=headers)
    return Response(content=jpeg, media_type="image/jpeg", headers=headers)


@router.put("/{mission_id}/live/building", summary="[앱] 작전 대상 건물 외곽선·층수 등록",
            description="앱이 외부 지도 API(VWorld, OSM 등)에서 고른 건물의 위에서 본 외곽선(위경도)과 층수를 저장합니다.")
async def put_building(mission_id: int, req: BuildingOutlineIn, db: Session = Depends(get_db),
                       officer: User = Depends(require_clearance(2))):
    _mission(db, mission_id)
    b = db.get(MissionBuildingOutline, mission_id)
    if b is None:
        b = MissionBuildingOutline(mission_id=mission_id, source=req.source, outline=req.outline)
        db.add(b)
    b.source, b.source_ref, b.name, b.outline = req.source, req.source_ref, req.name, req.outline
    b.floors_above, b.floors_below, b.set_by = req.floors_above, req.floors_below, officer.user_id
    b.updated_at = datetime.utcnow()
    db.commit()
    db.refresh(b)
    body = svc.building_dict(b)
    await mission_manager.broadcast(mission_id, {"type": "BUILDING_UPDATED", "mission_id": mission_id, "building": body})
    return body


@router.post("/{mission_id}/live/sessions/{sid}/alignment", summary="[앱] 외곽선 위 대원 위치·방향·층 찍기",
             description="anchor=current(기본): 외곽선 위에 탭한 점과 화살표 방향이 '지금 대원이 있는 곳·바라보는 방향'입니다. "
                         "위치 추정이 끊겼다가 다시 이어진 뒤(needs_alignment=true)에도 같은 방법으로 다시 찍습니다.")
async def post_alignment(mission_id: int, sid: int, req: AlignmentIn, db: Session = Depends(get_db),
                         officer: User = Depends(require_clearance(2))):
    s = _session(db, mission_id, sid)
    try:
        a, messages = svc.set_alignment(db, s, req.latitude, req.longitude, req.heading_deg, req.floor,
                                        req.anchor, officer.user_id)
    except ValueError as e:
        raise HTTPException(status_code=status.HTTP_422_UNPROCESSABLE_ENTITY, detail=str(e))
    except LookupError as e:
        raise HTTPException(status_code=status.HTTP_409_CONFLICT, detail=str(e))
    await _broadcast(mission_id, messages)
    return {"alignment": svc.alignment_dict(a), "session": svc.session_dict(db, s)}


@router.post("/{mission_id}/live/sessions/{sid}/floor", summary="[앱] 층 전환 (대원 무전 보고 후)",
             description="이후 들어오는 경로·마커는 새 층에 쌓입니다. 이전 층 데이터는 그대로 남습니다.")
async def post_floor(mission_id: int, sid: int, req: FloorIn, db: Session = Depends(get_db),
                     officer: User = Depends(require_clearance(2))):
    s = _session(db, mission_id, sid)
    try:
        msg = svc.set_floor(db, s, req.floor, officer.user_id, req.note)
    except ValueError as e:
        raise HTTPException(status_code=status.HTTP_422_UNPROCESSABLE_ENTITY, detail=str(e))
    await mission_manager.broadcast(mission_id, msg)
    return {"floor_event": msg, "session": svc.session_dict(db, s)}


@router.post("/{mission_id}/live/markers/{assessment_id}/resolve", summary="[앱] 구조 완료 (마커 숨기기)",
             description="마커와 그 주변의 같은 종류 마커를 지도에서 숨깁니다. 기록은 지우지 않습니다. undo=true면 되돌립니다.")
async def resolve_marker(mission_id: int, assessment_id: int, undo: bool = Query(False), db: Session = Depends(get_db),
                         officer: User = Depends(require_clearance(2))):
    a = db.get(AIAssessment, assessment_id)
    if a is None or a.mission_id != mission_id:
        raise HTTPException(status_code=status.HTTP_404_NOT_FOUND, detail="마커를 찾을 수 없습니다.")
    aj = dict(a.assessment_json or {})
    aj.pop("resolved_at", None)
    aj.pop("resolved_by", None)
    if not undo:
        aj.update(resolved_at=int(time.time() * 1000), resolved_by=officer.service_number)
    a.assessment_json = aj
    db.commit()
    msg = {"type": "MARKER_RESOLVED", "mission_id": mission_id, "assessment_id": assessment_id, "resolved": not undo}
    await mission_manager.broadcast(mission_id, msg)
    return msg


@router.get("/{mission_id}/live", summary="[앱] 실시간 공간지도 전체 상태 (화면 초기화·재연결·정렬 변경 후)",
            description="건물 외곽선, 세션(위치 추정 상태·정렬·현재 층), 경로 점(세션 좌표 + 위경도), Gemma 마커(층·위치)를 돌려줍니다. "
                        "floor를 주면 그 층 레이어만, since_seq를 주면 그 이후 경로 점만 돌려줍니다.")
def get_live_state(mission_id: int,
                   session_id: Optional[int] = Query(None, description="특정 실시간 세션만 (생략 시 작전의 모든 세션)"),
                   floor: Optional[int] = Query(None, description="이 층 레이어만"),
                   since_seq: Optional[int] = Query(None, ge=0, description="session_id와 함께: 이 seq 이후 경로 점만"),
                   max_points: int = Query(20000, ge=1, le=200000, description="경로 점이 많으면 고르게 줄임"),
                   current_only: bool = Query(False, description="지금 보여 줄 세션 하나만 (진행 중, 없으면 마지막)"),
                   include_hidden: bool = Query(False, description="구조 완료·지난 레이더 마커도 포함"),
                   db: Session = Depends(get_db), officer: User = Depends(get_current_officer)):
    m = _mission(db, mission_id)
    q = db.query(LiveSession).filter(LiveSession.mission_id == mission_id)
    if session_id is not None:
        q = q.filter(LiveSession.live_session_id == session_id)
    sessions = q.order_by(LiveSession.live_session_id).all()
    if current_only and sessions:
        sessions = [svc.current_session(sessions)]
    sids = [s.live_session_id for s in sessions]
    aligns = svc.latest_alignments(db, sids)

    tq = db.query(LiveTrajectoryPoint).filter(LiveTrajectoryPoint.live_session_id.in_(sids or [-1]))
    if floor is not None:
        tq = tq.filter(LiveTrajectoryPoint.floor == floor)
    if since_seq is not None and session_id is not None:
        tq = tq.filter(LiveTrajectoryPoint.seq > since_seq)
    total = tq.count()
    step = max(1, -(-total // max_points))
    pts = tq.order_by(LiveTrajectoryPoint.live_session_id, LiveTrajectoryPoint.seq).all()
    if step > 1:
        pts = [p for i, p in enumerate(pts) if i % step == 0 or i == len(pts) - 1]

    markers = []
    rows = db.query(AIAssessment, LiveFrame).join(LiveFrame, LiveFrame.log_id == AIAssessment.raw_log_id).filter(
        LiveFrame.live_session_id.in_(sids or [-1])).order_by(AIAssessment.timestamp.asc()).all()
    # 레이더 마커: 마커를 처음 만든 감지(raw_log_id)의 세션·층·submap
    radar_rows = db.query(AIAssessment, LiveRadarDetection).join(
        LiveRadarDetection, LiveRadarDetection.log_id == AIAssessment.raw_log_id).filter(
        LiveRadarDetection.live_session_id.in_(sids or [-1])).all()
    state = svc.marker_visibility([a for a, _ in rows] + [a for a, _ in radar_rows],
                                  {x.live_session_id for x in sessions if x.pose_backend == "static"})
    hidden = lambda a: not include_hidden and state.get(a.assessment_id) in ("resolved", "expired")
    for a, fr in rows:
        if hidden(a) or not svc.is_alert(a) or (floor is not None and fr.floor != floor):
            continue
        msg = svc.live_marker_message(a, aligns.get((fr.live_session_id, fr.submap_id)), fr.floor)
        msg["stale"] = state.get(a.assessment_id) == "stale"
        markers.append(msg)
    for a, rd in radar_rows:
        if hidden(a) or (floor is not None and rd.floor != floor):
            continue
        markers.append(svc.live_marker_message(a, aligns.get((rd.live_session_id, rd.submap_id)), rd.floor))
    markers.sort(key=lambda m: m["timestamp"])

    floors_with_data = sorted({p[0] for p in db.query(LiveTrajectoryPoint.floor).filter(
        LiveTrajectoryPoint.live_session_id.in_(sids or [-1])).distinct().all()} |
                              {fr.floor for _, fr in rows} | {rd.floor for _, rd in radar_rows} |
                              {s.current_floor for s in sessions})
    active = next((s for s in reversed(sessions) if s.status == "ACTIVE"), None)
    return {
        "mission_id": m.mission_id,
        "building": svc.building_dict(db.get(MissionBuildingOutline, mission_id)),
        "active_session_id": active.live_session_id if active else None,
        "sessions": [svc.session_dict(db, s, aligns) for s in sessions],
        "floors_with_data": floors_with_data,
        "coordinates": {
            "session_frame": "submap마다 원점 = 위치 추정을 시작한 카메라 위치, X 앞·Y 왼쪽·Z 위, m",
            "geo": "정렬된 submap의 점만 geo{lat, lon, heading_deg}가 있음 (WGS84). 정렬이 없으면 null",
        },
        "trajectory_total": total, "trajectory_step": step,
        "trajectory": [svc.point_dict(p, aligns.get((p.live_session_id, p.submap_id))) for p in pts],
        "markers": markers,
        "analyzer": svc.live_analyzer.status(),
    }
