package com.example.rescueai;

import com.google.gson.annotations.SerializedName;
import java.util.List;

/**
 * 연암소방대 FastAPI 백엔드 API 요청/응답 DTO 모음 (package: com.example.capston)
 */
public class ApiModels {

    public static class LoginRequest {
        @SerializedName("service_number")
        public String serviceNumber;

        @SerializedName("pin")
        public String pin;

        public LoginRequest(String serviceNumber, String pin) {
            this.serviceNumber = serviceNumber;
            this.pin = pin;
        }
    }

    public static class LoginResponse {
        @SerializedName("access_token")
        public String accessToken;

        @SerializedName("token_type")
        public String tokenType;

        @SerializedName("role")
        public String role;

        @SerializedName("full_name")
        public String fullName;
    }

    public static class DetectedObjectDto {
        @SerializedName("class")
        public String objectClass;

        @SerializedName("screen_box")
        public List<Integer> screenBox;

        @SerializedName("description")
        public String description;

        public DetectedObjectDto(String objectClass, List<Integer> screenBox, String description) {
            this.objectClass = objectClass;
            this.screenBox = screenBox;
            this.description = description;
        }
    }

    public static class TelemetryPayload {
        @SerializedName("timestamp")
        public String timestamp;

        @SerializedName("frame_id")
        public int frameId;

        @SerializedName("detected_objects")
        public List<DetectedObjectDto> detectedObjects;

        public TelemetryPayload(String timestamp, int frameId, List<DetectedObjectDto> detectedObjects) {
            this.timestamp = timestamp;
            this.frameId = frameId;
            this.detectedObjects = detectedObjects;
        }
    }

    public static class TelemetryResponse {
        @SerializedName("status")
        public String status;

        @SerializedName("hazard_level")
        public String hazardLevel;

        @SerializedName("assessment_id")
        public int assessmentId;
    }

    /** GET /missions/{id}/map-state (server schemas/telemetry.py MapMissionStateResponse) */
    public static class MapStateResponse {
        @SerializedName("mission_id") public int missionId;
        public String title;
        public String status;
        @SerializedName("building_id") public int buildingId;
        @SerializedName("device_id") public String deviceId;
        @SerializedName("current_location") public Coord currentLocation;
        @SerializedName("current_yaw") public Double currentYaw;
        public List<Coord> trajectory;
        @SerializedName("active_markers") public List<MapMarker> activeMarkers;
    }

    public static class Coord {
        public double x;
        public double y;
        public double z;
    }

    /**
     * Gemma 마커 — map-state active_markers 와 WebSocket AI_MARKER_ALERT 공통 형식 (server services/markers.py).
     * 실시간 세션 마커는 floor·live_session_id·map_position(세션 좌표 m, submap)이 더 붙어 온다.
     */
    public static class MapMarker {
        @SerializedName("assessment_id") public int assessmentId;
        @SerializedName("mission_id") public int missionId;
        public long timestamp;
        @SerializedName("frame_id") public Integer frameId;
        @SerializedName("hazard_level") public String hazardLevel;
        @SerializedName("poi_type") public String poiType;
        public String title;
        public String summary;
        @SerializedName("action_recommendation") public String actionRecommendation;
        public Coord coord;
        @SerializedName("snapshot_url") public String snapshotUrl;
        @SerializedName("detected_objects") public List<LiveMapModels.DetectedObject> detectedObjects;
        @SerializedName("live_session_id") public Integer liveSessionId;
        public Integer floor;
        @SerializedName("map_position") public MapPosition mapPosition;
        /** 마커를 만든 센서: gemma(사진 분석, 기본) / radar(레이더 움직임 감지) */
        public String source;
        /** source=radar일 때만: 감지 횟수·거리 (GET /live, WebSocket) */
        public RadarInfo radar;
        /** GET /live: 고정 장치 세션에서 한동안 다시 보이지 않은 마커 ('최신만'에서 숨김) */
        public boolean stale;

        public boolean isRadar() { return MARKER_SOURCE_RADAR.equals(source); }
    }

    public static final String MARKER_SOURCE_RADAR = "radar";

    public static class RadarInfo {
        public Integer hits;
        @SerializedName("range_m") public Double rangeM;
        @SerializedName("azimuth_deg") public Double azimuthDeg;
        @SerializedName("num_points") public Integer numPoints;
        @SerializedName("last_timestamp") public Long lastTimestamp;
    }

    public static class MapPosition {
        public double x;
        public double y;
        public double z;
        @SerializedName("submap_id") public Integer submapId;
        /** object_depth(물체 깊이로 계산) / camera_position(카메라 위치) */
        public String source;
        @SerializedName("range_m") public Double rangeM;
    }

    /** GET /missions/active */
    public static class MissionDto {
        @SerializedName("mission_id") public int missionId;
        public String title;
        public String status;
        @SerializedName("building_id") public int buildingId;
        @SerializedName("device_id") public String deviceId;
    }
}
