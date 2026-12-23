package com.example.rescueai;

import com.google.gson.JsonObject;
import com.google.gson.annotations.SerializedName;

import java.util.List;

/**
 * 실시간 공간지도 DTO — 서버 명세 docs/api_specification.md 10장 (GET /missions/{id}/live, WebSocket LIVE_*).
 * 앱은 세션 원본 좌표(x, y, z) 대신 geo(위경도)로 외곽선 위에 그린다. 높이 z는 경로 색에만 쓴다.
 */
public final class LiveMapModels {

    private LiveMapModels() {}

    public static class Geo {
        public double lat;
        public double lon;
        @SerializedName("heading_deg") public Double headingDeg;
    }

    public static class LivePoint {
        @SerializedName("live_session_id") public int liveSessionId;
        public int seq;
        @SerializedName("submap_id") public int submapId;
        public int floor;
        @SerializedName("time_us") public long timeUs;
        public long timestamp;
        public double x;
        public double y;
        public double z;
        @SerializedName("yaw_rad") public Double yawRad;
        public Geo geo;
    }

    public static class DetectedObject {
        @SerializedName("class") public String objectClass;
        @SerializedName("screen_box") public List<Double> screenBox;
        public String description;
    }

    public static class LiveMarker {
        @SerializedName("assessment_id") public int assessmentId;
        public long timestamp;
        @SerializedName("frame_id") public Integer frameId;
        @SerializedName("hazard_level") public String hazardLevel;
        @SerializedName("poi_type") public String poiType;
        public String title;
        public String summary;
        @SerializedName("action_recommendation") public String actionRecommendation;
        @SerializedName("snapshot_url") public String snapshotUrl;
        @SerializedName("live_session_id") public Integer liveSessionId;
        public Integer floor;
        public Geo geo;
        @SerializedName("detected_objects") public List<DetectedObject> detectedObjects;
    }

    public static class LiveSession {
        @SerializedName("live_session_id") public int liveSessionId;
        @SerializedName("session_key") public String sessionKey;
        public String status;
        @SerializedName("tracking_state") public String trackingState;
        @SerializedName("tracking_reason") public String trackingReason;
        @SerializedName("current_submap_id") public Integer currentSubmapId;
        @SerializedName("current_floor") public int currentFloor;
        @SerializedName("needs_alignment") public boolean needsAlignment;
        @SerializedName("trajectory_count") public int trajectoryCount;
        /** submap마다 마지막 정렬 (진입점 위경도 + 세션 +X 방위) */
        public List<Alignment> alignments;
    }

    /** POST /alignment 결과: submap 원점의 위경도와 세션 +X 방향 방위(진북 기준 시계 방향) */
    public static class Alignment {
        @SerializedName("submap_id") public int submapId;
        @SerializedName("entry_latitude") public double entryLatitude;
        @SerializedName("entry_longitude") public double entryLongitude;
        @SerializedName("heading_deg") public double headingDeg;
        public int floor;
    }

    public static class Building {
        public String source;
        public String name;
        /** [[위도, 경도], ...] 위에서 본 외곽선 */
        public List<List<Double>> outline;
        @SerializedName("floors_above") public int floorsAbove;
        @SerializedName("floors_below") public int floorsBelow;
        public List<Integer> floors;
    }

    public static class LiveState {
        @SerializedName("mission_id") public int missionId;
        public Building building;
        @SerializedName("active_session_id") public Integer activeSessionId;
        public List<LiveSession> sessions;
        @SerializedName("floors_with_data") public List<Integer> floorsWithData;
        @SerializedName("trajectory_total") public int trajectoryTotal;
        @SerializedName("trajectory_step") public int trajectoryStep;
        public List<LivePoint> trajectory;
        /** Gemma 마커 (map-state active_markers와 같은 형식 + floor·map_position·geo) */
        public List<ApiModels.MapMarker> markers;
        public JsonObject analyzer;
    }

    // ---------------------------------------------------------------- 앱 → 서버 (현장 설정)

    public static class BuildingIn {
        public String source = "manual";
        @SerializedName("source_ref") public String sourceRef = "osm-tiles-hand-drawn";
        public String name;
        /** [[위도, 경도], ...] */
        public List<List<Double>> outline;
        @SerializedName("floors_above") public int floorsAbove;
        @SerializedName("floors_below") public int floorsBelow;
    }

    public static class AlignmentIn {
        public double latitude;
        public double longitude;
        /** 대원(카메라)이 바라보는 방향, 진북 기준 시계 방향 도 */
        @SerializedName("heading_deg") public double headingDeg;
        public int floor;
        /** current: 찍은 점·방향 = 지금 대원 위치·방향 */
        public String anchor = "current";
    }

    public static class FloorIn {
        public int floor;
        public String note;
    }

    /** 1층 → 지하 층수·지상 층수로 층 목록 (B2, B1, 1F, 2F ...) */
    public static java.util.List<Integer> floorList(int above, int below) {
        java.util.List<Integer> out = new java.util.ArrayList<>();
        for (int i = below; i >= 1; i--) out.add(-i);
        for (int i = 1; i <= above; i++) out.add(i);
        return out;
    }

    /** 층 표기: 지하 -1 → B1, 지상 1 → 1F (0층 없음) */
    public static String floorLabel(int floor) {
        return floor < 0 ? "B" + (-floor) : floor + "F";
    }
}
