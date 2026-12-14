package com.example.rescueai;

public class MapSettingsState {
    private boolean showRescueTarget = true;
    private boolean showHighTempZone = true;
    private boolean showObstacleWarn = true;
    private boolean showSafeRoute = true;
    private boolean showMovementRoute = true;

    public void resetToDefault() {
        showRescueTarget = true;
        showHighTempZone = true;
        showObstacleWarn = true;
        showSafeRoute = true;
        showMovementRoute = true;
    }

    public void enableShowAll() {
        resetToDefault();
    }

    public boolean isShowRescueTarget() { return showRescueTarget; }
    public void setShowRescueTarget(boolean v) { this.showRescueTarget = v; }
    public boolean isShowHighTempZone() { return showHighTempZone; }
    public void setShowHighTempZone(boolean v) { this.showHighTempZone = v; }
    public boolean isShowObstacleWarn() { return showObstacleWarn; }
    public void setShowObstacleWarn(boolean v) { this.showObstacleWarn = v; }
    public boolean isShowSafeRoute() { return showSafeRoute; }
    public void setShowSafeRoute(boolean v) { this.showSafeRoute = v; }
    public boolean isShowMovementRoute() { return showMovementRoute; }
    public void setShowMovementRoute(boolean v) { this.showMovementRoute = v; }
}