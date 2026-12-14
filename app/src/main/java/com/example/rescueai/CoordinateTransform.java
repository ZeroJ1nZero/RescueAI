package com.example.rescueai;

/**
 * 세션 자체 좌표계(map_local: 원점=진입지점, +X 전방, +Y 좌측, +Z 위, m)와
 * 건물 2D 평면도 좌표계(원점=남서측 모서리, East +X 오른쪽, North +Y 위쪽, m) 간의 변환 유틸리티.
 *
 * server/app/models/session_map.py 의 SessionMapAlignment 규격과 동일:
 * - entry_heading_deg: 진북(0°) 기준 시계 방향 방위각 (세션 +X 전방 방향)
 *   - 0° = 북쪽 (+North)
 *   - 90° = 동쪽 (+East)
 *   - 180° = 남쪽 (-North)
 *   - 270° = 서쪽 (-East)
 */
public final class CoordinateTransform {

    private CoordinateTransform() {
    }

    public static final class Point2D {
        public final float eastM;
        public final float northM;

        public Point2D(float eastM, float northM) {
            this.eastM = eastM;
            this.northM = northM;
        }
    }

    public static final class NormPoint {
        public final float normX;
        public final float normY;

        public NormPoint(float normX, float normY) {
            this.normX = normX;
            this.normY = normY;
        }
    }

    /**
     * 세션 map_local (lx: 전방, ly: 좌측) → 건물 평면도 (eastM, northM)
     */
    public static Point2D localToBuilding(float localX, float localY,
                                          float entryEastM, float entryNorthM,
                                          float entryHeadingDeg) {
        double rad = Math.toRadians(entryHeadingDeg);
        double sin = Math.sin(rad);
        double cos = Math.cos(rad);
        float east = (float) (entryEastM + localX * sin - localY * cos);
        float north = (float) (entryNorthM + localX * cos + localY * sin);
        return new Point2D(east, north);
    }

    /**
     * 건물 평면도 (eastM, northM) → 캔버스 정규화 좌표 (normX: 0=좌..1=우, normY: 0=상(북)..1=하(남))
     */
    public static NormPoint buildingToNormalized(float eastM, float northM,
                                                 float widthMeter, float heightMeter) {
        float safeW = widthMeter > 0.1f ? widthMeter : 30.0f;
        float safeH = heightMeter > 0.1f ? heightMeter : 20.0f;
        float nx = eastM / safeW;
        float ny = 1.0f - (northM / safeH);
        return new NormPoint(nx, ny);
    }

    /**
     * 캔버스 정규화 좌표 (normX, normY) → 건물 평면도 (eastM, northM)
     */
    public static Point2D normalizedToBuilding(float normX, float normY,
                                               float widthMeter, float heightMeter) {
        float safeW = widthMeter > 0.1f ? widthMeter : 30.0f;
        float safeH = heightMeter > 0.1f ? heightMeter : 20.0f;
        float clampedX = clamp(normX, 0f, 1f);
        float clampedY = clamp(normY, 0f, 1f);
        return new Point2D(clampedX * safeW, (1.0f - clampedY) * safeH);
    }

    /**
     * 세션 내 yaw_rad (+X에서 +Y 좌측 방향 반시계 +) → 진북 기준 시계 방향 방위각(도)
     */
    public static float localYawToWorldHeadingDeg(float entryHeadingDeg, float yawRad) {
        return normalizeHeadingDeg(entryHeadingDeg - (float) Math.toDegrees(yawRad));
    }

    public static float normalizeHeadingDeg(float deg) {
        float normalized = deg % 360f;
        if (normalized < 0f) {
            normalized += 360f;
        }
        return normalized;
    }

    /**
     * 픽셀 좌표만 있는 레거시 GemmaAssessment(예: map_data_20261213.json)를
     * 진입 방향 전방 시야 내 상대 미터 좌표(map_local)로 투영한다.
     */
    public static Point2D pixelCoordToLocalMeters(float pixelX, float pixelY,
                                                  int imageWidth, int imageHeight,
                                                  int indexInSession, int totalInSession) {
        float w = imageWidth > 0 ? imageWidth : 640f;
        float h = imageHeight > 0 ? imageHeight : 480f;
        float u = clamp(pixelX / w, 0f, 1f);
        float v = clamp(pixelY / h, 0f, 1f);

        // 화면 하단(v≈1)은 가깝고 상단(v≈0)은 멀며, 프레임 순서에 따라 전방으로 점진 전개
        float progress = totalInSession > 1 ? ((float) indexInSession / (totalInSession - 1)) : 0f;
        float depthForwardM = 2.0f + (1.0f - v) * 6.5f + progress * 8.0f;
        // 화면 좌측(u=0)은 +Y(좌측), 우측(u=1)은 -Y(우측)
        float lateralLeftM = (0.5f - u) * 7.0f;
        return new Point2D(depthForwardM, lateralLeftM);
    }

    public static float distanceMeters(float x1, float y1, float x2, float y2) {
        return (float) Math.hypot(x2 - x1, y2 - y1);
    }

    public static String headingToKoreanLabel(float headingDeg) {
        float d = normalizeHeadingDeg(headingDeg);
        if (d >= 337.5f || d < 22.5f) return "북(N)";
        if (d < 67.5f) return "북동(NE)";
        if (d < 112.5f) return "동(E)";
        if (d < 157.5f) return "남동(SE)";
        if (d < 202.5f) return "남(S)";
        if (d < 247.5f) return "남서(SW)";
        if (d < 292.5f) return "서(W)";
        return "북서(NW)";
    }

    public static float clamp(float value, float min, float max) {
        return Math.max(min, Math.min(max, value));
    }
}
