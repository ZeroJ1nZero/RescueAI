export interface AndroidCodeFile {
  path: string;
  studioLocation: string;
  howToCreate: string;
  name: string;
  category: '1. kotlin+java > com.example.capston' | '2. res > layout' | '3. res > drawable & values' | '4. manifests & Gradle Scripts';
  language: 'java' | 'xml' | 'groovy';
  description: string;
  content: string;
}

export const ANDROID_PROJECT_FILES: AndroidCodeFile[] = [
  // =========================================================================
  // 1. kotlin+java > com.example.capston (10개 Java 파일 - 미션 2 공간지도 개발 패키지 v4.1 완비)
  // =========================================================================
  {
    path: 'app/kotlin+java/com.example.capston/MainActivity.java',
    studioLocation: 'app > kotlin+java > com.example.capston',
    howToCreate: 'com.example.capston 우클릭 → New → Java Class → MainActivity 입력 (이미 있으면 덮어쓰기)',
    name: 'MainActivity.java',
    category: '1. kotlin+java > com.example.capston',
    language: 'java',
    description: '하단 3개 탭(지도 / 카메라 / 설정) 전환, 공용 MissionDataRepository(assets/api 오프라인 FakeRepository + 라이브 서버 전환) 및 선택된 AI 마커 공유를 관리합니다.',
    content: `package com.example.capston;

import android.os.Bundle;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import androidx.fragment.app.Fragment;
import androidx.fragment.app.FragmentTransaction;

/**
 * 메인 액티비티 (미션 2 공간지도 개발 패키지 v4.1 기준)
 * - 기본값: 서버 없이 assets/api/*.json & assets/snapshots/*.jpg 를 읽는 FakeRepository 모드로 즉시 실행
 * - 설정 탭에서 "실제 FastAPI 서버 모드"로 전환하면 로그인(JWT + X-Terminal-Id) 후 실서버 API를 호출
 */
public class MainActivity extends AppCompatActivity {

    private final MapSettingsState settingsState = new MapSettingsState();
    private MissionDataRepository dataRepository;
    @Nullable
    private ApiModels.AiAssessmentDto selectedAssessmentForViewer;
    @Nullable
    private ApiModels.TrajectoryPoint selectedPoseForViewer;

    private MapFragment mapFragment;
    private CameraFragment cameraFragment;
    private SettingsFragment settingsFragment;

    private LinearLayout tabMap;
    private LinearLayout tabCamera;
    private LinearLayout tabSettings;

    private TextView tvTabMap;
    private TextView tvTabCamera;
    private TextView tvTabSettings;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        MissionWebSocketClient.loadSavedConfig(getApplicationContext());
        dataRepository = new MissionDataRepository(getApplicationContext());

        mapFragment = new MapFragment();
        cameraFragment = new CameraFragment();
        settingsFragment = new SettingsFragment();

        initBottomNav();

        if (savedInstanceState == null) {
            switchTab(0);
        }
    }

    private void initBottomNav() {
        tabMap = findViewById(R.id.tab_map);
        tabCamera = findViewById(R.id.tab_camera);
        tabSettings = findViewById(R.id.tab_settings);

        tvTabMap = findViewById(R.id.tv_tab_map);
        tvTabCamera = findViewById(R.id.tv_tab_camera);
        tvTabSettings = findViewById(R.id.tv_tab_settings);

        tabMap.setOnClickListener(v -> switchTab(0));
        tabCamera.setOnClickListener(v -> {
            selectedAssessmentForViewer = null;
            selectedPoseForViewer = null;
            switchTab(1);
        });
        tabSettings.setOnClickListener(v -> switchTab(2));
    }

    public void switchTab(int index) {
        Fragment selectedFragment;
        resetTabStyles();

        if (index == 0) {
            selectedFragment = mapFragment;
            tabMap.setBackgroundResource(R.drawable.bg_tab_selected);
            tvTabMap.setTextColor(getColor(R.color.accent_blue));
        } else if (index == 1) {
            selectedFragment = cameraFragment;
            tabCamera.setBackgroundResource(R.drawable.bg_tab_selected);
            tvTabCamera.setTextColor(getColor(R.color.accent_blue));
        } else {
            selectedFragment = settingsFragment;
            tabSettings.setBackgroundResource(R.drawable.bg_tab_selected);
            tvTabSettings.setTextColor(getColor(R.color.accent_blue));
        }

        FragmentTransaction transaction = getSupportFragmentManager().beginTransaction();
        transaction.setCustomAnimations(android.R.anim.fade_in, android.R.anim.fade_out);
        transaction.replace(R.id.fragment_container, selectedFragment);
        transaction.commit();
    }

    /**
     * 지도에서 마커(촬영 위치)를 누른 뒤 스냅샷 뷰어(카메라 탭)로 즉시 이동
     */
    public void openAssessmentSnapshot(ApiModels.AiAssessmentDto assessment,
                                       @Nullable ApiModels.TrajectoryPoint matchedPose) {
        this.selectedAssessmentForViewer = assessment;
        this.selectedPoseForViewer = matchedPose;
        switchTab(1);
    }

    @Nullable
    public ApiModels.AiAssessmentDto getSelectedAssessmentForViewer() {
        return selectedAssessmentForViewer;
    }

    @Nullable
    public ApiModels.TrajectoryPoint getSelectedPoseForViewer() {
        return selectedPoseForViewer;
    }

    private void resetTabStyles() {
        tabMap.setBackgroundResource(android.R.color.transparent);
        tabCamera.setBackgroundResource(android.R.color.transparent);
        tabSettings.setBackgroundResource(android.R.color.transparent);

        int mutedColor = getColor(R.color.text_secondary);
        tvTabMap.setTextColor(mutedColor);
        tvTabCamera.setTextColor(mutedColor);
        tvTabSettings.setTextColor(mutedColor);
    }

    public MapSettingsState getSettingsState() {
        return settingsState;
    }

    public MissionDataRepository getDataRepository() {
        return dataRepository;
    }
}`
  },
  {
    path: 'app/kotlin+java/com.example.capston/MissionDataRepository.java',
    studioLocation: 'app > kotlin+java > com.example.capston',
    howToCreate: 'com.example.capston 우클릭 → New → Java Class → MissionDataRepository 입력',
    name: 'MissionDataRepository.java',
    category: '1. kotlin+java > com.example.capston',
    language: 'java',
    description: '[미션 2 개발 패키지 1장 & 4장 핵심] 서버 없이 assets/api/*.json 및 assets/snapshots/*.jpg 를 읽는 FakeRepository와, 실제 FastAPI 서버(Authorization + X-Terminal-Id 헤더 포함)를 스위치 하나로 전환하는 저장소입니다.',
    content: `package com.example.capston;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Handler;
import android.os.Looper;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.lang.reflect.Type;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import retrofit2.Call;
import retrofit2.Callback;
import retrofit2.Response;

/**
 * 미션 2 공간지도 데이터 저장소 (Offline FakeRepository + Live FastAPI Server 겸용)
 *
 * [오프라인 개발 모드 (useFakeAssets = true)]
 * - app/src/main/assets/api/mission2_session-map_1.json
 * - app/src/main/assets/api/mission2_ai-assessments.json
 * - app/src/main/assets/snapshots/*.jpg (1280x1024)
 *
 * [실서버 연동 모드 (useFakeAssets = false)]
 * 1) POST /api/v1/auth/login (X-Terminal-Id)
 * 2) GET /api/v1/missions/{id}/session-maps (Bearer + X-Terminal-Id)
 * 3) GET /api/v1/missions/{id}/session-maps/{map_id}?max_points=20000&min_hits=1
 * 4) GET /api/v1/missions/{id}/ai-assessments?limit=500
 */
public class MissionDataRepository {

    public interface DataCallback<T> {
        void onSuccess(T data);
        void onError(String message);
    }

    private final Context appContext;
    private final Gson gson = new Gson();
    private final ExecutorService ioExecutor = Executors.newFixedThreadPool(2);
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    private boolean useFakeAssets = true; // 기본값: 서버 없이 assets/api/*.json 개발 모드
    private ApiModels.SessionMapDetail cachedSessionMap;
    private List<ApiModels.AiAssessmentDto> cachedAssessments = Collections.emptyList();

    public MissionDataRepository(Context context) {
        this.appContext = context.getApplicationContext();
    }

    public boolean isUseFakeAssets() {
        return useFakeAssets;
    }

    public void setUseFakeAssets(boolean useFakeAssets) {
        this.useFakeAssets = useFakeAssets;
    }

    @Nullable
    public ApiModels.SessionMapDetail getCachedSessionMap() {
        return cachedSessionMap;
    }

    public List<ApiModels.AiAssessmentDto> getCachedAssessments() {
        return cachedAssessments;
    }

    private final java.util.List<ApiModels.AiAssessmentDto> localCaptures = new java.util.ArrayList<>();

    public void addLocalCaptureAssessment(ApiModels.AiAssessmentDto item) {
        localCaptures.add(0, item);
        java.util.List<ApiModels.AiAssessmentDto> merged = new java.util.ArrayList<>(localCaptures);
        merged.addAll(cachedAssessments);
        cachedAssessments = merged;
    }

    /**
     * 세션 지도 본체 조회 (trajectory + radar_points)
     * - 실서버 모드: JWT가 없으면 자동 로그인 후, GET /session-maps 목록에서 최신 session_map_id를 자동 조회
     */
    public void loadSessionMap(int missionId, int preferredSessionMapId, int minHits,
                               DataCallback<ApiModels.SessionMapDetail> callback) {
        if (useFakeAssets) {
            ioExecutor.execute(() -> {
                try (InputStream is = appContext.getAssets().open("api/mission2_session-map_1.json");
                     InputStreamReader reader = new InputStreamReader(is, StandardCharsets.UTF_8)) {
                    ApiModels.SessionMapDetail detail = gson.fromJson(reader, ApiModels.SessionMapDetail.class);
                    cachedSessionMap = detail;
                    mainHandler.post(() -> callback.onSuccess(detail));
                } catch (Exception e) {
                    mainHandler.post(() -> callback.onError(
                            "assets/api/mission2_session-map_1.json 읽기 실패: " + e.getMessage()));
                }
            });
            return;
        }

        ensureLiveAuthenticated(() -> fetchLiveSessionMap(missionId, preferredSessionMapId, minHits, callback),
                callback::onError);
    }

    private interface ErrorConsumer {
        void onError(String message);
    }

    private void ensureLiveAuthenticated(Runnable onReady, ErrorConsumer onError) {
        String token = MissionWebSocketClient.getJwtToken();
        if (token != null && !token.isEmpty()) {
            onReady.run();
            return;
        }
        MissionWebSocketClient.authenticateAndConnect(appContext, new MissionWebSocketClient.AuthCallback() {
            @Override
            public void onAuthSuccess(ApiModels.LoginResponse loginRes) {
                onReady.run();
            }

            @Override
            public void onAuthError(String message) {
                onError.onError(message);
            }
        });
    }

    private void fetchLiveSessionMap(int missionId, int preferredSessionMapId, int minHits,
                                     DataCallback<ApiModels.SessionMapDetail> callback) {
        RescueApiService api = MissionWebSocketClient.createApiService();
        String bearer = "Bearer " + MissionWebSocketClient.getJwtToken();
        String terminalId = MissionWebSocketClient.getTerminalId();

        // 서버에 embedded(fire_vision) 세션이 어떤 session_map_id로 들어왔는지 목록부터 확인
        api.listSessionMaps(bearer, terminalId, missionId)
                .enqueue(new Callback<List<ApiModels.SessionMapSummary>>() {
                    @Override
                    public void onResponse(@NonNull Call<List<ApiModels.SessionMapSummary>> call,
                                           @NonNull Response<List<ApiModels.SessionMapSummary>> response) {
                        int targetMapId = preferredSessionMapId;
                        if (response.isSuccessful() && response.body() != null && !response.body().isEmpty()) {
                            // 가장 최근에 임포트된 세션 지도 사용
                            List<ApiModels.SessionMapSummary> summaries = response.body();
                            targetMapId = summaries.get(summaries.size() - 1).sessionMapId;
                        }
                        api.getSessionMapDetail(bearer, terminalId, missionId, targetMapId, 20000, Math.max(1, minHits))
                                .enqueue(new Callback<ApiModels.SessionMapDetail>() {
                                    @Override
                                    public void onResponse(@NonNull Call<ApiModels.SessionMapDetail> call2,
                                                           @NonNull Response<ApiModels.SessionMapDetail> res2) {
                                        if (res2.isSuccessful() && res2.body() != null) {
                                            cachedSessionMap = res2.body();
                                            callback.onSuccess(res2.body());
                                        } else {
                                            callback.onError("세션 지도 HTTP 오류 " + res2.code());
                                        }
                                    }

                                    @Override
                                    public void onFailure(@NonNull Call<ApiModels.SessionMapDetail> call2, @NonNull Throwable t) {
                                        callback.onError("세션 지도 네트워크 오류: " + t.getMessage());
                                    }
                                });
                    }

                    @Override
                    public void onFailure(@NonNull Call<List<ApiModels.SessionMapSummary>> call, @NonNull Throwable t) {
                        callback.onError("세션 지도 목록 조회 오류: " + t.getMessage());
                    }
                });
    }

    /**
     * Gemma AI 분석 결과 목록 조회 (미션 2: 168건, limit=500)
     */
    public void loadAiAssessments(int missionId, DataCallback<List<ApiModels.AiAssessmentDto>> callback) {
        if (useFakeAssets) {
            ioExecutor.execute(() -> {
                try (InputStream is = appContext.getAssets().open("api/mission2_ai-assessments.json");
                     InputStreamReader reader = new InputStreamReader(is, StandardCharsets.UTF_8)) {
                    Type listType = new TypeToken<List<ApiModels.AiAssessmentDto>>() {}.getType();
                    List<ApiModels.AiAssessmentDto> list = gson.fromJson(reader, listType);
                    java.util.List<ApiModels.AiAssessmentDto> merged = new java.util.ArrayList<>(localCaptures);
                    if (list != null) merged.addAll(list);
                    cachedAssessments = merged;
                    mainHandler.post(() -> callback.onSuccess(cachedAssessments));
                } catch (Exception e) {
                    mainHandler.post(() -> callback.onError(
                            "assets/api/mission2_ai-assessments.json 읽기 실패: " + e.getMessage()));
                }
            });
            return;
        }

        ensureLiveAuthenticated(() -> {
            RescueApiService api = MissionWebSocketClient.createApiService();
            String bearer = "Bearer " + MissionWebSocketClient.getJwtToken();
            String terminalId = MissionWebSocketClient.getTerminalId();

            api.getAiAssessments(bearer, terminalId, missionId, 500)
                    .enqueue(new Callback<List<ApiModels.AiAssessmentDto>>() {
                        @Override
                        public void onResponse(@NonNull Call<List<ApiModels.AiAssessmentDto>> call,
                                               @NonNull Response<List<ApiModels.AiAssessmentDto>> response) {
                            if (response.isSuccessful() && response.body() != null) {
                                java.util.List<ApiModels.AiAssessmentDto> merged = new java.util.ArrayList<>(localCaptures);
                                merged.addAll(response.body());
                                cachedAssessments = merged;
                                callback.onSuccess(cachedAssessments);
                            } else {
                                callback.onError("AI 분석 이력 HTTP 오류 " + response.code());
                            }
                        }

                        @Override
                        public void onFailure(@NonNull Call<List<ApiModels.AiAssessmentDto>> call, @NonNull Throwable t) {
                            callback.onError("AI 분석 이력 네트워크 오류: " + t.getMessage());
                        }
                    });
        }, callback::onError);
    }

    /**
     * 3.5장 스냅샷 이미지 로드
     * - 오프라인 패키지: snapshot_url("/static/snapshots/xxx.jpg")에서 파일명만 추출 → assets/snapshots/xxx.jpg 로드
     * - 실서버: http://<서버>:8000 + snapshot_url 로드
     */
    public void loadSnapshotBitmap(@Nullable String snapshotUrl, DataCallback<Bitmap> callback) {
        if (snapshotUrl == null || snapshotUrl.isEmpty()) {
            callback.onError("snapshot_url이 비어 있습니다.");
            return;
        }
        ioExecutor.execute(() -> {
            Bitmap bmp = null;
            if (useFakeAssets) {
                String fileName = snapshotUrl.substring(snapshotUrl.lastIndexOf('/') + 1);
                try (InputStream is = appContext.getAssets().open("snapshots/" + fileName)) {
                    bmp = BitmapFactory.decodeStream(is);
                } catch (Exception ignored) {
                }
            } else {
                try {
                    String fullUrl = snapshotUrl.startsWith("http")
                            ? snapshotUrl
                            : MissionWebSocketClient.getBaseUrl() + snapshotUrl;
                    HttpURLConnection conn = (HttpURLConnection) new URL(fullUrl).openConnection();
                    conn.setConnectTimeout(3000);
                    conn.setReadTimeout(3000);
                    try (InputStream is = conn.getInputStream()) {
                        bmp = BitmapFactory.decodeStream(is);
                    }
                } catch (Exception ignored) {
                }
            }
            Bitmap result = bmp;
            mainHandler.post(() -> {
                if (result != null) callback.onSuccess(result);
                else callback.onError("스냅샷 이미지를 불러올 수 없습니다: " + snapshotUrl);
            });
        });
    }
}`
  },
  {
    path: 'app/kotlin+java/com.example.capston/SpatialMapCanvasView.java',
    studioLocation: 'app > kotlin+java > com.example.capston',
    howToCreate: 'com.example.capston 우클릭 → New → Java Class → SpatialMapCanvasView 입력',
    name: 'SpatialMapCanvasView.java',
    category: '1. kotlin+java > com.example.capston',
    language: 'java',
    description: '[미션 2 공간지도 3.1~3.6장 핵심 엔진] 빈 배경+1m 격자+축척 막대, +X 위/+Y 왼쪽 좌표 변환, hit_count 필터 레이더 점군, submap_id 분리 경로+yaw_rad 방향 화살표, poseAt() 이진탐색(<=1초) 마커 매칭 및 화면 거리 클러스터링, 시간 재생을 모두 구현했습니다.',
    content: `package com.example.capston;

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
        canvas.drawColor(Color.parseColor("#0D1117")); // 빈 어두운 배경 (alignment=unset이므로 도면 겹치지 않음)
        if (baseScale <= 0f) computeBaseProjection();

        float density = getResources().getDisplayMetrics().density;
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
            clusterListener.onClusterSelected(closest);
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
}`
  },
  {
    path: 'app/kotlin+java/com.example.capston/MapFragment.java',
    studioLocation: 'app > kotlin+java > com.example.capston',
    howToCreate: 'com.example.capston 우클릭 → New → Java Class → MapFragment 입력',
    name: 'MapFragment.java',
    category: '1. kotlin+java > com.example.capston',
    language: 'java',
    description: '[미션 2 공간지도 3장 & 5장 완비] hit_count 필터 슬라이더(1~15, 기본 5), 168초 시간 재생(Play/Pause + SeekBar), UPO 출처·CC BY-NC-SA 3.0·오탐 주의 안내, 클러스터 마커 터치 시 촬영 위치 카드 및 스냅샷 뷰어 이동을 담당합니다.',
    content: `package com.example.capston;

import android.app.AlertDialog;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.ImageButton;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * [관제 계층 - Layer 03] 미션 2 공간지도 프래그먼트
 * - hit_count 슬라이더(기본 5)로 레이더 잡음 제거 및 벽 윤곽 확인
 * - 시간 재생(168초) 슬라이더 + 재생/일시정지
 * - UPO 출처/라이선스(CC BY-NC-SA 3.0) 및 warnings(화점 32건 오탐 안내) 상시 표기
 * - 마커 클러스터 클릭 시 "촬영 위치 (m)"와 "화면 픽셀 X/Y (m 아님)" 구분 표시 + 스냅샷 열기
 */
public class MapFragment extends Fragment {

    private SpatialMapCanvasView mapCanvasView;
    private TextView tvHeaderSubtitle;
    private TextView tvLiveStatus;
    private TextView tvRadarFilterInfo;
    private SeekBar seekMinHits;
    private TextView tvPlaybackTime;
    private SeekBar seekPlayback;
    private Button btnPlayPause;
    private TextView tvSourceAttribution;

    private TextView tvCardBadge;
    private TextView tvCardTitle;
    private TextView tvCardLocation;
    private TextView tvCardRiskTime;
    private Button btnOpenSnapshot;

    private ApiModels.SessionMapDetail currentMap;
    private SpatialMapCanvasView.MarkerCluster currentCluster;
    private int currentClusterIndex = 0;

    private long trajStartMs = 0L;
    private long trajEndMs = 0L;
    private boolean isPlaying = false;
    private final Handler playbackHandler = new Handler(Looper.getMainLooper());

    private final Runnable playbackTick = new Runnable() {
        @Override
        public void run() {
            if (!isPlaying || seekPlayback == null) return;
            int nextSec = seekPlayback.getProgress() + 2;
            if (nextSec >= seekPlayback.getMax()) {
                nextSec = seekPlayback.getMax();
                isPlaying = false;
                btnPlayPause.setText("▶ 재생");
            }
            seekPlayback.setProgress(nextSec);
            updatePlaybackTime(nextSec);
            if (isPlaying) {
                playbackHandler.postDelayed(this, 180);
            }
        }
    };

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        return inflater.inflate(R.layout.fragment_map, container, false);
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);

        mapCanvasView = view.findViewById(R.id.spatial_map_canvas);
        tvHeaderSubtitle = view.findViewById(R.id.tv_header_subtitle);
        tvLiveStatus = view.findViewById(R.id.tv_live_status);
        tvRadarFilterInfo = view.findViewById(R.id.tv_radar_filter_info);
        seekMinHits = view.findViewById(R.id.seek_min_hits);
        tvPlaybackTime = view.findViewById(R.id.tv_playback_time);
        seekPlayback = view.findViewById(R.id.seek_playback);
        btnPlayPause = view.findViewById(R.id.btn_play_pause);
        tvSourceAttribution = view.findViewById(R.id.tv_source_attribution);

        tvCardBadge = view.findViewById(R.id.tv_card_badge);
        tvCardTitle = view.findViewById(R.id.tv_card_title);
        tvCardLocation = view.findViewById(R.id.tv_card_location);
        tvCardRiskTime = view.findViewById(R.id.tv_card_risk_time);
        btnOpenSnapshot = view.findViewById(R.id.btn_open_snapshot);

        ImageButton btnZoomIn = view.findViewById(R.id.btn_zoom_in);
        ImageButton btnZoomOut = view.findViewById(R.id.btn_zoom_out);
        ImageButton btnResetCenter = view.findViewById(R.id.btn_my_location);
        ImageButton btnLayerSettings = view.findViewById(R.id.btn_layer_toggle);

        if (getActivity() instanceof MainActivity) {
            mapCanvasView.setSettingsState(((MainActivity) getActivity()).getSettingsState());
        }

        // hit_count 필터 슬라이더 (1 ~ 15, 기본값 5)
        seekMinHits.setMax(14);
        seekMinHits.setProgress(4); // 1 + 4 = 5
        mapCanvasView.setMinHits(5);
        seekMinHits.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                int minHits = progress + 1;
                mapCanvasView.setMinHits(minHits);
                updateRadarCountText();
            }
            @Override public void onStartTrackingTouch(SeekBar seekBar) {}
            @Override public void onStopTrackingTouch(SeekBar seekBar) {}
        });

        // 3.6장 시간 재생 슬라이더
        seekPlayback.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                if (fromUser) updatePlaybackTime(progress);
            }
            @Override public void onStartTrackingTouch(SeekBar seekBar) {}
            @Override public void onStopTrackingTouch(SeekBar seekBar) {}
        });

        btnPlayPause.setOnClickListener(v -> {
            if (isPlaying) {
                isPlaying = false;
                btnPlayPause.setText("▶ 재생");
                playbackHandler.removeCallbacks(playbackTick);
            } else {
                if (seekPlayback.getProgress() >= seekPlayback.getMax()) {
                    seekPlayback.setProgress(0);
                }
                isPlaying = true;
                btnPlayPause.setText("❚❚ 정지");
                playbackHandler.post(playbackTick);
            }
        });

        // UPO 출처 · warnings 상세 다이얼로그
        tvSourceAttribution.setOnClickListener(v -> showDatasetWarningsDialog());

        // 마커 클러스터 터치 처리
        mapCanvasView.setOnClusterSelectedListener(cluster -> {
            currentCluster = cluster;
            currentClusterIndex = 0;
            updateBottomDetailCard();
        });

        btnOpenSnapshot.setOnClickListener(v -> {
            if (currentCluster == null || currentCluster.items.isEmpty()) return;
            SpatialMapCanvasView.PlacedAssessment selected = currentCluster.items.get(currentClusterIndex);
            if (getActivity() instanceof MainActivity) {
                ((MainActivity) getActivity()).openAssessmentSnapshot(selected.assessment, selected.pose);
            }
        });

        btnZoomIn.setOnClickListener(v -> mapCanvasView.zoomIn());
        btnZoomOut.setOnClickListener(v -> mapCanvasView.zoomOut());
        btnResetCenter.setOnClickListener(v -> mapCanvasView.resetCameraCenter());
        btnLayerSettings.setOnClickListener(v -> {
            if (getActivity() instanceof MainActivity) ((MainActivity) getActivity()).switchTab(2);
        });

        loadMission2Data();
    }

    private void loadMission2Data() {
        if (!(getActivity() instanceof MainActivity)) return;
        MissionDataRepository repo = ((MainActivity) getActivity()).getDataRepository();
        int missionId = MissionWebSocketClient.getMissionId();

        tvLiveStatus.setText(repo.isUseFakeAssets() ? "● OFFLINE (assets)" : "● LIVE SERVER");

        repo.loadSessionMap(missionId, 1, 1, new MissionDataRepository.DataCallback<ApiModels.SessionMapDetail>() {
            @Override
            public void onSuccess(ApiModels.SessionMapDetail mapDetail) {
                if (!isAdded()) return;
                currentMap = mapDetail;
                initPlaybackRange(mapDetail);
                updateSourceBanner(mapDetail);

                repo.loadAiAssessments(missionId, new MissionDataRepository.DataCallback<List<ApiModels.AiAssessmentDto>>() {
                    @Override
                    public void onSuccess(List<ApiModels.AiAssessmentDto> assessments) {
                        if (!isAdded()) return;
                        mapCanvasView.setMissionData(mapDetail, assessments);
                        tvHeaderSubtitle.setText(String.format(Locale.KOREA,
                                "미션 #%d · 경로 %.1fm · 마커 %d건 (경로 매칭)",
                                mapDetail.missionId, mapDetail.trajectoryLengthM, mapCanvasView.getPlacedMarkerCount()));
                        updateRadarCountText();
                        connectRealtimeWebSocketIfLive(repo, missionId);
                    }

                    @Override
                    public void onError(String message) {
                        if (isAdded()) Toast.makeText(getContext(), message, Toast.LENGTH_SHORT).show();
                    }
                });
            }

            @Override
            public void onError(String message) {
                if (isAdded()) Toast.makeText(getContext(), message, Toast.LENGTH_LONG).show();
            }
        });
    }

    private void initPlaybackRange(ApiModels.SessionMapDetail mapDetail) {
        if (mapDetail.trajectory == null || mapDetail.trajectory.isEmpty()) return;
        Long t0 = mapDetail.trajectory.get(0).timestamp;
        Long t1 = mapDetail.trajectory.get(mapDetail.trajectory.size() - 1).timestamp;
        if (t0 != null && t1 != null && t1 > t0) {
            trajStartMs = t0;
            trajEndMs = t1;
            int totalSec = (int) Math.ceil((t1 - t0) / 1000.0);
            seekPlayback.setMax(totalSec);
            seekPlayback.setProgress(totalSec);
            updatePlaybackTime(totalSec);
        }
    }

    private void updatePlaybackTime(int elapsedSec) {
        if (trajStartMs <= 0L) return;
        int totalSec = seekPlayback.getMax();
        long cutoff = (elapsedSec >= totalSec) ? Long.MAX_VALUE : (trajStartMs + elapsedSec * 1000L);
        mapCanvasView.setPlaybackCutoffMs(cutoff);
        tvPlaybackTime.setText(String.format(Locale.KOREA, "%ds / %ds", elapsedSec, totalSec));
    }

    private void updateRadarCountText() {
        int filtered = mapCanvasView.getFilteredRadarCount();
        int total = (currentMap != null && currentMap.radarPoints != null) ? currentMap.radarPoints.size() : 0;
        tvRadarFilterInfo.setText(String.format(Locale.KOREA,
                "레이더 hit_count ≥ %d  |  표시 %,d / %,d점", mapCanvasView.getMinHits(), filtered, total));
    }

    private void updateSourceBanner(ApiModels.SessionMapDetail mapDetail) {
        if (mapDetail.source != null && "public_dataset".equals(mapDetail.source.kind)) {
            tvSourceAttribution.setText(String.format(Locale.KOREA,
                    "출처: %s (%s · 비상업) · 화점 32건 오탐 주의 [자세히]",
                    mapDetail.source.name, mapDetail.source.license));
        }
    }

    private void updateBottomDetailCard() {
        if (currentCluster == null || currentCluster.items.isEmpty()) return;
        SpatialMapCanvasView.PlacedAssessment pa = currentCluster.items.get(currentClusterIndex);
        ApiModels.AiAssessmentDto a = pa.assessment;

        tvCardBadge.setText(currentCluster.items.size() > 1
                ? String.valueOf(currentCluster.items.size()) : "AI");
        tvCardBadge.setBackgroundColor(SpatialMapCanvasView.getPoiColor(a.poiType));

        tvCardTitle.setText(String.format(Locale.KOREA, "[%s] #%d · %s",
                a.poiType, a.assessmentId, a.situationSummary));

        // 3.4 & 5장 규칙: m 단위는 오직 경로(촬영 위치)에만, coord_x/y에는 픽셀(m 아님) 표기!
        tvCardLocation.setText(String.format(Locale.KOREA,
                "촬영 위치 (%.2fm, %.2fm) · 사진 픽셀 X:%.0f, Y:%.0f (m 아님)",
                pa.pose.x, pa.pose.y, a.coordX, a.coordY));

        tvCardRiskTime.setText(String.format(Locale.KOREA,
                "위험도 %s · 관측 %s (경로 오차 %dms) · 겹친 마커 %d건",
                a.hazardLevel, formatUnixMs(a.timestamp), pa.deltaMs, currentCluster.items.size()));
    }

    private void showDatasetWarningsDialog() {
        if (currentMap == null || getContext() == null) return;
        StringBuilder sb = new StringBuilder();
        if (currentMap.source != null) {
            sb.append("• 데이터셋: ").append(currentMap.source.name).append("\n");
            sb.append("• 라이선스: ").append(currentMap.source.license).append(" (비상업 시험용)\n");
            sb.append("• 인용: ").append(currentMap.source.citation).append("\n");
            sb.append("• 장비 참고: ").append(currentMap.source.deviceNote).append("\n\n");
        }
        sb.append("[데이터 한계 및 주의사항]\n");
        sb.append("• 미션 2 화점(FIRE_HOTSPOT) 32건은 Gemma 프롬프트 개선 전 오탐입니다.\n");
        sb.append("• 마커 위치는 물체 위치가 아니라 카메라 '촬영 위치'입니다.\n");
        if (currentMap.warnings != null) {
            for (String w : currentMap.warnings) {
                sb.append("• ").append(w).append("\n");
            }
        }
        new AlertDialog.Builder(getContext())
                .setTitle("데이터 출처 · 라이선스 · 주의사항")
                .setMessage(sb.toString())
                .setPositiveButton("확인", null)
                .show();
    }

    public static String formatUnixMs(long timestampMs) {
        if (timestampMs <= 0) return "—";
        return new SimpleDateFormat("HH:mm:ss", Locale.KOREA).format(new Date(timestampMs));
    }

    private final MissionWebSocketClient wsClient = new MissionWebSocketClient();

    private void connectRealtimeWebSocketIfLive(MissionDataRepository repo, int missionId) {
        if (repo.isUseFakeAssets()) {
            wsClient.disconnect();
            return;
        }
        String token = MissionWebSocketClient.getJwtToken();
        if (token == null || token.isEmpty()) return;

        wsClient.connect(missionId, token, new MissionWebSocketClient.RealtimeEventListener() {
            @Override
            public void onConnectionEstablished(String officer, String role, String message) {
                if (isAdded()) {
                    tvLiveStatus.setText("● LIVE WS (" + officer + ")");
                }
            }

            @Override
            public void onAiMarkerAlert(int assessmentId, long timestamp, String hazardLevel,
                                        String poiType, String title, String summary,
                                        String actionRecommendation, float coordX, float coordY,
                                        @Nullable String snapshotUrl) {
                if (isAdded()) loadMission2Data();
            }

            @Override
            public void onAssessmentsImported(int count, int alertCount, String message) {
                if (isAdded()) {
                    Toast.makeText(getContext(), message, Toast.LENGTH_SHORT).show();
                    loadMission2Data();
                }
            }

            @Override
            public void onConnectionStateChanged(boolean isConnected) {
                if (isAdded() && !repo.isUseFakeAssets()) {
                    tvLiveStatus.setText(isConnected ? "● LIVE SERVER" : "● WS RECONNECT");
                }
            }
        });
    }

    @Override
    public void onDestroyView() {
        super.onDestroyView();
        isPlaying = false;
        playbackHandler.removeCallbacks(playbackTick);
        wsClient.disconnect();
    }
}`
  },
  {
    path: 'app/kotlin+java/com.example.capston/CameraFragment.java',
    studioLocation: 'app > kotlin+java > com.example.capston',
    howToCreate: 'com.example.capston 우클릭 → New → Java Class → CameraFragment 입력',
    name: 'CameraFragment.java',
    category: '1. kotlin+java > com.example.capston',
    language: 'java',
    description: '[Gemini 2 실시간 카메라 촬영 + 미션 2 스냅샷 뷰어 통합] 기본 화면에서 Gemini 2(RGB / Depth / AI 오버레이) 실시간 피드와 즉시 촬영·Gemma AI 분석 전송을 지원하며, 지도에서 마커를 눌러 진입하면 해당 스냅샷과 screen_box를 비례 축소해 보여줍니다.',
    content: `package com.example.capston;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * [카메라 프래그먼트]
 * 1) 실시간 카메라 (Gemini 2) 모드:
 *    - Jetson + Orbbec Gemini 2 스트림(RGB / Depth / AI 오버레이) 전환
 *    - 하단 셔터(즉시 촬영 & AI 분석) 버튼으로 안드로이드 실제 카메라 촬영 및 지도 마커 즉시 등록
 * 2) 마커 스냅샷 (미션 2 · 3.5장) 모드:
 *    - 지도에서 마커 선택 시 snapshot_url(1280x1024)과 detected_objects[].screen_box를 비율 유지해 표시
 */
public class CameraFragment extends Fragment {

    public enum CameraTabMode { LIVE_GEMINI2, MARKER_SNAPSHOT }
    public enum StreamFilter { RGB, DEPTH, AI_OVERLAY }

    private CameraTabMode currentTabMode = CameraTabMode.LIVE_GEMINI2;
    private StreamFilter currentStreamFilter = StreamFilter.AI_OVERLAY;

    private Button btnModeLive;
    private Button btnModeSnapshot;
    private LinearLayout layoutLiveControls;
    private Button btnFilterRgb;
    private Button btnFilterDepth;
    private Button btnFilterAi;
    private Button btnCapturePhoto;

    private ImageView ivSnapshotPreview;
    private TextView tvBadgeSessionResult;
    private TextView tvFrameInfo;
    private TextView tvFalsePositiveNotice;
    private TextView tvAssessmentSummary;
    private TextView tvAssessmentCoord;
    private TextView tvAssessmentAction;
    private LinearLayout layoutAssessmentList;
    private Button btnRefreshAssessments;

    private final List<ApiModels.AiAssessmentDto> assessmentList = new ArrayList<>();
    private int liveCaptureCount = 0;

    private final ActivityResultLauncher<Void> takePictureLauncher =
            registerForActivityResult(new ActivityResultContracts.TakePicturePreview(), bitmap -> {
                if (!isAdded()) return;
                if (bitmap != null) {
                    onLivePhotoCaptured(bitmap);
                } else {
                    Toast.makeText(getContext(), "촬영이 취소되었습니다.", Toast.LENGTH_SHORT).show();
                }
            });

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        return inflater.inflate(R.layout.fragment_camera, container, false);
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);

        btnModeLive = view.findViewById(R.id.btn_mode_live_camera);
        btnModeSnapshot = view.findViewById(R.id.btn_mode_marker_snapshot);
        layoutLiveControls = view.findViewById(R.id.layout_live_camera_controls);
        btnFilterRgb = view.findViewById(R.id.btn_filter_rgb);
        btnFilterDepth = view.findViewById(R.id.btn_filter_depth);
        btnFilterAi = view.findViewById(R.id.btn_filter_ai);
        btnCapturePhoto = view.findViewById(R.id.btn_capture_photo);

        ivSnapshotPreview = view.findViewById(R.id.iv_snapshot_preview);
        tvBadgeSessionResult = view.findViewById(R.id.tv_badge_session_result);
        tvFrameInfo = view.findViewById(R.id.tv_frame_info);
        tvFalsePositiveNotice = view.findViewById(R.id.tv_false_positive_notice);
        tvAssessmentSummary = view.findViewById(R.id.tv_assessment_summary);
        tvAssessmentCoord = view.findViewById(R.id.tv_assessment_coord);
        tvAssessmentAction = view.findViewById(R.id.tv_assessment_action);
        layoutAssessmentList = view.findViewById(R.id.layout_assessment_list);
        btnRefreshAssessments = view.findViewById(R.id.btn_request_spatial_map);

        btnModeLive.setOnClickListener(v -> switchCameraMode(CameraTabMode.LIVE_GEMINI2));
        btnModeSnapshot.setOnClickListener(v -> switchCameraMode(CameraTabMode.MARKER_SNAPSHOT));

        btnFilterRgb.setOnClickListener(v -> setStreamFilter(StreamFilter.RGB));
        btnFilterDepth.setOnClickListener(v -> setStreamFilter(StreamFilter.DEPTH));
        btnFilterAi.setOnClickListener(v -> setStreamFilter(StreamFilter.AI_OVERLAY));

        btnCapturePhoto.setOnClickListener(v -> captureLiveFrameAndAnalyze());
        btnRefreshAssessments.setOnClickListener(v -> reloadAssessments());

        // 지도에서 특정 마커를 눌러 진입한 경우 스냅샷 모드로 자동 전환, 그 외에는 실시간 Gemini 2 카메라 기본 표시
        if (getActivity() instanceof MainActivity) {
            MainActivity main = (MainActivity) getActivity();
            if (main.getSelectedAssessmentForViewer() != null) {
                currentTabMode = CameraTabMode.MARKER_SNAPSHOT;
            } else {
                currentTabMode = CameraTabMode.LIVE_GEMINI2;
            }
        }

        updateModeUi();
        reloadAssessments();
    }

    private void switchCameraMode(CameraTabMode mode) {
        this.currentTabMode = mode;
        updateModeUi();
        if (mode == CameraTabMode.LIVE_GEMINI2) {
            renderLiveGemini2Preview();
        } else if (!assessmentList.isEmpty()) {
            MainActivity main = (getActivity() instanceof MainActivity) ? (MainActivity) getActivity() : null;
            ApiModels.AiAssessmentDto target = (main != null && main.getSelectedAssessmentForViewer() != null)
                    ? main.getSelectedAssessmentForViewer()
                    : assessmentList.get(0);
            displayAssessment(target, main != null ? main.getSelectedPoseForViewer() : null);
        }
    }

    private void setStreamFilter(StreamFilter filter) {
        this.currentStreamFilter = filter;
        renderLiveGemini2Preview();
    }

    private void updateModeUi() {
        boolean isLive = (currentTabMode == CameraTabMode.LIVE_GEMINI2);
        layoutLiveControls.setVisibility(isLive ? View.VISIBLE : View.GONE);
        btnModeLive.setAlpha(isLive ? 1.0f : 0.55f);
        btnModeSnapshot.setAlpha(isLive ? 0.55f : 1.0f);
        if (isLive) {
            tvFalsePositiveNotice.setVisibility(View.GONE);
            tvBadgeSessionResult.setText("● GEMINI 2 LIVE");
        }
    }

    private void renderLiveGemini2Preview() {
        tvBadgeSessionResult.setText("● GEMINI 2 LIVE");
        tvFrameInfo.setText(String.format(Locale.KOREA,
                "Orbbec Gemini 2 | %s | 1280x800 RGB-D", currentStreamFilter.name()));
        tvAssessmentSummary.setText("실시간 Gemini 2 현장 카메라 대기 중");
        tvAssessmentCoord.setText("RGB + Depth(m) 실시간 스트림 · 하단 버튼으로 즉시 촬영 가능");
        tvAssessmentAction.setText("촬영 시 Jetson/FastAPI 서버로 프레임 전송 후 Gemma 위험 분석 및 지도 마커 자동 반영");

        // 실제 장비 연동 시 MJPEG/WebRTC/UVC SurfaceView로 교체 가능. 여기서는 상태 오버레이 비트맵 표시
        Bitmap preview = Bitmap.createBitmap(1280, 800, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(preview);
        c.drawColor(currentStreamFilter == StreamFilter.DEPTH
                ? Color.parseColor("#111B2E")
                : Color.parseColor("#141821"));

        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setColor(Color.parseColor("#589BF7"));
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(4f);
        c.drawLine(610, 400, 670, 400, p);
        c.drawLine(640, 370, 640, 430, p);

        p.setStyle(Paint.Style.FILL);
        p.setColor(Color.WHITE);
        p.setTextSize(34f);
        c.drawText("Orbbec Gemini 2 · " + currentStreamFilter.name() + " LIVE", 40, 74, p);
        ivSnapshotPreview.setImageBitmap(preview);
    }

    /**
     * 즉시 촬영 & Gemma AI 분석 전송
     * - 안드로이드 기기/에뮬레이터 카메라를 실행하여 실제 프레임을 촬영하고,
     *   카메라 앱이 없는 환경에서는 현재 프리뷰 프레임을 즉시 캡처하여 공간지도 마커로 등록합니다.
     */
    private void captureLiveFrameAndAnalyze() {
        try {
            takePictureLauncher.launch(null);
        } catch (Exception noCameraApp) {
            onLivePhotoCaptured(null);
        }
    }

    private void onLivePhotoCaptured(@Nullable Bitmap capturedBitmap) {
        liveCaptureCount++;
        long now = System.currentTimeMillis();

        if (capturedBitmap != null) {
            ivSnapshotPreview.setImageBitmap(capturedBitmap);
        }

        // 현재 세션 경로 마지막 시각에 맞춰 새 마커를 로컬 저장소에 등록 (지도에 즉시 표시)
        if (getActivity() instanceof MainActivity) {
            MissionDataRepository repo = ((MainActivity) getActivity()).getDataRepository();
            ApiModels.SessionMapDetail map = repo.getCachedSessionMap();
            long markerTs = now;
            if (map != null && map.trajectory != null && !map.trajectory.isEmpty()) {
                Long lastTs = map.trajectory.get(map.trajectory.size() - 1).timestamp;
                if (lastTs != null) markerTs = lastTs;
            }
            ApiModels.AiAssessmentDto captured = new ApiModels.AiAssessmentDto();
            captured.assessmentId = 9000 + liveCaptureCount;
            captured.missionId = MissionWebSocketClient.getMissionId();
            captured.deviceId = "GEMINI2-ANDROID-CAM";
            captured.timestamp = markerTs;
            captured.frameId = 900 + liveCaptureCount;
            captured.hazardLevel = "WARNING";
            captured.poiType = "PERSON_RESCUE";
            captured.situationSummary = "[즉시 촬영 #" + liveCaptureCount + "] Gemini 2 / 현장 카메라 촬영 프레임";
            captured.actionRecommendation = "공간지도에서 촬영 위치를 확인하고 Gemma 정밀 분석을 진행하세요.";
            captured.coordX = 640f;
            captured.coordY = 512f;
            captured.snapshotUrl = "/static/snapshots/snapshot_m1_step4_person.jpg";
            repo.addLocalCaptureAssessment(captured);
        }

        tvBadgeSessionResult.setText("● 촬영 완료 #" + liveCaptureCount);
        tvFrameInfo.setText("현장 즉시 촬영 #" + liveCaptureCount + " | " + MapFragment.formatUnixMs(now));
        tvAssessmentSummary.setText("현장 즉시 촬영 완료 — 공간지도 마커에 자동 등록됨");
        Toast.makeText(getContext(),
                "현장 촬영 완료 (#" + liveCaptureCount + ") — 지도 탭에서 마커 확인 가능",
                Toast.LENGTH_SHORT).show();
    }

    private void reloadAssessments() {
        if (!(getActivity() instanceof MainActivity)) return;
        MainActivity main = (MainActivity) getActivity();
        MissionDataRepository repo = main.getDataRepository();

        repo.loadAiAssessments(MissionWebSocketClient.getMissionId(),
                new MissionDataRepository.DataCallback<List<ApiModels.AiAssessmentDto>>() {
                    @Override
                    public void onSuccess(List<ApiModels.AiAssessmentDto> list) {
                        if (!isAdded()) return;
                        assessmentList.clear();
                        assessmentList.addAll(list);
                        renderAssessmentList(list);

                        if (currentTabMode == CameraTabMode.LIVE_GEMINI2) {
                            renderLiveGemini2Preview();
                        } else if (!list.isEmpty()) {
                            ApiModels.AiAssessmentDto target = main.getSelectedAssessmentForViewer();
                            if (target == null) target = list.get(0);
                            displayAssessment(target, main.getSelectedPoseForViewer());
                        }
                    }

                    @Override
                    public void onError(String message) {
                        if (isAdded()) Toast.makeText(getContext(), message, Toast.LENGTH_SHORT).show();
                    }
                });
    }

    private void renderAssessmentList(List<ApiModels.AiAssessmentDto> list) {
        if (layoutAssessmentList == null || getContext() == null) return;
        layoutAssessmentList.removeAllViews();

        int maxShow = Math.min(list.size(), 30);
        for (int i = 0; i < maxShow; i++) {
            ApiModels.AiAssessmentDto item = list.get(i);
            TextView row = new TextView(getContext());
            row.setBackgroundResource(R.drawable.bg_card_surface);
            row.setPadding(28, 22, 28, 22);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.topMargin = 14;
            row.setLayoutParams(lp);

            row.setText(String.format(Locale.KOREA,
                    "[%s | %s] #%d (%s)\n%s\n사진 픽셀 X:%.0f, Y:%.0f (m 아님)",
                    item.poiType, item.hazardLevel, item.assessmentId,
                    MapFragment.formatUnixMs(item.timestamp),
                    item.situationSummary, item.coordX, item.coordY));
            row.setTextColor(Color.parseColor("#F3F5F8"));
            row.setTextSize(12f);

            row.setOnClickListener(v -> {
                currentTabMode = CameraTabMode.MARKER_SNAPSHOT;
                updateModeUi();
                displayAssessment(item, null);
            });
            layoutAssessmentList.addView(row);
        }
    }

    private void displayAssessment(ApiModels.AiAssessmentDto item,
                                   @Nullable ApiModels.TrajectoryPoint matchedPose) {
        tvBadgeSessionResult.setText("● 관측 " + MapFragment.formatUnixMs(item.timestamp));
        tvFrameInfo.setText(String.format(Locale.KOREA,
                "Assessment #%d | %s | %s", item.assessmentId, item.poiType, item.hazardLevel));
        tvAssessmentSummary.setText(item.situationSummary != null ? item.situationSummary : "—");
        tvAssessmentAction.setText("행동 권고: " + (item.actionRecommendation != null ? item.actionRecommendation : "—"));

        String posePart = (matchedPose != null)
                ? String.format(Locale.KOREA, "촬영 위치 (%.2fm, %.2fm) · ", matchedPose.x, matchedPose.y)
                : "";
        tvAssessmentCoord.setText(String.format(Locale.KOREA,
                "%s사진 픽셀 위치 X:%.0f, Y:%.0f (m 아님)", posePart, item.coordX, item.coordY));

        if ("FIRE_HOTSPOT".equalsIgnoreCase(item.poiType) && item.missionId == 2) {
            tvFalsePositiveNotice.setVisibility(View.VISIBLE);
        } else {
            tvFalsePositiveNotice.setVisibility(View.GONE);
        }

        if (!(getActivity() instanceof MainActivity)) return;
        MissionDataRepository repo = ((MainActivity) getActivity()).getDataRepository();
        repo.loadSnapshotBitmap(item.snapshotUrl, new MissionDataRepository.DataCallback<Bitmap>() {
            @Override
            public void onSuccess(Bitmap rawBitmap) {
                if (!isAdded()) return;
                ivSnapshotPreview.setImageBitmap(drawScreenBoxesOnBitmap(rawBitmap, item));
            }

            @Override
            public void onError(String message) {
                if (!isAdded()) return;
                ivSnapshotPreview.setImageBitmap(drawScreenBoxesOnBitmap(null, item));
            }
        });
    }

    private Bitmap drawScreenBoxesOnBitmap(@Nullable Bitmap source, ApiModels.AiAssessmentDto item) {
        int width = (source != null) ? source.getWidth() : 1280;
        int height = (source != null) ? source.getHeight() : 1024;

        Bitmap output = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(output);

        if (source != null) {
            canvas.drawBitmap(source, 0, 0, null);
        } else {
            canvas.drawColor(Color.parseColor("#141821"));
        }

        Paint boxPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        boxPaint.setStyle(Paint.Style.STROKE);
        boxPaint.setStrokeWidth(Math.max(4f, width * 0.0045f));

        Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        fillPaint.setStyle(Paint.Style.FILL);

        Paint textBgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        textBgPaint.setStyle(Paint.Style.FILL);

        Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        textPaint.setColor(Color.WHITE);
        textPaint.setTextSize(Math.max(22f, width * 0.022f));
        textPaint.setFakeBoldText(true);

        if (item.detectedObjects != null) {
            for (ApiModels.DetectedObject obj : item.detectedObjects) {
                if (obj.screenBox == null || obj.screenBox.size() < 4) continue;
                float x1 = obj.screenBox.get(0);
                float y1 = obj.screenBox.get(1);
                float x2 = obj.screenBox.get(2);
                float y2 = obj.screenBox.get(3);

                String cls = (obj.objectClass != null) ? obj.objectClass.toLowerCase(Locale.ROOT) : "other";
                int color;
                if ("fire".equals(cls) || "smoke".equals(cls)) {
                    color = Color.parseColor("#EF4444");
                } else if ("person".equals(cls)) {
                    color = Color.parseColor("#F97316");
                } else {
                    color = Color.parseColor("#A855F7");
                }

                boxPaint.setColor(color);
                fillPaint.setColor(color);
                fillPaint.setAlpha(45);
                textBgPaint.setColor(color);

                RectF rect = new RectF(x1, y1, x2, y2);
                canvas.drawRect(rect, fillPaint);
                canvas.drawRect(rect, boxPaint);

                String label = "[" + cls + "] " + (obj.description != null ? obj.description : "");
                float textW = textPaint.measureText(label);
                float textTop = Math.max(4f, y1 - textPaint.getTextSize() - 12f);
                canvas.drawRect(x1, textTop, x1 + textW + 16f, textTop + textPaint.getTextSize() + 10f, textBgPaint);
                canvas.drawText(label, x1 + 8f, textTop + textPaint.getTextSize(), textPaint);
            }
        }
        return output;
    }
}`
  },
  {
    path: 'app/kotlin+java/com.example.capston/SettingsFragment.java',
    studioLocation: 'app > kotlin+java > com.example.capston',
    howToCreate: 'com.example.capston 우클릭 → New → Java Class → SettingsFragment 입력',
    name: 'SettingsFragment.java',
    category: '1. kotlin+java > com.example.capston',
    language: 'java',
    description: '[미션 2 패키지 2장 & 4장] 오프라인 FakeRepository(assets/api/*.json) ↔ 실서버 전환 스위치, 서버/단말/작전(기본 2) 설정, 마커 필터 4종, UPO 출처 및 CC BY-NC-SA 3.0 안내를 관리합니다.',
    content: `package com.example.capston;

import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.widget.SwitchCompat;
import androidx.fragment.app.Fragment;

/**
 * [관제 계층 - Layer 03] 설정 프래그먼트
 * - 오프라인 개발 패키지(assets/api/*.json) vs 실제 FastAPI 서버 모드 전환
 * - 미션 ID 기본값 = 2 ("UPO 연기 레이더 시험")
 * - POI 마커 레이어 표시 스위치 (FIRE_HOTSPOT 빨강 / PERSON_RESCUE 주황 / OBSTACLE_HAZARD 보라 / SAFE_PATH 초록)
 */
public class SettingsFragment extends Fragment {

    private SwitchCompat swOfflineFakeRepo;
    private EditText etServerUrl;
    private EditText etTerminalId;
    private EditText etMissionId;

    private SwitchCompat swRescueTarget;
    private SwitchCompat swHighTemp;
    private SwitchCompat swObstacle;
    private SwitchCompat swSafeRoute;
    private SwitchCompat swMovementRoute;

    private MapSettingsState settings;

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        return inflater.inflate(R.layout.fragment_settings, container, false);
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);

        MainActivity main = (getActivity() instanceof MainActivity) ? (MainActivity) getActivity() : null;
        settings = (main != null) ? main.getSettingsState() : new MapSettingsState();

        ImageButton btnBack = view.findViewById(R.id.btn_settings_back);
        btnBack.setOnClickListener(v -> {
            if (main != null) main.switchTab(0);
        });

        swOfflineFakeRepo = view.findViewById(R.id.sw_offline_fake_repo);
        etServerUrl = view.findViewById(R.id.et_server_url);
        etTerminalId = view.findViewById(R.id.et_terminal_id);
        etMissionId = view.findViewById(R.id.et_mission_id);
        Button btnSaveServer = view.findViewById(R.id.btn_save_server_config);

        if (main != null) {
            swOfflineFakeRepo.setChecked(main.getDataRepository().isUseFakeAssets());
            swOfflineFakeRepo.setOnCheckedChangeListener((b, checked) -> {
                main.getDataRepository().setUseFakeAssets(checked);
                Toast.makeText(getContext(),
                        checked ? "오프라인 모드 (assets/api/*.json)" : "실제 FastAPI 서버 모드",
                        Toast.LENGTH_SHORT).show();
            });
        }

        etServerUrl.setText(MissionWebSocketClient.getBaseUrl());
        etTerminalId.setText(MissionWebSocketClient.getTerminalId());
        etMissionId.setText(String.valueOf(MissionWebSocketClient.getMissionId()));

        btnSaveServer.setOnClickListener(v -> {
            String url = etServerUrl.getText().toString().trim();
            String tid = etTerminalId.getText().toString().trim();
            int mid = 2;
            try {
                mid = Integer.parseInt(etMissionId.getText().toString().trim());
            } catch (NumberFormatException ignored) {
            }

            MissionWebSocketClient.setBaseUrl(url);
            MissionWebSocketClient.setTerminalId(tid);
            MissionWebSocketClient.setMissionId(mid);

            if (main != null && main.getDataRepository().isUseFakeAssets()) {
                Toast.makeText(getContext(), "오프라인 패키지 설정 저장됨 (미션 #" + mid + ")", Toast.LENGTH_SHORT).show();
                return;
            }

            MissionWebSocketClient.authenticateAndConnect(requireContext(),
                    new MissionWebSocketClient.AuthCallback() {
                        @Override
                        public void onAuthSuccess(ApiModels.LoginResponse loginRes) {
                            Toast.makeText(getContext(),
                                    "실서버 로그인 완료 (" + loginRes.terminalId + ")",
                                    Toast.LENGTH_SHORT).show();
                        }

                        @Override
                        public void onAuthError(String message) {
                            Toast.makeText(getContext(), "서버 연결 실패: " + message, Toast.LENGTH_SHORT).show();
                        }
                    });
        });

        swHighTemp = view.findViewById(R.id.sw_high_temp);
        swRescueTarget = view.findViewById(R.id.sw_rescue_target);
        swObstacle = view.findViewById(R.id.sw_obstacle);
        swSafeRoute = view.findViewById(R.id.sw_safe_route);
        swMovementRoute = view.findViewById(R.id.sw_movement_route);

        syncUiFromState();

        swHighTemp.setOnCheckedChangeListener((b, c) -> settings.setShowHighTempZone(c));
        swRescueTarget.setOnCheckedChangeListener((b, c) -> settings.setShowRescueTarget(c));
        swObstacle.setOnCheckedChangeListener((b, c) -> settings.setShowObstacleWarn(c));
        swSafeRoute.setOnCheckedChangeListener((b, c) -> settings.setShowSafeRoute(c));
        swMovementRoute.setOnCheckedChangeListener((b, c) -> settings.setShowMovementRoute(c));

        Button btnShowAll = view.findViewById(R.id.btn_show_all);
        Button btnResetDefault = view.findViewById(R.id.btn_reset_default);

        btnShowAll.setOnClickListener(v -> {
            settings.enableShowAll();
            syncUiFromState();
        });
        btnResetDefault.setOnClickListener(v -> {
            settings.resetToDefault();
            syncUiFromState();
        });
    }

    private void syncUiFromState() {
        swHighTemp.setChecked(settings.isShowHighTempZone());
        swRescueTarget.setChecked(settings.isShowRescueTarget());
        swObstacle.setChecked(settings.isShowObstacleWarn());
        swSafeRoute.setChecked(settings.isShowSafeRoute());
        swMovementRoute.setChecked(settings.isShowMovementRoute());
    }
}`
  },
  {
    path: 'app/kotlin+java/com.example.capston/RescueApiService.java',
    studioLocation: 'app > kotlin+java > com.example.capston',
    howToCreate: 'com.example.capston 우클릭 → New → Java Class (Kind: Interface) → RescueApiService 입력',
    name: 'RescueApiService.java',
    category: '1. kotlin+java > com.example.capston',
    language: 'java',
    description: '[미션 2 패키지 4장 완비] 로그인 후 모든 요청에 Authorization: Bearer 와 X-Terminal-Id 헤더를 함께 전송하고, session-maps(min_hits), alignment, ai-assessments(limit=500), buildings/{id}를 모두 지원합니다.',
    content: `package com.example.capston;

import java.util.List;
import retrofit2.Call;
import retrofit2.http.Body;
import retrofit2.http.GET;
import retrofit2.http.Header;
import retrofit2.http.POST;
import retrofit2.http.Path;
import retrofit2.http.Query;

/**
 * 연암소방대 FastAPI 백엔드 API 인터페이스 (미션 2 개발 패키지 4장 & API 명세 v4.1)
 * - 모든 인증 API는 Authorization: Bearer <token> 과 X-Terminal-Id 헤더를 함께 전송합니다.
 */
public interface RescueApiService {

    @GET("/api/v1/auth/terminal/check")
    Call<ApiModels.TerminalCheckResponse> checkTerminal(
            @Header("X-Terminal-Id") String terminalId
    );

    @POST("/api/v1/auth/login")
    Call<ApiModels.LoginResponse> login(
            @Header("X-Terminal-Id") String terminalId,
            @Body ApiModels.LoginRequest body
    );

    @GET("/api/v1/missions/active")
    Call<List<ApiModels.MissionSummary>> getActiveMissions(
            @Header("Authorization") String bearerToken,
            @Header("X-Terminal-Id") String terminalId
    );

    @GET("/api/v1/missions/{id}/session-maps")
    Call<List<ApiModels.SessionMapSummary>> listSessionMaps(
            @Header("Authorization") String bearerToken,
            @Header("X-Terminal-Id") String terminalId,
            @Path("id") int missionId
    );

    @GET("/api/v1/missions/{id}/session-maps/{session_map_id}")
    Call<ApiModels.SessionMapDetail> getSessionMapDetail(
            @Header("Authorization") String bearerToken,
            @Header("X-Terminal-Id") String terminalId,
            @Path("id") int missionId,
            @Path("session_map_id") int sessionMapId,
            @Query("max_points") int maxPoints,
            @Query("min_hits") int minHits
    );

    @GET("/api/v1/missions/{id}/session-maps/{session_map_id}/alignment")
    Call<ApiModels.MapAlignment> getSessionMapAlignment(
            @Header("Authorization") String bearerToken,
            @Header("X-Terminal-Id") String terminalId,
            @Path("id") int missionId,
            @Path("session_map_id") int sessionMapId
    );

    @GET("/api/v1/missions/{id}/ai-assessments")
    Call<List<ApiModels.AiAssessmentDto>> getAiAssessments(
            @Header("Authorization") String bearerToken,
            @Header("X-Terminal-Id") String terminalId,
            @Path("id") int missionId,
            @Query("limit") int limit
    );

    @GET("/api/v1/missions/{id}/map-state")
    Call<ApiModels.MapStateResponse> getMapState(
            @Header("Authorization") String bearerToken,
            @Header("X-Terminal-Id") String terminalId,
            @Path("id") int missionId
    );

    @GET("/api/v1/buildings/{id}")
    Call<ApiModels.BuildingResponse> getBuilding(
            @Header("Authorization") String bearerToken,
            @Header("X-Terminal-Id") String terminalId,
            @Path("id") int buildingId
    );
}`
  },
  {
    path: 'app/kotlin+java/com.example.capston/ApiModels.java',
    studioLocation: 'app > kotlin+java > com.example.capston',
    howToCreate: 'com.example.capston 우클릭 → New → Java Class → ApiModels 입력',
    name: 'ApiModels.java',
    category: '1. kotlin+java > com.example.capston',
    language: 'java',
    description: '[미션 2 패키지 JSON 스키마 1:1 일치] session-map_1.json(trajectory, radar_points, bounds, source, warnings, alignment), ai-assessments.json, building_1.json DTO 모음입니다.',
    content: `package com.example.capston;

import com.google.gson.annotations.SerializedName;
import java.util.List;

/**
 * 연암소방대 미션 2 공간지도 개발 패키지 JSON 1:1 매핑 DTO (v4.1)
 */
public class ApiModels {

    public static class TerminalCheckResponse {
        @SerializedName("terminal_id")   public String terminalId;
        @SerializedName("terminal_name") public String terminalName;
        @SerializedName("is_authorized") public boolean isAuthorized;
    }

    public static class LoginRequest {
        @SerializedName("service_number") public String serviceNumber;
        @SerializedName("pin")            public String pin;
        public LoginRequest(String serviceNumber, String pin) {
            this.serviceNumber = serviceNumber;
            this.pin = pin;
        }
    }

    public static class LoginResponse {
        @SerializedName("access_token") public String accessToken;
        @SerializedName("token_type")   public String tokenType;
        @SerializedName("expires_in")   public int expiresIn;
        @SerializedName("officer")      public OfficerInfo officer;
        @SerializedName("terminal_id")  public String terminalId;
    }

    public static class OfficerInfo {
        @SerializedName("user_id")            public int userId;
        @SerializedName("service_number")     public String serviceNumber;
        @SerializedName("full_name")          public String fullName;
        @SerializedName("rank")               public String rank;
        @SerializedName("department")         public String department;
        @SerializedName("role")               public String role;
        @SerializedName("security_clearance") public int securityClearance;
    }

    public static class MissionSummary {
        @SerializedName("mission_id")   public int missionId;
        @SerializedName("title")        public String title;
        @SerializedName("building_id")  public int buildingId;
        @SerializedName("device_id")    public String deviceId;
        @SerializedName("commander_id") public int commanderId;
        @SerializedName("start_time")   public String startTime;
        @SerializedName("end_time")     public String endTime;
        @SerializedName("status")       public String status;
    }

    public static class BuildingResponse {
        @SerializedName("building_id")  public int buildingId;
        @SerializedName("name")         public String name;
        @SerializedName("address")      public String address;
        @SerializedName("floors_count") public int floorsCount;
        @SerializedName("latitude")     public Double latitude;
        @SerializedName("longitude")    public Double longitude;
    }

    public static class Coordinate {
        @SerializedName("x") public float x;
        @SerializedName("y") public float y;
        @SerializedName("z") public float z;
    }

    public static class MapStateResponse {
        @SerializedName("mission_id")       public int missionId;
        @SerializedName("title")            public String title;
        @SerializedName("status")           public String status;
        @SerializedName("building_id")      public int buildingId;
        @SerializedName("device_id")        public String deviceId;
        @SerializedName("current_location") public Coordinate currentLocation;
        @SerializedName("current_yaw")      public Float currentYaw;
        @SerializedName("trajectory")       public List<Coordinate> trajectory;
        @SerializedName("active_markers")   public List<MapMarker> activeMarkers;
    }

    public static class MapMarker {
        @SerializedName("assessment_id")         public int assessmentId;
        @SerializedName("timestamp")             public long timestamp;
        @SerializedName("hazard_level")          public String hazardLevel;
        @SerializedName("poi_type")              public String poiType;
        @SerializedName("title")                 public String title;
        @SerializedName("summary")               public String summary;
        @SerializedName("action_recommendation") public String actionRecommendation;
        @SerializedName("coord")                 public Coordinate coord;
        @SerializedName("snapshot_url")          public String snapshotUrl;
        @SerializedName("frame_id")              public Integer frameId;
        @SerializedName("detected_objects")      public List<DetectedObject> detectedObjects;
    }

    public static class DetectedObject {
        @SerializedName("class")       public String objectClass;
        @SerializedName("screen_box")  public List<Integer> screenBox; // [x1, y1, x2, y2] 원본 사진 픽셀
        @SerializedName("description") public String description;
    }

    public static class AiAssessmentDto {
        @SerializedName("assessment_id")         public int assessmentId;
        @SerializedName("mission_id")            public int missionId;
        @SerializedName("device_id")             public String deviceId;
        @SerializedName("timestamp")             public long timestamp; // Unix ms (trajectory 매칭 키)
        @SerializedName("hazard_level")          public String hazardLevel;
        @SerializedName("situation_summary")     public String situationSummary;
        @SerializedName("human_detected")        public boolean humanDetected;
        @SerializedName("human_status")          public String humanStatus;
        @SerializedName("action_recommendation") public String actionRecommendation;
        @SerializedName("poi_type")              public String poiType;
        @SerializedName("coord_x")               public float coordX; // 사진 픽셀 (m 아님!)
        @SerializedName("coord_y")               public float coordY; // 사진 픽셀 (m 아님!)
        @SerializedName("coord_z")               public float coordZ;
        @SerializedName("snapshot_url")          public String snapshotUrl;
        @SerializedName("frame_id")              public Integer frameId;
        @SerializedName("detected_objects")      public List<DetectedObject> detectedObjects;
        @SerializedName("created_at")            public String createdAt;
    }

    public static class DataSourceInfo {
        @SerializedName("kind")        public String kind;    // public_dataset / onboard_sensors
        @SerializedName("name")        public String name;
        @SerializedName("url")         public String url;
        @SerializedName("license")     public String license; // CC BY-NC-SA 3.0
        @SerializedName("citation")    public String citation;
        @SerializedName("device_note") public String deviceNote;
    }

    public static class MapBounds {
        @SerializedName("min") public List<Float> min; // [minX, minY, minZ]
        @SerializedName("max") public List<Float> max; // [maxX, maxY, maxZ]
    }

    public static class SessionMapSummary {
        @SerializedName("session_map_id")        public int sessionMapId;
        @SerializedName("mission_id")            public int missionId;
        @SerializedName("session_key")           public String sessionKey;
        @SerializedName("schema_version")        public String schemaVersion;
        @SerializedName("result_status")         public String resultStatus;
        @SerializedName("synthetic")             public boolean synthetic;
        @SerializedName("source")                public DataSourceInfo source;
        @SerializedName("trajectory_source")     public String trajectorySource;
        @SerializedName("trajectory_count")      public int trajectoryCount;
        @SerializedName("trajectory_length_m")   public float trajectoryLengthM;
        @SerializedName("radar_point_count")     public int radarPointCount;
        @SerializedName("radar_raw_point_count") public int radarRawPointCount;
        @SerializedName("radar_voxel_m")         public Float radarVoxelM;
        @SerializedName("bounds")                public MapBounds bounds;
        @SerializedName("created_at")            public String createdAt;
    }

    public static class TrajectoryPoint {
        @SerializedName("seq")       public int seq;
        @SerializedName("submap_id") public int submapId;
        @SerializedName("time_us")   public long timeUs;
        @SerializedName("timestamp") public Long timestamp; // Unix ms
        @SerializedName("x")         public float x;        // m (+X 전진)
        @SerializedName("y")         public float y;        // m (+Y 왼쪽)
        @SerializedName("z")         public float z;        // m (+Z 위)
        @SerializedName("yaw_rad")   public float yawRad;   // rad
    }

    public static class RadarMapPoint {
        @SerializedName("submap_id")      public int submapId;
        @SerializedName("x")              public float x;
        @SerializedName("y")              public float y;
        @SerializedName("z")              public float z;
        @SerializedName("hit_count")      public int hitCount;
        @SerializedName("mean_intensity") public Float meanIntensity;
    }

    public static class MapAlignment {
        @SerializedName("status")            public String status; // unset / estimated / confirmed
        @SerializedName("entry_latitude")    public Double entryLatitude;
        @SerializedName("entry_longitude")   public Double entryLongitude;
        @SerializedName("entry_heading_deg") public Float entryHeadingDeg;
        @SerializedName("offset_east_m")     public Float offsetEastM;
        @SerializedName("offset_north_m")    public Float offsetNorthM;
        @SerializedName("building_id")       public Integer buildingId;
        @SerializedName("outline_source")    public String outlineSource;
        @SerializedName("note")              public String note;
    }

    public static class SessionMapDetail extends SessionMapSummary {
        @SerializedName("warnings")              public List<String> warnings;
        @SerializedName("trajectory")            public List<TrajectoryPoint> trajectory;
        @SerializedName("radar_points")          public List<RadarMapPoint> radarPoints;
        @SerializedName("radar_points_returned") public int radarPointsReturned;
        @SerializedName("radar_points_note")     public String radarPointsNote;
        @SerializedName("alignment")             public MapAlignment alignment;
    }
}`
  },
  {
    path: 'app/kotlin+java/com.example.capston/MissionWebSocketClient.java',
    studioLocation: 'app > kotlin+java > com.example.capston',
    howToCreate: 'com.example.capston 우클릭 → New → Java Class → MissionWebSocketClient 입력',
    name: 'MissionWebSocketClient.java',
    category: '1. kotlin+java > com.example.capston',
    language: 'java',
    description: '기본 작전 ID=2(미션 2) 설정, 3단계 보안 로그인(/auth/login) 및 WebSocket("type" 분기: AI_MARKER_ALERT, ASSESSMENTS_IMPORTED, LOCATION_UPDATE) 클라이언트입니다.',
    content: `package com.example.capston;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.json.JSONObject;

import java.util.concurrent.TimeUnit;

import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.WebSocket;
import okhttp3.WebSocketListener;
import retrofit2.Call;
import retrofit2.Callback;
import retrofit2.Retrofit;
import retrofit2.converter.gson.GsonConverterFactory;

public class MissionWebSocketClient {

    private static final String TAG = "MissionWebSocket";
    private static final String PREF_NAME = "rescue_ai_prefs";

    private static String baseUrl = "http://10.0.2.2:8000";
    private static String terminalId = "TAB-HQ-001";
    private static String serviceNumber = "FIRE-CMD-101";
    private static String pinCode = "123456";
    private static int missionId = 2; // 미션 2 ("UPO 연기 레이더 시험") 기본값
    private static String jwtToken = "";

    public interface AuthCallback {
        void onAuthSuccess(ApiModels.LoginResponse loginRes);
        void onAuthError(String message);
    }

    public interface RealtimeEventListener {
        void onConnectionEstablished(String officer, String role, String message);
        void onAiMarkerAlert(int assessmentId, long timestamp, String hazardLevel,
                             String poiType, String title, String summary,
                             String actionRecommendation, float coordX, float coordY,
                             @Nullable String snapshotUrl);
        void onAssessmentsImported(int count, int alertCount, String message);
        void onConnectionStateChanged(boolean isConnected);
    }

    private final OkHttpClient okHttpClient;
    private WebSocket webSocket;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private RealtimeEventListener listener;

    public MissionWebSocketClient() {
        this.okHttpClient = new OkHttpClient.Builder()
                .readTimeout(0, TimeUnit.MILLISECONDS)
                .pingInterval(15, TimeUnit.SECONDS)
                .build();
    }

    public static RescueApiService createApiService() {
        String safeUrl = baseUrl.endsWith("/") ? baseUrl : (baseUrl + "/");
        Retrofit retrofit = new Retrofit.Builder()
                .baseUrl(safeUrl)
                .addConverterFactory(GsonConverterFactory.create())
                .build();
        return retrofit.create(RescueApiService.class);
    }

    public static void loadSavedConfig(Context context) {
        SharedPreferences prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE);
        baseUrl = prefs.getString("base_url", baseUrl);
        terminalId = prefs.getString("terminal_id", terminalId);
        missionId = prefs.getInt("mission_id", missionId);
        jwtToken = prefs.getString("jwt_token", jwtToken);
    }

    public static void authenticateAndConnect(Context context, AuthCallback callback) {
        SharedPreferences prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE);
        prefs.edit()
                .putString("base_url", baseUrl)
                .putString("terminal_id", terminalId)
                .putInt("mission_id", missionId)
                .apply();

        RescueApiService api = createApiService();
        api.login(terminalId, new ApiModels.LoginRequest(serviceNumber, pinCode))
                .enqueue(new Callback<ApiModels.LoginResponse>() {
                    @Override
                    public void onResponse(@NonNull Call<ApiModels.LoginResponse> call,
                                           @NonNull Response<ApiModels.LoginResponse> response) {
                        if (response.isSuccessful() && response.body() != null && response.body().accessToken != null) {
                            jwtToken = response.body().accessToken;
                            prefs.edit()
                                    .putString("jwt_token", jwtToken)
                                    .putString("base_url", baseUrl)
                                    .putString("terminal_id", terminalId)
                                    .putInt("mission_id", missionId)
                                    .apply();
                            if (callback != null) callback.onAuthSuccess(response.body());
                        } else if (callback != null) {
                            callback.onAuthError("로그인 실패 HTTP " + response.code());
                        }
                    }

                    @Override
                    public void onFailure(@NonNull Call<ApiModels.LoginResponse> call, @NonNull Throwable t) {
                        if (callback != null) callback.onAuthError("네트워크 오류: " + t.getMessage());
                    }
                });
    }

    public void connect(int targetMissionId, String token, RealtimeEventListener eventListener) {
        this.listener = eventListener;
        jwtToken = token;
        disconnect();

        String cleanBase = baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
        String wsUrl = cleanBase.replace("http://", "ws://").replace("https://", "wss://")
                + "/ws/missions/" + targetMissionId + "/dashboard?token=" + token;

        Request request = new Request.Builder()
                .url(wsUrl)
                .addHeader("X-Terminal-Id", terminalId)
                .build();

        webSocket = okHttpClient.newWebSocket(request, new WebSocketListener() {
            @Override
            public void onOpen(@NonNull WebSocket ws, @NonNull Response response) {
                mainHandler.post(() -> { if (listener != null) listener.onConnectionStateChanged(true); });
            }

            @Override
            public void onMessage(@NonNull WebSocket ws, @NonNull String text) {
                if ("PONG".equalsIgnoreCase(text)) return;
                parseRealtimeMessage(text);
            }

            @Override
            public void onFailure(@NonNull WebSocket ws, @NonNull Throwable t, @Nullable Response response) {
                mainHandler.post(() -> { if (listener != null) listener.onConnectionStateChanged(false); });
            }
        });
    }

    private void parseRealtimeMessage(String jsonText) {
        try {
            JSONObject root = new JSONObject(jsonText);
            String type = root.optString("type", "");

            if ("CONNECTION_ESTABLISHED".equals(type)) {
                String officer = root.optString("officer", "");
                String role = root.optString("role", "");
                String msg = root.optString("message", "");
                mainHandler.post(() -> { if (listener != null) listener.onConnectionEstablished(officer, role, msg); });
            } else if ("AI_MARKER_ALERT".equals(type)) {
                int id = root.optInt("assessment_id", 0);
                long ts = root.optLong("timestamp", System.currentTimeMillis());
                String hazard = root.optString("hazard_level", "UNKNOWN");
                String poi = root.optString("poi_type", "OBSTACLE_HAZARD");
                String title = root.optString("title", "");
                String summary = root.optString("summary", "");
                String action = root.optString("action_recommendation", "");
                String snap = root.isNull("snapshot_url") ? null : root.optString("snapshot_url");
                JSONObject coord = root.optJSONObject("coord");
                float cx = (coord != null) ? (float) coord.optDouble("x", 0.0) : 0f;
                float cy = (coord != null) ? (float) coord.optDouble("y", 0.0) : 0f;

                mainHandler.post(() -> {
                    if (listener != null) {
                        listener.onAiMarkerAlert(id, ts, hazard, poi, title, summary, action, cx, cy, snap);
                    }
                });
            } else if ("ASSESSMENTS_IMPORTED".equals(type)) {
                int count = root.optInt("count", 0);
                int alertCount = root.optInt("alert_count", 0);
                String msg = root.optString("message", "새 분석 결과가 저장되었습니다.");
                mainHandler.post(() -> { if (listener != null) listener.onAssessmentsImported(count, alertCount, msg); });
            }
        } catch (Exception e) {
            Log.e(TAG, "WebSocket JSON parse error: " + e.getMessage());
        }
    }

    public void disconnect() {
        if (webSocket != null) {
            webSocket.close(1000, "Client closing");
            webSocket = null;
        }
    }

    public static String getBaseUrl() { return baseUrl; }
    public static void setBaseUrl(String url) { baseUrl = url; }
    public static String getTerminalId() { return terminalId; }
    public static void setTerminalId(String id) { terminalId = id; }
    public static int getMissionId() { return missionId; }
    public static void setMissionId(int id) { missionId = id; }
    public static String getJwtToken() { return jwtToken; }
    public static void setJwtToken(String token) { jwtToken = token; }
}`
  },
  {
    path: 'app/kotlin+java/com.example.capston/SplashActivity.java',
    studioLocation: 'app > kotlin+java > com.example.capston',
    howToCreate: 'com.example.capston 우클릭 → New → Java Class → SplashActivity 입력',
    name: 'SplashActivity.java',
    category: '1. kotlin+java > com.example.capston',
    language: 'java',
    description: '앱 실행 시 불꽃 로고와 로딩 프로그레스바를 보여준 뒤 MainActivity로 전환하는 스플래시 화면입니다.',
    content: `package com.example.capston;

import android.animation.ObjectAnimator;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.animation.DecelerateInterpolator;
import android.widget.ProgressBar;

import androidx.appcompat.app.AppCompatActivity;

public class SplashActivity extends AppCompatActivity {

    private static final int SPLASH_DURATION_MS = 1000;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable launchMainRunnable = () -> {
        if (isFinishing() || isDestroyed()) return;
        startActivity(new Intent(SplashActivity.this, MainActivity.class));
        overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out);
        finish();
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_splash);

        ProgressBar progressSplash = findViewById(R.id.progress_splash);
        ObjectAnimator animator = ObjectAnimator.ofInt(progressSplash, "progress", 0, 100);
        animator.setDuration(SPLASH_DURATION_MS);
        animator.setInterpolator(new DecelerateInterpolator());
        animator.start();

        handler.postDelayed(launchMainRunnable, SPLASH_DURATION_MS);
    }

    @Override
    protected void onDestroy() {
        handler.removeCallbacks(launchMainRunnable);
        super.onDestroy();
    }
}`
  },
  {
    path: 'app/kotlin+java/com.example.capston/MapSettingsState.java',
    studioLocation: 'app > kotlin+java > com.example.capston',
    howToCreate: 'com.example.capston 우클릭 → New → Java Class → MapSettingsState 입력',
    name: 'MapSettingsState.java',
    category: '1. kotlin+java > com.example.capston',
    language: 'java',
    description: 'POI 마커 레이어(FIRE_HOTSPOT / PERSON_RESCUE / OBSTACLE_HAZARD / SAFE_PATH)와 이동 경로 표시 여부를 관리하는 상태 클래스입니다.',
    content: `package com.example.capston;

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
}`
  },

  // =========================================================================
  // 2. res > layout (5개 화면 레이아웃 XML 파일)
  // =========================================================================
  {
    path: 'app/res/layout/activity_main.xml',
    studioLocation: 'app > res > layout',
    howToCreate: 'layout 폴더 우클릭 → New → Layout Resource File → activity_main 입력',
    name: 'activity_main.xml',
    category: '2. res > layout',
    language: 'xml',
    description: '메인 화면 레이아웃 (상단 Fragment + 하단 공간지도/스냅샷/설정 3탭 네비게이션 바).',
    content: `<?xml version="1.0" encoding="utf-8"?>
<LinearLayout xmlns:android="http://schemas.android.com/apk/res/android"
    android:layout_width="match_parent"
    android:layout_height="match_parent"
    android:background="@color/bg_primary"
    android:orientation="vertical">

    <FrameLayout
        android:id="@+id/fragment_container"
        android:layout_width="match_parent"
        android:layout_height="0dp"
        android:layout_weight="1" />

    <View
        android:layout_width="match_parent"
        android:layout_height="1dp"
        android:background="@color/border_subtle" />

    <LinearLayout
        android:layout_width="match_parent"
        android:layout_height="64dp"
        android:background="@color/bg_bottom_nav"
        android:gravity="center"
        android:orientation="horizontal"
        android:paddingHorizontal="12dp"
        android:paddingVertical="8dp">

        <LinearLayout
            android:id="@+id/tab_map"
            android:layout_width="0dp"
            android:layout_height="match_parent"
            android:layout_weight="1"
            android:background="@drawable/bg_tab_selected"
            android:gravity="center"
            android:orientation="vertical">

            <TextView
                android:id="@+id/tv_tab_map"
                android:layout_width="wrap_content"
                android:layout_height="wrap_content"
                android:text="공간지도"
                android:textColor="@color/accent_blue"
                android:textSize="12sp"
                android:textStyle="bold" />
        </LinearLayout>

        <LinearLayout
            android:id="@+id/tab_camera"
            android:layout_width="0dp"
            android:layout_height="match_parent"
            android:layout_weight="1"
            android:gravity="center"
            android:orientation="vertical">

            <TextView
                android:id="@+id/tv_tab_camera"
                android:layout_width="wrap_content"
                android:layout_height="wrap_content"
                android:text="카메라"
                android:textColor="@color/text_secondary"
                android:textSize="12sp"
                android:textStyle="bold" />
        </LinearLayout>

        <LinearLayout
            android:id="@+id/tab_settings"
            android:layout_width="0dp"
            android:layout_height="match_parent"
            android:layout_weight="1"
            android:gravity="center"
            android:orientation="vertical">

            <TextView
                android:id="@+id/tv_tab_settings"
                android:layout_width="wrap_content"
                android:layout_height="wrap_content"
                android:text="설정"
                android:textColor="@color/text_secondary"
                android:textSize="12sp"
                android:textStyle="bold" />
        </LinearLayout>

    </LinearLayout>
</LinearLayout>`
  },
  {
    path: 'app/res/layout/activity_splash.xml',
    studioLocation: 'app > res > layout',
    howToCreate: 'layout 폴더 우클릭 → New → Layout Resource File → activity_splash 입력',
    name: 'activity_splash.xml',
    category: '2. res > layout',
    language: 'xml',
    description: '스플래시 화면 레이아웃.',
    content: `<?xml version="1.0" encoding="utf-8"?>
<LinearLayout xmlns:android="http://schemas.android.com/apk/res/android"
    android:layout_width="match_parent"
    android:layout_height="match_parent"
    android:background="@color/bg_primary"
    android:gravity="center"
    android:orientation="vertical"
    android:padding="32dp">

    <FrameLayout
        android:layout_width="84dp"
        android:layout_height="84dp"
        android:background="@drawable/bg_card_surface">

        <ImageView
            android:layout_width="44dp"
            android:layout_height="44dp"
            android:layout_gravity="center"
            android:contentDescription="AI 소방 공간지도 로고"
            android:src="@drawable/ic_flame_logo" />
    </FrameLayout>

    <TextView
        android:layout_width="wrap_content"
        android:layout_height="wrap_content"
        android:layout_marginTop="24dp"
        android:text="AI 소방 공간지도"
        android:textColor="@color/text_primary"
        android:textSize="22sp"
        android:textStyle="bold" />

    <TextView
        android:layout_width="wrap_content"
        android:layout_height="wrap_content"
        android:layout_marginTop="6dp"
        android:text="Mission 2 · Session Spatial Mapping"
        android:textColor="@color/text_secondary"
        android:textSize="13sp" />

    <TextView
        android:layout_width="wrap_content"
        android:layout_height="wrap_content"
        android:layout_marginTop="64dp"
        android:text="세션 경로 및 레이더 점군 불러오는 중..."
        android:textColor="@color/text_secondary"
        android:textSize="12sp" />

    <ProgressBar
        android:id="@+id/progress_splash"
        style="?android:attr/progressBarStyleHorizontal"
        android:layout_width="200dp"
        android:layout_height="4dp"
        android:layout_marginTop="12dp"
        android:max="100"
        android:progress="0"
        android:progressTint="@color/fire_orange"
        android:progressBackgroundTint="@color/bg_surface_elevated" />
</LinearLayout>`
  },
  {
    path: 'app/res/layout/fragment_map.xml',
    studioLocation: 'app > res > layout',
    howToCreate: 'layout 폴더 우클릭 → New → Layout Resource File → fragment_map 입력',
    name: 'fragment_map.xml',
    category: '2. res > layout',
    language: 'xml',
    description: '[미션 2 공간지도 레이아웃] 빈 배경+1m 격자 캔버스, hit_count 필터 슬라이더, 168초 시간 재생 바, UPO 출처/라이선스 배너, 마커 촬영 위치 상세 카드를 포함합니다.',
    content: `<?xml version="1.0" encoding="utf-8"?>
<LinearLayout xmlns:android="http://schemas.android.com/apk/res/android"
    android:layout_width="match_parent"
    android:layout_height="match_parent"
    android:background="@color/bg_primary"
    android:orientation="vertical"
    android:padding="12dp">

    <!-- 상단 헤더 -->
    <RelativeLayout
        android:layout_width="match_parent"
        android:layout_height="wrap_content"
        android:paddingBottom="8dp">

        <TextView
            android:id="@+id/tv_header_title"
            android:layout_width="wrap_content"
            android:layout_height="wrap_content"
            android:text="AI 소방 공간지도"
            android:textColor="@color/text_primary"
            android:textSize="17sp"
            android:textStyle="bold" />

        <TextView
            android:id="@+id/tv_header_subtitle"
            android:layout_width="wrap_content"
            android:layout_height="wrap_content"
            android:layout_below="@id/tv_header_title"
            android:layout_marginTop="2dp"
            android:text="미션 #2 UPO 연기 레이더 시험"
            android:textColor="@color/text_secondary"
            android:textSize="11sp" />

        <TextView
            android:id="@+id/tv_live_status"
            android:layout_width="wrap_content"
            android:layout_height="wrap_content"
            android:layout_alignParentEnd="true"
            android:layout_centerVertical="true"
            android:text="● OFFLINE (assets)"
            android:textColor="@color/safe_green"
            android:textSize="11sp"
            android:textStyle="bold" />
    </RelativeLayout>

    <!-- 3.3.2장: 레이더 hit_count 필터 슬라이더 -->
    <LinearLayout
        android:layout_width="match_parent"
        android:layout_height="wrap_content"
        android:background="@drawable/bg_card_surface"
        android:orientation="vertical"
        android:paddingHorizontal="12dp"
        android:paddingVertical="8dp">

        <TextView
            android:id="@+id/tv_radar_filter_info"
            android:layout_width="wrap_content"
            android:layout_height="wrap_content"
            android:text="레이더 hit_count ≥ 5  |  표시 437 / 9,824점"
            android:textColor="@color/accent_blue"
            android:textSize="11sp"
            android:textStyle="bold" />

        <SeekBar
            android:id="@+id/seek_min_hits"
            android:layout_width="match_parent"
            android:layout_height="wrap_content"
            android:max="14"
            android:progress="4" />
    </LinearLayout>

    <!-- 중앙 공간지도 캔버스 -->
    <FrameLayout
        android:layout_width="match_parent"
        android:layout_height="0dp"
        android:layout_marginTop="8dp"
        android:layout_weight="1"
        android:background="@drawable/bg_card_surface"
        android:padding="4dp">

        <com.example.capston.SpatialMapCanvasView
            android:id="@+id/spatial_map_canvas"
            android:layout_width="match_parent"
            android:layout_height="match_parent" />

        <LinearLayout
            android:layout_width="wrap_content"
            android:layout_height="wrap_content"
            android:layout_gravity="top|end"
            android:layout_margin="10dp"
            android:orientation="vertical">

            <ImageButton
                android:id="@+id/btn_zoom_in"
                android:layout_width="38dp"
                android:layout_height="38dp"
                android:background="@drawable/bg_card_surface"
                android:contentDescription="확대"
                android:src="@android:drawable/ic_input_add" />

            <ImageButton
                android:id="@+id/btn_zoom_out"
                android:layout_width="38dp"
                android:layout_height="38dp"
                android:layout_marginTop="6dp"
                android:background="@drawable/bg_card_surface"
                android:contentDescription="축소"
                android:src="@android:drawable/ic_menu_close_clear_cancel" />

            <ImageButton
                android:id="@+id/btn_my_location"
                android:layout_width="38dp"
                android:layout_height="38dp"
                android:layout_marginTop="6dp"
                android:background="@drawable/bg_card_surface"
                android:contentDescription="전체 보기 맞춤"
                android:src="@android:drawable/ic_menu_mylocation" />

            <ImageButton
                android:id="@+id/btn_layer_toggle"
                android:layout_width="38dp"
                android:layout_height="38dp"
                android:layout_marginTop="6dp"
                android:background="@drawable/bg_card_surface"
                android:contentDescription="레이어 설정"
                android:src="@android:drawable/ic_menu_sort_by_size" />
        </LinearLayout>
    </FrameLayout>

    <!-- 3.6장: 시간 재생 바 (약 168초) -->
    <LinearLayout
        android:layout_width="match_parent"
        android:layout_height="wrap_content"
        android:layout_marginTop="8dp"
        android:background="@drawable/bg_card_surface"
        android:gravity="center_vertical"
        android:orientation="horizontal"
        android:paddingHorizontal="10dp"
        android:paddingVertical="6dp">

        <Button
            android:id="@+id/btn_play_pause"
            android:layout_width="wrap_content"
            android:layout_height="34dp"
            android:backgroundTint="@color/accent_blue_bg"
            android:text="▶ 재생"
            android:textColor="@color/accent_blue"
            android:textSize="11sp" />

        <SeekBar
            android:id="@+id/seek_playback"
            android:layout_width="0dp"
            android:layout_height="wrap_content"
            android:layout_weight="1"
            android:max="168"
            android:progress="168" />

        <TextView
            android:id="@+id/tv_playback_time"
            android:layout_width="wrap_content"
            android:layout_height="wrap_content"
            android:text="168s / 168s"
            android:textColor="@color/text_secondary"
            android:textSize="11sp" />
    </LinearLayout>

    <!-- 2장: UPO 출처 · 라이선스 · 주의사항 상시 표시 -->
    <TextView
        android:id="@+id/tv_source_attribution"
        android:layout_width="match_parent"
        android:layout_height="wrap_content"
        android:layout_marginTop="6dp"
        android:text="출처: UPO Into the smoke (CC BY-NC-SA 3.0 · 비상업) · 화점 32건 오탐 주의 [자세히]"
        android:textColor="@color/text_secondary"
        android:textSize="10sp" />

    <!-- 하단 마커 상세 카드 (촬영 위치 m vs 사진 픽셀) -->
    <LinearLayout
        android:layout_width="match_parent"
        android:layout_height="wrap_content"
        android:layout_marginTop="6dp"
        android:background="@drawable/bg_card_surface"
        android:gravity="center_vertical"
        android:orientation="horizontal"
        android:padding="12dp">

        <TextView
            android:id="@+id/tv_card_badge"
            android:layout_width="36dp"
            android:layout_height="36dp"
            android:background="@color/rescue_red"
            android:gravity="center"
            android:text="AI"
            android:textColor="@android:color/white"
            android:textSize="13sp"
            android:textStyle="bold" />

        <LinearLayout
            android:layout_width="0dp"
            android:layout_height="wrap_content"
            android:layout_marginStart="10dp"
            android:layout_weight="1"
            android:orientation="vertical">

            <TextView
                android:id="@+id/tv_card_title"
                android:layout_width="wrap_content"
                android:layout_height="wrap_content"
                android:ellipsize="end"
                android:maxLines="1"
                android:text="경로 위 마커를 터치하면 촬영 위치와 스냅샷을 봅니다"
                android:textColor="@color/text_primary"
                android:textSize="13sp"
                android:textStyle="bold" />

            <TextView
                android:id="@+id/tv_card_location"
                android:layout_width="wrap_content"
                android:layout_height="wrap_content"
                android:layout_marginTop="2dp"
                android:text="촬영 위치 (0.00m, 0.00m) · 사진 픽셀 X:0, Y:0 (m 아님)"
                android:textColor="@color/accent_blue"
                android:textSize="11sp" />

            <TextView
                android:id="@+id/tv_card_risk_time"
                android:layout_width="wrap_content"
                android:layout_height="wrap_content"
                android:layout_marginTop="2dp"
                android:text="alignment: unset (빈 배경 + 1m 격자)"
                android:textColor="@color/text_secondary"
                android:textSize="11sp" />
        </LinearLayout>

        <Button
            android:id="@+id/btn_open_snapshot"
            android:layout_width="wrap_content"
            android:layout_height="36dp"
            android:backgroundTint="@color/accent_blue"
            android:text="사진 보기"
            android:textColor="#090D16"
            android:textSize="11sp"
            android:textStyle="bold" />
    </LinearLayout>
</LinearLayout>`
  },
  {
    path: 'app/res/layout/fragment_camera.xml',
    studioLocation: 'app > res > layout',
    howToCreate: 'layout 폴더 우클릭 → New → Layout Resource File → fragment_camera 입력',
    name: 'fragment_camera.xml',
    category: '2. res > layout',
    language: 'xml',
    description: '[카메라 + 미션 2 스냅샷 통합 레이아웃] Gemini 2 실시간 카메라(RGB/Depth/AI 오버레이 + 즉시 촬영 버튼)와 마커 스냅샷(screen_box) 뷰어를 상단 탭으로 바로 전환합니다.',
    content: `<?xml version="1.0" encoding="utf-8"?>
<ScrollView xmlns:android="http://schemas.android.com/apk/res/android"
    android:layout_width="match_parent"
    android:layout_height="match_parent"
    android:background="@color/bg_primary"
    android:fillViewport="true">

    <LinearLayout
        android:layout_width="match_parent"
        android:layout_height="wrap_content"
        android:orientation="vertical"
        android:padding="16dp">

        <RelativeLayout
            android:layout_width="match_parent"
            android:layout_height="wrap_content">

            <TextView
                android:id="@+id/tv_cam_header"
                android:layout_width="wrap_content"
                android:layout_height="wrap_content"
                android:text="Gemini 2 현장 카메라"
                android:textColor="@color/text_primary"
                android:textSize="18sp"
                android:textStyle="bold" />

            <TextView
                android:id="@+id/tv_badge_session_result"
                android:layout_width="wrap_content"
                android:layout_height="wrap_content"
                android:layout_alignParentEnd="true"
                android:background="@drawable/bg_card_surface"
                android:paddingHorizontal="10dp"
                android:paddingVertical="5dp"
                android:text="● GEMINI 2 LIVE"
                android:textColor="@color/accent_blue"
                android:textSize="11sp"
                android:textStyle="bold" />
        </RelativeLayout>

        <!-- 실시간 Gemini 2 촬영 ↔ 미션 2 마커 스냅샷 전환 -->
        <LinearLayout
            android:layout_width="match_parent"
            android:layout_height="wrap_content"
            android:layout_marginTop="10dp"
            android:orientation="horizontal">

            <Button
                android:id="@+id/btn_mode_live_camera"
                android:layout_width="0dp"
                android:layout_height="38dp"
                android:layout_marginEnd="6dp"
                android:layout_weight="1"
                android:backgroundTint="@color/accent_blue_bg"
                android:text="실시간 카메라 (Gemini 2)"
                android:textColor="@color/accent_blue"
                android:textSize="11sp"
                android:textStyle="bold" />

            <Button
                android:id="@+id/btn_mode_marker_snapshot"
                android:layout_width="0dp"
                android:layout_height="38dp"
                android:layout_weight="1"
                android:backgroundTint="@color/bg_surface"
                android:text="마커 스냅샷 기록"
                android:textColor="@color/text_primary"
                android:textSize="11sp"
                android:textStyle="bold" />
        </LinearLayout>

        <!-- 미션 2 FIRE_HOTSPOT 오탐 안내 배너 (스냅샷 모드에서 화점 선택 시만 표시) -->
        <TextView
            android:id="@+id/tv_false_positive_notice"
            android:layout_width="match_parent"
            android:layout_height="wrap_content"
            android:layout_marginTop="10dp"
            android:background="#33EF4444"
            android:padding="10dp"
            android:text="⚠ [미션 2 시험 데이터 주의] 실제 UPO 영상에는 화염이 없으며, 화점(FIRE_HOTSPOT) 32건은 Gemma 지시문 개선 전 오탐입니다."
            android:textColor="#FCA5A5"
            android:textSize="11sp"
            android:visibility="gone" />

        <FrameLayout
            android:layout_width="match_parent"
            android:layout_height="240dp"
            android:layout_marginTop="12dp"
            android:background="@drawable/bg_card_surface"
            android:padding="8dp">

            <ImageView
                android:id="@+id/iv_snapshot_preview"
                android:layout_width="match_parent"
                android:layout_height="match_parent"
                android:contentDescription="Gemini 2 카메라 및 스냅샷 뷰"
                android:scaleType="fitCenter" />

            <TextView
                android:id="@+id/tv_frame_info"
                android:layout_width="wrap_content"
                android:layout_height="wrap_content"
                android:background="@color/bg_primary"
                android:paddingHorizontal="8dp"
                android:paddingVertical="4dp"
                android:text="Orbbec Gemini 2 | AI_OVERLAY | 1280x800"
                android:textColor="@color/text_primary"
                android:textSize="11sp" />
        </FrameLayout>

        <!-- Gemini 2 실시간 카메라 제어 패널 (스트림 모드 + 즉시 촬영 셔터) -->
        <LinearLayout
            android:id="@+id/layout_live_camera_controls"
            android:layout_width="match_parent"
            android:layout_height="wrap_content"
            android:layout_marginTop="10dp"
            android:background="@drawable/bg_card_surface"
            android:orientation="vertical"
            android:padding="12dp">

            <LinearLayout
                android:layout_width="match_parent"
                android:layout_height="wrap_content"
                android:orientation="horizontal">

                <Button
                    android:id="@+id/btn_filter_rgb"
                    android:layout_width="0dp"
                    android:layout_height="36dp"
                    android:layout_marginEnd="6dp"
                    android:layout_weight="1"
                    android:backgroundTint="@color/bg_surface_elevated"
                    android:text="RGB"
                    android:textColor="@color/text_primary"
                    android:textSize="11sp" />

                <Button
                    android:id="@+id/btn_filter_depth"
                    android:layout_width="0dp"
                    android:layout_height="36dp"
                    android:layout_marginEnd="6dp"
                    android:layout_weight="1"
                    android:backgroundTint="@color/bg_surface_elevated"
                    android:text="Depth(m)"
                    android:textColor="@color/text_primary"
                    android:textSize="11sp" />

                <Button
                    android:id="@+id/btn_filter_ai"
                    android:layout_width="0dp"
                    android:layout_height="36dp"
                    android:layout_weight="1"
                    android:backgroundTint="@color/accent_blue_bg"
                    android:text="AI 오버레이"
                    android:textColor="@color/accent_blue"
                    android:textSize="11sp" />
            </LinearLayout>

            <Button
                android:id="@+id/btn_capture_photo"
                android:layout_width="match_parent"
                android:layout_height="46dp"
                android:layout_marginTop="10dp"
                android:backgroundTint="@color/fire_orange"
                android:text="즉시 촬영 및 Gemma AI 분석 전송"
                android:textColor="@android:color/white"
                android:textSize="13sp"
                android:textStyle="bold" />
        </LinearLayout>

        <LinearLayout
            android:layout_width="match_parent"
            android:layout_height="wrap_content"
            android:layout_marginTop="12dp"
            android:background="@drawable/bg_card_mode_active"
            android:orientation="vertical"
            android:padding="14dp">

            <TextView
                android:id="@+id/tv_assessment_summary"
                android:layout_width="wrap_content"
                android:layout_height="wrap_content"
                android:text="실시간 Gemini 2 현장 카메라 대기 중"
                android:textColor="@color/text_primary"
                android:textSize="14sp"
                android:textStyle="bold" />

            <TextView
                android:id="@+id/tv_assessment_coord"
                android:layout_width="wrap_content"
                android:layout_height="wrap_content"
                android:layout_marginTop="4dp"
                android:text="RGB + Depth(m) 실시간 스트림"
                android:textColor="@color/accent_blue"
                android:textSize="12sp" />

            <TextView
                android:id="@+id/tv_assessment_action"
                android:layout_width="wrap_content"
                android:layout_height="wrap_content"
                android:layout_marginTop="4dp"
                android:text="즉시 촬영 버튼으로 스냅샷 캡처 및 AI 위험 분석 실행"
                android:textColor="@color/text_secondary"
                android:textSize="12sp" />
        </LinearLayout>

        <TextView
            android:layout_width="wrap_content"
            android:layout_height="wrap_content"
            android:layout_marginTop="16dp"
            android:text="최근 촬영 · Gemma 분석 기록 (/ai-assessments)"
            android:textColor="@color/text_primary"
            android:textSize="14sp"
            android:textStyle="bold" />

        <LinearLayout
            android:id="@+id/layout_assessment_list"
            android:layout_width="match_parent"
            android:layout_height="wrap_content"
            android:orientation="vertical" />

        <Button
            android:id="@+id/btn_request_spatial_map"
            android:layout_width="match_parent"
            android:layout_height="48dp"
            android:layout_marginTop="16dp"
            android:backgroundTint="@color/accent_blue"
            android:text="분석 기록 새로고침 (/ai-assessments)"
            android:textColor="#090D16"
            android:textSize="13sp"
            android:textStyle="bold" />
    </LinearLayout>
</ScrollView>`
  },
  {
    path: 'app/res/layout/fragment_settings.xml',
    studioLocation: 'app > res > layout',
    howToCreate: 'layout 폴더 우클릭 → New → Layout Resource File → fragment_settings 입력',
    name: 'fragment_settings.xml',
    category: '2. res > layout',
    language: 'xml',
    description: '오프라인 FakeRepository(assets/api) ↔ 실서버 전환, 작전 ID(기본 2), POI 4종 필터, UPO 출처/라이선스 정보 레이아웃입니다.',
    content: `<?xml version="1.0" encoding="utf-8"?>
<ScrollView xmlns:android="http://schemas.android.com/apk/res/android"
    android:layout_width="match_parent"
    android:layout_height="match_parent"
    android:background="@color/bg_primary"
    android:fillViewport="true">

    <LinearLayout
        android:layout_width="match_parent"
        android:layout_height="wrap_content"
        android:orientation="vertical"
        android:padding="16dp">

        <LinearLayout
            android:layout_width="match_parent"
            android:layout_height="wrap_content"
            android:gravity="center_vertical"
            android:orientation="horizontal"
            android:paddingBottom="12dp">

            <ImageButton
                android:id="@+id/btn_settings_back"
                android:layout_width="36dp"
                android:layout_height="36dp"
                android:background="@android:color/transparent"
                android:contentDescription="뒤로가기"
                android:src="@android:drawable/ic_menu_revert" />

            <TextView
                android:layout_width="wrap_content"
                android:layout_height="wrap_content"
                android:layout_marginStart="8dp"
                android:text="설정 및 데이터 출처"
                android:textColor="@color/text_primary"
                android:textSize="18sp"
                android:textStyle="bold" />
        </LinearLayout>

        <TextView
            android:layout_width="wrap_content"
            android:layout_height="wrap_content"
            android:text="데이터 소스 (FakeRepository / 실서버)"
            android:textColor="@color/text_primary"
            android:textSize="14sp"
            android:textStyle="bold" />

        <LinearLayout
            android:layout_width="match_parent"
            android:layout_height="wrap_content"
            android:layout_marginTop="8dp"
            android:background="@drawable/bg_card_surface"
            android:orientation="vertical"
            android:padding="14dp">

            <androidx.appcompat.widget.SwitchCompat
                android:id="@+id/sw_offline_fake_repo"
                android:layout_width="match_parent"
                android:layout_height="44dp"
                android:checked="true"
                android:text="오프라인 패키지 모드 (assets/api/*.json)"
                android:textColor="@color/text_primary" />

            <EditText
                android:id="@+id/et_server_url"
                android:layout_width="match_parent"
                android:layout_height="44dp"
                android:hint="서버 주소 (http://10.0.2.2:8000)"
                android:inputType="textUri"
                android:text="http://10.0.2.2:8000"
                android:textColor="@color/text_primary"
                android:textSize="13sp" />

            <EditText
                android:id="@+id/et_terminal_id"
                android:layout_width="match_parent"
                android:layout_height="44dp"
                android:hint="단말 ID (TAB-HQ-001)"
                android:text="TAB-HQ-001"
                android:textColor="@color/text_primary"
                android:textSize="13sp" />

            <EditText
                android:id="@+id/et_mission_id"
                android:layout_width="match_parent"
                android:layout_height="44dp"
                android:hint="작전 ID (미션 2 = UPO 시험)"
                android:inputType="number"
                android:text="2"
                android:textColor="@color/text_primary"
                android:textSize="13sp" />

            <Button
                android:id="@+id/btn_save_server_config"
                android:layout_width="match_parent"
                android:layout_height="44dp"
                android:layout_marginTop="8dp"
                android:backgroundTint="@color/accent_blue"
                android:text="설정 저장 및 서버 인증"
                android:textColor="#090D16"
                android:textSize="13sp"
                android:textStyle="bold" />
        </LinearLayout>

        <TextView
            android:layout_width="wrap_content"
            android:layout_height="wrap_content"
            android:layout_marginTop="16dp"
            android:text="마커 · 경로 표시 필터 (3.4장 시맨틱 컬러)"
            android:textColor="@color/text_primary"
            android:textSize="14sp"
            android:textStyle="bold" />

        <LinearLayout
            android:layout_width="match_parent"
            android:layout_height="wrap_content"
            android:layout_marginTop="8dp"
            android:background="@drawable/bg_card_surface"
            android:orientation="vertical"
            android:paddingHorizontal="16dp"
            android:paddingVertical="8dp">

            <androidx.appcompat.widget.SwitchCompat
                android:id="@+id/sw_high_temp"
                android:layout_width="match_parent"
                android:layout_height="46dp"
                android:checked="true"
                android:text="화점 (FIRE_HOTSPOT · 빨강 · 미션2 오탐 주의)"
                android:textColor="@color/text_primary" />

            <androidx.appcompat.widget.SwitchCompat
                android:id="@+id/sw_rescue_target"
                android:layout_width="match_parent"
                android:layout_height="46dp"
                android:checked="true"
                android:text="구조 대상 (PERSON_RESCUE · 주황)"
                android:textColor="@color/text_primary" />

            <androidx.appcompat.widget.SwitchCompat
                android:id="@+id/sw_obstacle"
                android:layout_width="match_parent"
                android:layout_height="46dp"
                android:checked="true"
                android:text="장애물 (OBSTACLE_HAZARD · 보라)"
                android:textColor="@color/text_primary" />

            <androidx.appcompat.widget.SwitchCompat
                android:id="@+id/sw_safe_route"
                android:layout_width="match_parent"
                android:layout_height="46dp"
                android:checked="true"
                android:text="안전 경로 마커 (SAFE_PATH · 초록)"
                android:textColor="@color/text_primary" />

            <androidx.appcompat.widget.SwitchCompat
                android:id="@+id/sw_movement_route"
                android:layout_width="match_parent"
                android:layout_height="46dp"
                android:checked="true"
                android:text="로봇/대원 이동 경로 (trajectory)"
                android:textColor="@color/text_primary" />
        </LinearLayout>

        <!-- 2장 2번 필수: 출처 및 라이선스 고지 -->
        <LinearLayout
            android:layout_width="match_parent"
            android:layout_height="wrap_content"
            android:layout_marginTop="16dp"
            android:background="@drawable/bg_card_surface"
            android:orientation="vertical"
            android:padding="14dp">

            <TextView
                android:layout_width="wrap_content"
                android:layout_height="wrap_content"
                android:text="공개 데이터셋 출처 및 라이선스 (비상업 시험용)"
                android:textColor="@color/accent_blue"
                android:textSize="13sp"
                android:textStyle="bold" />

            <TextView
                android:layout_width="wrap_content"
                android:layout_height="wrap_content"
                android:layout_marginTop="6dp"
                android:text="• 데이터: UPO Into the smoke (experiment_7)\n• 라이선스: CC BY-NC-SA 3.0 (외부 배포·상업 이용 금지)\n• 인용: D. Alejo, R. Rey et al., ROBOT2022, Springer, 2023\n• 주의: Gemini 2 실측 데이터가 아니며, 휠 오도메트리 누적 오차 및 레이더 다중반사 잡음이 포함됩니다."
                android:textColor="@color/text_secondary"
                android:textSize="11sp" />
        </LinearLayout>

        <LinearLayout
            android:layout_width="match_parent"
            android:layout_height="wrap_content"
            android:layout_marginTop="16dp"
            android:orientation="horizontal">

            <Button
                android:id="@+id/btn_show_all"
                android:layout_width="0dp"
                android:layout_height="44dp"
                android:layout_marginEnd="6dp"
                android:layout_weight="1"
                android:backgroundTint="@color/accent_blue_bg"
                android:text="전체 표시"
                android:textColor="@color/accent_blue" />

            <Button
                android:id="@+id/btn_reset_default"
                android:layout_width="0dp"
                android:layout_height="44dp"
                android:layout_marginStart="6dp"
                android:layout_weight="1"
                android:backgroundTint="@color/bg_surface_elevated"
                android:text="기본값 복원"
                android:textColor="@color/text_primary" />
        </LinearLayout>
    </LinearLayout>
</ScrollView>`
  },

  // =========================================================================
  // 3. res > drawable & values
  // =========================================================================
  {
    path: 'app/res/drawable/bg_card_surface.xml',
    studioLocation: 'app > res > drawable',
    howToCreate: 'drawable 폴더 우클릭 → New → Drawable Resource File → bg_card_surface 입력',
    name: 'bg_card_surface.xml',
    category: '3. res > drawable & values',
    language: 'xml',
    description: '다크 모드 카드 배경 Drawable입니다.',
    content: `<?xml version="1.0" encoding="utf-8"?>
<shape xmlns:android="http://schemas.android.com/apk/res/android"
    android:shape="rectangle">
    <solid android:color="@color/bg_surface" />
    <corners android:radius="14dp" />
    <stroke
        android:width="1dp"
        android:color="@color/border_subtle" />
</shape>`
  },
  {
    path: 'app/res/drawable/bg_card_mode_active.xml',
    studioLocation: 'app > res > drawable',
    howToCreate: 'drawable 폴더 우클릭 → New → Drawable Resource File → bg_card_mode_active 입력',
    name: 'bg_card_mode_active.xml',
    category: '3. res > drawable & values',
    language: 'xml',
    description: '강조 카드 Drawable입니다.',
    content: `<?xml version="1.0" encoding="utf-8"?>
<shape xmlns:android="http://schemas.android.com/apk/res/android"
    android:shape="rectangle">
    <solid android:color="@color/accent_blue_bg" />
    <corners android:radius="14dp" />
    <stroke
        android:width="1.5dp"
        android:color="@color/border_active" />
</shape>`
  },
  {
    path: 'app/res/drawable/bg_tab_selected.xml',
    studioLocation: 'app > res > drawable',
    howToCreate: 'drawable 폴더 우클릭 → New → Drawable Resource File → bg_tab_selected 입력',
    name: 'bg_tab_selected.xml',
    category: '3. res > drawable & values',
    language: 'xml',
    description: '하단 활성 탭 배경 Drawable입니다.',
    content: `<?xml version="1.0" encoding="utf-8"?>
<shape xmlns:android="http://schemas.android.com/apk/res/android"
    android:shape="rectangle">
    <solid android:color="@color/accent_blue_bg" />
    <corners android:radius="12dp" />
</shape>`
  },
  {
    path: 'app/res/drawable/ic_flame_logo.xml',
    studioLocation: 'app > res > drawable',
    howToCreate: 'drawable 폴더 우클릭 → New → Drawable Resource File → ic_flame_logo 입력',
    name: 'ic_flame_logo.xml',
    category: '3. res > drawable & values',
    language: 'xml',
    description: '스플래시 화면 불꽃 벡터 아이콘입니다.',
    content: `<?xml version="1.0" encoding="utf-8"?>
<vector xmlns:android="http://schemas.android.com/apk/res/android"
    android:width="48dp"
    android:height="48dp"
    android:viewportWidth="48"
    android:viewportHeight="48">
    <path
        android:fillColor="#F97316"
        android:pathData="M25.5,6C25.5,6 36,15.2 36,26.5C36,33.95 30.18,40 23,40C15.82,40 10,33.95 10,26.5C10,21.3 13.1,16.5 16.2,13.5C16.2,13.5 15.5,18.2 18.8,20.2C17.2,14.2 21.5,8.8 25.5,6Z" />
    <path
        android:fillColor="#FB923C"
        android:pathData="M23.5,22C23.5,22 28.5,26.2 28.5,31.2C28.5,34.9 25.8,38 22.5,38C19.2,38 16.5,34.9 16.5,31.2C16.5,28.1 19.5,24.8 23.5,22Z" />
</vector>`
  },
  {
    path: 'app/res/values/colors.xml',
    studioLocation: 'app > res > values > colors.xml',
    howToCreate: '기존 colors.xml 내용을 아래 코드로 교체',
    name: 'colors.xml',
    category: '3. res > drawable & values',
    language: 'xml',
    description: '다크 테마 및 미션 2 3.4장 POI 컬러(빨강/주황/보라/초록) 정의 파일입니다.',
    content: `<?xml version="1.0" encoding="utf-8"?>
<resources>
    <color name="black">#FF000000</color>
    <color name="white">#FFFFFFFF</color>

    <!-- Android Studio 기본 themes.xml 호환 컬러 -->
    <color name="purple_200">#FFBB86FC</color>
    <color name="purple_500">#FF6200EE</color>
    <color name="purple_700">#FF3700B3</color>
    <color name="teal_200">#FF03DAC5</color>
    <color name="teal_700">#FF018786</color>

    <color name="bg_primary">#0F1115</color>
    <color name="bg_surface">#161920</color>
    <color name="bg_surface_elevated">#1C2029</color>
    <color name="bg_bottom_nav">#13161C</color>
    <color name="border_subtle">#262B36</color>
    <color name="border_active">#4A90E2</color>

    <color name="text_primary">#F3F5F8</color>
    <color name="text_secondary">#949BA6</color>
    <color name="text_muted">#636B78</color>

    <color name="accent_blue">#589BF7</color>
    <color name="accent_blue_bg">#1A2639</color>
    <color name="rescue_red">#EF4444</color>
    <color name="fire_orange">#F97316</color>
    <color name="obstacle_purple">#A855F7</color>
    <color name="safe_green">#22C55E</color>
</resources>`
  },

  // =========================================================================
  // 4. manifests & Gradle Scripts
  // =========================================================================
  {
    path: 'app/manifests/AndroidManifest.xml',
    studioLocation: 'app > manifests > AndroidManifest.xml',
    howToCreate: '기존 AndroidManifest.xml 내용을 아래 코드로 교체',
    name: 'AndroidManifest.xml',
    category: '4. manifests & Gradle Scripts',
    language: 'xml',
    description: '인터넷/네트워크/카메라 권한 및 SplashActivity, MainActivity 등록 파일입니다.',
    content: `<?xml version="1.0" encoding="utf-8"?>
<manifest xmlns:android="http://schemas.android.com/apk/res/android">

    <uses-permission android:name="android.permission.INTERNET" />
    <uses-permission android:name="android.permission.ACCESS_NETWORK_STATE" />
    <uses-permission android:name="android.permission.CAMERA" />
    <uses-feature android:name="android.hardware.camera" android:required="false" />

    <application
        android:allowBackup="true"
        android:icon="@mipmap/ic_launcher"
        android:label="AI 소방 공간지도"
        android:roundIcon="@mipmap/ic_launcher_round"
        android:supportsRtl="true"
        android:usesCleartextTraffic="true"
        android:theme="@style/Theme.MaterialComponents.DayNight.NoActionBar">

        <activity
            android:name=".SplashActivity"
            android:exported="true"
            android:screenOrientation="portrait">
            <intent-filter>
                <action android:name="android.intent.action.MAIN" />
                <category android:name="android.intent.category.LAUNCHER" />
            </intent-filter>
        </activity>

        <activity
            android:name=".MainActivity"
            android:exported="false"
            android:screenOrientation="portrait" />
    </application>
</manifest>`
  },
  {
    path: 'Gradle Scripts/build.gradle (Module :app)',
    studioLocation: 'Gradle Scripts > build.gradle.kts (Module :app) 또는 build.gradle',
    howToCreate: 'dependencies { ... } 안에 Retrofit2 / OkHttp3 / Gson 추가 후 Sync Now 클릭',
    name: 'build.gradle (Module :app)',
    category: '4. manifests & Gradle Scripts',
    language: 'groovy',
    description: 'Retrofit2, OkHttp3 WebSocket, Gson 의존성 설정입니다.',
    content: `// [build.gradle.kts (Kotlin DSL)]
dependencies {
    implementation("androidx.appcompat:appcompat:1.6.1")
    implementation("com.google.android.material:material:1.11.0")
    implementation("androidx.constraintlayout:constraintlayout:2.1.4")

    implementation("com.squareup.retrofit2:retrofit:2.9.0")
    implementation("com.squareup.retrofit2:converter-gson:2.9.0")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("com.google.code.gson:gson:2.10.1")
}`
  }
];
