package com.example.rescueai;

import com.google.gson.annotations.SerializedName;

import java.util.ArrayList;
import java.util.List;

/**
 * 서버 MariaDB / map_data JSON 규격과 동일한 로컬 SQLite DB 및 JSON 직렬화 모델 모음.
 * - buildings / spatial_maps / missions / session_maps / session_trajectory_points
 *   / session_map_points / session_map_alignments / ai_assessments / detection_events
 */
public class SpatialMapModels {

    public static class ExportBundle {
        @SerializedName("mission")
        public MissionRecord mission;

        @SerializedName("building")
        public BuildingRecord building;

        @SerializedName("buildings")
        public List<BuildingRecord> buildings;

        @SerializedName("floor_plans")
        public List<FloorPlanRecord> floorPlans;

        @SerializedName("sessions")
        public List<SessionMapRecord> sessions;

        @SerializedName("markers")
        public List<GemmaAssessment> markers;

        @SerializedName("detection_events")
        public List<DetectionEventRecord> detectionEvents;
    }

    public static class MissionRecord {
        @SerializedName("mission_id")
        public int missionId;

        @SerializedName("building_id")
        public int buildingId;

        @SerializedName("device_id")
        public String deviceId;

        @SerializedName("commander_id")
        public int commanderId;

        public String title;

        @SerializedName("start_time")
        public String startTime;

        @SerializedName("end_time")
        public String endTime;

        public String status;
    }

    public static class BuildingRecord {
        @SerializedName("building_id")
        public int buildingId;

        public String name;
        public String address;

        @SerializedName("floors_count")
        public int floorsCount = 1;

        public String description;

        @SerializedName("created_at")
        public String createdAt;

        public double latitude;
        public double longitude;

        /** 앱 내 도면 프리셋 식별자 (TRAINING_A / CORRIDOR_B / OPEN_HALL_C / CUSTOM) */
        @SerializedName("layout_preset")
        public String layoutPreset = "TRAINING_A";
    }

    public static class FloorPlanRecord {
        @SerializedName("map_id")
        public int mapId;

        @SerializedName("building_id")
        public int buildingId;

        public int floor = 1;

        @SerializedName("file_path")
        public String filePath;

        @SerializedName("scale_factor")
        public float scaleFactor = 1.0f;

        @SerializedName("origin_x")
        public float originX = 0f;

        @SerializedName("origin_y")
        public float originY = 0f;

        @SerializedName("origin_z")
        public float originZ = 0f;

        @SerializedName("created_at")
        public String createdAt;

        @SerializedName("floor_plan_image")
        public String floorPlanImage;

        @SerializedName("width_meter")
        public float widthMeter = 30.0f;

        @SerializedName("height_meter")
        public float heightMeter = 20.0f;
    }

    public static class SessionMapRecord {
        @SerializedName("session_map_id")
        public int sessionMapId;

        @SerializedName("mission_id")
        public int missionId;

        @SerializedName("session_key")
        public String sessionKey;

        @SerializedName("schema_version")
        public String schemaVersion;

        @SerializedName("result_status")
        public String resultStatus;

        public int synthetic;

        @SerializedName("hdf5_sha256")
        public String hdf5Sha256;

        @SerializedName("source_kind")
        public String sourceKind;

        @SerializedName("source_name")
        public String sourceName;

        @SerializedName("device_note")
        public String deviceNote;

        @SerializedName("coordinate_frame")
        public String coordinateFrame;

        @SerializedName("origin_note")
        public String originNote;

        @SerializedName("trajectory_source")
        public String trajectorySource;

        @SerializedName("trajectory_count")
        public int trajectoryCount;

        @SerializedName("trajectory_length_m")
        public float trajectoryLengthM;

        @SerializedName("radar_point_count")
        public int radarPointCount;

        @SerializedName("radar_raw_point_count")
        public int radarRawPointCount;

        @SerializedName("radar_voxel_m")
        public float radarVoxelM;

        @SerializedName("created_at")
        public String createdAt;

        public List<TrajectoryPointRecord> trajectory;

        @SerializedName("radar_points")
        public List<RadarPointRecord> radarPoints;

        public SessionAlignmentRecord alignment;
    }

    public static class TrajectoryPointRecord {
        public int seq;

        @SerializedName("submap_id")
        public int submapId;

        @SerializedName("time_us")
        public long timeUs;

        public long timestamp;
        public float x;
        public float y;
        public float z;

        @SerializedName("yaw_rad")
        public float yawRad;
    }

    public static class RadarPointRecord {
        public String sensor = "radar";

        @SerializedName("submap_id")
        public int submapId;

        public float x;
        public float y;
        public float z;

        @SerializedName("hit_count")
        public int hitCount = 1;

        @SerializedName("mean_intensity")
        public float meanIntensity = 0.7f;

        @SerializedName("first_time_us")
        public long firstTimeUs;

        @SerializedName("last_time_us")
        public long lastTimeUs;
    }

    public static class SessionAlignmentRecord {
        @SerializedName("session_map_id")
        public int sessionMapId;

        /** unset / estimated / confirmed */
        public String status = "confirmed";

        @SerializedName("entry_latitude")
        public double entryLatitude;

        @SerializedName("entry_longitude")
        public double entryLongitude;

        /** 진북(0°) 기준 시계 방향 방위각 (세션 +X 전방 방향): 0=북, 90=동, 180=남, 270=서 */
        @SerializedName("entry_heading_deg")
        public float entryHeadingDeg = 0f;

        /** 건물 평면도 기준 진입지점 동쪽(X) 좌표 (m) */
        @SerializedName("offset_east_m")
        public float offsetEastM = 7.5f;

        /** 건물 평면도 기준 진입지점 북쪽(Y) 좌표 (m) */
        @SerializedName("offset_north_m")
        public float offsetNorthM = 1.5f;

        @SerializedName("building_id")
        public int buildingId = 1;

        public int floor = 1;

        @SerializedName("outline_source")
        public String outlineSource = "commander_manual";

        public String note;

        @SerializedName("updated_at")
        public String updatedAt;
    }

    public static class DetectionEventRecord {
        @SerializedName("event_id")
        public int eventId;

        @SerializedName("mission_id")
        public int missionId;

        @SerializedName("device_id")
        public String deviceId;

        public long timestamp;

        @SerializedName("event_type")
        public String eventType;

        public Float confidence;

        @SerializedName("coord_x")
        public float coordX;

        @SerializedName("coord_y")
        public float coordY;

        @SerializedName("coord_z")
        public float coordZ;

        @SerializedName("max_temperature")
        public Float maxTemperature;

        @SerializedName("snapshot_path")
        public String snapshotPath;

        @SerializedName("created_at")
        public String createdAt;

        @SerializedName("snapshot_file")
        public String snapshotFile;
    }

    /** 건물 평면도 문/출입구 정의 (도면 프리셋별 좌표는 비율 0..1) */
    public static class DoorMarker {
        public final String label;
        public final float startNormX;
        public final float startNormY;
        public final float endNormX;
        public final float endNormY;
        public final float entryEastRatio;
        public final float entryNorthRatio;
        public final float defaultHeadingDeg;
        public final boolean isEmergencyExit;

        public DoorMarker(String label,
                          float startNormX, float startNormY,
                          float endNormX, float endNormY,
                          float entryEastRatio, float entryNorthRatio,
                          float defaultHeadingDeg, boolean isEmergencyExit) {
            this.label = label;
            this.startNormX = startNormX;
            this.startNormY = startNormY;
            this.endNormX = endNormX;
            this.endNormY = endNormY;
            this.entryEastRatio = entryEastRatio;
            this.entryNorthRatio = entryNorthRatio;
            this.defaultHeadingDeg = defaultHeadingDeg;
            this.isEmergencyExit = isEmergencyExit;
        }
    }

    /** DB에서 조합해 지도 렌더링에 전달하는 통합 스냅샷 */
    public static class SpatialMapSnapshot {
        public BuildingRecord building;
        public FloorPlanRecord floorPlan;
        public SessionMapRecord session;
        public SessionAlignmentRecord alignment;
        public List<TrajectoryPointRecord> trajectory = new ArrayList<>();
        public List<RadarPointRecord> radarPoints = new ArrayList<>();
        public List<GemmaAssessment> assessments = new ArrayList<>();
        public List<DetectionEventRecord> detectionEvents = new ArrayList<>();
        /** 서버 건물 외곽선 (layoutPreset SERVER_OUTLINE): 건물 평면도 좌표 {east m, north m} */
        public List<float[]> outlineEN = new ArrayList<>();
    }
}
