from typing import Any, Dict, List, Optional

from pydantic import BaseModel, Field


class DataSourceInfo(BaseModel):
    kind: str = Field(..., description="onboard_sensors(현장 장비) / public_dataset(공개 데이터셋)")
    name: Optional[str] = None
    url: Optional[str] = None
    license: Optional[str] = Field(None, description="공개 데이터셋이면 표시 의무가 있는 라이선스")
    citation: Optional[str] = None
    device_note: Optional[str] = Field(None, description="수집 장비 설명 (예: Gemini 2 데이터 아님)")


class CoordinateInfo(BaseModel):
    frame: str = Field(..., description="세션 자체 좌표계 (X 앞, Y 왼쪽, Z 위, m)")
    origin: str = Field(..., description="원점 의미 (세션 시작 = 진입 지점)")
    unit: str = "m"
    submaps_note: str = "submap_id가 다르면 서로 정합되지 않은 독립 좌표 — 같은 좌표로 겹쳐 그리지 말 것"


class SessionMapSummary(BaseModel):
    session_map_id: int
    mission_id: int
    session_key: str
    schema_version: str
    result_status: str = Field(..., description="complete / partial (partial이면 일부 센서·기능 없음)")
    synthetic: bool
    source: DataSourceInfo
    trajectory_source: Optional[str] = Field(None, description="wheel_odometry / camera_pose 등")
    trajectory_count: int
    trajectory_length_m: float
    radar_point_count: int = Field(..., description="DB에 저장된 레이더 격자(복셀) 수")
    radar_raw_point_count: int = Field(..., description="session.h5의 레이더 지도 점 수")
    radar_voxel_m: Optional[float] = None
    bounds: Optional[Dict[str, List[float]]] = Field(None, description="{min:[x,y,z], max:[x,y,z]} 세션 좌표")
    created_at: str


class TrajectoryPoint(BaseModel):
    seq: int
    submap_id: int
    time_us: int = Field(..., description="세션 시작 기준 마이크로초")
    timestamp: int = Field(..., description="Unix ms")
    x: float
    y: float
    z: float
    yaw_rad: float = Field(..., description="Z축 회전, +X(앞)에서 +Y(왼쪽)으로 반시계 +")


class MapPoint(BaseModel):
    submap_id: int
    x: float
    y: float
    z: float
    hit_count: int = Field(..., description="이 격자에 들어간 원본 레이더 점 수 (클수록 반복 관측된 반사면)")
    mean_intensity: Optional[float] = None


class MapAlignment(BaseModel):
    status: str = Field(..., description="unset(정렬 없음) / estimated / confirmed")
    entry_latitude: Optional[float] = None
    entry_longitude: Optional[float] = None
    entry_heading_deg: Optional[float] = Field(None, description="세션 +X 방향의 방위 (진북 기준 시계 방향)")
    offset_east_m: Optional[float] = None
    offset_north_m: Optional[float] = None
    building_id: Optional[int] = None
    outline_source: Optional[str] = None
    note: Optional[str] = None


class SessionMapDetail(SessionMapSummary):
    coordinates: CoordinateInfo
    features: Dict[str, Any]
    warnings: List[str]
    trajectory: List[TrajectoryPoint]
    radar_points: List[MapPoint]
    radar_points_returned: int
    radar_points_note: str
    alignment: MapAlignment
