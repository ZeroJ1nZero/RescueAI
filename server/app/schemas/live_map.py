"""실시간 공간지도 요청 형식 (송신 측 → 서버, 앱 → 서버)"""
from typing import Any, Dict, List, Literal, Optional

from pydantic import BaseModel, Field, field_validator, model_validator


# ---------------------------------------------------------------- 송신 측(PC/보드) → 서버
class LiveSessionOpen(BaseModel):
    session_key: str = Field(..., min_length=1, max_length=96, pattern=r"^[A-Za-z0-9._-]+$",
                             description="임베디드 세션 폴더 이름 (예: 20261214T071500-1a2b3c4d5e6f)")
    pose_backend: Optional[str] = Field(None, max_length=32, description="open3d / synthetic / disabled")
    session_start_ms: Optional[int] = Field(None, description="time_us 0에 해당하는 Unix ms (송신 측 시계)")
    info: Dict[str, Any] = Field(default_factory=dict, description="송신 측 설정·장비 정보 (그대로 보관)")


class LivePose(BaseModel):
    time_us: int = Field(..., ge=0, description="세션 시작 기준 마이크로초")
    timestamp: int = Field(..., description="Unix ms")
    status: str = Field(..., max_length=24, description="tracked / lost / initializing / invalid_sync / disabled")
    reason: Optional[str] = Field(None, max_length=64)
    submap_id: Optional[int] = Field(None, ge=0)
    position: Optional[List[float]] = Field(None, min_length=3, max_length=3, description="[x, y, z] m, submap 좌표")
    yaw_rad: Optional[float] = Field(None, description="카메라 정면 방향, +X에서 +Y로 반시계 +")

    @model_validator(mode="after")
    def _tracked_needs_pose(self):
        if self.status == "tracked":
            if self.submap_id is None or self.position is None or self.yaw_rad is None:
                raise ValueError("tracked 자세에는 submap_id, position, yaw_rad가 필요합니다")
            if not all(abs(v) < 1e5 for v in (*self.position, self.yaw_rad)):
                raise ValueError("position/yaw_rad 값이 범위를 벗어났습니다")
        return self


class LivePoseBatch(BaseModel):
    poses: List[LivePose] = Field(..., min_length=1, max_length=500)


class LiveFramePose(BaseModel):
    submap_id: int = Field(..., ge=0)
    T_map_from_depth: List[List[float]] = Field(..., description="4x4, 깊이 카메라 → submap 좌표")


class LivePoints(BaseModel):
    shape: List[int] = Field(..., description="[행, 열, 3] — 스냅샷 픽셀 (stride 간격) 격자")
    dtype: Literal["float16"] = "float16"
    encoding: Literal["zlib+base64"] = "zlib+base64"
    data: str = Field(..., description="little-endian float16 [행, 열, 3] 바이트를 zlib 압축 후 base64. NaN = 깊이 없음")


class LiveFrameIn(BaseModel):
    frame_index: int = Field(..., ge=0, description="세션 안 컬러 프레임 순번")
    time_us: int = Field(..., ge=0)
    timestamp: int = Field(..., description="Unix ms")
    jpeg: str = Field(..., max_length=4_000_000, description="RGB 스냅샷 JPEG base64")
    pose: Optional[LiveFramePose] = Field(None, description="이 프레임의 카메라 자세 (위치 추정 실패 시 null)")
    points: Optional[LivePoints] = Field(None, description="스냅샷 픽셀 격자의 3D 점 (깊이 카메라 좌표, m)")
    points_stride: Optional[int] = Field(None, ge=1, le=32, description="points 격자 간격 (픽셀)")


class LiveRadarDetectionIn(BaseModel):
    """레이더 움직임 감지 한 건 (송신 측이 최근 카메라 자세로 세션 좌표에 놓은 값)"""
    time_us: int = Field(..., ge=0, description="세션 시작 기준 마이크로초")
    timestamp: int = Field(..., description="Unix ms")
    position: List[float] = Field(..., min_length=3, max_length=3,
                                  description="[x, y, z] m. session: submap 좌표 / device: 장치 기준 (X 앞·Y 왼쪽·Z 위)")
    position_frame: Literal["session", "device"] = "session"
    submap_id: Optional[int] = Field(None, ge=0, description="position_frame=session일 때 submap")
    pose_age_ms: Optional[int] = Field(None, ge=0, description="사용한 카메라 자세가 감지보다 얼마나 오래됐는지")
    position_radar: Optional[List[float]] = Field(None, min_length=3, max_length=3,
                                                  description="레이더 기준 [x 오른쪽, y 앞, z 위] m")
    range_m: Optional[float] = Field(None, ge=0, le=100)
    azimuth_deg: Optional[float] = None
    elevation_deg: Optional[float] = None
    num_points: Optional[int] = Field(None, ge=0, le=10000)
    num_frames: Optional[int] = Field(None, ge=0, le=1000)
    doppler_mps: Optional[float] = None
    snr_db: Optional[float] = None
    points: Optional[List[List[float]]] = Field(None, max_length=64, description="[[x, y, z, doppler, snr], ...] 레이더 기준")

    @model_validator(mode="after")
    def _check(self):
        if not all(abs(v) < 1e5 for v in self.position):
            raise ValueError("position 값이 범위를 벗어났습니다")
        if self.position_frame == "session" and self.submap_id is None:
            raise ValueError("position_frame=session이면 submap_id가 필요합니다")
        return self


class LiveRadarBatch(BaseModel):
    detections: List[LiveRadarDetectionIn] = Field(..., min_length=1, max_length=50)


# ---------------------------------------------------------------- 앱(현장책임자) → 서버
class BuildingOutlineIn(BaseModel):
    source: str = Field(..., max_length=32, description="vworld / osm / manual")
    source_ref: Optional[str] = Field(None, max_length=128, description="원본 건물 식별자 (PNU, OSM way id 등)")
    name: Optional[str] = Field(None, max_length=128)
    outline: List[List[float]] = Field(..., min_length=3, max_length=5000,
                                       description="외곽선 꼭짓점 [[위도, 경도], ...] (WGS84). 닫지 않아도 됨")
    floors_above: int = Field(1, ge=1, le=200, description="지상 층수")
    floors_below: int = Field(0, ge=0, le=20, description="지하 층수")

    @field_validator("outline")
    @classmethod
    def _latlon(cls, v):
        for p in v:
            if len(p) != 2 or not (-90 <= p[0] <= 90 and -180 <= p[1] <= 180):
                raise ValueError("outline 각 점은 [위도, 경도]입니다")
        return v


class AlignmentIn(BaseModel):
    latitude: float = Field(..., ge=-90, le=90, description="외곽선 위에 찍은 대원 위치 위도")
    longitude: float = Field(..., ge=-180, le=180)
    heading_deg: float = Field(..., ge=-360, le=720, description="화살표 방향 = 대원(카메라)이 바라보는 방향, 진북 기준 시계 방향 도")
    floor: int = Field(..., description="그 위치의 층 (지상 1, 2, ... / 지하 -1, -2, ...)")
    anchor: Literal["current", "origin"] = Field(
        "current", description="current(기본): 찍은 점·방향 = 지금 대원 위치·방향 (가장 최근 경로 점). "
                               "origin: 찍은 점·방향 = submap 원점(위치 추정을 시작한 곳)과 그때의 방향")


class FloorIn(BaseModel):
    floor: int = Field(..., description="새 층 (지상 1, 2, ... / 지하 -1, -2, ...)")
    note: Optional[str] = Field(None, max_length=200, description="예: 무전 '3층 도착'")
