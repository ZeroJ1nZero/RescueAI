package com.example.rescueai;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.view.GestureDetector;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;

import androidx.annotation.Nullable;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 로컬 SQLite DB(SpatialMapSnapshot) 기반 2D 실내 공간지도 커스텀 View.
 * - 건물 도면 프리셋(TRAINING_A / CORRIDOR_B / OPEN_HALL_C / CUSTOM) + 미터 격자 + 나침반
 * - 현장지휘관이 설정한 진입지점(offset_east_m, offset_north_m)과 진입방향(entry_heading_deg)에 따라
 *   세션 좌표계(map_local)의 이동 경로, 레이더 점군, 카메라 시야각(FOV), AI 탐지 마커를 실시간 좌표 변환 렌더링
 * - MapSettingsState의 10개 표시/옵션 스위치 on/off를 모두 독립적으로 반영
 */
public class SpatialMapCanvasView extends View {

    public interface OnNodeSelectedListener {
        void onNodeSelected(SpatialNode node);
    }

    public interface OnEntryPreviewChangedListener {
        void onEntryPreviewChanged(float entryEastM, float entryNorthM, float entryHeadingDeg);
    }

    private final Paint gridPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint wallOuterPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint wallInnerPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint roomFillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint roomTextPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint stairPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint doorPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint doorEmergencyPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint doorLabelPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    private final Paint radarPointPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint movementRoutePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint safeRoutePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fovPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fovStrokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    private final Paint entryPinPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint entryArrowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint entryRingPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    private final Paint nodePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint nodeStrokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint selectedHaloPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint labelPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint subLabelPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint labelBgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint compassPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    // 사진 기반 추론 건물 도면 전용 Paint
    private final Paint inferredOuterWallPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint inferredFloorFillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint inferredZoneLinePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint inferredDeskPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint inferredDeskStrokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint inferredShutterPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint inferredPillarFillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint inferredPillarStrokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint inferredHydrantPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint inferredFixtureLabelPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    private final List<SpatialNode> nodes = new ArrayList<>();
    private final List<CoordinateTransform.NormPoint> transformedTrajectory = new ArrayList<>();
    private final List<CoordinateTransform.NormPoint> transformedRadarPoints = new ArrayList<>();
    private final List<Float> radarAlphas = new ArrayList<>();
    private final List<SpatialMapModels.DoorMarker> currentDoors = new ArrayList<>();

    private SpatialMapModels.SpatialMapSnapshot currentSnapshot;
    private PhotoFloorPlanInferrer.InferredFloorPlan inferredFloorPlan;
    private SpatialNode selectedNode;
    private MapSettingsState settings = new MapSettingsState();
    private OnNodeSelectedListener listener;
    private OnEntryPreviewChangedListener entryPreviewListener;

    // 현재 적용 중인 건물 & 진입지점/방향 (편집 모드에서는 실시간 미리보기 값 사용)
    private String layoutPreset = "TRAINING_A";
    private float widthMeter = 30.0f;
    private float heightMeter = 20.0f;
    private float entryEastM = 7.5f;
    private float entryNorthM = 1.5f;
    private float entryHeadingDeg = 0f;
    private float cameraWorldHeadingDeg = 0f;
    private CoordinateTransform.NormPoint cameraNormPos = null;

    private boolean entryPlacementMode = false;

    private float scaleFactor = 1.0f;
    private float translateX = 0f;
    private float translateY = 0f;
    private ScaleGestureDetector scaleDetector;
    private GestureDetector gestureDetector;

    private final SimpleDateFormat timeFormat = new SimpleDateFormat("HH:mm:ss", Locale.KOREA);

    public SpatialMapCanvasView(Context context) {
        super(context);
        init(context);
    }

    public SpatialMapCanvasView(Context context, @Nullable AttributeSet attrs) {
        super(context, attrs);
        init(context);
    }

    private void init(Context context) {
        gridPaint.setColor(Color.argb(40, 148, 163, 184));
        gridPaint.setStyle(Paint.Style.STROKE);
        gridPaint.setStrokeWidth(1.5f);

        wallOuterPaint.setColor(Color.parseColor("#94A3B8"));
        wallOuterPaint.setStyle(Paint.Style.STROKE);
        wallOuterPaint.setStrokeWidth(5f);

        wallInnerPaint.setColor(Color.parseColor("#4B5565"));
        wallInnerPaint.setStyle(Paint.Style.STROKE);
        wallInnerPaint.setStrokeWidth(3f);

        roomFillPaint.setColor(Color.argb(30, 56, 189, 248));
        roomFillPaint.setStyle(Paint.Style.FILL);

        roomTextPaint.setColor(Color.parseColor("#8A93A2"));
        roomTextPaint.setTextSize(24f);

        stairPaint.setColor(Color.parseColor("#64748B"));
        stairPaint.setStrokeWidth(2f);

        doorPaint.setColor(Color.parseColor("#38BDF8"));
        doorPaint.setStrokeWidth(7f);
        doorPaint.setStyle(Paint.Style.STROKE);
        doorPaint.setStrokeCap(Paint.Cap.ROUND);

        doorEmergencyPaint.setColor(Color.parseColor("#22C55E"));
        doorEmergencyPaint.setStrokeWidth(7f);
        doorEmergencyPaint.setStyle(Paint.Style.STROKE);
        doorEmergencyPaint.setStrokeCap(Paint.Cap.ROUND);

        doorLabelPaint.setColor(Color.parseColor("#7DD3FC"));
        doorLabelPaint.setTextSize(20f);
        doorLabelPaint.setFakeBoldText(true);

        radarPointPaint.setColor(Color.parseColor("#38BDF8"));
        radarPointPaint.setStyle(Paint.Style.FILL);

        movementRoutePaint.setColor(Color.parseColor("#38BDF8"));
        movementRoutePaint.setStyle(Paint.Style.STROKE);
        movementRoutePaint.setStrokeWidth(5f);
        movementRoutePaint.setStrokeCap(Paint.Cap.ROUND);
        movementRoutePaint.setStrokeJoin(Paint.Join.ROUND);
        movementRoutePaint.setPathEffect(new DashPathEffect(new float[]{14f, 8f}, 0f));

        safeRoutePaint.setColor(Color.parseColor("#22C55E"));
        safeRoutePaint.setStyle(Paint.Style.STROKE);
        safeRoutePaint.setStrokeWidth(6.5f);
        safeRoutePaint.setStrokeCap(Paint.Cap.ROUND);
        safeRoutePaint.setStrokeJoin(Paint.Join.ROUND);

        fovPaint.setColor(Color.argb(55, 59, 130, 246));
        fovPaint.setStyle(Paint.Style.FILL);

        fovStrokePaint.setColor(Color.argb(140, 96, 165, 250));
        fovStrokePaint.setStyle(Paint.Style.STROKE);
        fovStrokePaint.setStrokeWidth(2f);

        entryPinPaint.setColor(Color.parseColor("#06B6D4"));
        entryPinPaint.setStyle(Paint.Style.FILL);

        entryArrowPaint.setColor(Color.parseColor("#22D3EE"));
        entryArrowPaint.setStyle(Paint.Style.STROKE);
        entryArrowPaint.setStrokeWidth(6f);
        entryArrowPaint.setStrokeCap(Paint.Cap.ROUND);

        entryRingPaint.setColor(Color.argb(160, 34, 211, 238));
        entryRingPaint.setStyle(Paint.Style.STROKE);
        entryRingPaint.setStrokeWidth(3f);

        nodeStrokePaint.setColor(Color.WHITE);
        nodeStrokePaint.setStyle(Paint.Style.STROKE);
        nodeStrokePaint.setStrokeWidth(3f);

        selectedHaloPaint.setColor(Color.parseColor("#FACC15"));
        selectedHaloPaint.setStyle(Paint.Style.STROKE);
        selectedHaloPaint.setStrokeWidth(4.5f);

        labelPaint.setColor(Color.WHITE);
        labelPaint.setTextSize(24f);
        labelPaint.setFakeBoldText(true);

        subLabelPaint.setColor(Color.parseColor("#CBD5E1"));
        subLabelPaint.setTextSize(19f);

        labelBgPaint.setColor(Color.argb(170, 15, 23, 42));
        labelBgPaint.setStyle(Paint.Style.FILL);

        compassPaint.setColor(Color.parseColor("#94A3B8"));
        compassPaint.setTextSize(22f);
        compassPaint.setFakeBoldText(true);

        inferredOuterWallPaint.setColor(Color.parseColor("#CBD5E1"));
        inferredOuterWallPaint.setStyle(Paint.Style.STROKE);
        inferredOuterWallPaint.setStrokeWidth(14f);
        inferredOuterWallPaint.setStrokeJoin(Paint.Join.MITER);

        inferredFloorFillPaint.setStyle(Paint.Style.FILL);

        inferredZoneLinePaint.setColor(Color.argb(110, 148, 163, 184));
        inferredZoneLinePaint.setStyle(Paint.Style.STROKE);
        inferredZoneLinePaint.setStrokeWidth(2f);
        inferredZoneLinePaint.setPathEffect(new DashPathEffect(new float[]{8f, 6f}, 0f));

        inferredDeskPaint.setColor(Color.parseColor("#4B4338"));
        inferredDeskPaint.setStyle(Paint.Style.FILL);
        inferredDeskStrokePaint.setColor(Color.parseColor("#A39278"));
        inferredDeskStrokePaint.setStyle(Paint.Style.STROKE);
        inferredDeskStrokePaint.setStrokeWidth(2.5f);

        inferredShutterPaint.setColor(Color.parseColor("#FACC15"));
        inferredShutterPaint.setStyle(Paint.Style.STROKE);
        inferredShutterPaint.setStrokeWidth(6f);
        inferredShutterPaint.setStrokeCap(Paint.Cap.ROUND);

        inferredPillarFillPaint.setColor(Color.parseColor("#E2E8F0"));
        inferredPillarFillPaint.setStyle(Paint.Style.FILL);
        inferredPillarStrokePaint.setColor(Color.parseColor("#475569"));
        inferredPillarStrokePaint.setStyle(Paint.Style.STROKE);
        inferredPillarStrokePaint.setStrokeWidth(3f);

        inferredHydrantPaint.setColor(Color.parseColor("#DC2626"));
        inferredHydrantPaint.setStyle(Paint.Style.FILL);

        inferredFixtureLabelPaint.setColor(Color.parseColor("#E2E8F0"));
        inferredFixtureLabelPaint.setTextSize(17f);
        inferredFixtureLabelPaint.setFakeBoldText(true);

        rebuildDoorsForPreset();

        scaleDetector = new ScaleGestureDetector(context, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
            @Override
            public boolean onScale(ScaleGestureDetector detector) {
                scaleFactor *= detector.getScaleFactor();
                scaleFactor = Math.max(0.7f, Math.min(scaleFactor, MAX_SCALE));
                invalidate();
                return true;
            }
        });

        gestureDetector = new GestureDetector(context, new GestureDetector.SimpleOnGestureListener() {
            @Override
            public boolean onScroll(MotionEvent e1, MotionEvent e2, float distanceX, float distanceY) {
                if (entryPlacementMode) {
                    updateEntryFromScreenTouch(e2.getX(), e2.getY());
                    return true;
                }
                translateX -= distanceX;
                translateY -= distanceY;
                invalidate();
                return true;
            }

            @Override
            public boolean onSingleTapUp(MotionEvent e) {
                if (entryPlacementMode) {
                    updateEntryFromScreenTouch(e.getX(), e.getY());
                } else {
                    handleTap(e.getX(), e.getY());
                }
                return true;
            }
        });
    }

    /**
     * 로컬 SQLite DB 스냅샷을 공간지도에 바인딩한다.
     */
    public void setSpatialMapSnapshot(SpatialMapModels.SpatialMapSnapshot snapshot) {
        this.currentSnapshot = snapshot;
        if (snapshot != null) {
            if (snapshot.building != null && snapshot.building.layoutPreset != null) {
                this.layoutPreset = snapshot.building.layoutPreset;
            } else {
                this.layoutPreset = "TRAINING_A";
            }
            if (snapshot.floorPlan != null) {
                this.widthMeter = snapshot.floorPlan.widthMeter > 0f ? snapshot.floorPlan.widthMeter : 30.0f;
                this.heightMeter = snapshot.floorPlan.heightMeter > 0f ? snapshot.floorPlan.heightMeter : 20.0f;
            }
            if (snapshot.alignment != null) {
                this.entryEastM = CoordinateTransform.clamp(snapshot.alignment.offsetEastM, 0f, widthMeter);
                this.entryNorthM = CoordinateTransform.clamp(snapshot.alignment.offsetNorthM, 0f, heightMeter);
                this.entryHeadingDeg = CoordinateTransform.normalizeHeadingDeg(snapshot.alignment.entryHeadingDeg);
            }
        }
        rebuildDoorsForPreset();
        if ("SNAPSHOT_INFERRED".equalsIgnoreCase(layoutPreset) && snapshot != null) {
            inferredFloorPlan = PhotoFloorPlanInferrer.inferFromSnapshot(snapshot);
            PhotoFloorPlanInferrer.applyPhotoFloorTints(getContext(), inferredFloorPlan);
        } else {
            inferredFloorPlan = null;
        }
        rebuildTransformedGeometry();
        invalidate();
    }

    /**
     * 현장지휘관이 진입지점·방향을 조정할 때 실시간 미리보기 업데이트.
     */
    public void setEntryPreview(float eastM, float northM, float headingDeg) {
        this.entryEastM = CoordinateTransform.clamp(eastM, 0f, widthMeter);
        this.entryNorthM = CoordinateTransform.clamp(northM, 0f, heightMeter);
        this.entryHeadingDeg = CoordinateTransform.normalizeHeadingDeg(headingDeg);
        rebuildTransformedGeometry();
        invalidate();
    }

    public void setEntryPlacementMode(boolean enabled) {
        this.entryPlacementMode = enabled;
        invalidate();
    }

    public boolean isEntryPlacementMode() {
        return entryPlacementMode;
    }

    public float getEntryEastM() { return entryEastM; }
    public float getEntryNorthM() { return entryNorthM; }
    public float getEntryHeadingDeg() { return entryHeadingDeg; }
    public float getWidthMeter() { return widthMeter; }
    public float getHeightMeter() { return heightMeter; }

    public List<SpatialMapModels.DoorMarker> getDoorMarkersForCurrentBuilding() {
        return new ArrayList<>(currentDoors);
    }

    public List<SpatialNode> getNodes() {
        return new ArrayList<>(nodes);
    }

    public SpatialNode getSelectedNode() {
        return selectedNode;
    }

    public boolean selectNodeByAssessmentId(int assessmentId) {
        for (SpatialNode node : nodes) {
            if (node.getAssessmentId() == assessmentId) {
                selectedNode = node;
                if (listener != null) listener.onNodeSelected(node);
                invalidate();
                return true;
            }
        }
        return false;
    }

    private boolean isServerPreset() {
        return layoutPreset != null && layoutPreset.startsWith("SERVER_");
    }

    private void rebuildDoorsForPreset() {
        currentDoors.clear();
        if (isServerPreset()) {
            // 서버 정렬의 진입점 = 출입구 (진입 방향에 수직인 1.8 m 문)
            double h = Math.toRadians(entryHeadingDeg);
            float dx = (float) Math.cos(h) * 0.9f, dy = (float) -Math.sin(h) * 0.9f;  // 진입 방향의 수직 (동·북)
            CoordinateTransform.NormPoint a = CoordinateTransform.buildingToNormalized(
                    entryEastM + dx, entryNorthM + dy, widthMeter, heightMeter);
            CoordinateTransform.NormPoint b = CoordinateTransform.buildingToNormalized(
                    entryEastM - dx, entryNorthM - dy, widthMeter, heightMeter);
            currentDoors.add(new SpatialMapModels.DoorMarker("진입구", a.normX, a.normY, b.normX, b.normY,
                    entryEastM / widthMeter, entryNorthM / heightMeter, entryHeadingDeg, false));
            return;
        }
        if ("CORRIDOR_B".equalsIgnoreCase(layoutPreset)) {
            currentDoors.add(new SpatialMapModels.DoorMarker("서측 주출입구", 0.0f, 0.44f, 0.0f, 0.56f, 0.05f, 0.50f, 90f, false));
            currentDoors.add(new SpatialMapModels.DoorMarker("동측 비상구", 1.0f, 0.44f, 1.0f, 0.56f, 0.95f, 0.50f, 270f, true));
            currentDoors.add(new SpatialMapModels.DoorMarker("남측 출입구", 0.45f, 1.0f, 0.55f, 1.0f, 0.50f, 0.08f, 0f, false));
        } else if ("OPEN_HALL_C".equalsIgnoreCase(layoutPreset)) {
            currentDoors.add(new SpatialMapModels.DoorMarker("남측 정문", 0.42f, 1.0f, 0.58f, 1.0f, 0.50f, 0.08f, 0f, false));
            currentDoors.add(new SpatialMapModels.DoorMarker("북측 후문", 0.44f, 0.0f, 0.56f, 0.0f, 0.50f, 0.92f, 180f, true));
            currentDoors.add(new SpatialMapModels.DoorMarker("동측 비상구", 1.0f, 0.65f, 1.0f, 0.78f, 0.94f, 0.28f, 270f, true));
        } else if ("SNAPSHOT_INFERRED".equalsIgnoreCase(layoutPreset)) {
            currentDoors.add(new SpatialMapModels.DoorMarker("작업실 주출입구", 0.21f, 0.94f, 0.29f, 0.94f, 0.25f, 0.10f, 0f, false));
            currentDoors.add(new SpatialMapModels.DoorMarker("방화셔터 비상구", 0.78f, 0.08f, 0.86f, 0.08f, 0.82f, 0.90f, 180f, true));
        } else if ("CUSTOM".equalsIgnoreCase(layoutPreset)) {
            currentDoors.add(new SpatialMapModels.DoorMarker("주출입구", 0.44f, 1.0f, 0.56f, 1.0f, 0.50f, 0.08f, 0f, false));
            currentDoors.add(new SpatialMapModels.DoorMarker("비상구", 0.44f, 0.0f, 0.56f, 0.0f, 0.50f, 0.92f, 180f, true));
        } else {
            // TRAINING_A (기본 훈련동 A형)
            currentDoors.add(new SpatialMapModels.DoorMarker("남측 주출입구", 0.20f, 1.0f, 0.30f, 1.0f, 0.25f, 0.075f, 0f, false));
            currentDoors.add(new SpatialMapModels.DoorMarker("북측 출입구", 0.45f, 0.0f, 0.55f, 0.0f, 0.50f, 0.92f, 180f, false));
            currentDoors.add(new SpatialMapModels.DoorMarker("동남 비상구", 0.68f, 1.0f, 0.80f, 1.0f, 0.74f, 0.08f, 0f, true));
        }
    }

    /**
     * DB의 trajectory, radar_points, ai_assessments, detection_events를
     * 현재 건물 크기와 진입지점/진입방향에 맞춰 건물 평면도 좌표로 일괄 변환한다.
     */
    private void rebuildTransformedGeometry() {
        transformedTrajectory.clear();
        transformedRadarPoints.clear();
        radarAlphas.clear();
        nodes.clear();
        cameraNormPos = null;

        if (currentSnapshot == null) {
            return;
        }

        // 1. 이동 경로(trajectory) 변환
        float camEastM = entryEastM;
        float camNorthM = entryNorthM;
        cameraWorldHeadingDeg = entryHeadingDeg;
        long latestCameraTs = System.currentTimeMillis();

        if (currentSnapshot.trajectory != null && !currentSnapshot.trajectory.isEmpty()) {
            for (SpatialMapModels.TrajectoryPointRecord tp : currentSnapshot.trajectory) {
                CoordinateTransform.Point2D bPos = CoordinateTransform.localToBuilding(
                        tp.x, tp.y, entryEastM, entryNorthM, entryHeadingDeg);
                CoordinateTransform.NormPoint nPos = CoordinateTransform.buildingToNormalized(
                        bPos.eastM, bPos.northM, widthMeter, heightMeter);
                transformedTrajectory.add(nPos);
            }
            SpatialMapModels.TrajectoryPointRecord last =
                    currentSnapshot.trajectory.get(currentSnapshot.trajectory.size() - 1);
            CoordinateTransform.Point2D lastB = CoordinateTransform.localToBuilding(
                    last.x, last.y, entryEastM, entryNorthM, entryHeadingDeg);
            camEastM = lastB.eastM;
            camNorthM = lastB.northM;
            cameraWorldHeadingDeg = CoordinateTransform.localYawToWorldHeadingDeg(entryHeadingDeg, last.yawRad);
            cameraNormPos = CoordinateTransform.buildingToNormalized(camEastM, camNorthM, widthMeter, heightMeter);
            if (last.timestamp > 0) latestCameraTs = last.timestamp;
        } else {
            // trajectory가 비어 있는 세션(예: pose off인 12/13 캡처)은 진입지점을 현재 카메라 기준점으로 사용
            cameraNormPos = CoordinateTransform.buildingToNormalized(camEastM, camNorthM, widthMeter, heightMeter);
        }

        // 2. 레이더 점군(radar_points) 변환
        if (currentSnapshot.radarPoints != null) {
            for (SpatialMapModels.RadarPointRecord rp : currentSnapshot.radarPoints) {
                CoordinateTransform.Point2D bPos = CoordinateTransform.localToBuilding(
                        rp.x, rp.y, entryEastM, entryNorthM, entryHeadingDeg);
                CoordinateTransform.NormPoint nPos = CoordinateTransform.buildingToNormalized(
                        bPos.eastM, bPos.northM, widthMeter, heightMeter);
                transformedRadarPoints.add(nPos);
                float intensity = Math.max(0.25f, Math.min(1.0f, rp.meanIntensity > 0 ? rp.meanIntensity : 0.6f));
                radarAlphas.add(intensity);
            }
        }

        // 3. detection_events의 온도 정보를 timestamp 기준으로 매핑
        Map<Long, Float> tempByTimestamp = new HashMap<>();
        if (currentSnapshot.detectionEvents != null) {
            for (SpatialMapModels.DetectionEventRecord ev : currentSnapshot.detectionEvents) {
                if (ev.maxTemperature != null && ev.maxTemperature > 0f) {
                    tempByTimestamp.put(ev.timestamp, ev.maxTemperature);
                }
            }
        }

        // 4. AI 탐지 마커(ai_assessments) → SpatialNode 변환
        int rescueCount = 0;
        int radarCount = 0;
        int fireCount = 0;
        int obstacleCount = 0;
        int totalAssessments = currentSnapshot.assessments != null ? currentSnapshot.assessments.size() : 0;

        if (currentSnapshot.assessments != null) {
            for (int i = 0; i < totalAssessments; i++) {
                GemmaAssessment item = currentSnapshot.assessments.get(i);
                if (item == null || item.coord == null) continue;

                SpatialNode.NodeType type;
                String shortId;
                float radiusRatio;

                if (item.isRadar()) {
                    radarCount++;
                    type = SpatialNode.NodeType.RESCUE_TARGET;  // 구조 대상 후보 (필터·경로 판단은 구조 대상과 같게)
                    shortId = String.format(Locale.US, "RD-%02d", radarCount);
                    radiusRatio = 0.065f;
                } else if ("PERSON_RESCUE".equals(item.poiType)) {
                    rescueCount++;
                    type = SpatialNode.NodeType.RESCUE_TARGET;
                    shortId = String.format(Locale.US, "R-%02d", rescueCount);
                    radiusRatio = 0.065f;
                } else if ("FIRE_HOTSPOT".equals(item.poiType)) {
                    fireCount++;
                    type = SpatialNode.NodeType.HIGH_TEMP_ZONE;
                    shortId = String.format(Locale.US, "H-%02d", fireCount);
                    radiusRatio = 0.085f;
                } else if ("OBSTACLE_HAZARD".equals(item.poiType)) {
                    obstacleCount++;
                    type = SpatialNode.NodeType.OBSTACLE_WARN;
                    shortId = String.format(Locale.US, "O-%02d", obstacleCount);
                    radiusRatio = 0.045f;
                } else if ("EXIT_BLOCKED".equals(item.poiType)) {
                    type = SpatialNode.NodeType.DOOR_EXIT;
                    shortId = "E-" + item.assessmentId;
                    radiusRatio = 0.045f;
                } else {
                    continue;
                }

                // map_local 미터 좌표 vs 레거시 픽셀 좌표 판별
                boolean isPixelUnit = item.coord.unit != null
                        && item.coord.unit.toLowerCase(Locale.US).contains("pixel");
                float localX;
                float localY;
                if (isPixelUnit) {
                    int imgW = (item.imageSize != null && item.imageSize.length >= 2) ? item.imageSize[0] : 640;
                    int imgH = (item.imageSize != null && item.imageSize.length >= 2) ? item.imageSize[1] : 480;
                    CoordinateTransform.Point2D projected = CoordinateTransform.pixelCoordToLocalMeters(
                            item.coord.x, item.coord.y, imgW, imgH, i, totalAssessments);
                    localX = projected.eastM;
                    localY = projected.northM;
                } else {
                    localX = item.coord.x;
                    localY = item.coord.y;
                }

                CoordinateTransform.Point2D bPos = CoordinateTransform.localToBuilding(
                        localX, localY, entryEastM, entryNorthM, entryHeadingDeg);
                CoordinateTransform.NormPoint nPos = CoordinateTransform.buildingToNormalized(
                        bPos.eastM, bPos.northM, widthMeter, heightMeter);

                float distFromCamM = CoordinateTransform.distanceMeters(
                        camEastM, camNorthM, bPos.eastM, bPos.northM);

                // 온도는 센서 측정값이 있을 때만. 없으면 0 → 지도에 숫자를 그리지 않음
                float tempC = 0f;
                Float matchedTemp = tempByTimestamp.get(item.timestamp);
                if (matchedTemp != null) {
                    tempC = matchedTemp;
                }

                SpatialNode.RiskLevel risk;
                if ("CRITICAL".equalsIgnoreCase(item.hazardLevel)) {
                    risk = SpatialNode.RiskLevel.EMERGENCY;
                } else if ("WARNING".equalsIgnoreCase(item.hazardLevel)) {
                    risk = SpatialNode.RiskLevel.HIGH;
                } else {
                    risk = SpatialNode.RiskLevel.NORMAL;
                }

                String observedTime = item.timestamp > 0
                        ? timeFormat.format(new Date(item.timestamp))
                        : "--:--:--";

                String displayTitle = item.title != null && !item.title.trim().isEmpty()
                        ? item.title
                        : item.isRadar() ? "레이더 감지"
                        : (type == SpatialNode.NodeType.RESCUE_TARGET ? "구조 대상"
                        : type == SpatialNode.NodeType.HIGH_TEMP_ZONE ? "고온 구역" : "장애물 · 경고");

                int imgW = (item.imageSize != null && item.imageSize.length >= 2) ? item.imageSize[0] : 640;
                int imgH = (item.imageSize != null && item.imageSize.length >= 2) ? item.imageSize[1] : 480;

                nodes.add(new SpatialNode(
                        shortId,
                        displayTitle,
                        type,
                        risk,
                        nPos.normX,
                        nPos.normY,
                        bPos.eastM,
                        bPos.northM,
                        distFromCamM,
                        tempC,
                        radiusRatio,
                        observedTime,
                        i >= Math.max(0, totalAssessments - 4),
                        item.situationSummary,
                        item.actionRecommendation,
                        item.assessmentId,
                        item.snapshotFile,
                        item.frameId,
                        imgW,
                        imgH,
                        item.detectedObjects
                ).setRadar(item.isRadar()));
            }
        }

        // 5. 카메라 · 현재 위치 노드(C-01) 추가
        if (cameraNormPos != null) {
            nodes.add(new SpatialNode(
                    "C-01",
                    "카메라 · 현재 위치",
                    SpatialNode.NodeType.CAMERA_POS,
                    SpatialNode.RiskLevel.NORMAL,
                    cameraNormPos.normX,
                    cameraNormPos.normY,
                    camEastM,
                    camNorthM,
                    0.0f,
                    0.0f,
                    0.0f,
                    timeFormat.format(new Date(latestCameraTs)),
                    true,
                    String.format(Locale.KOREA, "진입지점 (%.1fm, %.1fm) · 진입방향 %.0f° %s 기준 위치",
                            entryEastM, entryNorthM, entryHeadingDeg,
                            CoordinateTransform.headingToKoreanLabel(entryHeadingDeg)),
                    "실시간 센서 및 AI 탐지 스트림 수신 중",
                    -100
            ));
        }

        // 선택 노드 유지 또는 첫 표시 노드 선택
        if (selectedNode != null) {
            SpatialNode reMatched = null;
            for (SpatialNode n : nodes) {
                if (n.getId().equals(selectedNode.getId())) {
                    reMatched = n;
                    break;
                }
            }
            selectedNode = reMatched != null ? reMatched : (nodes.isEmpty() ? null : nodes.get(0));
        } else if (!nodes.isEmpty()) {
            selectedNode = nodes.get(0);
        }
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        canvas.drawColor(Color.rgb(13, 17, 23));

        float w = getWidth();
        float h = getHeight();
        if (w <= 0f || h <= 0f) return;

        // 확대·이동은 좌표에만 적용 (canvas.scale을 쓰면 마커·글자·선 굵기까지 커져 크게 확대할 수 없음).
        // 화면 = (기준 좌표 - 중심) × 배율 + 중심 + 이동 — screenToCanvasCoords의 역변환과 같은 식
        MapRect base = computeMapRect(w, h);
        MapRect mapRect = new MapRect(
                (base.left - w / 2f) * scaleFactor + w / 2f + translateX,
                (base.top - h / 2f) * scaleFactor + h / 2f + translateY,
                base.width * scaleFactor, base.height * scaleFactor);

        canvas.save();

        // 1. 건물 도면 + 격자 + 내부 벽체 + 계단
        drawBuildingFloorPlan(canvas, mapRect);

        // 2. 문 · 출입구 레이어 (설정: showDoorExit)
        if (settings.isShowDoorExit()) {
            drawDoorsAndExits(canvas, mapRect);
        }

        // 3. 레이더 공간 점군 (DB session_map_points)
        drawRadarPointCloud(canvas, mapRect);

        // 4. 대원 이동 경로 (설정: showMovementRoute — 안전 경로와 독립 동작!)
        if (settings.isShowMovementRoute() && transformedTrajectory.size() >= 2) {
            drawMovementTrajectory(canvas, mapRect);
        }

        // 5. 추천 안전 경로 (설정: showSafeRoute — 이동 경로와 독립 동작!)
        if (settings.isShowSafeRoute()) {
            drawSafeRoute(canvas, mapRect);
        }

        // 6. 카메라 시야각(FOV) 콘 (설정: showCameraPos)
        if (settings.isShowCameraPos() && cameraNormPos != null) {
            drawCameraFov(canvas, mapRect);
        }

        // 7. 진입지점 & 진입방향 화살표 (항상 표시, 설정 모드에서는 강조)
        drawEntryPointAndDirection(canvas, mapRect);

        // 8. 공간 마커 (구조 대상 / 고온 구역 / 장애물 / 카메라) + ID / 거리 / 관측시각
        drawSpatialNodes(canvas, mapRect);

        canvas.restore();

        // 9. 좌측 상단 고정 나침반 & 축척 안내 (줌/팬 무관 고정 HUD)
        drawCompassHud(canvas, w);
    }

    private void drawBuildingFloorPlan(Canvas canvas, MapRect r) {
        // 5m 간격 미터 격자
        float stepM = 5.0f;
        for (float mx = stepM; mx < widthMeter; mx += stepM) {
            float sx = r.left + (mx / widthMeter) * r.width;
            canvas.drawLine(sx, r.top, sx, r.bottom, gridPaint);
        }
        for (float my = stepM; my < heightMeter; my += stepM) {
            float sy = r.bottom - (my / heightMeter) * r.height;
            canvas.drawLine(r.left, sy, r.right, sy, gridPaint);
        }

        // 서버 건물 외곽선 (현장 설정에서 OSM 위에 그린 것) — 내부 방 구획은 모름
        if (isServerPreset()) {
            List<float[]> outline = currentSnapshot != null ? currentSnapshot.outlineEN : null;
            if (ServerSnapshotBuilder.PRESET_OUTLINE.equals(layoutPreset) && outline != null && outline.size() >= 3) {
                Path poly = new Path();
                for (int i = 0; i < outline.size(); i++) {
                    float[] en = outline.get(i);
                    float sx = r.left + (en[0] / widthMeter) * r.width;
                    float sy = r.bottom - (en[1] / heightMeter) * r.height;
                    if (i == 0) poly.moveTo(sx, sy); else poly.lineTo(sx, sy);
                }
                poly.close();
                canvas.drawPath(poly, roomFillPaint);
                canvas.drawPath(poly, wallOuterPaint);
            } else {
                canvas.drawText("건물 외곽선 · 진입점 미설정 (세션 좌표)", r.left + 12f, r.bottom - 14f, roomTextPaint);
            }
            return;
        }

        // 프리셋별 내부 방 구획
        if ("SNAPSHOT_INFERRED".equalsIgnoreCase(layoutPreset)
                && inferredFloorPlan != null && !inferredFloorPlan.rooms.isEmpty()) {
            drawPhotoInferredFloorPlan(canvas, r);
            return;
        } else if ("CORRIDOR_B".equalsIgnoreCase(layoutPreset)) {
            float corridorTop = r.top + r.height * 0.38f;
            float corridorBottom = r.top + r.height * 0.62f;
            canvas.drawRect(r.left, r.top, r.right, corridorTop, roomFillPaint);
            canvas.drawRect(r.left, corridorBottom, r.right, r.bottom, roomFillPaint);

            canvas.drawLine(r.left, corridorTop, r.right, corridorTop, wallInnerPaint);
            canvas.drawLine(r.left, corridorBottom, r.right, corridorBottom, wallInnerPaint);
            canvas.drawLine(r.left + r.width * 0.33f, r.top, r.left + r.width * 0.33f, corridorTop, wallInnerPaint);
            canvas.drawLine(r.left + r.width * 0.66f, r.top, r.left + r.width * 0.66f, corridorTop, wallInnerPaint);
            canvas.drawLine(r.left + r.width * 0.50f, corridorBottom, r.left + r.width * 0.50f, r.bottom, wallInnerPaint);

            canvas.drawText("101호", r.left + r.width * 0.08f, r.top + r.height * 0.20f, roomTextPaint);
            canvas.drawText("102호", r.left + r.width * 0.44f, r.top + r.height * 0.20f, roomTextPaint);
            canvas.drawText("103호", r.left + r.width * 0.76f, r.top + r.height * 0.20f, roomTextPaint);
            canvas.drawText("중앙 복도", r.left + r.width * 0.42f, r.top + r.height * 0.53f, roomTextPaint);
            canvas.drawText("기계실", r.left + r.width * 0.16f, r.top + r.height * 0.82f, roomTextPaint);
            canvas.drawText("통제실", r.left + r.width * 0.68f, r.top + r.height * 0.82f, roomTextPaint);
        } else if ("OPEN_HALL_C".equalsIgnoreCase(layoutPreset)) {
            float boothW = r.width * 0.22f;
            float boothH = r.height * 0.30f;
            canvas.drawRect(r.left, r.top, r.left + boothW, r.top + boothH, roomFillPaint);
            canvas.drawRect(r.right - boothW, r.top, r.right, r.top + boothH, roomFillPaint);
            canvas.drawRect(r.left, r.top, r.left + boothW, r.top + boothH, wallInnerPaint);
            canvas.drawRect(r.right - boothW, r.top, r.right, r.top + boothH, wallInnerPaint);

            // 중앙 기둥 2개
            float colSize = Math.min(r.width, r.height) * 0.05f;
            canvas.drawRect(r.left + r.width * 0.34f, r.top + r.height * 0.46f,
                    r.left + r.width * 0.34f + colSize, r.top + r.height * 0.46f + colSize, wallInnerPaint);
            canvas.drawRect(r.left + r.width * 0.62f, r.top + r.height * 0.46f,
                    r.left + r.width * 0.62f + colSize, r.top + r.height * 0.46f + colSize, wallInnerPaint);

            canvas.drawText("창고", r.left + r.width * 0.06f, r.top + r.height * 0.18f, roomTextPaint);
            canvas.drawText("사무실", r.right - boothW + r.width * 0.04f, r.top + r.height * 0.18f, roomTextPaint);
            canvas.drawText("메인 개방 홀", r.left + r.width * 0.40f, r.top + r.height * 0.54f, roomTextPaint);
        } else if ("SNAPSHOT_INFERRED".equalsIgnoreCase(layoutPreset)) {
            currentDoors.add(new SpatialMapModels.DoorMarker("작업실 주출입구", 0.21f, 0.94f, 0.29f, 0.94f, 0.25f, 0.10f, 0f, false));
            currentDoors.add(new SpatialMapModels.DoorMarker("방화셔터 비상구", 0.78f, 0.08f, 0.86f, 0.08f, 0.82f, 0.90f, 180f, true));
        } else if ("CUSTOM".equalsIgnoreCase(layoutPreset)) {
            canvas.drawText("사용자 정의 작전 구역", r.left + r.width * 0.32f, r.top + r.height * 0.52f, roomTextPaint);
        } else {
            // TRAINING_A (기본 훈련동 A형)
            float topRoomBottom = r.top + r.height * 0.36f;
            float corridorBottom = r.top + r.height * 0.60f;
            float room1X = r.left + r.width * 0.28f;
            float room2X = r.left + r.width * 0.63f;
            float equipX = r.left + r.width * 0.50f;

            canvas.drawRect(r.left, r.top, room1X, topRoomBottom, roomFillPaint);
            canvas.drawRect(room1X, r.top, room2X, topRoomBottom, roomFillPaint);
            canvas.drawRect(room2X, r.top, r.right, topRoomBottom, roomFillPaint);

            canvas.drawLine(room1X, r.top, room1X, topRoomBottom, wallInnerPaint);
            canvas.drawLine(room2X, r.top, room2X, topRoomBottom, wallInnerPaint);
            canvas.drawLine(r.left, topRoomBottom, r.left + r.width * 0.72f, topRoomBottom, wallInnerPaint);
            canvas.drawLine(r.left + r.width * 0.84f, topRoomBottom, r.right, topRoomBottom, wallInnerPaint);

            canvas.drawLine(r.left, corridorBottom, r.left + r.width * 0.20f, corridorBottom, wallInnerPaint);
            canvas.drawLine(r.left + r.width * 0.34f, corridorBottom, r.left + r.width * 0.84f, corridorBottom, wallInnerPaint);
            canvas.drawLine(equipX, corridorBottom, equipX, r.bottom, wallInnerPaint);

            // 비상 계단
            float stairLeft = r.left + r.width * 0.76f;
            float stairRight = r.left + r.width * 0.94f;
            float stairTop = r.top + r.height * 0.74f;
            for (int i = 0; i < 6; i++) {
                float sy = stairTop + i * r.height * 0.024f;
                canvas.drawLine(stairLeft, sy, stairRight, sy, stairPaint);
            }

            canvas.drawText("준비실", r.left + r.width * 0.06f, r.top + r.height * 0.14f, roomTextPaint);
            canvas.drawText("훈련실 01", r.left + r.width * 0.38f, r.top + r.height * 0.14f, roomTextPaint);
            canvas.drawText("훈련실 02", r.left + r.width * 0.72f, r.top + r.height * 0.14f, roomTextPaint);
            canvas.drawText("중앙 복도", r.left + r.width * 0.38f, r.top + r.height * 0.50f, roomTextPaint);
            canvas.drawText("대기 구역", r.left + r.width * 0.12f, r.top + r.height * 0.82f, roomTextPaint);
            canvas.drawText("장비실", r.left + r.width * 0.55f, r.top + r.height * 0.82f, roomTextPaint);
        }

        // 외벽 테두리
        canvas.drawRect(r.left, r.top, r.right, r.bottom, wallOuterPaint);
    }

    /**
     * 스냅샷 사진과 Gemma 탐지 정보로부터 추론된 실제 건물 외곽선·바닥 재질·건축 구조물 렌더링.
     * Pass 1: 각 구역 사각형 외벽을 두껍게 스트로크 → Pass 2: 내부 바닥 채우기로 인접 방 경계 이음새 제거
     * → 실제 L/Z형 건물 외벽 실루엣 형성 + 책상·방화셔터·원형기둥·소화기·소화전·계단·출입문 렌더링.
     */
    private void drawPhotoInferredFloorPlan(Canvas canvas, MapRect r) {
        // 외곽 대지 영역 점선 프레임
        canvas.drawRect(r.left, r.top, r.right, r.bottom, inferredZoneLinePaint);

        List<Path> roomPaths = new ArrayList<>();
        for (PhotoFloorPlanInferrer.InferredRoom room : inferredFloorPlan.rooms) {
            roomPaths.add(buildLocalRectPath(r, room.minLx, room.minLy, room.maxLx, room.maxLy));
        }

        // Pass 1: 두꺼운 건물 외벽 실루엣
        for (Path p : roomPaths) {
            canvas.drawPath(p, inferredOuterWallPaint);
        }

        // Pass 2: 사진에서 샘플링된 바닥 톤으로 내부 채우기 (연결된 방 사이 외벽 이음새 자동 통합)
        for (int i = 0; i < inferredFloorPlan.rooms.size(); i++) {
            PhotoFloorPlanInferrer.InferredRoom room = inferredFloorPlan.rooms.get(i);
            inferredFloorFillPaint.setColor(room.floorColorArgb);
            canvas.drawPath(roomPaths.get(i), inferredFloorFillPaint);
        }

        // Pass 3: 구역 구분 점선 및 방 이름
        for (int i = 0; i < inferredFloorPlan.rooms.size(); i++) {
            PhotoFloorPlanInferrer.InferredRoom room = inferredFloorPlan.rooms.get(i);
            canvas.drawPath(roomPaths.get(i), inferredZoneLinePaint);

            float[] center = localToScreen(r, (room.minLx + room.maxLx) * 0.5f, (room.minLy + room.maxLy) * 0.5f);
            float tw = roomTextPaint.measureText(room.name);
            canvas.drawText(room.name, center[0] - tw * 0.5f, center[1] - 12f, roomTextPaint);
        }

        // Pass 4: 사진·메타데이터에서 추론된 실제 실내 구조물 렌더링
        float pxPerMeter = r.width / Math.max(1f, widthMeter);
        for (PhotoFloorPlanInferrer.InferredFixture fx : inferredFloorPlan.fixtures) {
            switch (fx.type) {
                case DESK: {
                    Path deskPath = buildLocalRectPath(r, fx.lx1, fx.ly1, fx.lx2, fx.ly2);
                    canvas.drawPath(deskPath, inferredDeskPaint);
                    canvas.drawPath(deskPath, inferredDeskStrokePaint);
                    break;
                }
                case FIRE_SHUTTER_LINE: {
                    float[] p1 = localToScreen(r, fx.lx1, fx.ly1);
                    float[] p2 = localToScreen(r, fx.lx2, fx.ly2);
                    canvas.drawLine(p1[0], p1[1], p2[0], p2[1], inferredShutterPaint);
                    drawBadgeText(canvas, fx.label, (p1[0] + p2[0]) * 0.5f - 28f,
                            (p1[1] + p2[1]) * 0.5f - 10f, inferredFixtureLabelPaint);
                    break;
                }
                case PILLAR: {
                    float[] c = localToScreen(r, fx.lx1, fx.ly1);
                    float radPx = Math.max(10f, fx.radiusM * pxPerMeter);
                    canvas.drawCircle(c[0], c[1], radPx, inferredPillarFillPaint);
                    canvas.drawCircle(c[0], c[1], radPx, inferredPillarStrokePaint);
                    break;
                }
                case EXTINGUISHER: {
                    float[] c = localToScreen(r, fx.lx1, fx.ly1);
                    float radPx = Math.max(8f, fx.radiusM * pxPerMeter);
                    canvas.drawCircle(c[0], c[1], radPx, inferredHydrantPaint);
                    canvas.drawCircle(c[0], c[1], radPx, nodeStrokePaint);
                    drawBadgeText(canvas, "소화기", c[0] + radPx + 4f, c[1] + 5f, inferredFixtureLabelPaint);
                    break;
                }
                case HYDRANT: {
                    Path hydPath = buildLocalRectPath(r, fx.lx1, fx.ly1, fx.lx2, fx.ly2);
                    canvas.drawPath(hydPath, inferredHydrantPaint);
                    canvas.drawPath(hydPath, nodeStrokePaint);
                    float[] c = localToScreen(r, (fx.lx1 + fx.lx2) * 0.5f, (fx.ly1 + fx.ly2) * 0.5f);
                    drawBadgeText(canvas, "소화전", c[0] - 20f, c[1] + 24f, inferredFixtureLabelPaint);
                    break;
                }
                case STAIRS: {
                    Path stairBox = buildLocalRectPath(r, fx.lx1, fx.ly1, fx.lx2, fx.ly2);
                    canvas.drawPath(stairBox, wallInnerPaint);
                    int steps = 5;
                    for (int s = 1; s < steps; s++) {
                        float t = s / (float) steps;
                        float lx = fx.lx1 + (fx.lx2 - fx.lx1) * t;
                        float[] a = localToScreen(r, lx, fx.ly1);
                        float[] b = localToScreen(r, lx, fx.ly2);
                        canvas.drawLine(a[0], a[1], b[0], b[1], stairPaint);
                    }
                    float[] c = localToScreen(r, (fx.lx1 + fx.lx2) * 0.5f, (fx.ly1 + fx.ly2) * 0.5f);
                    drawBadgeText(canvas, "계단", c[0] - 14f, c[1] + 6f, inferredFixtureLabelPaint);
                    break;
                }
                case DOOR_OPENING: {
                    if (settings.isShowDoorExit()) {
                        float[] p1 = localToScreen(r, fx.lx1, fx.ly1);
                        float[] p2 = localToScreen(r, fx.lx2, fx.ly2);
                        canvas.drawLine(p1[0], p1[1], p2[0], p2[1], doorPaint);
                    }
                    break;
                }
                default:
                    break;
            }
        }
    }

    private Path buildLocalRectPath(MapRect r, float minLx, float minLy, float maxLx, float maxLy) {
        float[] p1 = localToScreen(r, minLx, minLy);
        float[] p2 = localToScreen(r, maxLx, minLy);
        float[] p3 = localToScreen(r, maxLx, maxLy);
        float[] p4 = localToScreen(r, minLx, maxLy);
        Path path = new Path();
        path.moveTo(p1[0], p1[1]);
        path.lineTo(p2[0], p2[1]);
        path.lineTo(p3[0], p3[1]);
        path.lineTo(p4[0], p4[1]);
        path.close();
        return path;
    }

    private float[] localToScreen(MapRect r, float localX, float localY) {
        CoordinateTransform.Point2D b = CoordinateTransform.localToBuilding(
                localX, localY, entryEastM, entryNorthM, entryHeadingDeg);
        CoordinateTransform.NormPoint n = CoordinateTransform.buildingToNormalized(
                b.eastM, b.northM, widthMeter, heightMeter);
        return new float[]{r.left + r.width * n.normX, r.top + r.height * n.normY};
    }

    private void drawDoorsAndExits(Canvas canvas, MapRect r) {
        if ("SNAPSHOT_INFERRED".equalsIgnoreCase(layoutPreset)
                && inferredFloorPlan != null && !inferredFloorPlan.rooms.isEmpty()) {
            // 첫 구역 진입 출입구 + 마지막 구역 비상구(추론된 실제 외벽 위에 부착)
            PhotoFloorPlanInferrer.InferredRoom first = inferredFloorPlan.rooms.get(0);
            float midY0 = (first.minLy + first.maxLy) * 0.5f;
            float[] e1 = localToScreen(r, first.minLx, midY0 + 0.9f);
            float[] e2 = localToScreen(r, first.minLx, midY0 - 0.9f);
            canvas.drawLine(e1[0], e1[1], e2[0], e2[1], doorPaint);
            doorLabelPaint.setColor(Color.parseColor("#7DD3FC"));
            canvas.drawText("주출입구", (e1[0] + e2[0]) * 0.5f - 32f, (e1[1] + e2[1]) * 0.5f + 24f, doorLabelPaint);

            PhotoFloorPlanInferrer.InferredRoom last = inferredFloorPlan.rooms.get(inferredFloorPlan.rooms.size() - 1);
            float midYLast = (last.minLy + last.maxLy) * 0.5f;
            float[] x1 = localToScreen(r, last.maxLx, midYLast + 0.9f);
            float[] x2 = localToScreen(r, last.maxLx, midYLast - 0.9f);
            canvas.drawLine(x1[0], x1[1], x2[0], x2[1], doorEmergencyPaint);
            doorLabelPaint.setColor(Color.parseColor("#86EFAC"));
            canvas.drawText("비상구", (x1[0] + x2[0]) * 0.5f - 24f, (x1[1] + x2[1]) * 0.5f - 12f, doorLabelPaint);
            return;
        }
        for (SpatialMapModels.DoorMarker door : currentDoors) {
            float x1 = r.left + r.width * door.startNormX;
            float y1 = r.top + r.height * door.startNormY;
            float x2 = r.left + r.width * door.endNormX;
            float y2 = r.top + r.height * door.endNormY;
            Paint p = door.isEmergencyExit ? doorEmergencyPaint : doorPaint;
            canvas.drawLine(x1, y1, x2, y2, p);

            float midX = (x1 + x2) * 0.5f;
            float midY = (y1 + y2) * 0.5f;
            doorLabelPaint.setColor(door.isEmergencyExit ? Color.parseColor("#86EFAC") : Color.parseColor("#7DD3FC"));
            float labelY = door.startNormY <= 0.05f ? midY - 12f
                    : (door.startNormY >= 0.95f ? midY + 26f : midY - 12f);
            float labelX = door.startNormX >= 0.95f ? midX - 90f : midX - 38f;
            canvas.drawText(door.label, labelX, labelY, doorLabelPaint);
        }
    }

    private void drawRadarPointCloud(Canvas canvas, MapRect r) {
        for (int i = 0; i < transformedRadarPoints.size(); i++) {
            CoordinateTransform.NormPoint np = transformedRadarPoints.get(i);
            float sx = r.left + r.width * np.normX;
            float sy = r.top + r.height * np.normY;
            float intensity = i < radarAlphas.size() ? radarAlphas.get(i) : 0.6f;
            radarPointPaint.setAlpha((int) (75 + intensity * 120));
            canvas.drawCircle(sx, sy, 4.5f, radarPointPaint);
        }
    }

    private void drawMovementTrajectory(Canvas canvas, MapRect r) {
        Path trajPath = new Path();
        for (int i = 0; i < transformedTrajectory.size(); i++) {
            CoordinateTransform.NormPoint np = transformedTrajectory.get(i);
            float sx = r.left + r.width * np.normX;
            float sy = r.top + r.height * np.normY;
            if (i == 0) {
                trajPath.moveTo(sx, sy);
            } else {
                trajPath.lineTo(sx, sy);
            }
        }
        canvas.drawPath(trajPath, movementRoutePaint);
    }

    /**
     * 안전 경로(초록 실선): 진입지점 → 중앙 복도 안전 경유지 → 최우선 구조 대상(R-01) 및 비상 출구 연결.
     * 고온 구역(HIGH_TEMP_ZONE)을 피해 우회하도록 계산한다.
     */
    private void drawSafeRoute(Canvas canvas, MapRect r) {
        if (isServerPreset()) {
            // 안전 경로 = 현재 위치에서 지나온 길을 거슬러 진입구까지 (실제로 통과한 길). 1 m 간격으로 단순화
            if (transformedTrajectory.isEmpty()) return;
            Path back = new Path();
            float minStep = r.width / Math.max(1f, widthMeter);  // 약 1 m
            float lastX = Float.NaN, lastY = Float.NaN;
            for (int i = transformedTrajectory.size() - 1; i >= 0; i--) {
                CoordinateTransform.NormPoint np = transformedTrajectory.get(i);
                float sx = r.left + r.width * np.normX, sy = r.top + r.height * np.normY;
                if (Float.isNaN(lastX)) { back.moveTo(sx, sy); lastX = sx; lastY = sy; continue; }
                if (Math.hypot(sx - lastX, sy - lastY) < minStep && i > 0) continue;
                back.lineTo(sx, sy);
                lastX = sx; lastY = sy;
            }
            CoordinateTransform.NormPoint entry =
                    CoordinateTransform.buildingToNormalized(entryEastM, entryNorthM, widthMeter, heightMeter);
            back.lineTo(r.left + r.width * entry.normX, r.top + r.height * entry.normY);
            canvas.drawPath(back, safeRoutePaint);
            return;
        }
        CoordinateTransform.NormPoint entryNorm =
                CoordinateTransform.buildingToNormalized(entryEastM, entryNorthM, widthMeter, heightMeter);

        // 가장 우선순위가 높은 구조 대상 탐색
        SpatialNode priorityTarget = null;
        for (SpatialNode n : nodes) {
            if (n.getType() == SpatialNode.NodeType.RESCUE_TARGET) {
                priorityTarget = n;
                break;
            }
        }

        // 고온 화점 중심(우회 판단용)
        float fireX = -1f;
        float fireY = -1f;
        for (SpatialNode n : nodes) {
            if (n.getType() == SpatialNode.NodeType.HIGH_TEMP_ZONE) {
                fireX = n.getMapX();
                fireY = n.getMapY();
                break;
            }
        }

        Path safePath = new Path();
        float startX = r.left + r.width * entryNorm.normX;
        float startY = r.top + r.height * entryNorm.normY;
        safePath.moveTo(startX, startY);

        if (priorityTarget != null) {
            float corridorY = r.top + r.height * 0.50f;
            float targetX = r.left + r.width * priorityTarget.getMapX();
            float targetY = r.top + r.height * priorityTarget.getMapY();

            // 화점이 중간에 있으면 남측/동측으로 우회
            float midY = corridorY;
            if (fireY >= 0f && Math.abs(fireY - 0.50f) < 0.15f) {
                midY = r.top + r.height * 0.68f;
            }
            float kneeX = startX;
            if (fireX >= 0f && Math.abs(fireX - entryNorm.normX) < 0.12f) {
                kneeX = r.left + r.width * CoordinateTransform.clamp(entryNorm.normX + 0.16f, 0.1f, 0.9f);
            }

            safePath.lineTo(kneeX, midY);
            safePath.lineTo(targetX, midY);
            safePath.lineTo(targetX, targetY);
        } else if (cameraNormPos != null) {
            safePath.lineTo(r.left + r.width * cameraNormPos.normX, r.top + r.height * cameraNormPos.normY);
        }

        canvas.drawPath(safePath, safeRoutePaint);
    }

    private void drawCameraFov(Canvas canvas, MapRect r) {
        float cx = r.left + r.width * cameraNormPos.normX;
        float cy = r.top + r.height * cameraNormPos.normY;
        // 시야 약 4 m (화면 60~240 px 사이) — 확대해도 화면을 덮지 않게
        float pxPerM = r.width / Math.max(1f, widthMeter);
        float radius = Math.max(60f, Math.min(240f, 4f * pxPerM));

        // Android Canvas 각도: 0°=+X(동), 시계 방향 증가.
        // worldHeadingDeg: 0°=북(-Y), 90°=동(+X) → canvasAngle = worldHeadingDeg - 90°
        float centerAngle = cameraWorldHeadingDeg - 90f;
        float sweepAngle = 62f;
        RectF oval = new RectF(cx - radius, cy - radius, cx + radius, cy + radius);

        canvas.drawArc(oval, centerAngle - sweepAngle / 2f, sweepAngle, true, fovPaint);
        canvas.drawArc(oval, centerAngle - sweepAngle / 2f, sweepAngle, true, fovStrokePaint);
    }

    private void drawEntryPointAndDirection(Canvas canvas, MapRect r) {
        CoordinateTransform.NormPoint entryNorm =
                CoordinateTransform.buildingToNormalized(entryEastM, entryNorthM, widthMeter, heightMeter);
        float ex = r.left + r.width * entryNorm.normX;
        float ey = r.top + r.height * entryNorm.normY;

        // 진입 방향 화살표 (0°=북: 위쪽, 90°=동: 오른쪽)
        double rad = Math.toRadians(entryHeadingDeg);
        float arrowLen = entryPlacementMode ? 76f : 52f;
        float tipX = ex + (float) (Math.sin(rad) * arrowLen);
        float tipY = ey - (float) (Math.cos(rad) * arrowLen);

        if (entryPlacementMode) {
            canvas.drawCircle(ex, ey, 34f, entryRingPaint);
            canvas.drawLine(ex - 26f, ey, ex + 26f, ey, entryRingPaint);
            canvas.drawLine(ex, ey - 26f, ex, ey + 26f, entryRingPaint);
        } else {
            canvas.drawCircle(ex, ey, 20f, entryRingPaint);
        }

        canvas.drawLine(ex, ey, tipX, tipY, entryArrowPaint);

        // 화살촉
        double headAngle = Math.atan2(tipY - ey, tipX - ex);
        float headSize = entryPlacementMode ? 20f : 15f;
        float hx1 = tipX - (float) (headSize * Math.cos(headAngle - Math.PI / 6));
        float hy1 = tipY - (float) (headSize * Math.sin(headAngle - Math.PI / 6));
        float hx2 = tipX - (float) (headSize * Math.cos(headAngle + Math.PI / 6));
        float hy2 = tipY - (float) (headSize * Math.sin(headAngle + Math.PI / 6));
        canvas.drawLine(tipX, tipY, hx1, hy1, entryArrowPaint);
        canvas.drawLine(tipX, tipY, hx2, hy2, entryArrowPaint);

        canvas.drawCircle(ex, ey, entryPlacementMode ? 12f : 9f, entryPinPaint);
        canvas.drawCircle(ex, ey, entryPlacementMode ? 12f : 9f, nodeStrokePaint);

        String entryLabel = String.format(Locale.KOREA, "진입 %.0f°", entryHeadingDeg);
        drawBadgeText(canvas, entryLabel, ex + 16f, ey + 28f, doorLabelPaint);
    }

    private void drawSpatialNodes(Canvas canvas, MapRect r) {
        for (SpatialNode node : nodes) {
            if (!settings.shouldRenderNode(node.getType(), node.getRiskLevel())) {
                continue;
            }
            float cx = r.left + r.width * node.getMapX();
            float cy = r.top + r.height * node.getMapY();
            boolean isSelected = selectedNode != null && selectedNode.getId().equals(node.getId());

            if (node.getType() == SpatialNode.NodeType.HIGH_TEMP_ZONE) {
                nodePaint.setColor(Color.parseColor("#30F97316"));
                nodePaint.setStyle(Paint.Style.FILL);
                canvas.drawCircle(cx, cy, Math.min(r.width, r.height) * Math.max(0.06f, node.getRadiusRatio()), nodePaint);
                nodePaint.setColor(Color.parseColor("#F97316"));
                canvas.drawCircle(cx, cy, 20f, nodePaint);
                canvas.drawCircle(cx, cy, 20f, nodeStrokePaint);
            } else if (node.isRadar()) {
                // 레이더 감지: 보라색 점 + 퍼지는 전파 고리 두 겹 (Gemma 구조 대상 빨간 점과 구분)
                nodePaint.setStyle(Paint.Style.STROKE);
                nodePaint.setStrokeWidth(4f);
                nodePaint.setColor(Color.parseColor("#80A855F7"));
                canvas.drawCircle(cx, cy, 42f, nodePaint);
                nodePaint.setColor(Color.parseColor("#C0A855F7"));
                canvas.drawCircle(cx, cy, 31f, nodePaint);
                nodePaint.setStyle(Paint.Style.FILL);
                nodePaint.setColor(Color.parseColor("#A855F7"));
                canvas.drawCircle(cx, cy, 19f, nodePaint);
                canvas.drawCircle(cx, cy, 19f, nodeStrokePaint);
            } else if (node.getType() == SpatialNode.NodeType.RESCUE_TARGET) {
                nodePaint.setColor(Color.parseColor("#35EF4444"));
                nodePaint.setStyle(Paint.Style.FILL);
                canvas.drawCircle(cx, cy, 32f, nodePaint);
                nodePaint.setColor(Color.parseColor("#EF4444"));
                canvas.drawCircle(cx, cy, 21f, nodePaint);
                canvas.drawCircle(cx, cy, 21f, nodeStrokePaint);
            } else if (node.getType() == SpatialNode.NodeType.OBSTACLE_WARN) {
                nodePaint.setColor(Color.parseColor("#EAB308"));
                nodePaint.setStyle(Paint.Style.FILL);
                Path diamond = new Path();
                float d = 19f;
                diamond.moveTo(cx, cy - d);
                diamond.lineTo(cx + d, cy);
                diamond.lineTo(cx, cy + d);
                diamond.lineTo(cx - d, cy);
                diamond.close();
                canvas.drawPath(diamond, nodePaint);
                canvas.drawPath(diamond, nodeStrokePaint);
            } else {
                // CAMERA_POS / FIREFIGHTER
                nodePaint.setColor(Color.parseColor("#3B82F6"));
                nodePaint.setStyle(Paint.Style.FILL);
                canvas.drawCircle(cx, cy, 19f, nodePaint);
                canvas.drawCircle(cx, cy, 19f, nodeStrokePaint);
            }

            if (isSelected) {
                canvas.drawCircle(cx, cy, 31f, selectedHaloPaint);
            }

            // 표시 옵션: 물체 ID / 거리 / 관측 시각 독립 제어
            float textY = cy - 4f;
            float textX = cx + 26f;

            if (settings.isShowObjectId()) {
                String idLine = node.getId();
                if (node.getType() == SpatialNode.NodeType.HIGH_TEMP_ZONE && node.getTemperatureC() > 0f) {
                    idLine = String.format(Locale.KOREA, "%s (%.0f°C)", node.getId(), node.getTemperatureC());
                }
                drawBadgeText(canvas, idLine, textX, textY, labelPaint);
                textY += 26f;
            }

            if (settings.isShowDistance() && node.getType() != SpatialNode.NodeType.CAMERA_POS) {
                String distLine = String.format(Locale.KOREA, "%.1fm", node.getCameraDistM());
                drawBadgeText(canvas, distLine, textX, textY, subLabelPaint);
                textY += 23f;
            }

            if (settings.isShowObservedTime() && node.getObservedTime() != null && !node.getObservedTime().isEmpty()) {
                drawBadgeText(canvas, node.getObservedTime(), textX, textY, subLabelPaint);
            }
        }
    }

    private void drawBadgeText(Canvas canvas, String text, float x, float baselineY, Paint textPaint) {
        if (text == null || text.isEmpty()) return;
        float textW = textPaint.measureText(text);
        Paint.FontMetrics fm = textPaint.getFontMetrics();
        RectF bg = new RectF(x - 5f, baselineY + fm.top - 1f, x + textW + 5f, baselineY + fm.bottom + 1f);
        canvas.drawRoundRect(bg, 6f, 6f, labelBgPaint);
        canvas.drawText(text, x, baselineY, textPaint);
    }

    private void drawCompassHud(Canvas canvas, float viewW) {
        float x = 26f;
        float y = 36f;
        String scaleText = String.format(Locale.KOREA, "N ↑  %.0fm×%.0fm", widthMeter, heightMeter);
        drawBadgeText(canvas, scaleText, x, y, compassPaint);

        if (entryPlacementMode) {
            String guide = "지도를 터치해 진입지점 지정";
            float gw = compassPaint.measureText(guide);
            drawBadgeText(canvas, guide, Math.max(26f, (viewW - gw) / 2f), 74f, doorLabelPaint);
        }
    }

    private void updateEntryFromScreenTouch(float screenX, float screenY) {
        float w = getWidth();
        float h = getHeight();
        if (w <= 0f || h <= 0f) return;

        float[] mapPt = screenToCanvasCoords(screenX, screenY, w, h);
        MapRect r = computeMapRect(w, h);
        float normX = CoordinateTransform.clamp((mapPt[0] - r.left) / r.width, 0f, 1f);
        float normY = CoordinateTransform.clamp((mapPt[1] - r.top) / r.height, 0f, 1f);
        CoordinateTransform.Point2D bPos =
                CoordinateTransform.normalizedToBuilding(normX, normY, widthMeter, heightMeter);

        this.entryEastM = bPos.eastM;
        this.entryNorthM = bPos.northM;
        rebuildTransformedGeometry();
        invalidate();

        if (entryPreviewListener != null) {
            entryPreviewListener.onEntryPreviewChanged(entryEastM, entryNorthM, entryHeadingDeg);
        }
    }

    private void handleTap(float tapX, float tapY) {
        float w = getWidth();
        float h = getHeight();
        if (w <= 0f || h <= 0f) return;

        float[] canvasPt = screenToCanvasCoords(tapX, tapY, w, h);
        MapRect r = computeMapRect(w, h);

        SpatialNode closest = null;
        double minDist = 60.0 / Math.max(0.7f, scaleFactor);

        for (SpatialNode node : nodes) {
            if (!settings.shouldRenderNode(node.getType(), node.getRiskLevel())) continue;
            float cx = r.left + r.width * node.getMapX();
            float cy = r.top + r.height * node.getMapY();
            double d = Math.hypot(canvasPt[0] - cx, canvasPt[1] - cy);
            if (d <= minDist) {
                minDist = d;
                closest = node;
            }
        }

        if (closest != null) {
            selectedNode = closest;
            if (listener != null) listener.onNodeSelected(closest);
            invalidate();
        }
    }

    private float[] screenToCanvasCoords(float screenX, float screenY, float w, float h) {
        float cx = (screenX - translateX - w / 2f) / scaleFactor + w / 2f;
        float cy = (screenY - translateY - h / 2f) / scaleFactor + h / 2f;
        return new float[]{cx, cy};
    }

    private MapRect computeMapRect(float w, float h) {
        float padLeft = w * 0.06f;
        float padTop = h * 0.08f;
        float availW = w * 0.84f;
        float availH = h * 0.84f;

        float aspect = (widthMeter > 0f && heightMeter > 0f) ? (widthMeter / heightMeter) : 1.2f;
        float mapW;
        float mapH;
        if (availW / availH > aspect) {
            mapH = availH;
            mapW = mapH * aspect;
        } else {
            mapW = availW;
            mapH = mapW / aspect;
        }
        float left = padLeft + (availW - mapW) * 0.5f;
        float top = padTop + (availH - mapH) * 0.5f;
        return new MapRect(left, top, mapW, mapH);
    }

    private static class MapRect {
        final float left;
        final float top;
        final float width;
        final float height;
        final float right;
        final float bottom;

        MapRect(float left, float top, float width, float height) {
            this.left = left;
            this.top = top;
            this.width = width;
            this.height = height;
            this.right = left + width;
            this.bottom = top + height;
        }
    }

    /** 큰 건물 외곽선 안의 작은 경로도 볼 수 있게 (서버 외곽선은 수십~수백 m) */
    private static final float MAX_SCALE = 20f;

    /**
     * 이동 경로·마커가 모두 보이게 확대·이동 (건물 전체가 아니라 자료가 있는 곳).
     * 자료가 없으면 전체 보기.
     */
    public void focusOnData() {
        float w = getWidth(), h = getHeight();
        if (w <= 0 || h <= 0) { resetCameraCenter(); return; }
        MapRect r = computeMapRect(w, h);
        float minX = Float.MAX_VALUE, minY = Float.MAX_VALUE, maxX = -Float.MAX_VALUE, maxY = -Float.MAX_VALUE;
        int n = 0;
        for (CoordinateTransform.NormPoint np : transformedTrajectory) {
            float x = r.left + r.width * np.normX, y = r.top + r.height * np.normY;
            minX = Math.min(minX, x); maxX = Math.max(maxX, x); minY = Math.min(minY, y); maxY = Math.max(maxY, y);
            n++;
        }
        for (SpatialNode node : nodes) {
            float x = r.left + r.width * node.getMapX(), y = r.top + r.height * node.getMapY();
            minX = Math.min(minX, x); maxX = Math.max(maxX, x); minY = Math.min(minY, y); maxY = Math.max(maxY, y);
            n++;
        }
        if (n == 0) { resetCameraCenter(); return; }
        float bw = Math.max(maxX - minX, 1f), bh = Math.max(maxY - minY, 1f);
        float s = Math.min(w * 0.75f / bw, h * 0.7f / bh);
        scaleFactor = Math.max(0.7f, Math.min(s, MAX_SCALE));
        float cx = (minX + maxX) / 2f, cy = (minY + maxY) / 2f;
        translateX = -(cx - w / 2f) * scaleFactor;
        translateY = -(cy - h / 2f) * scaleFactor;
        invalidate();
    }

    public void zoomIn() {
        scaleFactor = Math.min(scaleFactor * 1.4f, MAX_SCALE);
        invalidate();
    }

    public void zoomOut() {
        scaleFactor = Math.max(scaleFactor / 1.4f, 0.7f);
        invalidate();
    }

    public void resetCameraCenter() {
        scaleFactor = 1.0f;
        translateX = 0f;
        translateY = 0f;
        invalidate();
    }

    public void setSettingsState(MapSettingsState state) {
        this.settings = state != null ? state : new MapSettingsState();
        invalidate();
    }

    public void setOnNodeSelectedListener(OnNodeSelectedListener l) {
        this.listener = l;
    }

    public void setOnEntryPreviewChangedListener(OnEntryPreviewChangedListener l) {
        this.entryPreviewListener = l;
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (!entryPlacementMode) {
            scaleDetector.onTouchEvent(event);
        }
        gestureDetector.onTouchEvent(event);
        return true;
    }
}
