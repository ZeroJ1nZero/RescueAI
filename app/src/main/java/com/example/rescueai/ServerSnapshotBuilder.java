package com.example.rescueai;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 서버 응답 → 공간지도 스냅샷(SpatialMapModels.SpatialMapSnapshot) 변환. 안드로이드 의존 없음 (단위 시험 가능).
 *
 * 입력은 데이터 출처(실장비, 공개 데이터셋)와 관계없이 같은 API다.
 *  - GET /missions/{id}/map-state  active_markers: Gemma 마커 (coord = 세션 좌표 m)
 *  - GET /missions/{id}/live       건물 외곽선(위경도), 세션(정렬·현재 층), 경로 점(세션 좌표 m), 마커의 층·세션·submap
 *
 * 마커는 /live가 어느 실시간 세션·층·submap에서 나왔는지 알려 주는 것만 지도에 놓는다.
 * (위치 추정이 없던 옛 세션의 마커는 coord가 화면 픽셀이라 공간에 놓을 근거가 없음 → noPosition으로 셈)
 *
 * 좌표: 세션 (x 앞, y 왼쪽) → 진입점 기준 동·북(m) (진입 방향 heading, 정렬 없으면 0° = x가 북쪽)
 *       → 외곽선·경로·마커를 모두 담는 사각형의 남서 모서리를 원점으로 하는 건물 평면도 좌표.
 */
public final class ServerSnapshotBuilder {

    public static final String PRESET_OUTLINE = "SERVER_OUTLINE";
    public static final String PRESET_NONE = "SERVER_NONE";

    /** 시간 필터 LATEST: 같은 종류 마커가 이 거리(m) 안에 있으면 가장 최근 것만 */
    public static final double LATEST_MERGE_M = 1.5;
    private static final double MARGIN_M = 2.0;
    private static final double MIN_SIZE_M = 8.0;
    private static final double EARTH_R = 6378137.0;

    private ServerSnapshotBuilder() {}

    public static final class Result {
        public SpatialMapModels.SpatialMapSnapshot snapshot;
        public LiveMapModels.LiveSession session;
        public Integer floor;
        public boolean aligned;
        public boolean hasBuilding;
        /** 지도에 놓은 마커 (필터 뒤) */
        public int placedMarkers;
        /** 필터로 숨긴 마커 */
        public int filteredMarkers;
        /** 공간 위치가 없어 지도에 놓지 못한 마커 (옛 픽셀 좌표 등) */
        public int noPosition;
        /** 다른 층·세션의 마커 */
        public int otherLayer;
        public List<Integer> floorsWithData = new ArrayList<>();
    }

    /**
     * @param sessionId 볼 실시간 세션 (null이면 진행 중 세션, 없으면 마지막 세션)
     * @param floor     볼 층 (null이면 세션의 현재 층)
     */
    public static Result build(String missionTitle,
                               ApiModels.MapStateResponse mapState,
                               LiveMapModels.LiveState live,
                               Integer sessionId, Integer floor,
                               MapSettingsState settings) {
        Result out = new Result();
        SpatialMapModels.SpatialMapSnapshot snap = new SpatialMapModels.SpatialMapSnapshot();
        out.snapshot = snap;

        LiveMapModels.LiveSession session = pickSession(live, sessionId);
        out.session = session;
        int fl = floor != null ? floor : (session != null ? session.currentFloor : 1);
        out.floor = fl;
        if (live != null && live.floorsWithData != null) out.floorsWithData.addAll(live.floorsWithData);

        LiveMapModels.Alignment al = pickAlignment(session);
        out.aligned = al != null;
        LiveMapModels.Building building = live != null ? live.building : null;
        out.hasBuilding = building != null && building.outline != null && building.outline.size() >= 3;

        // ---- 경로 (그 세션·층·submap)
        Integer submap = al != null ? Integer.valueOf(al.submapId)
                : (session != null ? session.currentSubmapId : null);
        List<LiveMapModels.LivePoint> pts = new ArrayList<>();
        if (live != null && live.trajectory != null && session != null) {
            for (LiveMapModels.LivePoint p : live.trajectory) {
                if (p.liveSessionId != session.liveSessionId || p.floor != fl) continue;
                if (submap != null && p.submapId != submap) continue;
                pts.add(p);
            }
        }

        // ---- 마커: map-state active_markers 중 /live가 위치(세션·층·submap)를 아는 것
        Map<Integer, ApiModels.MapMarker> liveInfo = new HashMap<>();
        if (live != null && live.markers != null) {
            for (ApiModels.MapMarker m : live.markers) liveInfo.put(m.assessmentId, m);
        }
        List<ApiModels.MapMarker> placed = new ArrayList<>();
        List<ApiModels.MapMarker> source = mapState != null && mapState.activeMarkers != null
                ? mapState.activeMarkers : new ArrayList<>();
        for (ApiModels.MapMarker m : source) {
            ApiModels.MapMarker info = liveInfo.get(m.assessmentId);
            if (info == null || info.mapPosition == null || m.coord == null) { out.noPosition++; continue; }
            boolean sameSession = session != null && info.liveSessionId != null
                    && info.liveSessionId == session.liveSessionId;
            boolean sameFloor = info.floor != null && info.floor == fl;
            boolean sameSubmap = submap == null || info.mapPosition.submapId == null
                    || info.mapPosition.submapId.intValue() == submap;
            if (!sameSession || !sameFloor || !sameSubmap) { out.otherLayer++; continue; }
            m.stale = info.stale;
            placed.add(m);
        }
        List<ApiModels.MapMarker> shown = applyFilters(placed, settings);
        out.filteredMarkers = placed.size() - shown.size();
        out.placedMarkers = shown.size();

        // ---- 좌표: 세션 → 진입점 기준 동·북
        double heading = al != null ? al.headingDeg : 0.0;
        List<double[]> all = new ArrayList<>();
        List<double[]> outlineEn = new ArrayList<>();
        if (al != null && out.hasBuilding) {
            for (List<Double> c : building.outline) {
                double[] en = geoToEn(al.entryLatitude, al.entryLongitude, c.get(0), c.get(1));
                outlineEn.add(en);
                all.add(en);
            }
        }
        all.add(new double[]{0, 0});  // 진입점
        for (LiveMapModels.LivePoint p : pts) all.add(sessionToEn(p.x, p.y, heading));
        for (ApiModels.MapMarker m : shown) all.add(sessionToEn(m.coord.x, m.coord.y, heading));

        double minE = Double.MAX_VALUE, minN = Double.MAX_VALUE, maxE = -Double.MAX_VALUE, maxN = -Double.MAX_VALUE;
        for (double[] p : all) {
            minE = Math.min(minE, p[0]); maxE = Math.max(maxE, p[0]);
            minN = Math.min(minN, p[1]); maxN = Math.max(maxN, p[1]);
        }
        double w = Math.max(MIN_SIZE_M, maxE - minE + 2 * MARGIN_M);
        double h = Math.max(MIN_SIZE_M, maxN - minN + 2 * MARGIN_M);
        // 너무 작은 쪽은 가운데 맞춤
        double originE = (minE + maxE) / 2 - w / 2;
        double originN = (minN + maxN) / 2 - h / 2;

        // ---- 스냅샷 채우기
        SpatialMapModels.BuildingRecord b = new SpatialMapModels.BuildingRecord();
        b.buildingId = mapState != null ? mapState.buildingId : 0;
        b.name = building != null && building.name != null && !building.name.trim().isEmpty()
                ? building.name : (out.hasBuilding ? "건물" : "건물 미설정");
        b.floorsCount = building != null ? Math.max(1, building.floorsAbove) : 1;
        b.layoutPreset = (al != null && out.hasBuilding) ? PRESET_OUTLINE : PRESET_NONE;
        snap.building = b;

        SpatialMapModels.FloorPlanRecord fp = new SpatialMapModels.FloorPlanRecord();
        fp.buildingId = b.buildingId;
        fp.floor = fl;
        fp.widthMeter = (float) w;
        fp.heightMeter = (float) h;
        snap.floorPlan = fp;

        SpatialMapModels.SessionAlignmentRecord a = new SpatialMapModels.SessionAlignmentRecord();
        a.sessionMapId = session != null ? session.liveSessionId : 0;
        a.status = al != null ? "confirmed" : "unset";
        a.entryLatitude = al != null ? al.entryLatitude : 0;
        a.entryLongitude = al != null ? al.entryLongitude : 0;
        a.entryHeadingDeg = (float) heading;
        a.offsetEastM = (float) -originE;
        a.offsetNorthM = (float) -originN;
        a.floor = fl;
        a.outlineSource = "server_live";
        snap.alignment = a;

        for (double[] en : outlineEn) snap.outlineEN.add(new float[]{(float) (en[0] - originE), (float) (en[1] - originN)});

        SpatialMapModels.SessionMapRecord s = new SpatialMapModels.SessionMapRecord();
        s.sessionMapId = a.sessionMapId;
        s.missionId = mapState != null ? mapState.missionId : 0;
        s.sessionKey = session != null ? session.sessionKey : null;
        s.sourceName = missionTitle;
        s.trajectoryCount = pts.size();
        snap.session = s;

        for (LiveMapModels.LivePoint p : pts) {
            SpatialMapModels.TrajectoryPointRecord t = new SpatialMapModels.TrajectoryPointRecord();
            t.seq = p.seq;
            t.submapId = p.submapId;
            t.timeUs = p.timeUs;
            t.timestamp = p.timestamp;
            t.x = (float) p.x;
            t.y = (float) p.y;
            t.z = (float) p.z;
            t.yawRad = p.yawRad != null ? p.yawRad.floatValue() : 0f;
            snap.trajectory.add(t);
        }
        for (ApiModels.MapMarker m : shown) snap.assessments.add(toAssessment(m, s.sessionKey));
        return out;
    }

    // ------------------------------------------------------------------ 필터

    /** 위험도 · 물체 종류 · 시간(최신만) 필터. 입력 순서와 관계없이 시간순으로 돌려준다 */
    public static List<ApiModels.MapMarker> applyFilters(List<ApiModels.MapMarker> in, MapSettingsState st) {
        List<ApiModels.MapMarker> kept = new ArrayList<>();
        String risk = st != null ? st.getRiskFilter() : MapSettingsState.RISK_ALL;
        String type = st != null ? st.getObjectTypeFilter() : MapSettingsState.TYPE_ALL;
        boolean latest = st == null || !MapSettingsState.TIME_ALL.equals(st.getTimeFilter());

        List<ApiModels.MapMarker> sorted = new ArrayList<>(in);
        sorted.sort((x, y) -> Long.compare(y.timestamp, x.timestamp));  // 최신 먼저
        for (ApiModels.MapMarker m : sorted) {
            if (!MapSettingsState.matchesRisk(risk, m.hazardLevel)) continue;
            if (!MapSettingsState.matchesType(type, m.poiType)) continue;
            if (latest && m.stale) continue;
            if (latest && m.coord != null) {
                boolean dup = false;
                for (ApiModels.MapMarker k : kept) {
                    // 레이더 마커와 Gemma 마커는 같은 자리여도 합치지 않음 (둘 다 보여야 함)
                    if (k.coord != null && eq(k.poiType, m.poiType) && k.isRadar() == m.isRadar()
                            && Math.hypot(k.coord.x - m.coord.x, k.coord.y - m.coord.y) <= LATEST_MERGE_M) {
                        dup = true;
                        break;
                    }
                }
                if (dup) continue;
            }
            kept.add(m);
        }
        kept.sort((x, y) -> Long.compare(x.timestamp, y.timestamp));
        return kept;
    }

    // ------------------------------------------------------------------ 보조

    static LiveMapModels.LiveSession pickSession(LiveMapModels.LiveState live, Integer sessionId) {
        if (live == null || live.sessions == null || live.sessions.isEmpty()) return null;
        Integer want = sessionId != null ? sessionId : live.activeSessionId;
        if (want != null) {
            for (LiveMapModels.LiveSession s : live.sessions) if (s.liveSessionId == want) return s;
        }
        return live.sessions.get(live.sessions.size() - 1);
    }

    /** 세션의 현재 submap 정렬, 없으면 그 세션의 마지막 정렬 */
    static LiveMapModels.Alignment pickAlignment(LiveMapModels.LiveSession s) {
        if (s == null || s.alignments == null || s.alignments.isEmpty()) return null;
        if (s.currentSubmapId != null) {
            for (LiveMapModels.Alignment a : s.alignments) if (a.submapId == s.currentSubmapId) return a;
        }
        return s.alignments.get(s.alignments.size() - 1);
    }

    /** 세션 (x 앞, y 왼쪽) → 진입점 기준 {동, 북} m. 서버 services/live_map.py to_geo와 같은 식 */
    public static double[] sessionToEn(double x, double y, double headingDeg) {
        double h = Math.toRadians(headingDeg);
        return new double[]{x * Math.sin(h) - y * Math.cos(h), x * Math.cos(h) + y * Math.sin(h)};
    }

    /** 위경도 → 기준점에서 {동, 북} m (지역 평면 근사) */
    public static double[] geoToEn(double lat0, double lon0, double lat, double lon) {
        return new double[]{Math.toRadians(lon - lon0) * EARTH_R * Math.cos(Math.toRadians(lat0)),
                Math.toRadians(lat - lat0) * EARTH_R};
    }

    static GemmaAssessment toAssessment(ApiModels.MapMarker m, String sessionKey) {
        GemmaAssessment g = new GemmaAssessment();
        g.assessmentId = m.assessmentId;
        g.sessionKey = sessionKey;
        g.frameId = m.frameId != null ? m.frameId : 0;
        g.timestamp = m.timestamp;
        g.hazardLevel = m.hazardLevel;
        g.poiType = m.poiType;
        g.humanDetected = "PERSON_RESCUE".equals(m.poiType);
        g.title = m.title;
        g.situationSummary = m.summary;
        g.actionRecommendation = m.actionRecommendation;
        g.coord = new GemmaAssessment.Coord();
        g.coord.x = (float) m.coord.x;
        g.coord.y = (float) m.coord.y;
        g.coord.z = (float) m.coord.z;
        g.coord.unit = "m (session)";
        g.snapshotUrl = m.snapshotUrl;
        g.snapshotFile = m.snapshotUrl;  // "/static/..." → 서버에서 받음 (ServerImageCache)
        g.source = m.source;
        g.model = m.isRadar() ? "TI IWR6843LEVM" : "gemma3:4b";
        if (m.detectedObjects != null) {
            g.detectedObjects = new ArrayList<>();
            for (LiveMapModels.DetectedObject o : m.detectedObjects) {
                GemmaAssessment.DetectedObject d = new GemmaAssessment.DetectedObject();
                d.objectClass = o.objectClass;
                d.description = o.description;
                if (o.screenBox != null && o.screenBox.size() == 4) {
                    d.screenBox = new float[]{o.screenBox.get(0).floatValue(), o.screenBox.get(1).floatValue(),
                            o.screenBox.get(2).floatValue(), o.screenBox.get(3).floatValue()};
                }
                g.detectedObjects.add(d);
            }
        }
        return g;
    }

    private static boolean eq(String a, String b) { return a == null ? b == null : a.equals(b); }
}
