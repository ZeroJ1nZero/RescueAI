package com.example.rescueai;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import org.junit.Test;

/** 서버 응답 → 공간지도 스냅샷 변환과 필터 3종 */
public class ServerSnapshotBuilderTest {

    private static ApiModels.MapMarker marker(int id, String poi, String hz, long ts, double x, double y) {
        ApiModels.MapMarker m = new ApiModels.MapMarker();
        m.assessmentId = id;
        m.poiType = poi;
        m.hazardLevel = hz;
        m.timestamp = ts;
        m.coord = new ApiModels.Coord();
        m.coord.x = x;
        m.coord.y = y;
        return m;
    }

    private static ApiModels.MapMarker liveInfo(ApiModels.MapMarker m, int session, int floor) {
        ApiModels.MapMarker i = marker(m.assessmentId, m.poiType, m.hazardLevel, m.timestamp, m.coord.x, m.coord.y);
        i.liveSessionId = session;
        i.floor = floor;
        i.mapPosition = new ApiModels.MapPosition();
        i.mapPosition.submapId = 0;
        return i;
    }

    @Test
    public void sessionToEnMatchesServerFormula() {
        // heading 90° (세션 +X = 동쪽): 앞 1 m → 동 1 m, 왼쪽 1 m → 북 1 m
        double[] fwd = ServerSnapshotBuilder.sessionToEn(1, 0, 90);
        assertEquals(1.0, fwd[0], 1e-9);
        assertEquals(0.0, fwd[1], 1e-9);
        double[] left = ServerSnapshotBuilder.sessionToEn(0, 1, 90);
        assertEquals(0.0, left[0], 1e-9);
        assertEquals(1.0, left[1], 1e-9);
    }

    @Test
    public void filtersRiskTypeAndLatest() {
        List<ApiModels.MapMarker> in = Arrays.asList(
                marker(1, "PERSON_RESCUE", "CRITICAL", 100, 0, 0),
                marker(2, "PERSON_RESCUE", "CRITICAL", 200, 0.5, 0),   // 같은 자리 · 더 최근
                marker(3, "OBSTACLE_HAZARD", "WARNING", 150, 0.2, 0),  // 같은 자리 · 다른 종류
                marker(4, "OBSTACLE_HAZARD", "WARNING", 160, 5, 5));
        MapSettingsState st = new MapSettingsState();

        List<ApiModels.MapMarker> latest = ServerSnapshotBuilder.applyFilters(in, st);
        assertEquals(3, latest.size());
        for (ApiModels.MapMarker m : latest) assertTrue(m.assessmentId != 1);

        st.setTimeFilter(MapSettingsState.TIME_ALL);
        assertEquals(4, ServerSnapshotBuilder.applyFilters(in, st).size());

        st.setRiskFilter(MapSettingsState.RISK_CRITICAL);
        assertEquals(2, ServerSnapshotBuilder.applyFilters(in, st).size());

        st.setRiskFilter(MapSettingsState.RISK_ALL);
        st.setObjectTypeFilter(MapSettingsState.TYPE_OBSTACLE);
        assertEquals(2, ServerSnapshotBuilder.applyFilters(in, st).size());
        st.setObjectTypeFilter(MapSettingsState.TYPE_FIRE);
        assertEquals(0, ServerSnapshotBuilder.applyFilters(in, st).size());
    }

    @Test
    public void radarMarkerIsNotMergedWithGemmaMarkerAtSameSpot() {
        ApiModels.MapMarker gemma = marker(1, "PERSON_RESCUE", "WARNING", 100, 1.5, 0);
        ApiModels.MapMarker radar = marker(2, "PERSON_RESCUE", "WARNING", 200, 1.6, 0);
        radar.source = ApiModels.MARKER_SOURCE_RADAR;
        ApiModels.MapMarker radarLater = marker(3, "PERSON_RESCUE", "WARNING", 300, 1.5, 0.1);
        radarLater.source = ApiModels.MARKER_SOURCE_RADAR;

        List<ApiModels.MapMarker> shown = ServerSnapshotBuilder.applyFilters(
                Arrays.asList(gemma, radar, radarLater), new MapSettingsState());
        assertEquals(2, shown.size());                 // Gemma 1 + 가장 최근 레이더 1
        assertEquals(1, shown.get(0).assessmentId);
        assertEquals(3, shown.get(1).assessmentId);

        GemmaAssessment g = ServerSnapshotBuilder.toAssessment(radarLater, "s");
        assertTrue(g.isRadar());
        assertEquals("TI IWR6843LEVM", g.model);
    }

    @Test
    public void buildPlacesOnlyMarkersOfSessionAndFloor() {
        LiveMapModels.LiveState live = new LiveMapModels.LiveState();
        LiveMapModels.LiveSession s = new LiveMapModels.LiveSession();
        s.liveSessionId = 9;
        s.currentFloor = 1;
        s.currentSubmapId = 0;
        live.sessions = new ArrayList<>(Arrays.asList(s));
        live.trajectory = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            LiveMapModels.LivePoint p = new LiveMapModels.LivePoint();
            p.liveSessionId = 9;
            p.floor = 1;
            p.seq = i;
            p.x = i;
            live.trajectory.add(p);
        }
        ApiModels.MapMarker here = marker(10, "PERSON_RESCUE", "CRITICAL", 1, 2, 1);
        ApiModels.MapMarker otherFloor = marker(11, "PERSON_RESCUE", "CRITICAL", 2, 2, 1);
        ApiModels.MapMarker pixel = marker(12, "OBSTACLE_HAZARD", "WARNING", 3, 300, 200);
        live.markers = new ArrayList<>(Arrays.asList(liveInfo(here, 9, 1), liveInfo(otherFloor, 9, 2)));
        ApiModels.MapStateResponse ms = new ApiModels.MapStateResponse();
        ms.activeMarkers = new ArrayList<>(Arrays.asList(here, otherFloor, pixel));

        ServerSnapshotBuilder.Result r = ServerSnapshotBuilder.build("t", ms, live, null, null, new MapSettingsState());
        assertEquals(1, r.placedMarkers);
        assertEquals(1, r.otherLayer);
        assertEquals(1, r.noPosition);
        assertEquals(5, r.snapshot.trajectory.size());
        assertEquals(ServerSnapshotBuilder.PRESET_NONE, r.snapshot.building.layoutPreset);
        // 정렬 없음: 진입점(0,0)과 경로가 평면도 안에 들어감
        assertTrue(r.snapshot.alignment.offsetEastM > 0 && r.snapshot.alignment.offsetEastM < r.snapshot.floorPlan.widthMeter);
        assertTrue(r.snapshot.alignment.offsetNorthM > 0 && r.snapshot.alignment.offsetNorthM < r.snapshot.floorPlan.heightMeter);
    }
}
