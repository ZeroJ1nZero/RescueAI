"""
실시간 공간지도 (건물 외곽선 위 경로 + Gemma 마커, 층 레이어)

흐름: 카메라(Orbbec Gemini 2) → PC(Open3D 위치 추정, edge/fire_vision live 송신) → 서버 → WebSocket → 앱

좌표 원칙 (docs/논의_건물외곽선_공간지도.md 4절)
  - 서버는 **세션 원본 좌표**(submap 원점 = 위치 추정을 시작한 지점, m, X 앞·Y 왼쪽·Z 위)를 그대로 저장한다.
  - 외곽선 정렬(진입점 위경도·진입 방향·층)은 live_alignments에 **따로** 보관하고, 조회·방송할 때만 계산한다.
  - 위치 추정이 끊겨 submap이 바뀌면 원점도 바뀌므로 정렬은 submap마다 따로 둔다 (현장책임자가 다시 찍음).
  - 층은 현장책임자가 정한 값(live_floor_events)이며, 저장 시점의 층을 경로 점·프레임에 기록한다.
"""
from datetime import datetime
from typing import Any, Dict, List, Optional

from sqlalchemy import Double, JSON, BigInteger, Boolean, DateTime, Float, ForeignKey, Index, Integer, String, Text
from sqlalchemy.orm import Mapped, mapped_column

from app.core.database import Base


class MissionBuildingOutline(Base):
    """작전 대상 건물의 위에서 본 외곽선 (앱이 VWorld·OSM 등 외부 지도 API에서 골라 올림)"""
    __tablename__ = "mission_building_outlines"

    mission_id: Mapped[int] = mapped_column(ForeignKey("missions.mission_id", ondelete="CASCADE"), primary_key=True)
    source: Mapped[str] = mapped_column(String(32), nullable=False)               # vworld / osm / manual
    source_ref: Mapped[Optional[str]] = mapped_column(String(128), nullable=True)  # 원본 건물 ID (PNU, OSM way id 등)
    name: Mapped[Optional[str]] = mapped_column(String(128), nullable=True)
    outline: Mapped[List[List[float]]] = mapped_column(JSON, nullable=False)      # [[lat, lon], ...] (WGS84)
    floors_above: Mapped[int] = mapped_column(Integer, nullable=False, default=1)
    floors_below: Mapped[int] = mapped_column(Integer, nullable=False, default=0)
    set_by: Mapped[Optional[int]] = mapped_column(ForeignKey("users.user_id"), nullable=True)
    updated_at: Mapped[datetime] = mapped_column(DateTime, default=datetime.utcnow, nullable=False)


class LiveSession(Base):
    """PC(또는 보드)가 실시간으로 보내는 탐색 세션 하나 (= 임베디드 녹화 세션 하나)"""
    __tablename__ = "live_sessions"

    live_session_id: Mapped[int] = mapped_column(Integer, primary_key=True, autoincrement=True)
    mission_id: Mapped[int] = mapped_column(ForeignKey("missions.mission_id", ondelete="CASCADE"), nullable=False)
    device_id: Mapped[str] = mapped_column(ForeignKey("devices.device_id"), nullable=False)
    session_key: Mapped[str] = mapped_column(String(96), nullable=False, unique=True)  # 임베디드 세션 폴더 이름
    status: Mapped[str] = mapped_column(String(16), nullable=False, default="ACTIVE")  # ACTIVE / ENDED
    pose_backend: Mapped[Optional[str]] = mapped_column(String(32), nullable=True)
    session_start_ms: Mapped[Optional[int]] = mapped_column(BigInteger, nullable=True)  # time_us 0의 Unix ms
    started_at: Mapped[datetime] = mapped_column(DateTime, default=datetime.utcnow, nullable=False)
    ended_at: Mapped[Optional[datetime]] = mapped_column(DateTime, nullable=True)
    last_seen_at: Mapped[Optional[datetime]] = mapped_column(DateTime, nullable=True)

    # 위치 추정 상태 (마지막으로 받은 자세 기준)
    tracking_state: Mapped[str] = mapped_column(String(16), nullable=False, default="initializing")  # tracked / lost / initializing
    tracking_reason: Mapped[Optional[str]] = mapped_column(String(64), nullable=True)
    current_submap_id: Mapped[Optional[int]] = mapped_column(Integer, nullable=True)
    trajectory_count: Mapped[int] = mapped_column(Integer, nullable=False, default=0)

    # 층 (현장책임자가 정함) + 높이 변화 알림 기준
    current_floor: Mapped[int] = mapped_column(Integer, nullable=False, default=1)
    floor_baseline_z: Mapped[Optional[float]] = mapped_column(Float, nullable=True)
    floor_baseline_submap: Mapped[Optional[int]] = mapped_column(Integer, nullable=True)
    floor_hint_sent: Mapped[bool] = mapped_column(Boolean, nullable=False, default=False)

    info: Mapped[Dict[str, Any]] = mapped_column(JSON, nullable=False)  # 송신 측이 알려 준 설정·장비 정보

    __table_args__ = (Index("idx_live_sessions_mission", "mission_id"),)


class LiveTrajectoryPoint(Base):
    """이동 경로 (세션 원본 좌표). floor는 저장 시점에 현장책임자가 정해 둔 층"""
    __tablename__ = "live_trajectory_points"

    point_id: Mapped[int] = mapped_column(BigInteger, primary_key=True, autoincrement=True)
    live_session_id: Mapped[int] = mapped_column(
        ForeignKey("live_sessions.live_session_id", ondelete="CASCADE"), nullable=False)
    seq: Mapped[int] = mapped_column(Integer, nullable=False)
    submap_id: Mapped[int] = mapped_column(Integer, nullable=False)
    floor: Mapped[int] = mapped_column(Integer, nullable=False)
    time_us: Mapped[int] = mapped_column(BigInteger, nullable=False)   # 세션 시작 기준
    timestamp: Mapped[int] = mapped_column(BigInteger, nullable=False)  # Unix ms
    x: Mapped[float] = mapped_column(Float, nullable=False)
    y: Mapped[float] = mapped_column(Float, nullable=False)
    z: Mapped[float] = mapped_column(Float, nullable=False)
    yaw_rad: Mapped[float] = mapped_column(Float, nullable=False)       # 카메라 정면 방향, +X에서 +Y로 반시계 +

    __table_args__ = (Index("idx_live_traj_session_seq", "live_session_id", "seq"),)


class LiveAlignment(Base):
    """submap 좌표 → 건물 외곽선(WGS84) 변환. 같은 submap에 여러 번 찍으면 마지막 것을 사용 (이력 보존)

    entry_latitude/longitude/heading_deg는 항상 submap 원점 기준으로 환산해 둔 값 (조회·방송 계산용).
    """
    __tablename__ = "live_alignments"

    alignment_id: Mapped[int] = mapped_column(Integer, primary_key=True, autoincrement=True)
    live_session_id: Mapped[int] = mapped_column(
        ForeignKey("live_sessions.live_session_id", ondelete="CASCADE"), nullable=False)
    submap_id: Mapped[int] = mapped_column(Integer, nullable=False)
    entry_latitude: Mapped[float] = mapped_column(Double, nullable=False)   # submap 원점(진입 지점)의 위도
    entry_longitude: Mapped[float] = mapped_column(Double, nullable=False)
    heading_deg: Mapped[float] = mapped_column(Float, nullable=False)       # submap +X(진입 방향)의 방위, 진북 기준 시계 방향
    floor: Mapped[int] = mapped_column(Integer, nullable=False)
    # 현장책임자가 실제로 찍은 값 (anchor=current: 그 순간 대원 위치·방향 / origin: submap 원점)
    anchor: Mapped[str] = mapped_column(String(16), nullable=False, default="current")
    anchor_seq: Mapped[Optional[int]] = mapped_column(Integer, nullable=True)  # anchor=current일 때 기준 경로 점
    input_latitude: Mapped[float] = mapped_column(Double, nullable=False)
    input_longitude: Mapped[float] = mapped_column(Double, nullable=False)
    input_heading_deg: Mapped[float] = mapped_column(Float, nullable=False)
    set_by: Mapped[Optional[int]] = mapped_column(ForeignKey("users.user_id"), nullable=True)
    created_at: Mapped[datetime] = mapped_column(DateTime, default=datetime.utcnow, nullable=False)

    __table_args__ = (Index("idx_live_align_session_submap", "live_session_id", "submap_id"),)


class LiveFloorEvent(Base):
    """층 전환 이력 (현장책임자 조작)"""
    __tablename__ = "live_floor_events"

    event_id: Mapped[int] = mapped_column(Integer, primary_key=True, autoincrement=True)
    live_session_id: Mapped[int] = mapped_column(
        ForeignKey("live_sessions.live_session_id", ondelete="CASCADE"), nullable=False)
    floor: Mapped[int] = mapped_column(Integer, nullable=False)
    previous_floor: Mapped[Optional[int]] = mapped_column(Integer, nullable=True)
    source: Mapped[str] = mapped_column(String(16), nullable=False)  # commander / alignment
    after_seq: Mapped[int] = mapped_column(Integer, nullable=False)  # 이 이벤트 직전까지 저장된 경로 점 수
    set_by: Mapped[Optional[int]] = mapped_column(ForeignKey("users.user_id"), nullable=True)
    note: Mapped[Optional[str]] = mapped_column(Text, nullable=True)
    created_at: Mapped[datetime] = mapped_column(DateTime, default=datetime.utcnow, nullable=False)


class LiveFrame(Base):
    """Gemma 분석용 실시간 스냅샷 (raw_telemetry_logs 한 행에 붙는 위치 정보)

    points_path: 스냅샷 픽셀 격자(stride 간격)마다 깊이 카메라 좌표 3D 점(float16, NaN=없음)을 담은 .npy.
                 Gemma가 찾은 screen_box 안의 점 중앙값을 T_map_from_depth로 옮겨 마커 위치(m)를 만든다.
    """
    __tablename__ = "live_frames"

    log_id: Mapped[int] = mapped_column(
        ForeignKey("raw_telemetry_logs.log_id", ondelete="CASCADE"), primary_key=True)
    live_session_id: Mapped[int] = mapped_column(
        ForeignKey("live_sessions.live_session_id", ondelete="CASCADE"), nullable=False)
    frame_index: Mapped[int] = mapped_column(Integer, nullable=False)
    time_us: Mapped[int] = mapped_column(BigInteger, nullable=False)
    timestamp: Mapped[int] = mapped_column(BigInteger, nullable=False)
    floor: Mapped[int] = mapped_column(Integer, nullable=False)
    submap_id: Mapped[Optional[int]] = mapped_column(Integer, nullable=True)            # 자세 없으면 NULL
    T_map_from_depth: Mapped[Optional[List[List[float]]]] = mapped_column(JSON, nullable=True)
    points_path: Mapped[Optional[str]] = mapped_column(String(255), nullable=True)
    points_stride: Mapped[Optional[int]] = mapped_column(Integer, nullable=True)
    created_at: Mapped[datetime] = mapped_column(DateTime, default=datetime.utcnow, nullable=False)

    __table_args__ = (Index("idx_live_frames_session_time", "live_session_id", "time_us"),)


class LiveRadarDetection(Base):
    """레이더(TI IWR6843) 움직임 감지 한 건 (raw_telemetry_logs 한 행에 붙는 위치 정보)

    송신 측이 움직이는 점 무리를 최근 카메라 자세로 세션 원본 좌표(m)에 놓아 보낸다.
    position_frame=device: 아직 위치 추정이 없어 장치 기준 좌표 (submap_id NULL).
    가까운 곳에서 이어지는 감지는 같은 레이더 마커(ai_assessments 한 행)로 묶는다 (assessment_id).
    """
    __tablename__ = "live_radar_detections"

    log_id: Mapped[int] = mapped_column(
        ForeignKey("raw_telemetry_logs.log_id", ondelete="CASCADE"), primary_key=True)
    live_session_id: Mapped[int] = mapped_column(
        ForeignKey("live_sessions.live_session_id", ondelete="CASCADE"), nullable=False)
    assessment_id: Mapped[Optional[int]] = mapped_column(
        ForeignKey("ai_assessments.assessment_id", ondelete="SET NULL"), nullable=True)
    time_us: Mapped[int] = mapped_column(BigInteger, nullable=False)
    timestamp: Mapped[int] = mapped_column(BigInteger, nullable=False)
    floor: Mapped[int] = mapped_column(Integer, nullable=False)
    submap_id: Mapped[Optional[int]] = mapped_column(Integer, nullable=True)
    position_frame: Mapped[str] = mapped_column(String(16), nullable=False)   # session / device
    x: Mapped[float] = mapped_column(Float, nullable=False)
    y: Mapped[float] = mapped_column(Float, nullable=False)
    z: Mapped[float] = mapped_column(Float, nullable=False)
    range_m: Mapped[Optional[float]] = mapped_column(Float, nullable=True)
    num_points: Mapped[Optional[int]] = mapped_column(Integer, nullable=True)
    created_at: Mapped[datetime] = mapped_column(DateTime, default=datetime.utcnow, nullable=False)

    __table_args__ = (Index("idx_live_radar_session_time", "live_session_id", "time_us"),
                      Index("idx_live_radar_assessment", "assessment_id"))
