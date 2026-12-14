package com.example.rescueai;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PointF;
import android.util.AttributeSet;
import android.view.GestureDetector;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;

import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/**
 * 미션 2 공간지도 커스텀 View (개발 패키지 3.1~3.6장 완벽 준수)
 *
 * 1. 좌표계: 단위 m, 원점=(0,0) 진입 지점, +X(전진)=화면 위쪽, +Y(왼쪽)=화면 왼쪽
 *    alignment.status == "unset" 이므로 건물 도면 위에 겹쳐 그리지 않고 빈 배경 + 1m 격자 위에 그림
 * 2. 그리는 순서 (아래 → 위):
 *    (1) 빈 배경 + 1m 격자 + 축척 막대("1 m" / "5 m")
 *    (2) 레이더 점군(radar_points) — hit_count >= minHits 필터 + 로그 스케일 농도
 *    (3) 이동 경로(trajectory) — submap_id 변경 시 선 끊기 + 시작점/끝점 + yaw_rad 진행 화살표
 *    (4) AI 마커(ai-assessments) — coord_x/y(픽셀)를 쓰지 않고 timestamp 이진탐색(<=1000ms)으로 촬영 위치에 배치 + 화면 거리 클러스터링
 */
public class SpatialMapCanvasView extends View {

    public static class PlacedAssessment {
        public final ApiModels.AiAssessmentDto assessment;
        public final ApiModels.TrajectoryPoint pose;
        public final long deltaMs;

        public PlacedAssessment(ApiModels.AiAssessmentDto assessment, ApiModels.TrajectoryPoint pose, long deltaMs) {
            this.assessment = assessment;
            this.pose = pose;
            this.deltaMs = deltaMs;
        }
    }

    public static class MarkerCluster {
        public final float screenX;
        public final float screenY;
        public final List<PlacedAssessment> items = new ArrayList<>();
        public String dominantPoiType = "SAFE_PATH";
        public String dominantHazard = "NORMAL";

        public MarkerCluster(float sx, float sy) {
            this.screenX = sx;
            this.screenY = sy;
        }
    }

    public interface OnClusterSelectedListener {
        void onClusterSelected(MarkerCluster cluster);
    }

    private final Paint gridMinorPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint gridMajorPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint scaleBarPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint radarPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint trajPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint headingPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint markerFillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint markerStrokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint clusterTextPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    private ApiModels.SessionMapDetail sessionMap;
    private final List<PlacedAssessment> allPlacedAssessments = new ArrayList<>();
    private final List<MarkerCluster> activeClusters = new ArrayList<>();

    private int minHits = 5;                       // 3.3장 권장 기본값 (hit_count >= 5 -> 벽 윤곽 선명)
    private long playbackCutoffMs = Long.MAX_VALUE; // 3.6장 시간 재생 컷오프 (Unix ms)
    private MapSettingsState settings = new MapSettingsState();
    private OnClusterSelectedListener clusterListener;

    // 현재 선택된 AI 마커
    private int selectedAssessmentId = -1;

    // 3.2장 Matrix 기반 핀치 줌 / 드래그 팬
    private final Matrix viewMatrix = new Matrix();
    private final float[] matrixValues = new float[9];
    private float baseScale = 1f;
    private float baseOffsetX = 0f;
    private float baseOffsetY = 0f;
    private float boundMinX = -4.444f, boundMaxX = 8.424f;
    private float boundMinY = -9.037f, boundMaxY = 4.707f;

    private ScaleGestureDetector scaleDetector;
    private GestureDetector gestureDetector;

    public SpatialMapCanvasView(Context context) {
        super(context);
        init(context);
    }

    public SpatialMapCanvasView(Context context, @Nullable AttributeSet attrs) {
        super(context, attrs);
        init(context);
    }

    private void init(Context context) {
        float density = getResources().getDisplayMetrics().density;

        gridMinorPaint.setColor(Color.parseColor("#1A2230"));
        gridMinorPaint.setStrokeWidth(1f * density);

        gridMajorPaint.setColor(Color.parseColor("#2A364A"));
        gridMajorPaint.setStrokeWidth(1.4f * density);

        scaleBarPaint.setColor(Color.parseColor("#CBD5E1"));
        scaleBarPaint.setStrokeWidth(2.5f * density);
        scaleBarPaint.setTextSize(11f * density);

        radarPaint.setStyle(Paint.Style.FILL);

        trajPaint.setColor(Color.parseColor("#38BDF8"));
        trajPaint.setStyle(Paint.Style.STROKE);
        trajPaint.setStrokeWidth(2.4f * density);
        trajPaint.setStrokeCap(Paint.Cap.ROUND);
        trajPaint.setStrokeJoin(Paint.Join.ROUND);

        headingPaint.setColor(Color.parseColor("#FACC15"));
        headingPaint.setStyle(Paint.Style.STROKE);
        headingPaint.setStrokeWidth(2.6f * density);
        headingPaint.setStrokeCap(Paint.Cap.ROUND);

        markerFillPaint.setStyle(Paint.Style.FILL);
        markerStrokePaint.setStyle(Paint.Style.STROKE);

        textPaint.setColor(Color.parseColor("#E2E8F0"));
        textPaint.setTextSize(11f * density);

        clusterTextPaint.setColor(Color.WHITE);
        clusterTextPaint.setTextSize(10f * density);
        clusterTextPaint.setFakeBoldText(true);
        clusterTextPaint.setTextAlign(Paint.Align.CENTER);

        scaleDetector = new ScaleGestureDetector(context, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
            @Override
            public boolean onScale(ScaleGestureDetector detector) {
                float factor = detector.getScaleFactor();
                float currentZoom = getCurrentZoom();
                float nextZoom = Math.max(0.6f, Math.min(currentZoom * factor, 8.0f));
                float applied = nextZoom / currentZoom;
                viewMatrix.postScale(applied, applied, detector.getFocusX(), detector.getFocusY());
                invalidate();
                return true;
            }
        });

        gestureDetector = new GestureDetector(context, new GestureDetector.SimpleOnGestureListener() {
            @Override
            public boolean onScroll(MotionEvent e1, MotionEvent e2, float distanceX, float distanceY) {
                viewMatrix.postTranslate(-distanceX, -distanceY);
                invalidate();
                return true;
            }

            @Override
            public boolean onSingleTapUp(MotionEvent e) {
                handleTap(e.getX(), e.getY());
                return true;
            }
        });
    }

    /**
     * 3.4장: trajectory(timestamp 오름차순)에서 분석 시각 ts와 가장 가까운 경로 점을 이진 탐색
     * 1000ms(1초) 넘게 떨어지면 지도에 놓지 않음(null 반환)
     */
    @Nullable
    public static ApiModels.TrajectoryPoint poseAt(long ts, List<ApiModels.TrajectoryPoint> traj, long maxDeltaMs) {
        if (traj == null || traj.isEmpty()) return null;
        int lo = 0;
        int hi = traj.size() - 1;
        while (lo <= hi) {
            int mid = (lo + hi) >>> 1;
            Long midTsObj = traj.get(mid).timestamp;
            long midTs = (midTsObj != null) ? midTsObj : 0L;
            if (midTs == ts) return traj.get(mid);
            if (midTs < ts) lo = mid + 1;
            else hi = mid - 1;
        }
        ApiModels.TrajectoryPoint best = null;
        long bestDelta = Long.MAX_VALUE;
        if (lo - 1 >= 0) {
            ApiModels.TrajectoryPoint p = traj.get(lo - 1);
            if (p.timestamp != null) {
                long d = Math.abs(p.timestamp - ts);
                if (d < bestDelta) { bestDelta = d; best = p; }
            }
        }
        if (lo < traj.size()) {
            ApiModels.TrajectoryPoint p = traj.get(lo);
            if (p.timestamp != null) {
                long d = Math.abs(p.timestamp - ts);
                if (d < bestDelta) { bestDelta = d; best = p; }
            }
        }
        return (best != null && bestDelta <= maxDeltaMs) ? best : null;
    }

    public void setMissionData(ApiModels.SessionMapDetail mapDetail,
                               List<ApiModels.AiAssessmentDto> assessments) {
        this.sessionMap = mapDetail;
        if (mapDetail != null && mapDetail.bounds != null
                && mapDetail.bounds.min != null && mapDetail.bounds.max != null
                && mapDetail.bounds.min.size() >= 2 && mapDetail.bounds.max.size() >= 2) {
            boundMinX = mapDetail.bounds.min.get(0);
            boundMinY = mapDetail.bounds.min.get(1);
            boundMaxX = mapDetail.bounds.max.get(0);
            boundMaxY = mapDetail.bounds.max.get(1);
        }

        // timestamp 오름차순 보장 후 각 마커를 경로의 촬영 위치에 매칭
        allPlacedAssessments.clear();
        if (mapDetail != null && mapDetail.trajectory != null && assessments != null) {
            for (ApiModels.AiAssessmentDto a : assessments) {
                ApiModels.TrajectoryPoint pose = poseAt(a.timestamp, mapDetail.trajectory, 1000L);
                if (pose != null && pose.timestamp != null) {
                    allPlacedAssessments.add(new PlacedAssessment(a, pose, Math.abs(pose.timestamp - a.timestamp)));
                }
            }
        }
        resetCameraCenter();
    }

    public int getFilteredRadarCount() {
        if (sessionMap == null || sessionMap.radarPoints == null) return 0;
        int count = 0;
        for (ApiModels.RadarMapPoint p : sessionMap.radarPoints) {
            if (p.hitCount >= minHits) count++;
        }
        return count;
    }

    public int getPlacedMarkerCount() {
        return allPlacedAssessments.size();
    }

    public void setMinHits(int minHits) {
        this.minHits = Math.max(1, minHits);
        invalidate();
    }

    public int getMinHits() {
        return minHits;
    }

    public void setPlaybackCutoffMs(long cutoffMs) {
        this.playbackCutoffMs = cutoffMs;
        invalidate();
    }

    public void setSettingsState(MapSettingsState state) {
        this.settings = state;
        invalidate();
    }

    public void setOnClusterSelectedListener(OnClusterSelectedListener l) {
        this.clusterListener = l;
    }

    private void computeBaseProjection() {
        int viewW = getWidth();
        int viewH = getHeight();
        if (viewW <= 0 || viewH <= 0) return;

        float pad = 24f * getResources().getDisplayMetrics().density;
        float spanX = Math.max(0.5f, boundMaxX - boundMinX);
        float spanY = Math.max(0.5f, boundMaxY - boundMinY);

        // 3.2장 공식: +Y(왼쪽) → 화면 가로, +X(전진) → 화면 세로
        baseScale = Math.min((viewW - 2f * pad) / spanY, (viewH - 2f * pad) / spanX);
        baseOffsetX = (viewW - spanY * baseScale) / 2f;
        baseOffsetY = (viewH - spanX * baseScale) / 2f;
    }

    private float getCurrentZoom() {
        viewMatrix.getValues(matrixValues);
        return Math.max(0.1f, matrixValues[Matrix.MSCALE_X]);
    }

    /**
     * 3.2장 화면 좌표 변환 (+Y 왼쪽 → 화면 왼쪽, +X 전진 → 화면 위쪽) + Matrix 적용
     */
    private PointF toScreen(float x, float y) {
        float bx = baseOffsetX + (boundMaxY - y) * baseScale;
        float by = baseOffsetY + (boundMaxX - x) * baseScale;
        float[] pt = new float[]{bx, by};
        viewMatrix.mapPoints(pt);
        return new PointF(pt[0], pt[1]);
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        computeBaseProjection();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        //canvas.drawColor(Color.parseColor("#0D1117"));
        canvas.drawColor(Color.RED);

        if (baseScale <= 0f) computeBaseProjection();

        float density = getResources().getDisplayMetrics().density;

        // 상세 훈련공간 평면도 그리기
        drawDetailedTrainingFloorPlan(canvas, density);

        Paint testPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        testPaint.setColor(Color.RED);
        testPaint.setTextSize(24f * density);
        testPaint.setFakeBoldText(true);

        canvas.drawText(
                "NEW MAP TEST",
                20f * density,
                40f * density,
                testPaint
        );

        float pxPerMeter = baseScale * getCurrentZoom();

        // ---------------------------------------------------------------------
        // 1단계 (3.3.1): 1m 격자 + 축척 막대
        // ---------------------------------------------------------------------
        int startX = (int) Math.floor(boundMinX) - 2;
        int endX = (int) Math.ceil(boundMaxX) + 2;
        int startY = (int) Math.floor(boundMinY) - 2;
        int endY = (int) Math.ceil(boundMaxY) + 2;

        for (int gx = startX; gx <= endX; gx++) {
            PointF p0 = toScreen(gx, startY);
            PointF p1 = toScreen(gx, endY);
            canvas.drawLine(p0.x, p0.y, p1.x, p1.y, (gx % 5 == 0) ? gridMajorPaint : gridMinorPaint);
        }
        for (int gy = startY; gy <= endY; gy++) {
            PointF p0 = toScreen(startX, gy);
            PointF p1 = toScreen(endX, gy);
            canvas.drawLine(p0.x, p0.y, p1.x, p1.y, (gy % 5 == 0) ? gridMajorPaint : gridMinorPaint);
        }

        if (sessionMap == null) return;

        // ---------------------------------------------------------------------
        // 2단계 (3.3.2): 레이더 점군 (hit_count >= minHits, 로그 스케일 농도)
        // ---------------------------------------------------------------------
        if (sessionMap.radarPoints != null) {
            int maxHit = 1;
            for (ApiModels.RadarMapPoint p : sessionMap.radarPoints) {
                if (p.hitCount > maxHit) maxHit = p.hitCount;
            }
            double logMax = Math.log(maxHit + 1.0);
            float dotHalf = Math.max(1.4f * density, Math.min(3.5f * density, 0.08f * pxPerMeter));

            for (ApiModels.RadarMapPoint p : sessionMap.radarPoints) {
                if (p.hitCount < minHits) continue;
                PointF sp = toScreen(p.x, p.y);
                if (sp.x < -10 || sp.x > getWidth() + 10 || sp.y < -10 || sp.y > getHeight() + 10) continue;

                float t = (float) Math.min(1.0, Math.log(Math.max(1, p.hitCount)) / Math.max(0.1, logMax));
                int alpha = Math.min(255, (int) (75 + 180 * t));
                int r = (int) (71 + (56 - 71) * t);
                int g = (int) (85 + (189 - 85) * t);
                int b = (int) (105 + (248 - 105) * t);
                radarPaint.setColor(Color.argb(alpha, r, g, b));
                canvas.drawRect(sp.x - dotHalf, sp.y - dotHalf, sp.x + dotHalf, sp.y + dotHalf, radarPaint);
            }
        }

        // ---------------------------------------------------------------------
        // 3단계 (3.3.3): 이동 경로 (submap_id 변경 시 선 끊기 + 시작/끝점 + yaw_rad 방향 화살표)
        // ---------------------------------------------------------------------
        if (settings.isShowMovementRoute() && sessionMap.trajectory != null && !sessionMap.trajectory.isEmpty()) {
            Path path = new Path();
            ApiModels.TrajectoryPoint firstVisible = null;
            ApiModels.TrajectoryPoint lastVisible = null;
            int prevSubmap = Integer.MIN_VALUE;

            for (ApiModels.TrajectoryPoint pt : sessionMap.trajectory) {
                if (pt.timestamp != null && pt.timestamp > playbackCutoffMs) break;
                PointF sp = toScreen(pt.x, pt.y);
                if (firstVisible == null) {
                    firstVisible = pt;
                    path.moveTo(sp.x, sp.y);
                } else if (pt.submapId != prevSubmap) {
                    path.moveTo(sp.x, sp.y); // submap_id 변경 시 선 끊기!
                } else {
                    path.lineTo(sp.x, sp.y);
                }
                prevSubmap = pt.submapId;
                lastVisible = pt;
            }
            canvas.drawPath(path, trajPaint);

            // 시작점 (진입 0,0)
            if (firstVisible != null) {
                PointF s0 = toScreen(firstVisible.x, firstVisible.y);
                markerFillPaint.setColor(Color.parseColor("#22C55E"));
                canvas.drawCircle(s0.x, s0.y, 6f * density, markerFillPaint);
                canvas.drawText("진입 (0,0)", s0.x + 8f * density, s0.y + 4f * density, textPaint);
            }

            // 마지막/현재 위치 + yaw_rad 진행 방향 화살표: (-sin(yaw), -cos(yaw))
            if (lastVisible != null) {
                PointF sEnd = toScreen(lastVisible.x, lastVisible.y);
                float vx = (float) -Math.sin(lastVisible.yawRad);
                float vy = (float) -Math.cos(lastVisible.yawRad);
                float arrowLen = 20f * density;
                canvas.drawLine(sEnd.x, sEnd.y, sEnd.x + vx * arrowLen, sEnd.y + vy * arrowLen, headingPaint);
                markerFillPaint.setColor(Color.parseColor("#FACC15"));
                canvas.drawCircle(sEnd.x, sEnd.y, 5.5f * density, markerFillPaint);
            }
        }

        // ---------------------------------------------------------------------
        // 4단계 (3.3.4 & 3.4): AI 마커 클러스터링 & 시맨틱 컬러 렌더링
        // ---------------------------------------------------------------------
        buildScreenClusters(22f * density);
        for (MarkerCluster cluster : activeClusters) {
            int color = getPoiColor(cluster.dominantPoiType);
            float radius = getHazardRadius(cluster.dominantHazard, density);
            float strokeW = getHazardStroke(cluster.dominantHazard, density);

            markerFillPaint.setColor(color);
            markerStrokePaint.setColor(Color.WHITE);
            markerStrokePaint.setStrokeWidth(strokeW);

            canvas.drawCircle(cluster.screenX, cluster.screenY, radius, markerFillPaint);
            canvas.drawCircle(cluster.screenX, cluster.screenY, radius, markerStrokePaint);

            // 선택된 마커는 청록색 외곽선으로 강조
            boolean isSelected = false;

            for (PlacedAssessment item : cluster.items) {
                if (item.assessment.assessmentId == selectedAssessmentId) {
                    isSelected = true;
                    break;
                }
            }

            if (isSelected) {
                markerStrokePaint.setColor(Color.parseColor("#38BDF8"));
                markerStrokePaint.setStrokeWidth(3.5f * density);

                canvas.drawCircle(
                        cluster.screenX,
                        cluster.screenY,
                        radius + 6f * density,
                        markerStrokePaint
                );
            }

            if (cluster.items.size() > 1) {
                canvas.drawText(String.valueOf(cluster.items.size()),
                        cluster.screenX, cluster.screenY + 3.5f * density, clusterTextPaint);
            }
        }

        // 축척 막대 (좌측 하단)
        float barMeters = (pxPerMeter >= 38f * density) ? 1f : 5f;
        float barPx = barMeters * pxPerMeter;
        float bx = 14f * density;
        float by = getHeight() - 16f * density;
        canvas.drawLine(bx, by, bx + barPx, by, scaleBarPaint);
        canvas.drawLine(bx, by - 4f * density, bx, by + 4f * density, scaleBarPaint);
        canvas.drawLine(bx + barPx, by - 4f * density, bx + barPx, by + 4f * density, scaleBarPaint);
        canvas.drawText(String.format(Locale.KOREA, "%.0f m  (↑ +X 전진 / ← +Y 왼쪽)", barMeters),
                bx, by - 7f * density, scaleBarPaint);
    }

    // 참고 이미지 스타일의 건물 내부 평면도
    // 주의: 실제 건물 도면이 아닌 화면 구성용 예시 구조
    private void drawReferenceFloorPlan(Canvas canvas, float density) {
        Paint floorPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        Paint wallPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        Paint roomPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        Paint labelPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

        floorPaint.setColor(Color.parseColor("#111B29"));
        floorPaint.setStyle(Paint.Style.FILL);

        wallPaint.setColor(Color.parseColor("#64748B"));
        wallPaint.setStyle(Paint.Style.STROKE);
        wallPaint.setStrokeWidth(2.2f * density);

        roomPaint.setColor(Color.parseColor("#1C2A3B"));
        roomPaint.setStyle(Paint.Style.FILL);

        labelPaint.setColor(Color.parseColor("#CBD5E1"));
        labelPaint.setTextSize(10f * density);
        labelPaint.setTextAlign(Paint.Align.CENTER);

        // 건물 외곽 좌표
        float minX = -3f;
        float maxX = 7f;
        float minY = -7f;
        float maxY = 3f;

        PointF p1 = toScreen(maxX, maxY);
        PointF p2 = toScreen(minX, minY);

        float left = Math.min(p1.x, p2.x);
        float right = Math.max(p1.x, p2.x);
        float top = Math.min(p1.y, p2.y);
        float bottom = Math.max(p1.y, p2.y);

        canvas.drawRect(left, top, right, bottom, floorPaint);
        canvas.drawRect(left, top, right, bottom, wallPaint);

        // 내부 공간 구획
        drawMapRoom(canvas, -3f, 2f, -7f, -3f,
                "ROOM 01", density, roomPaint, wallPaint, labelPaint);

        drawMapRoom(canvas, -3f, 2f, -2f, 2f,
                "ROOM 02", density, roomPaint, wallPaint, labelPaint);

        drawMapRoom(canvas, 2f, 7f, -7f, -3f,
                "ROOM 03", density, roomPaint, wallPaint, labelPaint);

        drawMapRoom(canvas, 2f, 7f, -2f, 2f,
                "ROOM 04", density, roomPaint, wallPaint, labelPaint);

        // 중앙 복도
        PointF c1 = toScreen(2f, -3f);
        PointF c2 = toScreen(-3f, -2f);

        canvas.drawRect(
                Math.min(c1.x, c2.x),
                Math.min(c1.y, c2.y),
                Math.max(c1.x, c2.x),
                Math.max(c1.y, c2.y),
                roomPaint
        );

        canvas.drawText(
                "CORRIDOR",
                (c1.x + c2.x) / 2f,
                (c1.y + c2.y) / 2f,
                labelPaint
        );

        // 도면 상태 안내
        Paint noticePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        noticePaint.setColor(Color.parseColor("#FBBF24"));
        noticePaint.setTextSize(10f * density);

        canvas.drawText(
                "REFERENCE FLOOR PLAN",
                12f * density,
                20f * density,
                noticePaint
        );
    }

    private void drawMapRoom(
            Canvas canvas,
            float minX,
            float maxX,
            float minY,
            float maxY,
            String label,
            float density,
            Paint fillPaint,
            Paint wallPaint,
            Paint labelPaint
    ) {
        PointF p1 = toScreen(maxX, maxY);
        PointF p2 = toScreen(minX, minY);

        float left = Math.min(p1.x, p2.x);
        float right = Math.max(p1.x, p2.x);
        float top = Math.min(p1.y, p2.y);
        float bottom = Math.max(p1.y, p2.y);

        canvas.drawRect(left, top, right, bottom, fillPaint);
        canvas.drawRect(left, top, right, bottom, wallPaint);

        canvas.drawText(
                label,
                (left + right) / 2f,
                (top + bottom) / 2f,
                labelPaint
        );
    }


    // 상세 훈련공간 평면도
    private void drawDetailedTrainingFloorPlan(Canvas canvas, float density) {

        float w = getWidth();
        float h = getHeight();

        if (w <= 0 || h <= 0) return;

        // 1000 x 1600 기준 도면을 화면 크기에 맞게 조정
        float scale = Math.min(w / 1000f, h / 1600f);

        canvas.save();
        canvas.translate(
                (w - 1000f * scale) / 2f,
                (h - 1600f * scale) / 2f
        );
        canvas.scale(scale, scale);

        Paint floor = new Paint(Paint.ANTI_ALIAS_FLAG);
        Paint wall = new Paint(Paint.ANTI_ALIAS_FLAG);
        Paint thinWall = new Paint(Paint.ANTI_ALIAS_FLAG);
        Paint door = new Paint(Paint.ANTI_ALIAS_FLAG);
        Paint label = new Paint(Paint.ANTI_ALIAS_FLAG);
        Paint subLabel = new Paint(Paint.ANTI_ALIAS_FLAG);
        Paint exitPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        Paint stairPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

        floor.setColor(Color.parseColor("#151B25"));
        floor.setStyle(Paint.Style.FILL);

        wall.setColor(Color.parseColor("#8995A5"));
        wall.setStyle(Paint.Style.STROKE);
        wall.setStrokeWidth(9f);
        wall.setStrokeCap(Paint.Cap.SQUARE);

        thinWall.setColor(Color.parseColor("#64748B"));
        thinWall.setStyle(Paint.Style.STROKE);
        thinWall.setStrokeWidth(5f);

        door.setColor(Color.parseColor("#FBBF24"));
        door.setStyle(Paint.Style.STROKE);
        door.setStrokeWidth(4f);

        label.setColor(Color.parseColor("#E2E8F0"));
        label.setTextSize(34f);
        label.setTextAlign(Paint.Align.CENTER);
        label.setFakeBoldText(true);

        subLabel.setColor(Color.parseColor("#94A3B8"));
        subLabel.setTextSize(23f);
        subLabel.setTextAlign(Paint.Align.CENTER);

        exitPaint.setColor(Color.parseColor("#22C55E"));
        exitPaint.setStyle(Paint.Style.STROKE);
        exitPaint.setStrokeWidth(7f);

        stairPaint.setColor(Color.parseColor("#64748B"));
        stairPaint.setStyle(Paint.Style.STROKE);
        stairPaint.setStrokeWidth(5f);

        // 건물 바닥
        canvas.drawRect(100, 100, 900, 1500, floor);

        // 방별 바닥 색상
        Paint roomFill = new Paint(Paint.ANTI_ALIAS_FLAG);
        roomFill.setStyle(Paint.Style.FILL);

        roomFill.setColor(Color.parseColor("#192230"));
        canvas.drawRect(110, 110, 340, 640, roomFill);
        canvas.drawRect(360, 110, 640, 640, roomFill);

        roomFill.setColor(Color.parseColor("#1C2635"));
        canvas.drawRect(660, 110, 890, 640, roomFill);

        roomFill.setColor(Color.parseColor("#192230"));
        canvas.drawRect(110, 860, 420, 1490, roomFill);
        canvas.drawRect(440, 860, 680, 1140, roomFill);

        // 복도
        roomFill.setColor(Color.parseColor("#202B39"));
        canvas.drawRect(110, 660, 890, 840, roomFill);
        canvas.drawRect(110, 1150, 890, 1490, roomFill);

        // 건물 외벽
        canvas.drawRect(100, 100, 900, 1500, wall);

        // 상단 방 구분 벽
        canvas.drawLine(350, 100, 350, 650, wall);
        canvas.drawLine(650, 100, 650, 650, wall);

        // 복도 상단 벽 - 문 위치는 비워 둠
        canvas.drawLine(100, 650, 245, 650, wall);
        canvas.drawLine(325, 650, 540, 650, wall);
        canvas.drawLine(620, 650, 900, 650, wall);

        // 복도 하단 벽
        canvas.drawLine(100, 850, 250, 850, wall);
        canvas.drawLine(330, 850, 520, 850, wall);
        canvas.drawLine(600, 850, 900, 850, wall);

        // 하단 공간 구분
        canvas.drawLine(430, 850, 430, 1140, wall);
        canvas.drawLine(690, 850, 690, 1140, wall);

        // 계단실 경계
        canvas.drawLine(690, 1140, 900, 1140, wall);

        // 문과 문 열림 방향
        drawTrainingDoor(canvas, 245, 650, 80, true, door);
        drawTrainingDoor(canvas, 540, 650, 80, true, door);
        drawTrainingDoor(canvas, 250, 850, 80, false, door);
        drawTrainingDoor(canvas, 520, 850, 80, false, door);

        // 주 출입구
        canvas.drawLine(430, 1500, 570, 1500, floor);
        canvas.drawLine(430, 1500, 430, 1430, exitPaint);
        canvas.drawLine(570, 1500, 570, 1430, exitPaint);

        label.setColor(Color.parseColor("#22C55E"));
        canvas.drawText("주 출입구", 500, 1390, label);

        // 비상구 표시
        canvas.drawRect(780, 120, 880, 180, exitPaint);
        label.setTextSize(25f);
        canvas.drawText("비상구", 830, 160, label);

        // 계단 표시
        stairPaint.setColor(Color.parseColor("#94A3B8"));
        for (int y = 1170; y <= 1430; y += 32) {
            canvas.drawLine(720, y, 870, y, stairPaint);
        }

        label.setColor(Color.parseColor("#E2E8F0"));
        label.setTextSize(30f);
        canvas.drawText("계단실", 795, 1130, label);

        // 공간 명칭
        label.setTextSize(32f);
        canvas.drawText("준비실", 225, 380, label);
        canvas.drawText("훈련실 01", 500, 380, label);
        canvas.drawText("훈련실 02", 775, 380, label);
        canvas.drawText("중앙 복도", 500, 765, label);
        canvas.drawText("장비실", 270, 1050, label);
        canvas.drawText("대기실", 560, 1050, label);

        // 공간 번호
        subLabel.setTextSize(21f);
        canvas.drawText("ROOM 01", 225, 425, subLabel);
        canvas.drawText("ROOM 02", 500, 425, subLabel);
        canvas.drawText("ROOM 03", 775, 425, subLabel);
        canvas.drawText("ROOM 04", 270, 1090, subLabel);
        canvas.drawText("ROOM 05", 560, 1090, subLabel);

        // 북쪽 방향 표시
        label.setTextSize(30f);
        canvas.drawText("N", 500, 65, label);
        canvas.drawLine(500, 75, 500, 95, wall);

        // 하단 범례
        subLabel.setTextSize(21f);
        subLabel.setTextAlign(Paint.Align.LEFT);
        canvas.drawText("■ 벽   ━ 문   ● 출입구", 110, 1550, subLabel);

        canvas.restore();
    }

    // 문짝과 문 열림 방향
    private void drawTrainingDoor(
            Canvas canvas,
            float x,
            float y,
            float width,
            boolean opensDown,
            Paint paint) {

        float direction = opensDown ? 1f : -1f;

        canvas.drawLine(
                x,
                y,
                x,
                y + direction * width,
                paint
        );

        canvas.drawArc(
                new android.graphics.RectF(
                        x - width,
                        y - width,
                        x + width,
                        y + width
                ),
                opensDown ? 0f : 180f,
                opensDown ? 90f : 90f,
                false,
                paint
        );
    }

    private void buildScreenClusters(float clusterRadiusPx) {
        activeClusters.clear();
        for (PlacedAssessment pa : allPlacedAssessments) {
            if (pa.assessment.timestamp > playbackCutoffMs) continue;
            if (!isPoiVisible(pa.assessment.poiType)) continue;

            PointF sp = toScreen(pa.pose.x, pa.pose.y);
            MarkerCluster target = null;
            for (MarkerCluster c : activeClusters) {
                if (Math.hypot(c.screenX - sp.x, c.screenY - sp.y) <= clusterRadiusPx) {
                    target = c;
                    break;
                }
            }
            if (target == null) {
                target = new MarkerCluster(sp.x, sp.y);
                activeClusters.add(target);
            }
            target.items.add(pa);
            if (hazardRank(pa.assessment.hazardLevel) > hazardRank(target.dominantHazard)
                    || target.items.size() == 1) {
                target.dominantHazard = pa.assessment.hazardLevel;
                target.dominantPoiType = pa.assessment.poiType;
            }
        }
    }

    private boolean isPoiVisible(String poiType) {
        if ("FIRE_HOTSPOT".equalsIgnoreCase(poiType)) return settings.isShowHighTempZone();
        if ("PERSON_RESCUE".equalsIgnoreCase(poiType)) return settings.isShowRescueTarget();
        if ("OBSTACLE_HAZARD".equalsIgnoreCase(poiType)) return settings.isShowObstacleWarn();
        if ("SAFE_PATH".equalsIgnoreCase(poiType)) return settings.isShowSafeRoute();
        return true;
    }

    // 3.4장 정확한 색상 규격: FIRE_HOTSPOT 빨강, PERSON_RESCUE 주황, OBSTACLE_HAZARD 보라, SAFE_PATH 초록
    public static int getPoiColor(String poiType) {
        if ("FIRE_HOTSPOT".equalsIgnoreCase(poiType)) return Color.parseColor("#EF4444");
        if ("PERSON_RESCUE".equalsIgnoreCase(poiType)) return Color.parseColor("#F97316");
        if ("OBSTACLE_HAZARD".equalsIgnoreCase(poiType)) return Color.parseColor("#A855F7");
        return Color.parseColor("#22C55E");
    }

    private int hazardRank(String level) {
        if ("CRITICAL".equalsIgnoreCase(level)) return 3;
        if ("WARNING".equalsIgnoreCase(level)) return 2;
        return 1;
    }

    private float getHazardRadius(String level, float d) {
        if ("CRITICAL".equalsIgnoreCase(level)) return 11f * d;
        if ("WARNING".equalsIgnoreCase(level)) return 9f * d;
        return 7f * d;
    }

    private float getHazardStroke(String level, float d) {
        if ("CRITICAL".equalsIgnoreCase(level)) return 2.5f * d;
        if ("WARNING".equalsIgnoreCase(level)) return 1.8f * d;
        return 1.2f * d;
    }

    private void handleTap(float tapX, float tapY) {
        float threshold = 28f * getResources().getDisplayMetrics().density;
        MarkerCluster closest = null;
        float bestDist = threshold;
        for (MarkerCluster c : activeClusters) {
            float d = (float) Math.hypot(tapX - c.screenX, tapY - c.screenY);
            if (d < bestDist) {
                bestDist = d;
                closest = c;
            }
        }
        if (closest != null && clusterListener != null) {
            if (!closest.items.isEmpty()) {
                selectedAssessmentId =
                        closest.items.get(0).assessment.assessmentId;
            }

            clusterListener.onClusterSelected(closest);
            invalidate();
        }
    }

    public void zoomIn() {
        viewMatrix.postScale(1.25f, 1.25f, getWidth() / 2f, getHeight() / 2f);
        invalidate();
    }

    public void zoomOut() {
        viewMatrix.postScale(0.8f, 0.8f, getWidth() / 2f, getHeight() / 2f);
        invalidate();
    }

    public void resetCameraCenter() {
        viewMatrix.reset();
        computeBaseProjection();
        invalidate();
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        scaleDetector.onTouchEvent(event);
        gestureDetector.onTouchEvent(event);
        return true;
    }
}