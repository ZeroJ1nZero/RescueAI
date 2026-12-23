package com.example.rescueai;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.concurrent.CopyOnWriteArrayList;

/**
 * 설정 화면의 지도 표시 설정, 필터, 표시 옵션 상태 관리 클래스.
 * - SharedPreferences 영구 저장 지원
 * - 리스너를 통해 설정 on/off 변경 시 공간지도 뷰 및 마커 목록에 즉시 반영
 */
public class MapSettingsState {

    public interface OnSettingsChangedListener {
        void onSettingsChanged(MapSettingsState state);
    }

    // 필터 값 (설정 화면 칩)
    public static final String RISK_ALL = "ALL";
    public static final String RISK_CRITICAL = "CRITICAL";   // 긴급만
    public static final String RISK_WARNING = "WARNING";     // 주의만
    public static final String TYPE_ALL = "ALL";
    public static final String TYPE_PERSON = "PERSON";
    public static final String TYPE_FIRE = "FIRE";
    public static final String TYPE_OBSTACLE = "OBSTACLE";
    public static final String TIME_LATEST = "LATEST";       // 같은 자리·같은 종류는 가장 최근 것만
    public static final String TIME_ALL = "ALL";             // 관측 기록 전체

    /** 위험도 필터 (서버 hazard_level: CRITICAL / WARNING) */
    public static boolean matchesRisk(String filter, String hazardLevel) {
        if (filter == null || RISK_ALL.equals(filter)) return true;
        return filter.equalsIgnoreCase(hazardLevel);
    }

    /** 물체 종류 필터 (서버 poi_type) */
    public static boolean matchesType(String filter, String poiType) {
        if (filter == null || TYPE_ALL.equals(filter)) return true;
        if (TYPE_PERSON.equals(filter)) return "PERSON_RESCUE".equals(poiType);
        if (TYPE_FIRE.equals(filter)) return "FIRE_HOTSPOT".equals(poiType);
        if (TYPE_OBSTACLE.equals(filter)) return "OBSTACLE_HAZARD".equals(poiType);
        return true;
    }

    private static final String PREFS_NAME = "rescue_map_settings";
    private static final String KEY_RESCUE_TARGET = "show_rescue_target";
    private static final String KEY_HIGH_TEMP = "show_high_temp";
    private static final String KEY_OBSTACLE = "show_obstacle";
    private static final String KEY_SAFE_ROUTE = "show_safe_route";
    private static final String KEY_CAMERA_POS = "show_camera_pos";
    private static final String KEY_DOOR_EXIT = "show_door_exit";
    private static final String KEY_RISK_FILTER = "risk_filter";
    private static final String KEY_OBJECT_TYPE_FILTER = "object_type_filter";
    private static final String KEY_TIME_FILTER = "time_filter";
    private static final String KEY_OBJECT_ID = "show_object_id";
    private static final String KEY_DISTANCE = "show_distance";
    private static final String KEY_MOVEMENT_ROUTE = "show_movement_route";
    private static final String KEY_OBSERVED_TIME = "show_observed_time";

    private boolean showRescueTarget = true;
    private boolean showHighTempZone = true;
    private boolean showObstacleWarn = true;
    private boolean showSafeRoute = true;
    private boolean showCameraPos = true;
    private boolean showDoorExit = true;

    private String riskFilter = "ALL";
    private String objectTypeFilter = "ALL";
    private String timeFilter = "LATEST";

    private boolean showObjectId = true;
    private boolean showDistance = true;
    private boolean showMovementRoute = true;
    private boolean showObservedTime = false;

    private SharedPreferences prefs;
    private final CopyOnWriteArrayList<OnSettingsChangedListener> listeners = new CopyOnWriteArrayList<>();

    public void attachContext(Context context) {
        if (context == null) return;
        this.prefs = context.getApplicationContext().getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        loadFromPrefs();
    }

    public void loadFromPrefs() {
        if (prefs == null) return;
        showRescueTarget = prefs.getBoolean(KEY_RESCUE_TARGET, true);
        showHighTempZone = prefs.getBoolean(KEY_HIGH_TEMP, true);
        showObstacleWarn = prefs.getBoolean(KEY_OBSTACLE, true);
        showSafeRoute = prefs.getBoolean(KEY_SAFE_ROUTE, true);
        showCameraPos = prefs.getBoolean(KEY_CAMERA_POS, true);
        showDoorExit = prefs.getBoolean(KEY_DOOR_EXIT, true);

        riskFilter = prefs.getString(KEY_RISK_FILTER, "ALL");
        objectTypeFilter = prefs.getString(KEY_OBJECT_TYPE_FILTER, "ALL");
        timeFilter = prefs.getString(KEY_TIME_FILTER, "LATEST");
        // 예전 값(EMERGENCY, HIGH_OR_ABOVE 등)이 남아 있으면 전체로
        if (!RISK_CRITICAL.equals(riskFilter) && !RISK_WARNING.equals(riskFilter)) riskFilter = RISK_ALL;
        if (!TYPE_PERSON.equals(objectTypeFilter) && !TYPE_FIRE.equals(objectTypeFilter)
                && !TYPE_OBSTACLE.equals(objectTypeFilter)) objectTypeFilter = TYPE_ALL;
        if (!TIME_ALL.equals(timeFilter)) timeFilter = TIME_LATEST;

        showObjectId = prefs.getBoolean(KEY_OBJECT_ID, true);
        showDistance = prefs.getBoolean(KEY_DISTANCE, true);
        showMovementRoute = prefs.getBoolean(KEY_MOVEMENT_ROUTE, true);
        showObservedTime = prefs.getBoolean(KEY_OBSERVED_TIME, false);
    }

    private void persistAndNotify() {
        if (prefs != null) {
            prefs.edit()
                    .putBoolean(KEY_RESCUE_TARGET, showRescueTarget)
                    .putBoolean(KEY_HIGH_TEMP, showHighTempZone)
                    .putBoolean(KEY_OBSTACLE, showObstacleWarn)
                    .putBoolean(KEY_SAFE_ROUTE, showSafeRoute)
                    .putBoolean(KEY_CAMERA_POS, showCameraPos)
                    .putBoolean(KEY_DOOR_EXIT, showDoorExit)
                    .putString(KEY_RISK_FILTER, riskFilter)
                    .putString(KEY_OBJECT_TYPE_FILTER, objectTypeFilter)
                    .putString(KEY_TIME_FILTER, timeFilter)
                    .putBoolean(KEY_OBJECT_ID, showObjectId)
                    .putBoolean(KEY_DISTANCE, showDistance)
                    .putBoolean(KEY_MOVEMENT_ROUTE, showMovementRoute)
                    .putBoolean(KEY_OBSERVED_TIME, showObservedTime)
                    .apply();
        }
        for (OnSettingsChangedListener l : listeners) {
            l.onSettingsChanged(this);
        }
    }

    public void addListener(OnSettingsChangedListener listener) {
        if (listener != null && !listeners.contains(listener)) {
            listeners.add(listener);
        }
    }

    public void removeListener(OnSettingsChangedListener listener) {
        listeners.remove(listener);
    }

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
        persistAndNotify();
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
        persistAndNotify();
    }

    /**
     * 공간지도 및 마커 목록에서 공통으로 사용하는 표시 여부 판정.
     */
    public boolean shouldRenderNode(SpatialNode.NodeType type, SpatialNode.RiskLevel riskLevel) {
        if (type == null) return true;
        switch (type) {
            case RESCUE_TARGET:
                if (!showRescueTarget) return false;
                break;
            case HIGH_TEMP_ZONE:
                if (!showHighTempZone) return false;
                break;
            case OBSTACLE_WARN:
                if (!showObstacleWarn) return false;
                break;
            case CAMERA_POS:
            case FIREFIGHTER:
                if (!showCameraPos) return false;
                break;
            case DOOR_EXIT:
                if (!showDoorExit) return false;
                break;
            default:
                break;
        }
        if (type != SpatialNode.NodeType.CAMERA_POS && type != SpatialNode.NodeType.DOOR_EXIT) {
            String hz = riskLevel == SpatialNode.RiskLevel.EMERGENCY ? "CRITICAL"
                    : riskLevel == SpatialNode.RiskLevel.HIGH ? "WARNING" : "NORMAL";
            if (!matchesRisk(riskFilter, hz)) return false;
            String poi = type == SpatialNode.NodeType.RESCUE_TARGET ? "PERSON_RESCUE"
                    : type == SpatialNode.NodeType.HIGH_TEMP_ZONE ? "FIRE_HOTSPOT"
                    : type == SpatialNode.NodeType.OBSTACLE_WARN ? "OBSTACLE_HAZARD" : null;
            if (poi != null && !matchesType(objectTypeFilter, poi)) return false;
        }
        return true;
    }

    public boolean shouldRenderPoiType(String poiType) {
        if (poiType == null) return true;
        if ("PERSON_RESCUE".equals(poiType)) return showRescueTarget;
        if ("FIRE_HOTSPOT".equals(poiType)) return showHighTempZone;
        if ("OBSTACLE_HAZARD".equals(poiType)) return showObstacleWarn;
        if ("EXIT_BLOCKED".equals(poiType)) return showDoorExit;
        return true;
    }

    public boolean isShowRescueTarget() { return showRescueTarget; }
    public void setShowRescueTarget(boolean v) { this.showRescueTarget = v; persistAndNotify(); }
    public boolean isShowHighTempZone() { return showHighTempZone; }
    public void setShowHighTempZone(boolean v) { this.showHighTempZone = v; persistAndNotify(); }
    public boolean isShowObstacleWarn() { return showObstacleWarn; }
    public void setShowObstacleWarn(boolean v) { this.showObstacleWarn = v; persistAndNotify(); }
    public boolean isShowSafeRoute() { return showSafeRoute; }
    public void setShowSafeRoute(boolean v) { this.showSafeRoute = v; persistAndNotify(); }
    public boolean isShowCameraPos() { return showCameraPos; }
    public void setShowCameraPos(boolean v) { this.showCameraPos = v; persistAndNotify(); }
    public boolean isShowDoorExit() { return showDoorExit; }
    public void setShowDoorExit(boolean v) { this.showDoorExit = v; persistAndNotify(); }
    public String getRiskFilter() { return riskFilter; }
    public void setRiskFilter(String v) { this.riskFilter = v; persistAndNotify(); }
    public String getObjectTypeFilter() { return objectTypeFilter; }
    public void setObjectTypeFilter(String v) { this.objectTypeFilter = v; persistAndNotify(); }
    public String getTimeFilter() { return timeFilter; }
    public void setTimeFilter(String v) { this.timeFilter = v; persistAndNotify(); }
    public boolean isShowObjectId() { return showObjectId; }
    public void setShowObjectId(boolean v) { this.showObjectId = v; persistAndNotify(); }
    public boolean isShowDistance() { return showDistance; }
    public void setShowDistance(boolean v) { this.showDistance = v; persistAndNotify(); }
    public boolean isShowMovementRoute() { return showMovementRoute; }
    public void setShowMovementRoute(boolean v) { this.showMovementRoute = v; persistAndNotify(); }
    public boolean isShowObservedTime() { return showObservedTime; }
    public void setShowObservedTime(boolean v) { this.showObservedTime = v; persistAndNotify(); }
}
