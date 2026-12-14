package com.example.rescueai;

import com.google.gson.Gson;

import org.junit.Test;

import java.io.File;
import java.io.FileInputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * 좌표 변환(진입지점·방향), 설정 필터링(MapSettingsState),
 * 모의 데이터 및 Gemma JSON 데이터 형식 호환성 단위 테스트.
 */
public class SpatialMapLogicTest {

    @Test
    public void localToBuilding_cardinalDirections_transformAccurately() {
        // 0° (북): +X 전방 = +North, +Y 좌측 = -East
        CoordinateTransform.Point2D north = CoordinateTransform.localToBuilding(10f, 3f, 7.5f, 1.5f, 0f);
        assertEquals(4.5f, north.eastM, 0.01f);
        assertEquals(11.5f, north.northM, 0.01f);

        // 90° (동): +X 전방 = +East, +Y 좌측 = +North
        CoordinateTransform.Point2D east = CoordinateTransform.localToBuilding(10f, 3f, 5f, 5f, 90f);
        assertEquals(15.0f, east.eastM, 0.01f);
        assertEquals(8.0f, east.northM, 0.01f);

        // 180° (남): +X 전방 = -North, +Y 좌측 = +East
        CoordinateTransform.Point2D south = CoordinateTransform.localToBuilding(10f, 3f, 10f, 15f, 180f);
        assertEquals(13.0f, south.eastM, 0.01f);
        assertEquals(5.0f, south.northM, 0.01f);

        // 270° (서): +X 전방 = -East, +Y 좌측 = -North
        CoordinateTransform.Point2D west = CoordinateTransform.localToBuilding(10f, 3f, 20f, 10f, 270f);
        assertEquals(10.0f, west.eastM, 0.01f);
        assertEquals(7.0f, west.northM, 0.01f);
    }

    @Test
    public void buildingAndNormalized_roundTripMatches() {
        CoordinateTransform.NormPoint n = CoordinateTransform.buildingToNormalized(7.5f, 1.5f, 30.0f, 20.0f);
        assertEquals(0.25f, n.normX, 0.001f);
        assertEquals(0.925f, n.normY, 0.001f);

        CoordinateTransform.Point2D back = CoordinateTransform.normalizedToBuilding(n.normX, n.normY, 30.0f, 20.0f);
        assertEquals(7.5f, back.eastM, 0.01f);
        assertEquals(1.5f, back.northM, 0.01f);
    }

    @Test
    public void yawConversion_followsMapLocalConvention() {
        // 북쪽(0°) 진입 후 반시계 90° (+pi/2, 좌회전) => 서쪽(270°)
        float westHeading = CoordinateTransform.localYawToWorldHeadingDeg(0f, (float) (Math.PI / 2.0));
        assertEquals(270f, westHeading, 0.1f);

        // 북쪽(0°) 진입 후 시계 90° (-pi/2, 우회전) => 동쪽(90°)
        float eastHeading = CoordinateTransform.localYawToWorldHeadingDeg(0f, (float) (-Math.PI / 2.0));
        assertEquals(90f, eastHeading, 0.1f);
    }

    @Test
    public void settingsState_togglesFilterAndNotifyListeners() {
        MapSettingsState state = new MapSettingsState();
        AtomicInteger notifyCount = new AtomicInteger(0);
        state.addListener(s -> notifyCount.incrementAndGet());

        assertTrue(state.shouldRenderNode(SpatialNode.NodeType.RESCUE_TARGET, SpatialNode.RiskLevel.EMERGENCY));
        assertTrue(state.shouldRenderPoiType("PERSON_RESCUE"));

        state.setShowRescueTarget(false);
        assertFalse(state.shouldRenderNode(SpatialNode.NodeType.RESCUE_TARGET, SpatialNode.RiskLevel.EMERGENCY));
        assertFalse(state.shouldRenderPoiType("PERSON_RESCUE"));
        assertTrue(state.shouldRenderNode(SpatialNode.NodeType.HIGH_TEMP_ZONE, SpatialNode.RiskLevel.EMERGENCY));

        state.setShowHighTempZone(false);
        assertFalse(state.shouldRenderNode(SpatialNode.NodeType.HIGH_TEMP_ZONE, SpatialNode.RiskLevel.EMERGENCY));

        state.setShowObstacleWarn(false);
        assertFalse(state.shouldRenderNode(SpatialNode.NodeType.OBSTACLE_WARN, SpatialNode.RiskLevel.HIGH));

        state.setShowCameraPos(false);
        assertFalse(state.shouldRenderNode(SpatialNode.NodeType.CAMERA_POS, SpatialNode.RiskLevel.NORMAL));

        state.setShowDoorExit(false);
        assertFalse(state.shouldRenderNode(SpatialNode.NodeType.DOOR_EXIT, SpatialNode.RiskLevel.NORMAL));

        state.setShowSafeRoute(false);
        assertFalse(state.isShowSafeRoute());
        assertTrue(state.isShowMovementRoute()); // 안전 경로와 이동 경로는 독립 동작

        state.setShowMovementRoute(false);
        assertFalse(state.isShowMovementRoute());

        state.enableShowAll();
        assertTrue(state.isShowRescueTarget());
        assertTrue(state.isShowObservedTime());
        assertTrue(state.isShowDoorExit());
        assertTrue(state.isShowDistance());

        state.resetToDefault();
        assertFalse(state.isShowObservedTime());
        assertTrue(state.isShowObjectId());
        assertTrue(notifyCount.get() >= 9);
    }

    @Test
    public void mockAndRealJson_shareExactSameExportBundleSchema() throws Exception {
        Gson gson = new Gson();

        File mockFile = locateAssetFile("src/main/assets/gemma/mock_spatial_map_data.json");
        try (InputStreamReader r = new InputStreamReader(new FileInputStream(mockFile), StandardCharsets.UTF_8)) {
            SpatialMapModels.ExportBundle mockBundle = gson.fromJson(r, SpatialMapModels.ExportBundle.class);
            assertNotNull(mockBundle);
            assertNotNull(mockBundle.building);
            assertNotNull(mockBundle.buildings);
            assertTrue(mockBundle.buildings.size() >= 3);
            assertNotNull(mockBundle.floorPlans);
            assertFalse(mockBundle.floorPlans.isEmpty());
            assertNotNull(mockBundle.sessions);
            assertEquals(1, mockBundle.sessions.size());
            assertNotNull(mockBundle.sessions.get(0).trajectory);
            assertTrue(mockBundle.sessions.get(0).trajectory.size() >= 10);
            assertNotNull(mockBundle.sessions.get(0).radarPoints);
            assertTrue(mockBundle.sessions.get(0).radarPoints.size() >= 20);
            assertNotNull(mockBundle.sessions.get(0).alignment);
            assertNotNull(mockBundle.markers);
            assertTrue(mockBundle.markers.size() >= 7);
            assertNotNull(mockBundle.detectionEvents);
            assertTrue(mockBundle.detectionEvents.size() >= 7);
        }

        File realFile = locateAssetFile("src/main/assets/gemma/map_data_20261213.json");
        try (InputStreamReader r = new InputStreamReader(new FileInputStream(realFile), StandardCharsets.UTF_8)) {
            SpatialMapModels.ExportBundle realBundle = gson.fromJson(r, SpatialMapModels.ExportBundle.class);
            assertNotNull(realBundle);
            assertNotNull(realBundle.building);
            assertNotNull(realBundle.sessions);
            assertFalse(realBundle.sessions.isEmpty());
            assertNotNull(realBundle.markers);
            assertFalse(realBundle.markers.isEmpty());

            // 실제 82장 스냅샷 기반 공간지도 복원 검증
            SpatialMapModels.ExportBundle snapshotBuilt =
                    SnapshotSpatialMapBuilder.buildFromSnapshotBundle(realBundle);
            assertNotNull(snapshotBuilt);
            assertNotNull(snapshotBuilt.sessions);
            assertEquals(5, snapshotBuilt.sessions.size()); // 통합 세션(#200) + 개별 4개 세션
            SpatialMapModels.SessionMapRecord combined = snapshotBuilt.sessions.get(0);
            assertEquals(SnapshotSpatialMapBuilder.COMBINED_SNAPSHOT_SESSION_ID, combined.sessionMapId);
            assertEquals(82, combined.trajectory.size());
            assertTrue(combined.radarPoints.size() > 40);
            assertNotNull(combined.alignment);

            long combinedMarkerCount = snapshotBuilt.markers.stream()
                    .filter(m -> SnapshotSpatialMapBuilder.COMBINED_SNAPSHOT_SESSION_KEY.equals(m.sessionKey)
                            && m.snapshotFile != null && !m.snapshotFile.isEmpty())
                    .count();
            assertTrue(combinedMarkerCount >= 6);

            // 사진·메타데이터 기반 실제 건물 도면 자동 추론 검증
            SpatialMapModels.SpatialMapSnapshot snap = new SpatialMapModels.SpatialMapSnapshot();
            snap.session = combined;
            snap.trajectory.addAll(combined.trajectory);
            snap.radarPoints.addAll(combined.radarPoints);
            for (GemmaAssessment m : snapshotBuilt.markers) {
                if (SnapshotSpatialMapBuilder.COMBINED_SNAPSHOT_SESSION_KEY.equals(m.sessionKey)) {
                    snap.assessments.add(m);
                }
            }
            PhotoFloorPlanInferrer.InferredFloorPlan plan = PhotoFloorPlanInferrer.inferFromSnapshot(snap);
            assertNotNull(plan);
            assertTrue(plan.rooms.size() >= 4);
            assertTrue(plan.fixtures.stream().anyMatch(f -> f.type == PhotoFloorPlanInferrer.FixtureType.FIRE_SHUTTER_LINE));
            assertTrue(plan.fixtures.stream().anyMatch(f -> f.type == PhotoFloorPlanInferrer.FixtureType.PILLAR));
            assertTrue(plan.fixtures.stream().anyMatch(f -> f.type == PhotoFloorPlanInferrer.FixtureType.DESK));
            assertTrue(plan.fixtures.stream().anyMatch(f -> f.type == PhotoFloorPlanInferrer.FixtureType.STAIRS));
        }
    }

    private File locateAssetFile(String relativeFromApp) {
        File direct = new File(relativeFromApp);
        if (direct.exists()) return direct;
        return new File("app/" + relativeFromApp);
    }
}
