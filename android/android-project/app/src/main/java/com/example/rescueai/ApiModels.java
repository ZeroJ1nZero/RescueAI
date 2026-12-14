package com.example.rescueai;

import com.google.gson.annotations.SerializedName;
import java.util.List;

/**
 * 연암소방대 미션 2 공간지도 개발 패키지 JSON 1:1 매핑 DTO (v4.1)
 */
public class ApiModels {

    public static class TerminalCheckResponse {
        @SerializedName("terminal_id")   public String terminalId;
        @SerializedName("terminal_name") public String terminalName;
        @SerializedName("is_authorized") public boolean isAuthorized;
    }

    public static class LoginRequest {
        @SerializedName("service_number") public String serviceNumber;
        @SerializedName("pin")            public String pin;
        public LoginRequest(String serviceNumber, String pin) {
            this.serviceNumber = serviceNumber;
            this.pin = pin;
        }
    }

    public static class LoginResponse {
        @SerializedName("access_token") public String accessToken;
        @SerializedName("token_type")   public String tokenType;
        @SerializedName("expires_in")   public int expiresIn;
        @SerializedName("officer")      public OfficerInfo officer;
        @SerializedName("terminal_id")  public String terminalId;
    }

    public static class OfficerInfo {
        @SerializedName("user_id")            public int userId;
        @SerializedName("service_number")     public String serviceNumber;
        @SerializedName("full_name")          public String fullName;
        @SerializedName("rank")               public String rank;
        @SerializedName("department")         public String department;
        @SerializedName("role")               public String role;
        @SerializedName("security_clearance") public int securityClearance;
    }

    public static class MissionSummary {
        @SerializedName("mission_id")   public int missionId;
        @SerializedName("title")        public String title;
        @SerializedName("building_id")  public int buildingId;
        @SerializedName("device_id")    public String deviceId;
        @SerializedName("commander_id") public int commanderId;
        @SerializedName("start_time")   public String startTime;
        @SerializedName("end_time")     public String endTime;
        @SerializedName("status")       public String status;
    }

    public static class BuildingResponse {
        @SerializedName("building_id")  public int buildingId;
        @SerializedName("name")         public String name;
        @SerializedName("address")      public String address;
        @SerializedName("floors_count") public int floorsCount;
        @SerializedName("latitude")     public Double latitude;
        @SerializedName("longitude")    public Double longitude;
    }

    public static class Coordinate {
        @SerializedName("x") public float x;
        @SerializedName("y") public float y;
        @SerializedName("z") public float z;
    }

    public static class MapStateResponse {
        @SerializedName("mission_id")       public int missionId;
        @SerializedName("title")            public String title;
        @SerializedName("status")           public String status;
        @SerializedName("building_id")      public int buildingId;
        @SerializedName("device_id")        public String deviceId;
        @SerializedName("current_location") public Coordinate currentLocation;
        @SerializedName("current_yaw")      public Float currentYaw;
        @SerializedName("trajectory")       public List<Coordinate> trajectory;
        @SerializedName("active_markers")   public List<MapMarker> activeMarkers;
    }

    public static class MapMarker {
        @SerializedName("assessment_id")         public int assessmentId;
        @SerializedName("timestamp")             public long timestamp;
        @SerializedName("hazard_level")          public String hazardLevel;
        @SerializedName("poi_type")              public String poiType;
        @SerializedName("title")                 public String title;
        @SerializedName("summary")               public String summary;
        @SerializedName("action_recommendation") public String actionRecommendation;
        @SerializedName("coord")                 public Coordinate coord;
        @SerializedName("snapshot_url")          public String snapshotUrl;
        @SerializedName("frame_id")              public Integer frameId;
        @SerializedName("detected_objects")      public List<DetectedObject> detectedObjects;
    }

    public static class DetectedObject {
        @SerializedName("class")       public String objectClass;
        @SerializedName("screen_box")  public List<Integer> screenBox; // [x1, y1, x2, y2] 원본 사진 픽셀
        @SerializedName("description") public String description;
    }

    public static class AiAssessmentDto {
        @SerializedName("assessment_id")         public int assessmentId;
        @SerializedName("mission_id")            public int missionId;
        @SerializedName("device_id")             public String deviceId;
        @SerializedName("timestamp")             public long timestamp; // Unix ms (trajectory 매칭 키)
        @SerializedName("hazard_level")          public String hazardLevel;
        @SerializedName("situation_summary")     public String situationSummary;
        @SerializedName("human_detected")        public boolean humanDetected;
        @SerializedName("human_status")          public String humanStatus;
        @SerializedName("action_recommendation") public String actionRecommendation;
        @SerializedName("poi_type")              public String poiType;
        @SerializedName("coord_x")               public float coordX; // 사진 픽셀 (m 아님!)
        @SerializedName("coord_y")               public float coordY; // 사진 픽셀 (m 아님!)
        @SerializedName("coord_z")               public float coordZ;
        @SerializedName("snapshot_url")          public String snapshotUrl;
        @SerializedName("frame_id")              public Integer frameId;
        @SerializedName("detected_objects")      public List<DetectedObject> detectedObjects;
        @SerializedName("created_at")            public String createdAt;
    }

    public static class DataSourceInfo {
        @SerializedName("kind")        public String kind;    // public_dataset / onboard_sensors
        @SerializedName("name")        public String name;
        @SerializedName("url")         public String url;
        @SerializedName("license")     public String license; // CC BY-NC-SA 3.0
        @SerializedName("citation")    public String citation;
        @SerializedName("device_note") public String deviceNote;
    }

    public static class MapBounds {
        @SerializedName("min") public List<Float> min; // [minX, minY, minZ]
        @SerializedName("max") public List<Float> max; // [maxX, maxY, maxZ]
    }

    public static class SessionMapSummary {
        @SerializedName("session_map_id")        public int sessionMapId;
        @SerializedName("mission_id")            public int missionId;
        @SerializedName("session_key")           public String sessionKey;
        @SerializedName("schema_version")        public String schemaVersion;
        @SerializedName("result_status")         public String resultStatus;
        @SerializedName("synthetic")             public boolean synthetic;
        @SerializedName("source")                public DataSourceInfo source;
        @SerializedName("trajectory_source")     public String trajectorySource;
        @SerializedName("trajectory_count")      public int trajectoryCount;
        @SerializedName("trajectory_length_m")   public float trajectoryLengthM;
        @SerializedName("radar_point_count")     public int radarPointCount;
        @SerializedName("radar_raw_point_count") public int radarRawPointCount;
        @SerializedName("radar_voxel_m")         public Float radarVoxelM;
        @SerializedName("bounds")                public MapBounds bounds;
        @SerializedName("created_at")            public String createdAt;
    }

    public static class TrajectoryPoint {
        @SerializedName("seq")       public int seq;
        @SerializedName("submap_id") public int submapId;
        @SerializedName("time_us")   public long timeUs;
        @SerializedName("timestamp") public Long timestamp; // Unix ms
        @SerializedName("x")         public float x;        // m (+X 전진)
        @SerializedName("y")         public float y;        // m (+Y 왼쪽)
        @SerializedName("z")         public float z;        // m (+Z 위)
        @SerializedName("yaw_rad")   public float yawRad;   // rad
    }

    public static class RadarMapPoint {
        @SerializedName("submap_id")      public int submapId;
        @SerializedName("x")              public float x;
        @SerializedName("y")              public float y;
        @SerializedName("z")              public float z;
        @SerializedName("hit_count")      public int hitCount;
        @SerializedName("mean_intensity") public Float meanIntensity;
    }

    public static class MapAlignment {
        @SerializedName("status")            public String status; // unset / estimated / confirmed
        @SerializedName("entry_latitude")    public Double entryLatitude;
        @SerializedName("entry_longitude")   public Double entryLongitude;
        @SerializedName("entry_heading_deg") public Float entryHeadingDeg;
        @SerializedName("offset_east_m")     public Float offsetEastM;
        @SerializedName("offset_north_m")    public Float offsetNorthM;
        @SerializedName("building_id")       public Integer buildingId;
        @SerializedName("outline_source")    public String outlineSource;
        @SerializedName("note")              public String note;
    }

    public static class SessionMapDetail extends SessionMapSummary {
        @SerializedName("warnings")              public List<String> warnings;
        @SerializedName("trajectory")            public List<TrajectoryPoint> trajectory;
        @SerializedName("radar_points")          public List<RadarMapPoint> radarPoints;
        @SerializedName("radar_points_returned") public int radarPointsReturned;
        @SerializedName("radar_points_note")     public String radarPointsNote;
        @SerializedName("alignment")             public MapAlignment alignment;
    }
}