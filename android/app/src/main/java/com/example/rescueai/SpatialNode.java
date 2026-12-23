package com.example.rescueai;

import java.util.Collections;
import java.util.List;

/**
 * 공간지도 내 표시되는 개별 객체 데이터 모델
 */
public class SpatialNode {

    public enum NodeType {
        RESCUE_TARGET,   // 구조 대상 (R-01, R-02)
        HIGH_TEMP_ZONE,  // 고온 구역 (82°C 등)
        OBSTACLE_WARN,   // 장애물 · 경고 (O-01, O-02, O-03)
        CAMERA_POS,      // 카메라 · 현재 위치 (C-01)
        FIREFIGHTER,     // 대원 위치 (F-01)
        DOOR_EXIT        // 문 · 출입구
    }

    public enum RiskLevel {
        EMERGENCY("긴급"),
        HIGH("높음"),
        CAUTION("주의"),
        NORMAL("정상");

        private final String label;
        RiskLevel(String label) { this.label = label; }
        public String getLabel() { return label; }
    }

    private final String id;
    private final String title;
    private final NodeType type;
    private final RiskLevel riskLevel;
    private final float mapX;
    private final float mapY;
    private final float posXMeter;
    private final float posYMeter;
    private final float cameraDistM;
    private final float temperatureC;
    private final float radiusRatio;
    private final String observedTime;
    private final boolean isLatest;
    private final String summary;
    private final String actionRecommendation;
    private final int assessmentId;
    private final String snapshotFile;
    private final int frameId;
    private final int imageWidth;
    private final int imageHeight;
    private final List<GemmaAssessment.DetectedObject> detectedObjects;
    /** 레이더 움직임 감지 마커 (구조 대상 후보, Gemma 마커와 다르게 그림) */
    private boolean radar;

    public SpatialNode(String id, String title, NodeType type, RiskLevel riskLevel,
                       float mapX, float mapY, float posXMeter, float posYMeter,
                       float cameraDistM, float temperatureC, float radiusRatio,
                       String observedTime, boolean isLatest) {
        this(id, title, type, riskLevel, mapX, mapY, posXMeter, posYMeter,
                cameraDistM, temperatureC, radiusRatio, observedTime, isLatest,
                "", "", -1, null, 0, 640, 480, Collections.emptyList());
    }

    public SpatialNode(String id, String title, NodeType type, RiskLevel riskLevel,
                       float mapX, float mapY, float posXMeter, float posYMeter,
                       float cameraDistM, float temperatureC, float radiusRatio,
                       String observedTime, boolean isLatest,
                       String summary, String actionRecommendation, int assessmentId) {
        this(id, title, type, riskLevel, mapX, mapY, posXMeter, posYMeter,
                cameraDistM, temperatureC, radiusRatio, observedTime, isLatest,
                summary, actionRecommendation, assessmentId, null, 0, 640, 480, Collections.emptyList());
    }

    public SpatialNode(String id, String title, NodeType type, RiskLevel riskLevel,
                       float mapX, float mapY, float posXMeter, float posYMeter,
                       float cameraDistM, float temperatureC, float radiusRatio,
                       String observedTime, boolean isLatest,
                       String summary, String actionRecommendation, int assessmentId,
                       String snapshotFile, int frameId, int imageWidth, int imageHeight,
                       List<GemmaAssessment.DetectedObject> detectedObjects) {
        this.id = id;
        this.title = title;
        this.type = type;
        this.riskLevel = riskLevel;
        this.mapX = mapX;
        this.mapY = mapY;
        this.posXMeter = posXMeter;
        this.posYMeter = posYMeter;
        this.cameraDistM = cameraDistM;
        this.temperatureC = temperatureC;
        this.radiusRatio = radiusRatio;
        this.observedTime = observedTime;
        this.isLatest = isLatest;
        this.summary = summary != null ? summary : "";
        this.actionRecommendation = actionRecommendation != null ? actionRecommendation : "";
        this.assessmentId = assessmentId;
        this.snapshotFile = snapshotFile;
        this.frameId = frameId;
        this.imageWidth = imageWidth > 0 ? imageWidth : 640;
        this.imageHeight = imageHeight > 0 ? imageHeight : 480;
        this.detectedObjects = detectedObjects != null ? detectedObjects : Collections.emptyList();
    }

    public String getId() { return id; }
    public String getTitle() { return title; }
    public NodeType getType() { return type; }
    public RiskLevel getRiskLevel() { return riskLevel; }
    public float getMapX() { return mapX; }
    public float getMapY() { return mapY; }
    public float getPosXMeter() { return posXMeter; }
    public float getPosYMeter() { return posYMeter; }
    public float getCameraDistM() { return cameraDistM; }
    public float getTemperatureC() { return temperatureC; }
    public float getRadiusRatio() { return radiusRatio; }
    public String getObservedTime() { return observedTime; }
    public boolean isLatest() { return isLatest; }
    public String getSummary() { return summary; }
    public String getActionRecommendation() { return actionRecommendation; }
    public int getAssessmentId() { return assessmentId; }
    public String getSnapshotFile() { return snapshotFile; }
    public int getFrameId() { return frameId; }
    public int getImageWidth() { return imageWidth; }
    public int getImageHeight() { return imageHeight; }
    public List<GemmaAssessment.DetectedObject> getDetectedObjects() { return detectedObjects; }
    public boolean isRadar() { return radar; }
    public SpatialNode setRadar(boolean radar) { this.radar = radar; return this; }
}
