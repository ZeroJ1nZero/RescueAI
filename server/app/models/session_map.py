"""
임베디드 세션 지도 (session.h5 + map.json에서 가져온 경로·점군)

좌표는 모두 **세션 자체 좌표**입니다.
  - 원점: 세션 시작 지점(진입 지점), 단위 m
  - 축: map_local (X 앞, Y 왼쪽, Z 위) — 임베디드 HDF5 규격과 같음
  - submap마다 독립 원점. 서로 정합되지 않은 submap을 같은 좌표로 겹쳐 해석하지 않음

건물 외곽선 정렬(진입 GPS·방위·보정)은 원본 좌표를 바꾸지 않고 session_map_alignments에 따로 둡니다.
(이번 단계는 자리만 마련, 정렬 계산은 하지 않음 — docs/논의_건물외곽선_공간지도.md)
"""
from datetime import datetime
from typing import Any, Dict, List, Optional, TYPE_CHECKING

from sqlalchemy import Double, JSON, BigInteger, Boolean, DateTime, Float, ForeignKey, Index, Integer, String, Text
from sqlalchemy.orm import Mapped, mapped_column, relationship

from app.core.database import Base

if TYPE_CHECKING:
    from app.models.mission import Mission


class SessionMap(Base):
    __tablename__ = "session_maps"

    session_map_id: Mapped[int] = mapped_column(Integer, primary_key=True, autoincrement=True)
    mission_id: Mapped[int] = mapped_column(ForeignKey("missions.mission_id", ondelete="CASCADE"), nullable=False)
    session_key: Mapped[str] = mapped_column(String(96), nullable=False, unique=True)  # map.json session_id
    schema_version: Mapped[str] = mapped_column(String(16), nullable=False)
    result_status: Mapped[str] = mapped_column(String(16), nullable=False)  # complete / partial
    synthetic: Mapped[bool] = mapped_column(Boolean, nullable=False)
    hdf5_sha256: Mapped[str] = mapped_column(String(64), nullable=False)

    # 데이터 출처 (공개 데이터셋이면 라이선스·출처 표기 필수)
    source_kind: Mapped[str] = mapped_column(String(32), nullable=False)  # onboard_sensors / public_dataset
    source_name: Mapped[Optional[str]] = mapped_column(String(128), nullable=True)
    source_url: Mapped[Optional[str]] = mapped_column(String(255), nullable=True)
    source_license: Mapped[Optional[str]] = mapped_column(String(64), nullable=True)
    source_citation: Mapped[Optional[str]] = mapped_column(Text, nullable=True)
    device_note: Mapped[Optional[str]] = mapped_column(Text, nullable=True)

    coordinate_frame: Mapped[str] = mapped_column(String(255), nullable=False)
    origin_note: Mapped[str] = mapped_column(String(255), nullable=False)
    trajectory_source: Mapped[Optional[str]] = mapped_column(String(48), nullable=True)
    trajectory_count: Mapped[int] = mapped_column(Integer, default=0, nullable=False)
    trajectory_length_m: Mapped[float] = mapped_column(Float, default=0.0, nullable=False)
    radar_point_count: Mapped[int] = mapped_column(Integer, default=0, nullable=False)       # DB에 저장된 복셀 수
    radar_raw_point_count: Mapped[int] = mapped_column(Integer, default=0, nullable=False)   # HDF5 지도 점 수
    radar_voxel_m: Mapped[Optional[float]] = mapped_column(Float, nullable=True)
    bounds: Mapped[Optional[Dict[str, Any]]] = mapped_column(JSON, nullable=True)  # {"min":[x,y,z],"max":[x,y,z]}
    features: Mapped[Dict[str, Any]] = mapped_column(JSON, nullable=False)
    warnings: Mapped[List[str]] = mapped_column(JSON, nullable=False)
    session_dir: Mapped[Optional[str]] = mapped_column(String(512), nullable=True)
    created_at: Mapped[datetime] = mapped_column(DateTime, default=datetime.utcnow, nullable=False)

    mission: Mapped["Mission"] = relationship("Mission")
    trajectory: Mapped[List["SessionTrajectoryPoint"]] = relationship(
        "SessionTrajectoryPoint", cascade="all, delete-orphan", order_by="SessionTrajectoryPoint.seq")
    alignment: Mapped[Optional["SessionMapAlignment"]] = relationship(
        "SessionMapAlignment", cascade="all, delete-orphan", uselist=False)

    __table_args__ = (Index("idx_session_maps_mission", "mission_id"),)


class SessionTrajectoryPoint(Base):
    """이동 경로 (플랫폼 자세 또는 카메라 자세의 위치)"""
    __tablename__ = "session_trajectory_points"

    point_id: Mapped[int] = mapped_column(BigInteger, primary_key=True, autoincrement=True)
    session_map_id: Mapped[int] = mapped_column(
        ForeignKey("session_maps.session_map_id", ondelete="CASCADE"), nullable=False)
    seq: Mapped[int] = mapped_column(Integer, nullable=False)
    submap_id: Mapped[int] = mapped_column(Integer, nullable=False)
    time_us: Mapped[int] = mapped_column(BigInteger, nullable=False)   # 세션 시작 기준
    timestamp: Mapped[int] = mapped_column(BigInteger, nullable=False)  # Unix ms
    x: Mapped[float] = mapped_column(Float, nullable=False)
    y: Mapped[float] = mapped_column(Float, nullable=False)
    z: Mapped[float] = mapped_column(Float, nullable=False)
    yaw_rad: Mapped[float] = mapped_column(Float, nullable=False)       # map_local Z축 회전 (X축 기준 반시계 +)

    __table_args__ = (Index("idx_session_traj_map_seq", "session_map_id", "seq"),)


class SessionMapPoint(Base):
    """점군 (복셀 단위로 묶어 저장 — 원본 점 전체는 session.h5에 있음)"""
    __tablename__ = "session_map_points"

    point_id: Mapped[int] = mapped_column(BigInteger, primary_key=True, autoincrement=True)
    session_map_id: Mapped[int] = mapped_column(
        ForeignKey("session_maps.session_map_id", ondelete="CASCADE"), nullable=False)
    sensor: Mapped[str] = mapped_column(String(16), nullable=False)  # radar (나중에 depth 등)
    submap_id: Mapped[int] = mapped_column(Integer, nullable=False)
    x: Mapped[float] = mapped_column(Float, nullable=False)  # 복셀 안 점들의 평균
    y: Mapped[float] = mapped_column(Float, nullable=False)
    z: Mapped[float] = mapped_column(Float, nullable=False)
    hit_count: Mapped[int] = mapped_column(Integer, nullable=False)
    mean_intensity: Mapped[Optional[float]] = mapped_column(Float, nullable=True)
    first_time_us: Mapped[int] = mapped_column(BigInteger, nullable=False)
    last_time_us: Mapped[int] = mapped_column(BigInteger, nullable=False)

    __table_args__ = (Index("idx_session_points_map_sensor", "session_map_id", "sensor"),)


class SessionMapAlignment(Base):
    """세션 좌표 → 건물 외곽선(지리) 좌표 변환. 이번 단계에서는 자리만 마련 (status=unset)"""
    __tablename__ = "session_map_alignments"

    session_map_id: Mapped[int] = mapped_column(
        ForeignKey("session_maps.session_map_id", ondelete="CASCADE"), primary_key=True)
    status: Mapped[str] = mapped_column(String(16), default="unset", nullable=False)  # unset / estimated / confirmed
    entry_latitude: Mapped[Optional[float]] = mapped_column(Double, nullable=True)
    entry_longitude: Mapped[Optional[float]] = mapped_column(Double, nullable=True)
    entry_heading_deg: Mapped[Optional[float]] = mapped_column(Float, nullable=True)  # 진북 기준 시계 방향, 세션 +X 방향
    offset_east_m: Mapped[Optional[float]] = mapped_column(Float, nullable=True)      # 수동 보정
    offset_north_m: Mapped[Optional[float]] = mapped_column(Float, nullable=True)
    building_id: Mapped[Optional[int]] = mapped_column(ForeignKey("buildings.building_id"), nullable=True)
    outline_source: Mapped[Optional[str]] = mapped_column(String(64), nullable=True)
    note: Mapped[Optional[str]] = mapped_column(Text, nullable=True)
    updated_at: Mapped[datetime] = mapped_column(DateTime, default=datetime.utcnow, nullable=False)
