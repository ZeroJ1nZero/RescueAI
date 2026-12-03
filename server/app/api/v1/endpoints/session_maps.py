"""
세션 지도 API — 임베디드 세션(session.h5)에서 가져온 이동 경로·레이더 점군

좌표는 세션 자체 좌표(진입 지점 원점, m, X 앞·Y 왼쪽·Z 위)입니다.
건물 외곽선 위에 겹치는 정렬은 alignment에 따로 있으며, 현재는 status=unset(정렬 없음)입니다.
"""
from typing import List

from fastapi import APIRouter, Depends, HTTPException, Query, status
from sqlalchemy.orm import Session

from app.api.deps import get_current_officer
from app.core.database import get_db
from app.models.session_map import SessionMap, SessionMapAlignment, SessionMapPoint, SessionTrajectoryPoint
from app.models.user import User
from app.schemas.session_map import (
    CoordinateInfo,
    DataSourceInfo,
    MapAlignment,
    MapPoint,
    SessionMapDetail,
    SessionMapSummary,
    TrajectoryPoint,
)

router = APIRouter(prefix="/missions", tags=["세션 지도 (경로·레이더 점군)"])


def _summary(m: SessionMap) -> dict:
    return dict(
        session_map_id=m.session_map_id, mission_id=m.mission_id, session_key=m.session_key,
        schema_version=m.schema_version, result_status=m.result_status, synthetic=m.synthetic,
        source=DataSourceInfo(kind=m.source_kind, name=m.source_name, url=m.source_url, license=m.source_license,
                              citation=m.source_citation, device_note=m.device_note),
        trajectory_source=m.trajectory_source, trajectory_count=m.trajectory_count,
        trajectory_length_m=m.trajectory_length_m, radar_point_count=m.radar_point_count,
        radar_raw_point_count=m.radar_raw_point_count, radar_voxel_m=m.radar_voxel_m, bounds=m.bounds,
        created_at=m.created_at.isoformat() + "Z",
    )


def _alignment(a: SessionMapAlignment | None) -> MapAlignment:
    if a is None:
        return MapAlignment(status="unset", note="건물 외곽선 정렬 미구현 — 세션 좌표만 사용")
    return MapAlignment(status=a.status, entry_latitude=a.entry_latitude, entry_longitude=a.entry_longitude,
                        entry_heading_deg=a.entry_heading_deg, offset_east_m=a.offset_east_m,
                        offset_north_m=a.offset_north_m, building_id=a.building_id,
                        outline_source=a.outline_source, note=a.note)


def _get_map(db: Session, mission_id: int, session_map_id: int) -> SessionMap:
    m = db.query(SessionMap).filter(SessionMap.session_map_id == session_map_id,
                                    SessionMap.mission_id == mission_id).first()
    if not m:
        raise HTTPException(status_code=status.HTTP_404_NOT_FOUND, detail="세션 지도를 찾을 수 없습니다.")
    return m


@router.get(
    "/{mission_id}/session-maps",
    response_model=List[SessionMapSummary],
    summary="[모바일 지도 앱용] 작전의 세션 지도 목록",
    description="작전에 가져온 임베디드 세션마다 경로·레이더 점군 요약(점 수, 범위, 데이터 출처·라이선스)을 돌려줍니다.",
)
def list_session_maps(mission_id: int, db: Session = Depends(get_db), officer: User = Depends(get_current_officer)):
    maps = db.query(SessionMap).filter(SessionMap.mission_id == mission_id).order_by(SessionMap.session_map_id).all()
    return [SessionMapSummary(**_summary(m)) for m in maps]


@router.get(
    "/{mission_id}/session-maps/{session_map_id}",
    response_model=SessionMapDetail,
    summary="[모바일 지도 앱용] 세션 지도 상세 (이동 경로 + 레이더 점군)",
    description="세션 좌표(진입 지점 원점, m)의 이동 경로 전체와 레이더 점군 격자를 돌려줍니다. "
                "점군이 max_points보다 많으면 반복 관측(hit_count)이 많은 격자부터 돌려줍니다.",
)
def get_session_map(
    mission_id: int,
    session_map_id: int,
    max_points: int = Query(20000, ge=0, le=200000, description="레이더 격자 최대 개수"),
    min_hits: int = Query(1, ge=1, description="이 값 이상 관측된 격자만 (잡음 줄이기)"),
    db: Session = Depends(get_db),
    officer: User = Depends(get_current_officer),
):
    m = _get_map(db, mission_id, session_map_id)
    traj = db.query(SessionTrajectoryPoint).filter(
        SessionTrajectoryPoint.session_map_id == m.session_map_id).order_by(SessionTrajectoryPoint.seq).all()
    pts = db.query(SessionMapPoint).filter(
        SessionMapPoint.session_map_id == m.session_map_id, SessionMapPoint.sensor == "radar",
        SessionMapPoint.hit_count >= min_hits,
    ).order_by(SessionMapPoint.hit_count.desc(), SessionMapPoint.point_id).limit(max_points).all()
    return SessionMapDetail(
        **_summary(m),
        coordinates=CoordinateInfo(frame=m.coordinate_frame, origin=m.origin_note),
        features=m.features or {}, warnings=m.warnings or [],
        trajectory=[TrajectoryPoint(seq=t.seq, submap_id=t.submap_id, time_us=t.time_us, timestamp=t.timestamp,
                                    x=t.x, y=t.y, z=t.z, yaw_rad=t.yaw_rad) for t in traj],
        radar_points=[MapPoint(submap_id=p.submap_id, x=p.x, y=p.y, z=p.z, hit_count=p.hit_count,
                               mean_intensity=p.mean_intensity) for p in pts],
        radar_points_returned=len(pts),
        radar_points_note=f"{m.radar_voxel_m or '-'} m 격자 평균 위치. 원본 점 전체는 session.h5 /map/radar_points",
        alignment=_alignment(m.alignment),
    )


@router.get(
    "/{mission_id}/session-maps/{session_map_id}/alignment",
    response_model=MapAlignment,
    summary="[모바일 지도 앱용] 세션 좌표 → 건물 외곽선 정렬 정보",
    description="진입 GPS·방위·수동 보정값. 아직 정렬을 구현하지 않아 status=unset을 돌려줍니다 (자리만 마련).",
)
def get_session_map_alignment(mission_id: int, session_map_id: int, db: Session = Depends(get_db),
                              officer: User = Depends(get_current_officer)):
    return _alignment(_get_map(db, mission_id, session_map_id).alignment)
