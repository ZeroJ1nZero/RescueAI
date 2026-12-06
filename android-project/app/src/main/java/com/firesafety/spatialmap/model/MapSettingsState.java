package com.firesafety.spatialmap.model;

/**
 * 설정 화면의 지도 표시 설정, 필터, 표시 옵션 상태를 관리하는 싱글톤/데이터 클래스
 */
public class MapSettingsState {

    // 1. 지도 표시 설정 (스위치 6종)
    private boolean showRescueTarget = true;
    private boolean showHighTempZone = true;
    private boolean showObstacleWarn = true;
    private boolean showSafeRoute = true;
    private boolean showCameraPos = true;
    private boolean showDoorExit = true;

    // 2. 필터 (위험도 / 물체 유형 / 관측 시각)
    // 위험도: "ALL"(전체), "EMERGENCY"(긴급), "HIGH"(높음), "CAUTION"(주의), "NORMAL"(정상)
    private String riskFilter = "ALL";
    // 물체 유형: "ALL"(전체), "RESCUE"(구조 대상), "HIGH_TEMP"(고온 위험), "OBSTACLE"(장애물)
    private String objectTypeFilter = "ALL";
    // 관측 시각: "LATEST"(최신), "ALL"(전체)
    private String timeFilter = "LATEST";

    // 3. 표시 옵션 (스위치 4종)
    private boolean showObjectId = true;
    private boolean showDistance = true;
    private boolean showMovementRoute = true;
    private boolean showObservedTime = false;

    public void resetToDefault() {
        showRescueTarget = true;
        showHighTempZone = true;
        showObstacleWarn = true;
        showSafeRoute = true;
        showCameraPos = true;
        showDoorExit = true;

        riskFilter = "ALL";
        objectTypeFilter = "ALL";
        timeFilter = "LATEST";

        showObjectId = true;
        showDistance = true;
        showMovementRoute = true;
        showObservedTime = false;
    }

    public void enableShowAll() {
        showRescueTarget = true;
        showHighTempZone = true;
        showObstacleWarn = true;
        showSafeRoute = true;
        showCameraPos = true;
        showDoorExit = true;

        riskFilter = "ALL";
        objectTypeFilter = "ALL";
        timeFilter = "ALL";

        showObjectId = true;
        showDistance = true;
        showMovementRoute = true;
        showObservedTime = true;
    }

    // Getters & Setters
    public boolean isShowRescueTarget() { return showRescueTarget; }
    public void setShowRescueTarget(boolean showRescueTarget) { this.showRescueTarget = showRescueTarget; }

    public boolean isShowHighTempZone() { return showHighTempZone; }
    public void setShowHighTempZone(boolean showHighTempZone) { this.showHighTempZone = showHighTempZone; }

    public boolean isShowObstacleWarn() { return showObstacleWarn; }
    public void setShowObstacleWarn(boolean showObstacleWarn) { this.showObstacleWarn = showObstacleWarn; }

    public boolean isShowSafeRoute() { return showSafeRoute; }
    public void setShowSafeRoute(boolean showSafeRoute) { this.showSafeRoute = showSafeRoute; }

    public boolean isShowCameraPos() { return showCameraPos; }
    public void setShowCameraPos(boolean showCameraPos) { this.showCameraPos = showCameraPos; }

    public boolean isShowDoorExit() { return showDoorExit; }
    public void setShowDoorExit(boolean showDoorExit) { this.showDoorExit = showDoorExit; }

    public String getRiskFilter() { return riskFilter; }
    public void setRiskFilter(String riskFilter) { this.riskFilter = riskFilter; }

    public String getObjectTypeFilter() { return objectTypeFilter; }
    public void setObjectTypeFilter(String objectTypeFilter) { this.objectTypeFilter = objectTypeFilter; }

    public String getTimeFilter() { return timeFilter; }
    public void setTimeFilter(String timeFilter) { this.timeFilter = timeFilter; }

    public boolean isShowObjectId() { return showObjectId; }
    public void setShowObjectId(boolean showObjectId) { this.showObjectId = showObjectId; }

    public boolean isShowDistance() { return showDistance; }
    public void setShowDistance(boolean showDistance) { this.showDistance = showDistance; }

    public boolean isShowMovementRoute() { return showMovementRoute; }
    public void setShowMovementRoute(boolean showMovementRoute) { this.showMovementRoute = showMovementRoute; }

    public boolean isShowObservedTime() { return showObservedTime; }
    public void setShowObservedTime(boolean showObservedTime) { this.showObservedTime = showObservedTime; }
}
