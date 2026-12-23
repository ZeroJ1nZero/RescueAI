package com.example.rescueai;

import com.google.gson.annotations.SerializedName;
import java.util.List;

public class GemmaAssessment {

    @SerializedName("assessment_id")
    public int assessmentId;

    @SerializedName("session_key")
    public String sessionKey;

    @SerializedName("frame_id")
    public int frameId;

    public long timestamp;

    @SerializedName("device_id")
    public String deviceId;

    @SerializedName("hazard_level")
    public String hazardLevel;

    @SerializedName("poi_type")
    public String poiType;

    @SerializedName("human_detected")
    public boolean humanDetected;

    public String title;

    @SerializedName("situation_summary")
    public String situationSummary;

    @SerializedName("human_status")
    public String humanStatus;

    @SerializedName("action_recommendation")
    public String actionRecommendation;

    public Coord coord;

    @SerializedName("image_size")
    public int[] imageSize;

    @SerializedName("detected_objects")
    public List<DetectedObject> detectedObjects;

    public double confidence;

    @SerializedName("imu_raw")
    public ImuRaw imuRaw;

    @SerializedName("snapshot_file")
    public String snapshotFile;

    @SerializedName("snapshot_url")
    public String snapshotUrl;

    public String model;

    /** 마커를 만든 센서: gemma(사진 분석) / radar(레이더 움직임 감지) */
    public String source;

    public boolean isRadar() { return ApiModels.MARKER_SOURCE_RADAR.equals(source); }

    public static class Coord {
        public float x;
        public float y;
        public float z;
        public String unit;
    }

    public static class DetectedObject {
        @SerializedName("class")
        public String objectClass;

        @SerializedName("screen_box")
        public float[] screenBox;

        public String description;
    }

    public static class ImuRaw {
        public ImuSample accel;
        public ImuSample gyro;
    }

    public static class ImuSample {
        public float[] value;

        @SerializedName("time_us")
        public long timeUs;

        @SerializedName("dt_ms")
        public double dtMs;
    }
}
