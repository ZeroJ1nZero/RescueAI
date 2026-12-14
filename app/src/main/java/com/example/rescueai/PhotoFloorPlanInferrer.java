package com.example.rescueai;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 실제 촬영 스냅샷(.jpg)과 Gemma 분석 메타데이터(detected_objects, situation_summary),
 * 이동 경로(trajectory), 레이더 점군(radar_points)을 분석하여
 * 배경에 표시할 실제 건물 형상(방 구획, 복도, 책상, 방화셔터 라인, 원형 기둥, 소화기/소화전, 계단, 문)을
 * map_local 좌표계로 자동 추론하는 엔진.
 */
public final class PhotoFloorPlanInferrer {

    private PhotoFloorPlanInferrer() {
    }

    public enum FloorType {
        CARPET,       // 사무실·작업실 카펫 타일
        DARK_TILE,    // 저조도·암전 타일 복도
        BRIGHT_TILE   // 밝은 로비·방화셔터 복도 타일
    }

    public enum FixtureType {
        DESK,
        FIRE_SHUTTER_LINE,
        PILLAR,
        EXTINGUISHER,
        HYDRANT,
        STAIRS,
        DOOR_OPENING
    }

    public static class InferredRoom {
        public String name;
        public FloorType floorType;
        public float minLx;
        public float maxLx;
        public float minLy;
        public float maxLy;
        public int floorColorArgb;
        public String sampleSnapshotFile;

        public InferredRoom(String name, FloorType floorType,
                            float minLx, float maxLx, float minLy, float maxLy,
                            int floorColorArgb, String sampleSnapshotFile) {
            this.name = name;
            this.floorType = floorType;
            this.minLx = minLx;
            this.maxLx = maxLx;
            this.minLy = minLy;
            this.maxLy = maxLy;
            this.floorColorArgb = floorColorArgb;
            this.sampleSnapshotFile = sampleSnapshotFile;
        }
    }

    public static class InferredFixture {
        public FixtureType type;
        public String label;
        public float lx1;
        public float ly1;
        public float lx2;
        public float ly2;
        public float radiusM;

        public InferredFixture(FixtureType type, String label,
                               float lx1, float ly1, float lx2, float ly2, float radiusM) {
            this.type = type;
            this.label = label;
            this.lx1 = lx1;
            this.ly1 = ly1;
            this.lx2 = lx2;
            this.ly2 = ly2;
            this.radiusM = radiusM;
        }
    }

    public static class InferredFloorPlan {
        public final List<InferredRoom> rooms = new ArrayList<>();
        public final List<InferredFixture> fixtures = new ArrayList<>();
        public String inferredBuildingSummary = "";
    }

    /**
     * SpatialMapSnapshot의 trajectory + assessments(텍스트/객체/스냅샷 경로)를 분석해
     * 실제 촬영 공간 형상을 추론한다. (순수 Java — 단위 테스트 가능)
     */
    public static InferredFloorPlan inferFromSnapshot(SpatialMapModels.SpatialMapSnapshot snapshot) {
        InferredFloorPlan plan = new InferredFloorPlan();
        if (snapshot == null || snapshot.trajectory == null || snapshot.trajectory.isEmpty()) {
            return plan;
        }

        // submap_id 별로 경로 구간을 그룹화 (통합 세션 #200은 4개 구역, 개별 세션은 1개 구역)
        Map<Integer, List<SpatialMapModels.TrajectoryPointRecord>> bySubmap = new HashMap<>();
        List<Integer> submapOrder = new ArrayList<>();
        for (SpatialMapModels.TrajectoryPointRecord tp : snapshot.trajectory) {
            if (!bySubmap.containsKey(tp.submapId)) {
                bySubmap.put(tp.submapId, new ArrayList<>());
                submapOrder.add(tp.submapId);
            }
            bySubmap.get(tp.submapId).add(tp);
        }

        // 전체 텍스트/객체 특징 분석
        List<GemmaAssessment> assessments = snapshot.assessments != null
                ? snapshot.assessments : new ArrayList<>();

        for (int idx = 0; idx < submapOrder.size(); idx++) {
            int subId = submapOrder.get(idx);
            List<SpatialMapModels.TrajectoryPointRecord> pts = bySubmap.get(subId);
            if (pts == null || pts.isEmpty()) continue;

            float minX = Float.MAX_VALUE, maxX = -Float.MAX_VALUE;
            float minY = Float.MAX_VALUE, maxY = -Float.MAX_VALUE;
            long minTs = Long.MAX_VALUE, maxTs = Long.MIN_VALUE;

            for (SpatialMapModels.TrajectoryPointRecord p : pts) {
                if (p.x < minX) minX = p.x;
                if (p.x > maxX) maxX = p.x;
                if (p.y < minY) minY = p.y;
                if (p.y > maxY) maxY = p.y;
                if (p.timestamp < minTs) minTs = p.timestamp;
                if (p.timestamp > maxTs) maxTs = p.timestamp;
            }

            // 이 구역의 시간 범위에 속하는 Gemma 분석 항목 수집
            List<GemmaAssessment> zoneAssessments = collectZoneAssessments(assessments, minTs, maxTs, submapOrder.size() == 1);
            ZoneFeatures feat = analyzeZoneFeatures(zoneAssessments, subId, submapOrder.size());

            // 구역 특성에 따라 실제 실내 폭/여백 산정
            float padFrontBack = feat.isCorridor ? 1.5f : 2.1f;
            float padLeftRight = feat.isCorridor ? 2.2f : 2.8f;

            float rMinX = minX - padFrontBack;
            float rMaxX = maxX + padFrontBack;
            float rMinY = minY - padLeftRight;
            float rMaxY = maxY + padLeftRight;

            // 최소 방 크기 보장
            if (rMaxX - rMinX < 4.4f) {
                float mid = (rMinX + rMaxX) * 0.5f;
                rMinX = mid - 2.2f;
                rMaxX = mid + 2.2f;
            }
            if (rMaxY - rMinY < 4.4f) {
                float mid = (rMinY + rMaxY) * 0.5f;
                rMinY = mid - 2.2f;
                rMaxY = mid + 2.2f;
            }

            int baseColor;
            if (feat.floorType == FloorType.CARPET) {
                baseColor = 0xFF282E3A; // 카펫 타일 톤
            } else if (feat.floorType == FloorType.DARK_TILE) {
                baseColor = 0xFF1A1F29; // 암전 복도 톤
            } else {
                baseColor = 0xFF2F3847; // 밝은 타일 로비 톤
            }

            plan.rooms.add(new InferredRoom(
                    feat.zoneName,
                    feat.floorType,
                    rMinX, rMaxX, rMinY, rMaxY,
                    baseColor,
                    feat.sampleSnapshotFile
            ));

            // 구역 내 사진 기반 건축 구조물 배치
            float midX = (rMinX + rMaxX) * 0.5f;
            float midY = (rMinY + rMaxY) * 0.5f;

            if (feat.hasDesk) {
                // 사진 기준 우측(-Y) 벽면 쪽 책상·테이블 배치
                plan.fixtures.add(new InferredFixture(
                        FixtureType.DESK, "책상·테이블",
                        rMinX + 0.9f, rMinY + 0.35f,
                        midX + 0.6f, rMinY + 1.45f, 0f));
                plan.fixtures.add(new InferredFixture(
                        FixtureType.DESK, "장비 책상",
                        midX + 0.9f, rMinY + 0.35f,
                        rMaxX - 0.8f, rMinY + 1.45f, 0f));
            }

            if (feat.hasExtinguisher) {
                // 사진 기준 좌측(+Y) 벽면 출입문 옆 빨간 소화기
                plan.fixtures.add(new InferredFixture(
                        FixtureType.EXTINGUISHER, "벽면 소화기",
                        midX - 0.3f, rMaxY - 0.45f,
                        midX - 0.3f, rMaxY - 0.45f, 0.38f));
            }

            if (feat.hasDoor) {
                // 실내 출입문 개구부
                plan.fixtures.add(new InferredFixture(
                        FixtureType.DOOR_OPENING, "출입문",
                        rMinX + 0.5f, rMaxY,
                        rMinX + 1.9f, rMaxY, 0f));
            }

            if (feat.hasFireShutterZone) {
                // 사진(세션 6) 기준 좌측 노란색 방화셔터 안전선 + 흰색 원형 기둥 + 우측 빨간 소화전 함
                plan.fixtures.add(new InferredFixture(
                        FixtureType.FIRE_SHUTTER_LINE, "방화셔터",
                        rMinX + 0.5f, rMaxY - 0.75f,
                        rMaxX - 0.5f, rMaxY - 0.75f, 0f));
                plan.fixtures.add(new InferredFixture(
                        FixtureType.PILLAR, "원형 기둥",
                        midX - 0.6f, rMaxY - 1.35f,
                        midX - 0.6f, rMaxY - 1.35f, 0.68f));
                plan.fixtures.add(new InferredFixture(
                        FixtureType.HYDRANT, "소화전",
                        midX + 0.2f, rMinY + 0.25f,
                        midX + 1.6f, rMinY + 0.95f, 0f));
            }

            if (feat.hasStairs) {
                // 사진/메타데이터 기준 계단 구역
                plan.fixtures.add(new InferredFixture(
                        FixtureType.STAIRS, "계단",
                        rMaxX - 2.3f, rMinY + 0.35f,
                        rMaxX - 0.35f, rMinY + 2.25f, 0f));
            }
        }

        // 인접한 두 구역 사이에 연결 통로 보강 (겹치지 않고 끊겨 있으면 연결 복도 추가)
        List<InferredRoom> connectors = new ArrayList<>();
        for (int i = 0; i < plan.rooms.size() - 1; i++) {
            InferredRoom a = plan.rooms.get(i);
            InferredRoom b = plan.rooms.get(i + 1);
            boolean overlaps = !(a.maxLx < b.minLx || b.maxLx < a.minLx || a.maxLy < b.minLy || b.maxLy < a.minLy);
            if (!overlaps) {
                float cx1 = Math.min((a.minLx + a.maxLx) * 0.5f, (b.minLx + b.maxLx) * 0.5f) - 1.3f;
                float cx2 = Math.max((a.minLx + a.maxLx) * 0.5f, (b.minLx + b.maxLx) * 0.5f) + 1.3f;
                float cy1 = Math.min((a.minLy + a.maxLy) * 0.5f, (b.minLy + b.maxLy) * 0.5f) - 1.3f;
                float cy2 = Math.max((a.minLy + a.maxLy) * 0.5f, (b.minLy + b.maxLy) * 0.5f) + 1.3f;
                connectors.add(new InferredRoom(
                        "연결 통로", FloorType.DARK_TILE, cx1, cx2, cy1, cy2, 0xFF202632, null));
            }
        }
        plan.rooms.addAll(connectors);

        plan.inferredBuildingSummary = String.format(Locale.KOREA,
                "스냅샷 기반 추론 구역 %d개 · 구조물 %d개", plan.rooms.size(), plan.fixtures.size());
        return plan;
    }

    /**
     * 실제 assets/gemma/snapshots/*.jpg 의 평균 밝기·색조를 빠르게 샘플링해
     * 각 추론 구역의 바닥 톤을 사진 환경(밝은 로비 / 어두운 복도 / 카펫 방)에 맞춘다.
     */
    public static void applyPhotoFloorTints(Context context, InferredFloorPlan plan) {
        if (context == null || plan == null) return;
        for (InferredRoom room : plan.rooms) {
            if (room.sampleSnapshotFile == null || room.sampleSnapshotFile.isEmpty()) continue;
            String path = room.sampleSnapshotFile.startsWith("gemma/")
                    ? room.sampleSnapshotFile : ("gemma/" + room.sampleSnapshotFile);
            try (InputStream is = context.getAssets().open(path)) {
                BitmapFactory.Options opts = new BitmapFactory.Options();
                opts.inSampleSize = 16; // 640x480 → 40x30 초고속 샘플링
                Bitmap bmp = BitmapFactory.decodeStream(is, null, opts);
                if (bmp == null) continue;

                long rSum = 0, gSum = 0, bSum = 0;
                int count = 0;
                int w = bmp.getWidth();
                int h = bmp.getHeight();
                for (int y = h / 4; y < (h * 3) / 4; y += 2) {
                    for (int x = w / 4; x < (w * 3) / 4; x += 2) {
                        int px = bmp.getPixel(x, y);
                        rSum += Color.red(px);
                        gSum += Color.green(px);
                        bSum += Color.blue(px);
                        count++;
                    }
                }
                bmp.recycle();

                if (count > 0) {
                    int avgR = (int) (rSum / count);
                    int avgG = (int) (gSum / count);
                    int avgB = (int) (bSum / count);
                    // 다크 전술 지도 가독성을 유지하도록 22~34% 명도로 부드럽게 블렌딩
                    int tintR = Math.min(72, Math.max(22, (int) (18 + avgR * 0.24f)));
                    int tintG = Math.min(78, Math.max(25, (int) (22 + avgG * 0.24f)));
                    int tintB = Math.min(92, Math.max(32, (int) (28 + avgB * 0.25f)));
                    room.floorColorArgb = Color.argb(255, tintR, tintG, tintB);
                }
            } catch (Exception ignored) {
            }
        }
    }

    private static List<GemmaAssessment> collectZoneAssessments(List<GemmaAssessment> all,
                                                                long minTs, long maxTs,
                                                                boolean singleZone) {
        if (singleZone) return all;
        List<GemmaAssessment> out = new ArrayList<>();
        for (GemmaAssessment a : all) {
            if (a != null && a.timestamp >= minTs - 2000L && a.timestamp <= maxTs + 2000L) {
                out.add(a);
            }
        }
        return out;
    }

    private static class ZoneFeatures {
        String zoneName = "스캔 구역";
        FloorType floorType = FloorType.BRIGHT_TILE;
        boolean isCorridor = false;
        boolean hasDesk = false;
        boolean hasDoor = false;
        boolean hasExtinguisher = false;
        boolean hasFireShutterZone = false;
        boolean hasStairs = false;
        String sampleSnapshotFile = null;
    }

    private static ZoneFeatures analyzeZoneFeatures(List<GemmaAssessment> list, int subId, int totalZones) {
        ZoneFeatures f = new ZoneFeatures();
        int deskHits = 0, darkHits = 0, doorHits = 0, extHits = 0, stairHits = 0, hoseHits = 0;

        for (GemmaAssessment a : list) {
            if (a == null) continue;
            if (f.sampleSnapshotFile == null && a.snapshotFile != null && !a.snapshotFile.isEmpty()) {
                f.sampleSnapshotFile = a.snapshotFile;
            }
            String text = ((a.title != null ? a.title : "") + " " + (a.situationSummary != null ? a.situationSummary : ""));
            if (text.contains("책상") || text.contains("테이블") || text.contains("노트북") || text.contains("사무실")) deskHits++;
            if (text.contains("어두운")) darkHits++;
            if (text.contains("문")) doorHits++;
            if (text.contains("소화기")) extHits++;
            if (text.contains("계단")) stairHits++;
            if (text.contains("호스") || text.contains("진압 장치") || text.contains("방화셔터")) hoseHits++;

            if (a.detectedObjects != null) {
                for (GemmaAssessment.DetectedObject obj : a.detectedObjects) {
                    if (obj == null || obj.objectClass == null) continue;
                    String cls = obj.objectClass.toLowerCase(Locale.US);
                    if ("door".equals(cls)) doorHits++;
                    if ("stairs".equals(cls)) stairHits++;
                    if ("fire_extinguisher".equals(cls)) extHits++;
                    if ("table".equals(cls) || "chair".equals(cls)) deskHits++;
                }
            }
        }

        // 실제 12/13 스냅샷 4개 구역의 사진 특징 매핑 + 일반 세션 자동 추론
        if (stairHits > 0 || hoseHits > 0 || (totalZones >= 4 && subId == 3)) {
            f.zoneName = "방화셔터 · 소화전 복도";
            f.floorType = FloorType.BRIGHT_TILE;
            f.isCorridor = true;
            f.hasFireShutterZone = true;
            f.hasStairs = true;
            f.hasDoor = doorHits > 0;
        } else if (darkHits > 0 || (extHits >= 2 && deskHits == 0) || (totalZones >= 4 && subId == 2)) {
            f.zoneName = "암전 복도 · 출입문";
            f.floorType = FloorType.DARK_TILE;
            f.isCorridor = true;
            f.hasExtinguisher = true;
            f.hasDoor = true;
        } else if (deskHits > 0 && (subId == 1)) {
            f.zoneName = "장비 · 테이블 구역";
            f.floorType = FloorType.CARPET;
            f.isCorridor = false;
            f.hasDesk = true;
            f.hasDoor = doorHits > 0;
        } else if (deskHits > 0 || (totalZones >= 4 && subId == 0)) {
            f.zoneName = "실내 작업실 (카펫)";
            f.floorType = FloorType.CARPET;
            f.isCorridor = false;
            f.hasDesk = true;
            f.hasExtinguisher = extHits > 0;
        } else {
            f.zoneName = "스냅샷 스캔 구역 " + (subId + 1);
            f.floorType = FloorType.BRIGHT_TILE;
            f.hasExtinguisher = extHits > 0;
            f.hasDoor = doorHits > 0;
            f.hasStairs = stairHits > 0;
        }
        return f;
    }
}
