package com.firesafety.spatialmap.network;

import com.google.gson.annotations.SerializedName;
import java.util.List;

/**
 * 연암소방대 FastAPI 백엔드 API 요청/응답 DTO 모음
 * - 3단계 보안 로그인 (/api/v1/auth/login)
 * - 수집 계층 텔레메트리 전송 (/api/v1/missions/{id}/telemetry/raw & /batch)
 * - 관제 계층 지도 초기화 및 Gemma 3 4B VLM 분석 이력 조회 (/map-state, /ai-assessments)
 */
public class ApiModels {

    // 1. POST /api/v1/auth/login 요청 바디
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

    // 2. POST /api/v1/auth/login 응답 바디
    public static class LoginResponse {
        @SerializedName("access_token")
        public String accessToken;

        @SerializedName("token_type")
        public String tokenType;

        @SerializedName("role")
        public String role; // ADMIN, COMMANDER, OPERATOR

        @SerializedName("full_name")
        public String fullName;
    }

    // 3. 수집 계층(Layer 01) DetectedObject 스키마
    public static class DetectedObjectDto {
        @SerializedName("class")
        public String objectClass; // "person", "chair", "fire" 등

        @SerializedName("screen_box")
        public List<Integer> screenBox; // [x1, y1, x2, y2]

        @SerializedName("description")
        public String description;

        public DetectedObjectDto(String objectClass, List<Integer> screenBox, String description) {
            this.objectClass = objectClass;
            this.screenBox = screenBox;
            this.description = description;
        }
    }

    // 4. POST /api/v1/missions/{id}/telemetry/raw 및 /batch 요청 바디
    public static class TelemetryPayload {
        @SerializedName("timestamp")
        public String timestamp; // 예: "2026-10-12T05:20:00Z"

        @SerializedName("frame_id")
        public int frameId; // 예: 1042

        @SerializedName("detected_objects")
        public List<DetectedObjectDto> detectedObjects;

        public TelemetryPayload(String timestamp, int frameId, List<DetectedObjectDto> detectedObjects) {
            this.timestamp = timestamp;
            this.frameId = frameId;
            this.detectedObjects = detectedObjects;
        }
    }

    // 5. 텔레메트리 수집 응답 (SAVED_AND_ASSESSED)
    public static class TelemetryResponse {
        @SerializedName("status")
        public String status; // "SAVED_AND_ASSESSED"

        @SerializedName("hazard_level")
        public String hazardLevel; // "CRITICAL", "WARNING", "NORMAL"

        @SerializedName("assessment_id")
        public int assessmentId;
    }

    // 6. GET /api/v1/missions/{id}/map-state 응답 바디
    public static class MapStateResponse {
        @SerializedName("mission_id")
        public int missionId;

        @SerializedName("building_name")
        public String buildingName; // "훈련공간 A · 1F" (소방방재 테스트빌딩 A동)

        @SerializedName("markers")
        public List<PoiMarkerDto> markers;

        @SerializedName("trajectories")
        public List<TrajectoryPointDto> trajectories;
    }

    public static class PoiMarkerDto {
        @SerializedName("marker_id")
        public String markerId; // "R-01", "O-01" 등

        @SerializedName("poi_type")
        public String poiType; // "PERSON_RESCUE", "FIRE_HOTSPOT", "OBSTACLE_HAZARD"

        @SerializedName("hazard_level")
        public String hazardLevel; // "CRITICAL", "HIGH", "WARNING", "NORMAL"

        @SerializedName("situation_summary")
        public String situationSummary;

        @SerializedName("coord_x")
        public float coordX;

        @SerializedName("coord_y")
        public float coordY;

        @SerializedName("coord_z")
        public float coordZ;

        @SerializedName("distance_m")
        public float distanceM;

        @SerializedName("ambient_temp")
        public float ambientTemp;

        @SerializedName("observed_at")
        public String observedAt;
    }

    public static class TrajectoryPointDto {
        @SerializedName("pos_x")
        public float posX;

        @SerializedName("pos_y")
        public float posY;

        @SerializedName("pos_z")
        public float posZ;

        @SerializedName("imu_yaw")
        public float imuYaw;

        @SerializedName("timestamp")
        public String timestamp;
    }
}
