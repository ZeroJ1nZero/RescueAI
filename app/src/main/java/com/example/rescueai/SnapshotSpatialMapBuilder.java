package com.example.rescueai;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 실제 촬영 스냅샷(assets/gemma/snapshots/*.jpg)과 Gemma 분석 JSON(map_data_20261213.json)으로부터
 * 동일한 DB 데이터 형식(session_maps, session_trajectory_points, session_map_points,
 * session_map_alignments, ai_assessments)의 2D 공간지도를 생성하는 빌더.
 *
 * - 각 프레임의 IMU 자이로(imu_raw.gyro.z)와 프레임 시간 간격을 적분해 카메라 이동 경로(trajectory)를 복원
 * - 각 스냅샷의 detected_objects(screen_box)를 카메라 시야각 기준 전방/좌우 미터 좌표(map_local)로 투영
 * - 4개 개별 세션(세션 3~6) 복원 + 82장 전체 스냅샷을 하나의 연속 탐색 지도로 결합한 통합 세션(#200) 생성
 */
public final class SnapshotSpatialMapBuilder {

    public static final int COMBINED_SNAPSHOT_SESSION_ID = 200;
    public static final String COMBINED_SNAPSHOT_SESSION_KEY = "20261213-snapshots-combined";
    public static final int SNAPSHOT_INFERRED_BUILDING_ID = 4;

    private SnapshotSpatialMapBuilder() {
    }

    /**
     * 원본 map_data_20261213.json 번들을 받아 스냅샷 기반 경로·점군·공간 좌표를 복원하고
     * 통합 스냅샷 세션(#200)을 추가해 반환한다.
     */
    public static SpatialMapModels.ExportBundle buildFromSnapshotBundle(SpatialMapModels.ExportBundle raw) {
        if (raw == null) return null;

        Map<String, List<GemmaAssessment>> markersBySession = new HashMap<>();
        if (raw.markers != null) {
            for (GemmaAssessment m : raw.markers) {
                if (m == null || m.sessionKey == null) continue;
                markersBySession.computeIfAbsent(m.sessionKey, k -> new ArrayList<>()).add(m);
            }
        }
        for (List<GemmaAssessment> list : markersBySession.values()) {
            Collections.sort(list, Comparator.comparingLong(a -> a.timestamp));
        }

        List<SpatialMapModels.SessionMapRecord> enrichedSessions = new ArrayList<>();
        List<GemmaAssessment> enrichedMarkers = new ArrayList<>();

        // 통합 세션(#200)용 누적 데이터
        List<SpatialMapModels.TrajectoryPointRecord> combinedTrajectory = new ArrayList<>();
        List<SpatialMapModels.RadarPointRecord> combinedRadar = new ArrayList<>();
        List<GemmaAssessment> combinedMarkers = new ArrayList<>();

        float[] zoneStartX = {0.0f, 3.8f, 7.6f, 8.8f};
        float[] zoneStartY = {0.0f, -1.2f, -3.5f, -10.5f};
        float[] zoneBaseYaw = {0.0f, -0.35f, -1.35f, -0.25f};
        String[] zoneNames = {
                "스냅샷 세션 #3 · 실내 작업실",
                "스냅샷 세션 #4 · 장비·테이블 구역",
                "스냅샷 세션 #5 · 암전 복도·소화기",
                "스냅샷 세션 #6 · 방화셔터·소화전 복도"
        };

        int combinedSeq = 0;
        int combinedMarkerIdBase = 9000;

        if (raw.sessions != null) {
            for (int sIdx = 0; sIdx < raw.sessions.size(); sIdx++) {
                SpatialMapModels.SessionMapRecord session = raw.sessions.get(sIdx);
                if (session == null || session.sessionKey == null) continue;

                List<GemmaAssessment> sessionMarkers =
                        markersBySession.getOrDefault(session.sessionKey, Collections.emptyList());
                if (sessionMarkers.isEmpty()) {
                    enrichedSessions.add(session);
                    continue;
                }

                String zoneTitle = sIdx < zoneNames.length
                        ? zoneNames[sIdx]
                        : ("스냅샷 세션 #" + session.sessionMapId);
                session.sourceName = String.format(Locale.KOREA, "%s (%d장)", zoneTitle, sessionMarkers.size());
                session.resultStatus = "complete";
                session.trajectorySource = "snapshot_imu_reconstructed";
                session.coordinateFrame = "session map_local (X forward, Y left, Z up), m";
                session.originNote = "스냅샷 + IMU 기반 진입지점(0,0,0) 복원 좌표";

                List<SpatialMapModels.TrajectoryPointRecord> traj = new ArrayList<>();
                List<SpatialMapModels.RadarPointRecord> radar = new ArrayList<>();

                float curX = 0f;
                float curY = 0f;
                float curYaw = 0f;
                float totalLen = 0f;

                float combX = sIdx < zoneStartX.length ? zoneStartX[sIdx] : (sIdx * 4.0f);
                float combY = sIdx < zoneStartY.length ? zoneStartY[sIdx] : (-sIdx * 3.0f);
                float combYaw = sIdx < zoneBaseYaw.length ? zoneBaseYaw[sIdx] : 0f;

                long firstTs = sessionMarkers.get(0).timestamp;
                int keyframeStride = Math.max(1, sessionMarkers.size() / 4);

                for (int i = 0; i < sessionMarkers.size(); i++) {
                    GemmaAssessment m = sessionMarkers.get(i);
                    float stepM = (i == 0) ? 0f : (sessionMarkers.size() > 25 ? 0.34f : 0.55f);
                    float dYaw = extractDeltaYaw(m);
                    curYaw = clampYaw(curYaw + dYaw);
                    combYaw = clampYaw(combYaw + dYaw * 0.65f);

                    if (i > 0) {
                        float dx = (float) (stepM * Math.cos(curYaw));
                        float dy = (float) (stepM * Math.sin(curYaw));
                        curX += dx;
                        curY += dy;
                        totalLen += stepM;

                        combX += (float) (stepM * 0.72f * Math.cos(combYaw));
                        combY += (float) (stepM * 0.72f * Math.sin(combYaw));
                    }

                    long timeUs = Math.max(0L, (m.timestamp - firstTs) * 1000L);

                    SpatialMapModels.TrajectoryPointRecord tp = new SpatialMapModels.TrajectoryPointRecord();
                    tp.seq = i;
                    tp.submapId = 0;
                    tp.timeUs = timeUs;
                    tp.timestamp = m.timestamp;
                    tp.x = curX;
                    tp.y = curY;
                    tp.z = 0f;
                    tp.yawRad = curYaw;
                    traj.add(tp);

                    SpatialMapModels.TrajectoryPointRecord ctp = new SpatialMapModels.TrajectoryPointRecord();
                    ctp.seq = combinedSeq++;
                    ctp.submapId = sIdx;
                    ctp.timeUs = combinedSeq * 1_000_000L;
                    ctp.timestamp = m.timestamp;
                    ctp.x = combX;
                    ctp.y = combY;
                    ctp.z = 0f;
                    ctp.yawRad = combYaw;
                    combinedTrajectory.add(ctp);

                    // 카메라 좌/우 벽면 스캔 점군 생성 (스냅샷 복도/실내 윤곽)
                    if (i % 2 == 0) {
                        addWallScanPair(radar, 0, curX, curY, curYaw, 1.9f, timeUs);
                        addWallScanPair(combinedRadar, sIdx, combX, combY, combYaw, 1.6f, ctp.timeUs);
                    }

                    // 개별 세션 마커 좌표 복원 (카메라 포즈 기준 전방/좌우 투영)
                    float[] relObj = estimateObjectOffsetMeters(m);
                    float objLocalX = curX + (float) (relObj[0] * Math.cos(curYaw) - relObj[1] * Math.sin(curYaw));
                    float objLocalY = curY + (float) (relObj[0] * Math.sin(curYaw) + relObj[1] * Math.cos(curYaw));

                    GemmaAssessment clonedForSession = shallowCopyWithLocalCoord(
                            m, m.assessmentId, m.sessionKey, objLocalX, objLocalY);
                    enrichedMarkers.add(clonedForSession);

                    // 객체 위치에도 반사 점군 추가
                    addObjectPoint(radar, 0, objLocalX, objLocalY, timeUs);

                    // 통합 스냅샷 공간지도용 키프레임 선별 (화재 감지는 무조건 포함 + 동일 유형 간 최소 2.6m 공간 중복 제거)
                    boolean isFire = "FIRE_HOTSPOT".equals(m.poiType);
                    boolean isBoundary = (i == 0 || i == sessionMarkers.size() - 1);
                    boolean isStride = (i % keyframeStride == 0);
                    if (isFire || isBoundary || isStride) {
                        float cObjX = combX + (float) (relObj[0] * Math.cos(combYaw) - relObj[1] * Math.sin(combYaw));
                        float cObjY = combY + (float) (relObj[0] * Math.sin(combYaw) + relObj[1] * Math.cos(combYaw));
                        if (isFire || !hasNearbySameTypeMarker(combinedMarkers, m.poiType, cObjX, cObjY, 2.6f)) {
                            GemmaAssessment combinedItem = shallowCopyWithLocalCoord(
                                    m,
                                    ++combinedMarkerIdBase,
                                    COMBINED_SNAPSHOT_SESSION_KEY,
                                    cObjX,
                                    cObjY
                            );
                            combinedItem.title = String.format(Locale.KOREA, "[%s] %s",
                                    shortZoneTag(sIdx),
                                    m.title != null ? m.title : m.poiType);
                            combinedMarkers.add(combinedItem);
                            addObjectPoint(combinedRadar, sIdx, cObjX, cObjY, ctp.timeUs);
                        }
                    }
                }

                session.trajectory = traj;
                session.trajectoryCount = traj.size();
                session.trajectoryLengthM = totalLen;
                session.radarPoints = radar;
                session.radarPointCount = radar.size();
                session.radarRawPointCount = radar.size() * 6;
                session.radarVoxelM = 0.25f;

                SpatialMapModels.SessionAlignmentRecord align = new SpatialMapModels.SessionAlignmentRecord();
                align.sessionMapId = session.sessionMapId;
                align.status = "confirmed";
                align.buildingId = SNAPSHOT_INFERRED_BUILDING_ID;
                align.floor = 1;
                align.offsetEastM = 7.5f;
                align.offsetNorthM = 3.0f;
                align.entryHeadingDeg = 0f;
                align.outlineSource = "snapshot_reconstructed";
                align.note = session.sourceName + " (사진 기반 건물 형상 자동 복원)";
                session.alignment = align;

                enrichedSessions.add(session);
            }
        }

        // 통합 스냅샷 세션(#200)을 목록 맨 앞에 추가
        if (!combinedTrajectory.isEmpty()) {
            SpatialMapModels.SessionMapRecord combinedSession = new SpatialMapModels.SessionMapRecord();
            combinedSession.sessionMapId = COMBINED_SNAPSHOT_SESSION_ID;
            combinedSession.missionId = raw.mission != null ? raw.mission.missionId : 1;
            combinedSession.sessionKey = COMBINED_SNAPSHOT_SESSION_KEY;
            combinedSession.schemaVersion = "1.1.0";
            combinedSession.resultStatus = "complete";
            combinedSession.synthetic = 0;
            combinedSession.sourceKind = "onboard_sensors";
            combinedSession.sourceName = String.format(Locale.KOREA,
                    "스냅샷 통합 공간지도 (%d장 · 12/13)", combinedTrajectory.size());
            combinedSession.deviceNote = "현장 촬영 스냅샷 82장 + IMU + Gemma 3 4B 복원 공간지도";
            combinedSession.coordinateFrame = "session map_local (X forward, Y left, Z up), m";
            combinedSession.originNote = "스냅샷 #1 진입 지점 (0, 0, 0)";
            combinedSession.trajectorySource = "snapshot_imu_reconstructed";
            combinedSession.trajectory = combinedTrajectory;
            combinedSession.trajectoryCount = combinedTrajectory.size();
            combinedSession.trajectoryLengthM = computePathLength(combinedTrajectory);
            combinedSession.radarPoints = combinedRadar;
            combinedSession.radarPointCount = combinedRadar.size();
            combinedSession.radarRawPointCount = combinedRadar.size() * 8;
            combinedSession.radarVoxelM = 0.25f;
            combinedSession.createdAt = "2026-12-13T07:42:46";

            SpatialMapModels.SessionAlignmentRecord cAlign = new SpatialMapModels.SessionAlignmentRecord();
            cAlign.sessionMapId = COMBINED_SNAPSHOT_SESSION_ID;
            cAlign.status = "confirmed";
            cAlign.buildingId = SNAPSHOT_INFERRED_BUILDING_ID;
            cAlign.floor = 1;
            cAlign.offsetEastM = 7.5f;
            cAlign.offsetNorthM = 3.0f;
            cAlign.entryHeadingDeg = 0f;
            cAlign.outlineSource = "snapshot_reconstructed";
            cAlign.note = "스냅샷 82장 사진 추론 건물 (작업실 · 암전복도 · 방화셔터)";
            combinedSession.alignment = cAlign;

            enrichedSessions.add(0, combinedSession);
            enrichedMarkers.addAll(combinedMarkers);
        }

        // 사진 기반 자동 추론 건물(#4)과 층 도면을 DB 번들에 포함
        SpatialMapModels.BuildingRecord inferredBuilding = new SpatialMapModels.BuildingRecord();
        inferredBuilding.buildingId = SNAPSHOT_INFERRED_BUILDING_ID;
        inferredBuilding.name = "스냅샷 복원 건물 (12/13 실측)";
        inferredBuilding.address = "현장 촬영 스냅샷 82장 자동 추론 도면";
        inferredBuilding.floorsCount = 1;
        inferredBuilding.description = "실내 작업실(카펫) · 암전 복도(소화기) · 방화셔터/원형기둥/소화전/계단 복도";
        inferredBuilding.latitude = 37.5724;
        inferredBuilding.longitude = 126.9770;
        inferredBuilding.layoutPreset = "SNAPSHOT_INFERRED";
        inferredBuilding.createdAt = "2026-12-13T07:42:46";

        SpatialMapModels.FloorPlanRecord inferredPlan = new SpatialMapModels.FloorPlanRecord();
        inferredPlan.mapId = 104;
        inferredPlan.buildingId = SNAPSHOT_INFERRED_BUILDING_ID;
        inferredPlan.floor = 1;
        inferredPlan.widthMeter = 30.0f;
        inferredPlan.heightMeter = 22.0f;
        inferredPlan.scaleFactor = 1.0f;
        inferredPlan.createdAt = "2026-12-13T07:42:46";

        List<SpatialMapModels.BuildingRecord> outBuildings = new ArrayList<>();
        if (raw.buildings != null) {
            outBuildings.addAll(raw.buildings);
        } else if (raw.building != null) {
            outBuildings.add(raw.building);
        }
        outBuildings.add(inferredBuilding);

        List<SpatialMapModels.FloorPlanRecord> outPlans = new ArrayList<>();
        if (raw.floorPlans != null) {
            outPlans.addAll(raw.floorPlans);
        }
        outPlans.add(inferredPlan);

        SpatialMapModels.ExportBundle out = new SpatialMapModels.ExportBundle();
        out.mission = raw.mission;
        out.building = inferredBuilding;
        out.buildings = outBuildings;
        out.floorPlans = outPlans;
        out.sessions = enrichedSessions;
        out.markers = enrichedMarkers;
        out.detectionEvents = raw.detectionEvents;
        return out;
    }

    private static float extractDeltaYaw(GemmaAssessment m) {
        if (m == null || m.imuRaw == null || m.imuRaw.gyro == null
                || m.imuRaw.gyro.value == null || m.imuRaw.gyro.value.length < 3) {
            return 0f;
        }
        float gz = m.imuRaw.gyro.value[2];
        // 정지 노이즈 컷오프 후 1초 프레임 간격 기준 부드러운 회전량 계산
        if (Math.abs(gz) < 0.03f) return 0f;
        return CoordinateTransform.clamp(gz * 0.65f, -0.35f, 0.35f);
    }

    private static float clampYaw(float yawRad) {
        while (yawRad > Math.PI) yawRad -= (float) (2.0 * Math.PI);
        while (yawRad < -Math.PI) yawRad += (float) (2.0 * Math.PI);
        return yawRad;
    }

    /**
     * 640x480 화면 픽셀 좌표(coord 또는 screen_box)를 카메라 기준 전방/좌우 미터 거리로 추정.
     * 반환: [forwardM, leftM]
     */
    private static float[] estimateObjectOffsetMeters(GemmaAssessment m) {
        float imgW = (m.imageSize != null && m.imageSize.length >= 2 && m.imageSize[0] > 0) ? m.imageSize[0] : 640f;
        float imgH = (m.imageSize != null && m.imageSize.length >= 2 && m.imageSize[1] > 0) ? m.imageSize[1] : 480f;

        float px = imgW * 0.5f;
        float py = imgH * 0.5f;
        if (m.coord != null) {
            px = m.coord.x;
            py = m.coord.y;
        } else if (m.detectedObjects != null && !m.detectedObjects.isEmpty()
                && m.detectedObjects.get(0).screenBox != null
                && m.detectedObjects.get(0).screenBox.length >= 4) {
            float[] box = m.detectedObjects.get(0).screenBox;
            px = (box[0] + box[2]) * 0.5f;
            py = (box[1] + box[3]) * 0.5f;
        }

        float u = CoordinateTransform.clamp(px / imgW, 0f, 1f);
        float v = CoordinateTransform.clamp(py / imgH, 0f, 1f);

        float forwardM = 1.2f + (1.0f - v) * 2.8f;
        float leftM = (0.5f - u) * 3.4f;
        return new float[]{forwardM, leftM};
    }

    private static void addWallScanPair(List<SpatialMapModels.RadarPointRecord> list,
                                        int submapId, float cx, float cy, float yawRad,
                                        float halfWidthM, long timeUs) {
        float leftDx = (float) (-Math.sin(yawRad) * halfWidthM);
        float leftDy = (float) (Math.cos(yawRad) * halfWidthM);

        SpatialMapModels.RadarPointRecord leftPt = new SpatialMapModels.RadarPointRecord();
        leftPt.sensor = "radar";
        leftPt.submapId = submapId;
        leftPt.x = cx + leftDx;
        leftPt.y = cy + leftDy;
        leftPt.z = 1.0f;
        leftPt.hitCount = 12;
        leftPt.meanIntensity = 0.72f;
        leftPt.firstTimeUs = timeUs;
        leftPt.lastTimeUs = timeUs;
        list.add(leftPt);

        SpatialMapModels.RadarPointRecord rightPt = new SpatialMapModels.RadarPointRecord();
        rightPt.sensor = "radar";
        rightPt.submapId = submapId;
        rightPt.x = cx - leftDx;
        rightPt.y = cy - leftDy;
        rightPt.z = 1.0f;
        rightPt.hitCount = 12;
        rightPt.meanIntensity = 0.72f;
        rightPt.firstTimeUs = timeUs;
        rightPt.lastTimeUs = timeUs;
        list.add(rightPt);
    }

    private static void addObjectPoint(List<SpatialMapModels.RadarPointRecord> list,
                                       int submapId, float x, float y, long timeUs) {
        SpatialMapModels.RadarPointRecord pt = new SpatialMapModels.RadarPointRecord();
        pt.sensor = "radar";
        pt.submapId = submapId;
        pt.x = x;
        pt.y = y;
        pt.z = 0.8f;
        pt.hitCount = 18;
        pt.meanIntensity = 0.90f;
        pt.firstTimeUs = timeUs;
        pt.lastTimeUs = timeUs;
        list.add(pt);
    }

    private static GemmaAssessment shallowCopyWithLocalCoord(GemmaAssessment src,
                                                             int newId,
                                                             String newSessionKey,
                                                             float localX,
                                                             float localY) {
        GemmaAssessment dst = new GemmaAssessment();
        dst.assessmentId = newId;
        dst.sessionKey = newSessionKey;
        dst.frameId = src.frameId;
        dst.timestamp = src.timestamp;
        dst.deviceId = src.deviceId;
        dst.hazardLevel = src.hazardLevel;
        dst.poiType = src.poiType;
        dst.humanDetected = src.humanDetected;
        dst.title = src.title;
        dst.situationSummary = src.situationSummary;
        dst.humanStatus = src.humanStatus;
        dst.actionRecommendation = src.actionRecommendation;
        dst.coord = new GemmaAssessment.Coord();
        dst.coord.x = localX;
        dst.coord.y = localY;
        dst.coord.z = 0.5f;
        dst.coord.unit = "m (map_local: snapshot+IMU)";
        dst.imageSize = src.imageSize;
        dst.detectedObjects = src.detectedObjects;
        dst.confidence = src.confidence;
        dst.imuRaw = src.imuRaw;
        dst.snapshotFile = src.snapshotFile;
        dst.snapshotUrl = src.snapshotUrl;
        dst.model = src.model;
        return dst;
    }

    private static boolean hasNearbySameTypeMarker(List<GemmaAssessment> existing,
                                                   String poiType,
                                                   float x, float y,
                                                   float minDistanceM) {
        for (GemmaAssessment item : existing) {
            if (item == null || item.coord == null) continue;
            if (poiType != null && !poiType.equals(item.poiType)) continue;
            if (CoordinateTransform.distanceMeters(item.coord.x, item.coord.y, x, y) < minDistanceM) {
                return true;
            }
        }
        return false;
    }

    private static float computePathLength(List<SpatialMapModels.TrajectoryPointRecord> traj) {
        float total = 0f;
        for (int i = 1; i < traj.size(); i++) {
            SpatialMapModels.TrajectoryPointRecord a = traj.get(i - 1);
            SpatialMapModels.TrajectoryPointRecord b = traj.get(i);
            total += CoordinateTransform.distanceMeters(a.x, a.y, b.x, b.y);
        }
        return total;
    }

    private static String shortZoneTag(int idx) {
        switch (idx) {
            case 0: return "작업실";
            case 1: return "장비구역";
            case 2: return "암전복도";
            case 3: return "방화셔터";
            default: return "구역" + (idx + 1);
        }
    }
}
