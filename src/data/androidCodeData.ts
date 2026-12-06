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
  // 1. kotlin+java > com.example.capston (9개 Java 파일 - GitHub 서버/엣지 완벽 호환)
  // =========================================================================
  {
    path: 'app/kotlin+java/com.example.capston/MainActivity.java',
    studioLocation: 'app > kotlin+java > com.example.capston',
    howToCreate: 'com.example.capston 우클릭 → New → Java Class → MainActivity 입력 (이미 있으면 내용 덮어쓰기)',
    name: 'MainActivity.java',
    category: '1. kotlin+java > com.example.capston',
    language: 'java',
    description: '앱 시작 시 3단계 보안 로그인(/api/v1/auth/terminal/check → /api/v1/auth/login)을 수행하고 하단 3개 탭(지도 / 카메라 / 설정) 전환을 담당하는 메인 액티비티입니다.',
    content: `package com.example.capston;

import android.os.Bundle;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;
import androidx.fragment.app.Fragment;
import androidx.fragment.app.FragmentTransaction;

/**
 * 메인 액티비티 (GitHub ZeroJ1nZero/RescueAI 서버 규격 9.2~9.3 연동)
 * - 앱 시작 시 단말 인가 확인(/auth/terminal/check) 및 로그인(/auth/login) 자동 수행
 * - 하단 커스텀 탭 네비게이션 (지도 / 카메라(세션 분석 결과) / 설정) 관리
 */
public class MainActivity extends AppCompatActivity {

    private final MapSettingsState settingsState = new MapSettingsState();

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

        mapFragment = new MapFragment();
        cameraFragment = new CameraFragment();
        settingsFragment = new SettingsFragment();

        initBottomNav();

        if (savedInstanceState == null) {
            switchTab(0);
        }

        // 앱 시작 시 서버 3단계 보안 인증 (단말 검증 -> PIN 로그인 -> JWT 저장)
        MissionWebSocketClient.authenticateAndConnect(this, new MissionWebSocketClient.AuthCallback() {
            @Override
            public void onAuthSuccess(ApiModels.LoginResponse loginRes) {
                String officerName = (loginRes.officer != null) ? loginRes.officer.fullName : "지휘관";
                String rank = (loginRes.officer != null) ? loginRes.officer.rank : "";
                Toast.makeText(MainActivity.this,
                        "인증 완료: " + officerName + " " + rank + " (" + loginRes.terminalId + ")",
                        Toast.LENGTH_SHORT).show();
                if (mapFragment != null && mapFragment.isAdded()) {
                    mapFragment.refreshServerData();
                }
            }

            @Override
            public void onAuthError(String message) {
                // 서버 미실행 시 로컬 프리뷰 모드로 동작 안내
            }
        });
    }

    private void initBottomNav() {
        tabMap = findViewById(R.id.tab_map);
        tabCamera = findViewById(R.id.tab_camera);
        tabSettings = findViewById(R.id.tab_settings);

        tvTabMap = findViewById(R.id.tv_tab_map);
        tvTabCamera = findViewById(R.id.tv_tab_camera);
        tvTabSettings = findViewById(R.id.tv_tab_settings);

        tabMap.setOnClickListener(v -> switchTab(0));
        tabCamera.setOnClickListener(v -> switchTab(1));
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
}`
  },
  {
    path: 'app/kotlin+java/com.example.capston/SplashActivity.java',
    studioLocation: 'app > kotlin+java > com.example.capston',
    howToCreate: 'com.example.capston 우클릭 → New → Java Class → SplashActivity 입력',
    name: 'SplashActivity.java',
    category: '1. kotlin+java > com.example.capston',
    language: 'java',
    description: '앱 실행 시 불꽃 로고와 "공간 데이터 불러오는 중..." 게이지를 보여준 뒤 MainActivity로 이동하는 스플래시 화면입니다.',
    content: `package com.example.capston;

import android.animation.ObjectAnimator;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.animation.DecelerateInterpolator;
import android.widget.ProgressBar;

import androidx.appcompat.app.AppCompatActivity;

/**
 * 스플래시 화면 액티비티 (package: com.example.capston)
 */
public class SplashActivity extends AppCompatActivity {

    private static final int SPLASH_DURATION_MS = 2000;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_splash);

        ProgressBar progressSplash = findViewById(R.id.progress_splash);

        ObjectAnimator animator = ObjectAnimator.ofInt(progressSplash, "progress", 0, 100);
        animator.setDuration(SPLASH_DURATION_MS);
        animator.setInterpolator(new DecelerateInterpolator());
        animator.start();

        new Handler(Looper.getMainLooper()).postDelayed(() -> {
            Intent intent = new Intent(SplashActivity.this, MainActivity.class);
            startActivity(intent);
            overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out);
            finish();
        }, SPLASH_DURATION_MS);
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
    description: '실내 공간지도 화면 Fragment. 서버 /map-state(마커 목록) 및 /session-maps(session.h5 이동 경로·레이더 점군)를 불러오고, WebSocket("type" 분기: AI_MARKER_ALERT, ASSESSMENTS_IMPORTED, LOCATION_UPDATE)을 실시간 반영합니다.',
    content: `package com.example.capston;

import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageButton;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

import retrofit2.Call;
import retrofit2.Callback;
import retrofit2.Response;

/**
 * [관제 계층 - Layer 03] 실내 공간지도 프래그먼트
 * - docs/api_specification.md 5.2(/map-state), 5.4(/session-maps), 6·9.7(WebSocket), 9.8(2D 프레임 픽셀 좌표 규격) 완벽 준수
 */
public class MapFragment extends Fragment {

    private SpatialMapCanvasView mapCanvasView;
    private TextView tvHeaderSubtitle;
    private TextView tvCardBadge;
    private TextView tvCardTitle;
    private TextView tvCardLocation;
    private TextView tvCardRiskTime;
    private TextView tvLiveStatus;

    private final MissionWebSocketClient wsClient = new MissionWebSocketClient();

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
        tvCardBadge = view.findViewById(R.id.tv_card_badge);
        tvCardTitle = view.findViewById(R.id.tv_card_title);
        tvCardLocation = view.findViewById(R.id.tv_card_location);
        tvCardRiskTime = view.findViewById(R.id.tv_card_risk_time);
        tvLiveStatus = view.findViewById(R.id.tv_live_status);

        ImageButton btnZoomIn = view.findViewById(R.id.btn_zoom_in);
        ImageButton btnZoomOut = view.findViewById(R.id.btn_zoom_out);
        ImageButton btnMyLocation = view.findViewById(R.id.btn_my_location);
        ImageButton btnLayerToggle = view.findViewById(R.id.btn_layer_toggle);

        if (getActivity() instanceof MainActivity) {
            MapSettingsState settings = ((MainActivity) getActivity()).getSettingsState();
            mapCanvasView.setSettingsState(settings);
        }

        mapCanvasView.setOnNodeSelectedListener(this::updateBottomDetailCard);

        btnZoomIn.setOnClickListener(v -> mapCanvasView.zoomIn());
        btnZoomOut.setOnClickListener(v -> mapCanvasView.zoomOut());
        btnMyLocation.setOnClickListener(v -> {
            mapCanvasView.resetCameraCenter();
            refreshServerData();
            Toast.makeText(getContext(), "지도 중심 정렬 및 서버 상태 새로고침", Toast.LENGTH_SHORT).show();
        });
        btnLayerToggle.setOnClickListener(v -> {
            boolean nextMode = !mapCanvasView.isSessionRadarMode();
            mapCanvasView.setSessionRadarMode(nextMode);
            Toast.makeText(getContext(),
                    nextMode ? "세션 지도 모드 (session.h5 경로 + 레이더 점군)" : "건물 도면 모드 (2D 평면도 + AI 마커)",
                    Toast.LENGTH_SHORT).show();
        });

        refreshServerData();
    }

    @Override
    public void onResume() {
        super.onResume();
        // 9.2장 ⑦: 화면 복귀·재연결 시 /map-state 다시 호출
        refreshServerData();
    }

    public void refreshServerData() {
        if (!isAdded()) return;
        int missionId = MissionWebSocketClient.getMissionId();

        if (MissionWebSocketClient.getJwtToken().isEmpty()) {
            MissionWebSocketClient.authenticateAndConnect(requireContext(), new MissionWebSocketClient.AuthCallback() {
                @Override
                public void onAuthSuccess(ApiModels.LoginResponse loginRes) {
                    fetchMapState(missionId);
                    fetchSessionMaps(missionId);
                    connectRealtimeStream(missionId);
                }

                @Override
                public void onAuthError(String message) {
                    // 오프라인 시 기본 시드 표시
                }
            });
        } else {
            fetchMapState(missionId);
            fetchSessionMaps(missionId);
            connectRealtimeStream(missionId);
        }
    }

    /**
     * 9.5장: GET /api/v1/missions/{id}/map-state 조회 후 active_markers를 지도에 반영
     */
    private void fetchMapState(int missionId) {
        RescueApiService api = MissionWebSocketClient.createApiService();
        String bearer = "Bearer " + MissionWebSocketClient.getJwtToken();

        api.getMapState(bearer, missionId).enqueue(new Callback<ApiModels.MapStateResponse>() {
            @Override
            public void onResponse(@NonNull Call<ApiModels.MapStateResponse> call,
                                   @NonNull Response<ApiModels.MapStateResponse> response) {
                if (!isAdded() || !response.isSuccessful() || response.body() == null) return;
                ApiModels.MapStateResponse state = response.body();

                if (tvHeaderSubtitle != null && state.title != null) {
                    tvHeaderSubtitle.setText(String.format(Locale.KOREA,
                            "작전 #%d %s · %s", state.missionId, state.title, state.deviceId));
                }

                List<SpatialNode> serverNodes = new ArrayList<>();
                int rCount = 1, hCount = 1, oCount = 1;

                if (state.activeMarkers != null) {
                    for (ApiModels.MapMarker m : state.activeMarkers) {
                        SpatialNode.NodeType nodeType;
                        String displayId;
                        if ("PERSON_RESCUE".equalsIgnoreCase(m.poiType)) {
                            nodeType = SpatialNode.NodeType.RESCUE_TARGET;
                            displayId = String.format(Locale.KOREA, "R-%02d", rCount++);
                        } else if ("FIRE_HOTSPOT".equalsIgnoreCase(m.poiType)) {
                            nodeType = SpatialNode.NodeType.HIGH_TEMP_ZONE;
                            displayId = String.format(Locale.KOREA, "H-%02d", hCount++);
                        } else {
                            nodeType = SpatialNode.NodeType.OBSTACLE_WARN;
                            displayId = String.format(Locale.KOREA, "O-%02d", oCount++);
                        }

                        SpatialNode.RiskLevel risk = parseRiskLevel(m.hazardLevel);
                        float px = (m.coord != null) ? m.coord.x : 0f;
                        float py = (m.coord != null) ? m.coord.y : 0f;

                        // 9.8장: 마커 coord는 2D 프레임 픽셀값(예: 640x480 기준)이므로 도면 비율(0.15~0.85)로 정규화 배치
                        float normX = (px > 30f) ? Math.max(0.12f, Math.min(0.88f, px / 640f)) : Math.max(0.12f, Math.min(0.88f, px / 15f));
                        float normY = (py > 30f) ? Math.max(0.12f, Math.min(0.88f, py / 480f)) : Math.max(0.12f, Math.min(0.88f, py / 10f));

                        String timeStr = formatUnixMs(m.timestamp);
                        String summaryText = (m.summary != null && !m.summary.isEmpty()) ? m.summary : m.title;

                        serverNodes.add(new SpatialNode(
                                displayId,
                                m.assessmentId,
                                summaryText,
                                m.actionRecommendation,
                                nodeType,
                                risk,
                                normX,
                                normY,
                                px,
                                py,
                                timeStr,
                                m.snapshotUrl
                        ));
                    }
                }

                if (state.currentLocation != null) {
                    float cx = Math.max(0.1f, Math.min(0.9f, state.currentLocation.x / 15f));
                    float cy = Math.max(0.1f, Math.min(0.9f, state.currentLocation.y / 10f));
                    serverNodes.add(new SpatialNode(
                            "C-01", 0, "카메라 · 현재 위치", "실시간 위치 수신 중",
                            SpatialNode.NodeType.CAMERA_POS, SpatialNode.RiskLevel.NORMAL,
                            cx, cy, state.currentLocation.x, state.currentLocation.y,
                            formatUnixMs(System.currentTimeMillis()), null
                    ));
                }

                if (!serverNodes.isEmpty()) {
                    mapCanvasView.setServerNodes(serverNodes);
                    updateBottomDetailCard(serverNodes.get(0));
                }
            }

            @Override
            public void onFailure(@NonNull Call<ApiModels.MapStateResponse> call, @NonNull Throwable t) {
                // 서버 오프라인 시 기본 시드 유지
            }
        });
    }

    /**
     * 5.4장: GET /api/v1/missions/{id}/session-maps → 상세 경로(trajectory) + 레이더 점군(radar_points) 조회
     */
    private void fetchSessionMaps(int missionId) {
        RescueApiService api = MissionWebSocketClient.createApiService();
        String bearer = "Bearer " + MissionWebSocketClient.getJwtToken();

        api.listSessionMaps(bearer, missionId).enqueue(new Callback<List<ApiModels.SessionMapSummary>>() {
            @Override
            public void onResponse(@NonNull Call<List<ApiModels.SessionMapSummary>> call,
                                   @NonNull Response<List<ApiModels.SessionMapSummary>> response) {
                if (!isAdded() || !response.isSuccessful() || response.body() == null || response.body().isEmpty()) {
                    return;
                }
                ApiModels.SessionMapSummary latestMap = response.body().get(response.body().size() - 1);
                api.getSessionMapDetail(bearer, missionId, latestMap.sessionMapId, 20000, 1)
                        .enqueue(new Callback<ApiModels.SessionMapDetail>() {
                            @Override
                            public void onResponse(@NonNull Call<ApiModels.SessionMapDetail> call,
                                                   @NonNull Response<ApiModels.SessionMapDetail> detailRes) {
                                if (!isAdded() || !detailRes.isSuccessful() || detailRes.body() == null) return;
                                mapCanvasView.setSessionMapDetail(detailRes.body());
                            }

                            @Override
                            public void onFailure(@NonNull Call<ApiModels.SessionMapDetail> call, @NonNull Throwable t) {
                            }
                        });
            }

            @Override
            public void onFailure(@NonNull Call<List<ApiModels.SessionMapSummary>> call, @NonNull Throwable t) {
            }
        });
    }

    /**
     * 6장 & 9.7장: 실시간 WebSocket 연결 ("type" 키 분기)
     */
    private void connectRealtimeStream(int missionId) {
        String token = MissionWebSocketClient.getJwtToken();
        if (token == null || token.isEmpty()) return;

        wsClient.connect(missionId, token, new MissionWebSocketClient.RealtimeEventListener() {
            @Override
            public void onConnectionEstablished(String officer, String role, String message) {
                if (tvLiveStatus != null) {
                    tvLiveStatus.setText("● LIVE");
                }
            }

            @Override
            public void onLocationUpdate(float x, float y, float z, int frameId,
                                         @Nullable Float yaw, @Nullable Float maxTemperature) {
                mapCanvasView.updateLiveCameraPose(x, y, yaw);
            }

            @Override
            public void onAiMarkerAlert(int assessmentId, long timestamp, String hazardLevel,
                                        String poiType, String title, String summary,
                                        String actionRecommendation, float coordX, float coordY,
                                        @Nullable String snapshotUrl) {
                String timeStr = formatUnixMs(timestamp);
                String displayId = "A-" + assessmentId;
                tvCardTitle.setText(String.format(Locale.KOREA, "%s · %s", displayId, summary));
                // 9.8장: 2D 프레임 픽셀 기준 좌표 표기 (가짜 거리·온도 기본값 금지)
                tvCardLocation.setText(String.format(Locale.KOREA,
                        "화면 위치 X:%.0f, Y:%.0f (2D 프레임 기준)   권고: %s",
                        coordX, coordY,
                        (actionRecommendation != null ? actionRecommendation : "—")));
                tvCardRiskTime.setText(String.format(Locale.KOREA,
                        "위험도 %s   관측 시각 %s", hazardLevel, timeStr));
                fetchMapState(missionId);
            }

            @Override
            public void onAssessmentsImported(int count, int alertCount, String message) {
                // 9.7장: SSD 가져오기(fire_vision_import) 완료 시 /map-state 즉시 재조회
                Toast.makeText(getContext(), message, Toast.LENGTH_SHORT).show();
                fetchMapState(missionId);
                fetchSessionMaps(missionId);
            }

            @Override
            public void onConnectionStateChanged(boolean isConnected) {
                if (tvLiveStatus != null) {
                    tvLiveStatus.setText(isConnected ? "● LIVE" : "● 로컬/대기");
                }
            }
        });
    }

    /**
     * 9.8장 좌표 단위 규칙 반영: "화면 위치 X:286, Y:500 (2D 프레임 기준)"
     */
    private void updateBottomDetailCard(SpatialNode node) {
        if (tvCardBadge != null) {
            tvCardBadge.setText(node.getId().substring(0, 1));
        }
        tvCardTitle.setText(String.format(Locale.KOREA, "%s · %s", node.getId(), node.getTitle()));
        tvCardLocation.setText(String.format(Locale.KOREA,
                "화면 위치 X:%.0f, Y:%.0f (2D 프레임 기준)",
                node.getFrameCoordX(), node.getFrameCoordY()));
        tvCardRiskTime.setText(String.format(Locale.KOREA,
                "위험도 %s   관측 시각 %s   |   %s",
                node.getRiskLevel().getLabel(),
                node.getObservedTime(),
                node.getActionRecommendation() != null ? node.getActionRecommendation() : "—"));
    }

    private SpatialNode.RiskLevel parseRiskLevel(String hazardLevel) {
        if ("CRITICAL".equalsIgnoreCase(hazardLevel)) return SpatialNode.RiskLevel.EMERGENCY;
        if ("WARNING".equalsIgnoreCase(hazardLevel)) return SpatialNode.RiskLevel.CAUTION;
        return SpatialNode.RiskLevel.NORMAL;
    }

    public static String formatUnixMs(long timestampMs) {
        if (timestampMs <= 0) return "—";
        return new SimpleDateFormat("HH:mm:ss", Locale.KOREA).format(new Date(timestampMs));
    }

    @Override
    public void onDestroyView() {
        super.onDestroyView();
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
    description: '[규격 9.9장 반영] 삭제된 /telemetry/batch 전송을 제거하고, 서버 /ai-assessments 에서 SSD 세션 분석 결과(snapshot_url + detected_objects[].screen_box 바운딩 박스 오버레이)를 조회·시각화하는 화면입니다.',
    content: `package com.example.capston;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;

import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import retrofit2.Call;
import retrofit2.Callback;
import retrofit2.Response;

/**
 * [분석 결과 뷰어 - docs/api_specification.md 9.9장 규격]
 * - 현장 데이터는 SSD → import_fire_vision_session.py 로 서버에 유입됩니다 (/telemetry API 삭제 반영).
 * - 카메라 탭은 발표자료 8쪽 설계대로 /ai-assessments 분석 프레임(snapshot_url) 위에
 *   detected_objects[].screen_box 바운딩 박스(person=Red, fire/smoke=Orange, 기타=Yellow)를 비율 변환해 그립니다.
 */
public class CameraFragment extends Fragment {

    private ImageView ivSnapshotPreview;
    private TextView tvBadgeSessionResult;
    private TextView tvFrameInfo;
    private TextView tvAssessmentSummary;
    private TextView tvAssessmentAction;
    private TextView tvAssessmentCoord;
    private LinearLayout layoutAssessmentList;
    private Button btnRefreshAssessments;

    private final List<ApiModels.AiAssessmentDto> assessmentList = new ArrayList<>();
    private final ExecutorService imageExecutor = Executors.newSingleThreadExecutor();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        return inflater.inflate(R.layout.fragment_camera, container, false);
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);

        ivSnapshotPreview = view.findViewById(R.id.iv_snapshot_preview);
        tvBadgeSessionResult = view.findViewById(R.id.tv_badge_session_result);
        tvFrameInfo = view.findViewById(R.id.tv_frame_info);
        tvAssessmentSummary = view.findViewById(R.id.tv_assessment_summary);
        tvAssessmentAction = view.findViewById(R.id.tv_assessment_action);
        tvAssessmentCoord = view.findViewById(R.id.tv_assessment_coord);
        layoutAssessmentList = view.findViewById(R.id.layout_assessment_list);
        btnRefreshAssessments = view.findViewById(R.id.btn_request_spatial_map);

        btnRefreshAssessments.setText("새로고침 (/ai-assessments & /map-state 재조회)");
        btnRefreshAssessments.setOnClickListener(v -> fetchAiAssessments(true));

        // 초기 로컬 시드 표시 후 서버 조회
        loadFallbackSampleAssessments();
        fetchAiAssessments(false);
    }

    /**
     * 9.6장 & 9.9장: GET /api/v1/missions/{id}/ai-assessments?limit=50 최신순 조회
     */
    private void fetchAiAssessments(boolean showToast) {
        btnRefreshAssessments.setEnabled(false);
        btnRefreshAssessments.setText("서버 분석 이력(/ai-assessments) 불러오는 중...");

        RescueApiService api = MissionWebSocketClient.createApiService();
        String bearer = "Bearer " + MissionWebSocketClient.getJwtToken();
        int missionId = MissionWebSocketClient.getMissionId();

        api.getAiAssessments(bearer, missionId, 50).enqueue(new Callback<List<ApiModels.AiAssessmentDto>>() {
            @Override
            public void onResponse(@NonNull Call<List<ApiModels.AiAssessmentDto>> call,
                                   @NonNull Response<List<ApiModels.AiAssessmentDto>> response) {
                if (!isAdded()) return;
                btnRefreshAssessments.setEnabled(true);
                btnRefreshAssessments.setText("새로고침 (/ai-assessments & /map-state 재조회)");

                if (response.isSuccessful() && response.body() != null && !response.body().isEmpty()) {
                    assessmentList.clear();
                    assessmentList.addAll(response.body());
                    renderAssessmentList();
                    selectAssessment(assessmentList.get(0));
                    if (showToast) {
                        Toast.makeText(getContext(),
                                "세션 분석 결과 " + assessmentList.size() + "건 동기화 완료",
                                Toast.LENGTH_SHORT).show();
                    }
                } else if (showToast) {
                    Toast.makeText(getContext(),
                            "서버에 저장된 분석 이력이 없어 샘플 프레임(3건)을 표시합니다.",
                            Toast.LENGTH_SHORT).show();
                }
            }

            @Override
            public void onFailure(@NonNull Call<List<ApiModels.AiAssessmentDto>> call, @NonNull Throwable t) {
                if (!isAdded()) return;
                btnRefreshAssessments.setEnabled(true);
                btnRefreshAssessments.setText("새로고침 (/ai-assessments & /map-state 재조회)");
                if (showToast) {
                    Toast.makeText(getContext(),
                            "로컬 샘플 세션 분석 결과(snapshot_m1_step4/6/8) 표시 중",
                            Toast.LENGTH_SHORT).show();
                }
            }
        });
    }

    private void loadFallbackSampleAssessments() {
        assessmentList.clear();

        // 1. 구조 대상자 발견 (snapshot_m1_step4_person.jpg)
        ApiModels.AiAssessmentDto a1 = new ApiModels.AiAssessmentDto();
        a1.assessmentId = 39;
        a1.missionId = 1;
        a1.deviceId = "EDGE-CAM-01";
        a1.timestamp = 1763280009000L;
        a1.hazardLevel = "CRITICAL";
        a1.poiType = "PERSON_RESCUE";
        a1.situationSummary = "[person] 침실 모퉁이 부근 36.8℃ 생체 체온 핫스팟 및 쓰러진 요구조자 발견";
        a1.actionRecommendation = "구조 대상 후보 식별됨. 즉시 진입하여 인명 상태를 확인하고 구조를 실시하십시오.";
        a1.coordX = 320f;
        a1.coordY = 270f;
        a1.frameId = 15;
        a1.snapshotUrl = "/static/snapshots/snapshot_m1_step4_person.jpg";
        a1.detectedObjects = Collections.singletonList(
                new ApiModels.DetectedObject("person", Arrays.asList(240, 160, 400, 380), "바닥에 쓰러진 사람 형태 (36.8℃)")
        );

        // 2. 고온 화점 감지 (snapshot_m1_step6_fire.jpg)
        ApiModels.AiAssessmentDto a2 = new ApiModels.AiAssessmentDto();
        a2.assessmentId = 41;
        a2.missionId = 1;
        a2.deviceId = "EDGE-CAM-01";
        a2.timestamp = 1763280015000L;
        a2.hazardLevel = "CRITICAL";
        a2.poiType = "FIRE_HOTSPOT";
        a2.situationSummary = "[fire] 주방 싱크대 상단부 고온 발화점(84.5℃) 포착! 플래시오버 위험";
        a2.actionRecommendation = "화점 및 화재 위험 구역 식별됨. 방수 실시 및 우회 진입로를 확보하십시오.";
        a2.coordX = 320f;
        a2.coordY = 240f;
        a2.frameId = 24;
        a2.snapshotUrl = "/static/snapshots/snapshot_m1_step6_fire.jpg";
        a2.detectedObjects = Collections.singletonList(
                new ApiModels.DetectedObject("fire", Arrays.asList(200, 120, 440, 360), "고온 화점 및 화염 구역 (84.5℃)")
        );

        // 3. 낙하 장애물 감지 (snapshot_m1_step8_obstacle.jpg)
        ApiModels.AiAssessmentDto a3 = new ApiModels.AiAssessmentDto();
        a3.assessmentId = 44;
        a3.missionId = 1;
        a3.deviceId = "EDGE-CAM-01";
        a3.timestamp = 1763280021000L;
        a3.hazardLevel = "WARNING";
        a3.poiType = "OBSTACLE_HAZARD";
        a3.situationSummary = "[obstacle] 복도 후퇴 경로 0.5m 전방 천장 석고보드 및 덕트 낙하 장애물";
        a3.actionRecommendation = "이동 통행 장애물 식별됨. 화면 위치(screen_box)를 참고하여 우회 이동하십시오.";
        a3.coordX = 320f;
        a3.coordY = 300f;
        a3.frameId = 32;
        a3.snapshotUrl = "/static/snapshots/snapshot_m1_step8_obstacle.jpg";
        a3.detectedObjects = Collections.singletonList(
                new ApiModels.DetectedObject("obstacle", Arrays.asList(180, 200, 460, 400), "통로 폐쇄 낙하 장애물 (0.5m)")
        );

        assessmentList.add(a1);
        assessmentList.add(a2);
        assessmentList.add(a3);

        renderAssessmentList();
        selectAssessment(a1);
    }

    private void renderAssessmentList() {
        if (layoutAssessmentList == null || getContext() == null) return;
        layoutAssessmentList.removeAllViews();

        for (ApiModels.AiAssessmentDto item : assessmentList) {
            TextView row = new TextView(getContext());
            row.setBackgroundResource(R.drawable.bg_card_surface);
            row.setPadding(32, 26, 32, 26);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.topMargin = 16;
            row.setLayoutParams(lp);

            String timeStr = MapFragment.formatUnixMs(item.timestamp);
            String frameLabel = (item.frameId != null) ? ("Frame #" + item.frameId) : ("ID #" + item.assessmentId);
            row.setText(String.format(Locale.KOREA,
                    "[%s] %s (%s)\n%s\n화면 위치 X:%.0f, Y:%.0f (2D 프레임 기준)",
                    item.hazardLevel, frameLabel, timeStr, item.situationSummary, item.coordX, item.coordY));
            row.setTextColor(Color.parseColor("#F3F5F8"));
            row.setTextSize(12f);

            row.setOnClickListener(v -> selectAssessment(item));
            layoutAssessmentList.addView(row);
        }
    }

    /**
     * 9.9장: 선택한 판단의 snapshot_url 이미지 로드 + detected_objects[].screen_box 비율 변환 박스 오버레이
     */
    private void selectAssessment(ApiModels.AiAssessmentDto item) {
        String timeStr = MapFragment.formatUnixMs(item.timestamp);
        if (tvBadgeSessionResult != null) {
            tvBadgeSessionResult.setText(String.format(Locale.KOREA,
                    "● 세션 분석 결과 · 관측 %s", timeStr));
        }
        if (tvFrameInfo != null) {
            tvFrameInfo.setText(String.format(Locale.KOREA,
                    "Assessment #%d | Frame #%s | %s",
                    item.assessmentId,
                    item.frameId != null ? item.frameId : "—",
                    item.hazardLevel));
        }
        if (tvAssessmentSummary != null) {
            tvAssessmentSummary.setText(item.situationSummary != null ? item.situationSummary : "—");
        }
        if (tvAssessmentAction != null) {
            tvAssessmentAction.setText("행동 권고: " + (item.actionRecommendation != null ? item.actionRecommendation : "—"));
        }
        if (tvAssessmentCoord != null) {
            tvAssessmentCoord.setText(String.format(Locale.KOREA,
                    "화면 위치 X:%.0f, Y:%.0f (2D 프레임 기준)", item.coordX, item.coordY));
        }

        // 비동기로 서버 스냅샷(http://<서버>:8000 + snapshot_url) 다운로드 후 screen_box 오버레이
        imageExecutor.execute(() -> {
            Bitmap baseBitmap = null;
            if (item.snapshotUrl != null && !item.snapshotUrl.isEmpty()) {
                try {
                    String fullUrl = item.snapshotUrl.startsWith("http")
                            ? item.snapshotUrl
                            : MissionWebSocketClient.getBaseUrl() + item.snapshotUrl;
                    HttpURLConnection conn = (HttpURLConnection) new URL(fullUrl).openConnection();
                    conn.setConnectTimeout(2500);
                    conn.setReadTimeout(2500);
                    try (InputStream is = conn.getInputStream()) {
                        baseBitmap = BitmapFactory.decodeStream(is);
                    }
                } catch (Exception ignored) {
                }
            }

            Bitmap annotated = drawScreenBoxesOnBitmap(baseBitmap, item);
            mainHandler.post(() -> {
                if (ivSnapshotPreview != null && isAdded()) {
                    ivSnapshotPreview.setImageBitmap(annotated);
                }
            });
        });
    }

    /**
     * 9.9장 3~4번: detected_objects[].screen_box ([x1, y1, x2, y2])를 원본 해상도(640x480) 기준으로 그리기
     * - person: Red (#EF4444)
     * - fire / smoke: Orange (#F97316)
     * - 그 외 (chair, obstacle 등): Yellow (#EAB308)
     */
    private Bitmap drawScreenBoxesOnBitmap(@Nullable Bitmap source, ApiModels.AiAssessmentDto item) {
        int width = (source != null) ? source.getWidth() : 640;
        int height = (source != null) ? source.getHeight() : 480;

        Bitmap output = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(output);

        if (source != null) {
            canvas.drawBitmap(source, 0, 0, null);
        } else {
            canvas.drawColor(Color.parseColor("#141821"));
        }

        Paint boxPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        boxPaint.setStyle(Paint.Style.STROKE);
        boxPaint.setStrokeWidth(4.5f);

        Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        fillPaint.setStyle(Paint.Style.FILL);

        Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        textPaint.setColor(Color.WHITE);
        textPaint.setTextSize(22f);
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
                if ("person".equals(cls)) {
                    color = Color.parseColor("#EF4444"); // Red
                } else if ("fire".equals(cls) || "smoke".equals(cls)) {
                    color = Color.parseColor("#F97316"); // Orange
                } else {
                    color = Color.parseColor("#EAB308"); // Yellow
                }

                boxPaint.setColor(color);
                fillPaint.setColor(color);
                fillPaint.setAlpha(45);

                RectF rect = new RectF(x1, y1, x2, y2);
                canvas.drawRect(rect, fillPaint);
                canvas.drawRect(rect, boxPaint);

                String label = "[" + cls.toUpperCase(Locale.ROOT) + "] " + (obj.description != null ? obj.description : "");
                canvas.drawText(label, x1 + 8f, Math.max(26f, y1 - 10f), textPaint);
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
    description: '[규격 9.2장 반영] 서버 주소(10.0.2.2:8000 또는 PC IP), 인가 단말 ID(TAB-HQ-001), 공무원 사번/PIN 설정 및 3단계 보안 로그인 테스트, 지도 레이어 표시 스위치 10종을 관리합니다.',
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
 * [관제 계층 - Layer 03] 설정 프래그먼트 (docs/api_specification.md 9.2장 서버/단말/작전 설정 반영)
 */
public class SettingsFragment extends Fragment {

    private EditText etServerUrl;
    private EditText etTerminalId;
    private EditText etMissionId;

    private SwitchCompat swRescueTarget;
    private SwitchCompat swHighTemp;
    private SwitchCompat swObstacle;
    private SwitchCompat swSafeRoute;
    private SwitchCompat swCameraPos;
    private SwitchCompat swDoorExit;

    private SwitchCompat swObjectId;
    private SwitchCompat swDistance;
    private SwitchCompat swMovementRoute;
    private SwitchCompat swObservedTime;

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

        if (getActivity() instanceof MainActivity) {
            settings = ((MainActivity) getActivity()).getSettingsState();
        } else {
            settings = new MapSettingsState();
        }

        ImageButton btnBack = view.findViewById(R.id.btn_settings_back);
        btnBack.setOnClickListener(v -> {
            if (getActivity() instanceof MainActivity) {
                ((MainActivity) getActivity()).switchTab(0);
            }
        });

        etServerUrl = view.findViewById(R.id.et_server_url);
        etTerminalId = view.findViewById(R.id.et_terminal_id);
        etMissionId = view.findViewById(R.id.et_mission_id);
        Button btnSaveServer = view.findViewById(R.id.btn_save_server_config);

        if (etServerUrl != null) etServerUrl.setText(MissionWebSocketClient.getBaseUrl());
        if (etTerminalId != null) etTerminalId.setText(MissionWebSocketClient.getTerminalId());
        if (etMissionId != null) etMissionId.setText(String.valueOf(MissionWebSocketClient.getMissionId()));

        if (btnSaveServer != null) {
            btnSaveServer.setOnClickListener(v -> {
                String url = etServerUrl.getText().toString().trim();
                String tid = etTerminalId.getText().toString().trim();
                int mid = 1;
                try {
                    mid = Integer.parseInt(etMissionId.getText().toString().trim());
                } catch (NumberFormatException ignored) {
                }

                MissionWebSocketClient.setBaseUrl(url);
                MissionWebSocketClient.setTerminalId(tid);
                MissionWebSocketClient.setMissionId(mid);

                MissionWebSocketClient.authenticateAndConnect(requireContext(),
                        new MissionWebSocketClient.AuthCallback() {
                            @Override
                            public void onAuthSuccess(ApiModels.LoginResponse loginRes) {
                                Toast.makeText(getContext(),
                                        "서버 연결 & JWT 발급 완료 (" + loginRes.terminalId + ")",
                                        Toast.LENGTH_SHORT).show();
                            }

                            @Override
                            public void onAuthError(String message) {
                                Toast.makeText(getContext(),
                                        "설정 저장됨 (오프라인: " + message + ")",
                                        Toast.LENGTH_SHORT).show();
                            }
                        });
            });
        }

        swRescueTarget = view.findViewById(R.id.sw_rescue_target);
        swHighTemp = view.findViewById(R.id.sw_high_temp);
        swObstacle = view.findViewById(R.id.sw_obstacle);
        swSafeRoute = view.findViewById(R.id.sw_safe_route);
        swCameraPos = view.findViewById(R.id.sw_camera_pos);
        swDoorExit = view.findViewById(R.id.sw_door_exit);

        swObjectId = view.findViewById(R.id.sw_object_id);
        swDistance = view.findViewById(R.id.sw_distance);
        swMovementRoute = view.findViewById(R.id.sw_movement_route);
        swObservedTime = view.findViewById(R.id.sw_observed_time);

        syncUiFromState();

        swRescueTarget.setOnCheckedChangeListener((b, checked) -> settings.setShowRescueTarget(checked));
        swHighTemp.setOnCheckedChangeListener((b, checked) -> settings.setShowHighTempZone(checked));
        swObstacle.setOnCheckedChangeListener((b, checked) -> settings.setShowObstacleWarn(checked));
        swSafeRoute.setOnCheckedChangeListener((b, checked) -> settings.setShowSafeRoute(checked));
        swCameraPos.setOnCheckedChangeListener((b, checked) -> settings.setShowCameraPos(checked));
        swDoorExit.setOnCheckedChangeListener((b, checked) -> settings.setShowDoorExit(checked));

        swObjectId.setOnCheckedChangeListener((b, checked) -> settings.setShowObjectId(checked));
        swDistance.setOnCheckedChangeListener((b, checked) -> settings.setShowDistance(checked));
        swMovementRoute.setOnCheckedChangeListener((b, checked) -> settings.setShowMovementRoute(checked));
        swObservedTime.setOnCheckedChangeListener((b, checked) -> settings.setShowObservedTime(checked));

        Button btnShowAll = view.findViewById(R.id.btn_show_all);
        Button btnResetDefault = view.findViewById(R.id.btn_reset_default);

        btnShowAll.setOnClickListener(v -> {
            settings.enableShowAll();
            syncUiFromState();
            Toast.makeText(getContext(), "전체 표시가 활성화되었습니다.", Toast.LENGTH_SHORT).show();
        });

        btnResetDefault.setOnClickListener(v -> {
            settings.resetToDefault();
            syncUiFromState();
            Toast.makeText(getContext(), "기본값으로 복원되었습니다.", Toast.LENGTH_SHORT).show();
        });
    }

    private void syncUiFromState() {
        swRescueTarget.setChecked(settings.isShowRescueTarget());
        swHighTemp.setChecked(settings.isShowHighTempZone());
        swObstacle.setChecked(settings.isShowObstacleWarn());
        swSafeRoute.setChecked(settings.isShowSafeRoute());
        swCameraPos.setChecked(settings.isShowCameraPos());
        swDoorExit.setChecked(settings.isShowDoorExit());

        swObjectId.setChecked(settings.isShowObjectId());
        swDistance.setChecked(settings.isShowDistance());
        swMovementRoute.setChecked(settings.isShowMovementRoute());
        swObservedTime.setChecked(settings.isShowObservedTime());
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
    description: '[규격 5.4장 & 9.5장 반영] 건물 2D 도면 모드뿐만 아니라, 서버 /api/v1/missions/{id}/session-maps/{map_id} 응답의 session.h5 이동 경로(submap_id 분리, 진입/마지막 위치, yaw_rad 방향 화살표)와 레이더 점군(hit_count 로그 스케일 농도)을 렌더링하는 커스텀 View입니다.',
    content: `package com.example.capston;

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

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 2D 공간지도 & 세션 지도(session.h5 경로·레이더 점군) 커스텀 View
 * - 모드 A: 건물 2D 도면 + 서버 /map-state active_markers 표시
 * - 모드 B (5.4장 세션 지도 API): session_maps의 trajectory(X 앞·Y 왼쪽, m, submap_id 분리) + radar_points(hit_count 농도) 렌더링
 */
public class SpatialMapCanvasView extends View {

    public interface OnNodeSelectedListener {
        void onNodeSelected(SpatialNode node);
    }

    private final Paint wallOuterPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint wallInnerPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint gridPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint radarVoxelPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint roomTextPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint routePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint nodePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint labelPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    private final List<SpatialNode> nodes = new ArrayList<>();
    private ApiModels.SessionMapDetail sessionMapDetail = null;
    private boolean isSessionRadarMode = false;

    private SpatialNode selectedNode;
    private MapSettingsState settings = new MapSettingsState();
    private OnNodeSelectedListener listener;

    private float scaleFactor = 1.0f;
    private float translateX = 0f;
    private float translateY = 0f;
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
        wallOuterPaint.setColor(Color.parseColor("#6E7685"));
        wallOuterPaint.setStyle(Paint.Style.STROKE);
        wallOuterPaint.setStrokeWidth(5f);

        wallInnerPaint.setColor(Color.parseColor("#393F4C"));
        wallInnerPaint.setStyle(Paint.Style.STROKE);
        wallInnerPaint.setStrokeWidth(3f);

        gridPaint.setColor(Color.parseColor("#222834"));
        gridPaint.setStyle(Paint.Style.STROKE);
        gridPaint.setStrokeWidth(1.5f);
        gridPaint.setPathEffect(new DashPathEffect(new float[]{10f, 10f}, 0f));

        radarVoxelPaint.setStyle(Paint.Style.FILL);

        roomTextPaint.setColor(Color.parseColor("#8A93A2"));
        roomTextPaint.setTextSize(26f);

        routePaint.setColor(Color.parseColor("#4CAF78"));
        routePaint.setStyle(Paint.Style.STROKE);
        routePaint.setStrokeWidth(5.5f);
        routePaint.setStrokeCap(Paint.Cap.ROUND);
        routePaint.setStrokeJoin(Paint.Join.ROUND);

        labelPaint.setColor(Color.WHITE);
        labelPaint.setTextSize(24f);
        labelPaint.setFakeBoldText(true);

        initFallbackSeedFromRepo();

        scaleDetector = new ScaleGestureDetector(context, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
            @Override
            public boolean onScale(ScaleGestureDetector detector) {
                scaleFactor *= detector.getScaleFactor();
                scaleFactor = Math.max(0.75f, Math.min(scaleFactor, 2.8f));
                invalidate();
                return true;
            }
        });

        gestureDetector = new GestureDetector(context, new GestureDetector.SimpleOnGestureListener() {
            @Override
            public boolean onScroll(MotionEvent e1, MotionEvent e2, float distanceX, float distanceY) {
                translateX -= distanceX;
                translateY -= distanceY;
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
     * 서버 연결 전 초기 상태: 저장소 static/snapshots/ 3종 및 UPO/fire_vision 샘플 세션 시드
     */
    private void initFallbackSeedFromRepo() {
        nodes.clear();
        SpatialNode r01 = new SpatialNode("R-01", 39,
                "[person] 바닥에 쓰러진 요구조자 발견 (36.8℃)",
                "구조 대상 후보 식별됨. 즉시 진입하여 인명 상태를 확인하고 구조를 실시하십시오.",
                SpatialNode.NodeType.RESCUE_TARGET, SpatialNode.RiskLevel.EMERGENCY,
                0.72f, 0.24f, 320f, 270f, "16:34:09",
                "/static/snapshots/snapshot_m1_step4_person.jpg");

        SpatialNode h01 = new SpatialNode("H-01", 41,
                "[fire] 주방 상단부 고온 발화점 감지 (84.5℃)",
                "화점 및 화재 위험 구역 식별됨. 방수 실시 및 우회 진입로를 확보하십시오.",
                SpatialNode.NodeType.HIGH_TEMP_ZONE, SpatialNode.RiskLevel.EMERGENCY,
                0.38f, 0.30f, 320f, 240f, "16:34:15",
                "/static/snapshots/snapshot_m1_step6_fire.jpg");

        SpatialNode o01 = new SpatialNode("O-01", 44,
                "[obstacle] 복도 천장 석고보드 낙하 장애물",
                "이동 통행 장애물 식별됨. 화면 위치(screen_box)를 참고하여 우회 이동하십시오.",
                SpatialNode.NodeType.OBSTACLE_WARN, SpatialNode.RiskLevel.CAUTION,
                0.50f, 0.56f, 320f, 300f, "16:34:21",
                "/static/snapshots/snapshot_m1_step8_obstacle.jpg");

        SpatialNode c01 = new SpatialNode("C-01", 0,
                "EDGE-CAM-01 · 진입 원점 (0,0)",
                "세션 좌표 원점 (wheel_odometry)",
                SpatialNode.NodeType.CAMERA_POS, SpatialNode.RiskLevel.NORMAL,
                0.23f, 0.81f, 0f, 0f, "16:34:24", null);

        nodes.add(r01);
        nodes.add(h01);
        nodes.add(o01);
        nodes.add(c01);
        selectedNode = r01;
    }

    public void setServerNodes(List<SpatialNode> serverNodes) {
        nodes.clear();
        nodes.addAll(serverNodes);
        if (!nodes.isEmpty()) {
            selectedNode = nodes.get(0);
        }
        invalidate();
    }

    public void setSessionMapDetail(ApiModels.SessionMapDetail detail) {
        this.sessionMapDetail = detail;
        invalidate();
    }

    public void setSessionRadarMode(boolean enabled) {
        this.isSessionRadarMode = enabled;
        invalidate();
    }

    public boolean isSessionRadarMode() {
        return isSessionRadarMode;
    }

    public void updateLiveCameraPose(float x, float y, @Nullable Float yaw) {
        for (int i = 0; i < nodes.size(); i++) {
            if (nodes.get(i).getType() == SpatialNode.NodeType.CAMERA_POS) {
                float nx = Math.max(0.1f, Math.min(0.9f, x / 15f));
                float ny = Math.max(0.1f, Math.min(0.9f, y / 10f));
                nodes.set(i, new SpatialNode("C-01", 0, "카메라 · 실시간 위치",
                        "실시간 LOCATION_UPDATE 수신",
                        SpatialNode.NodeType.CAMERA_POS, SpatialNode.RiskLevel.NORMAL,
                        nx, ny, x, y, MapFragment.formatUnixMs(System.currentTimeMillis()), null));
                invalidate();
                return;
            }
        }
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        canvas.save();

        float w = getWidth();
        float h = getHeight();
        canvas.translate(translateX, translateY);
        canvas.scale(scaleFactor, scaleFactor, w / 2f, h / 2f);

        float padLeft = w * 0.08f;
        float padTop = h * 0.08f;
        float mapW = w * 0.84f;
        float mapH = h * 0.84f;
        RectF outerRect = new RectF(padLeft, padTop, padLeft + mapW, padTop + mapH);

        if (isSessionRadarMode && sessionMapDetail != null) {
            drawSessionRadarMap(canvas, padLeft, padTop, mapW, mapH);
        } else {
            drawBuildingFloorPlan(canvas, outerRect, padLeft, padTop, mapW, mapH);
        }

        // 마커(active_markers) 렌더링 — 시맨틱 컬러 규격(9.5장)
        for (SpatialNode node : nodes) {
            if (!shouldRenderNode(node)) continue;
            float cx = padLeft + mapW * node.getMapX();
            float cy = padTop + mapH * node.getMapY();

            if (node.getType() == SpatialNode.NodeType.RESCUE_TARGET) {
                nodePaint.setColor(Color.parseColor("#FF4D4F")); // PERSON_RESCUE Red
                canvas.drawCircle(cx, cy, 26f, nodePaint);
            } else if (node.getType() == SpatialNode.NodeType.HIGH_TEMP_ZONE) {
                nodePaint.setColor(Color.parseColor("#33FF8A3D"));
                canvas.drawCircle(cx, cy, 52f, nodePaint);
                nodePaint.setColor(Color.parseColor("#FF8A3D")); // FIRE_HOTSPOT Orange
                canvas.drawCircle(cx, cy, 24f, nodePaint);
            } else if (node.getType() == SpatialNode.NodeType.OBSTACLE_WARN) {
                nodePaint.setColor(Color.parseColor("#F5C542")); // OBSTACLE_HAZARD Yellow
                canvas.drawCircle(cx, cy, 22f, nodePaint);
            } else {
                nodePaint.setColor(Color.parseColor("#3B82F6")); // CAMERA_POS Blue
                canvas.drawCircle(cx, cy, 22f, nodePaint);
            }

            if (settings.isShowObjectId()) {
                canvas.drawText(node.getId(), cx + 32f, cy + 8f, labelPaint);
            }
        }

        canvas.restore();
    }

    private void drawBuildingFloorPlan(Canvas canvas, RectF outerRect, float padLeft, float padTop, float mapW, float mapH) {
        canvas.drawRect(outerRect, wallOuterPaint);
        float topRoomBottom = padTop + mapH * 0.36f;
        canvas.drawLine(padLeft + mapW * 0.28f, padTop, padLeft + mapW * 0.28f, topRoomBottom, wallInnerPaint);
        canvas.drawLine(padLeft + mapW * 0.63f, padTop, padLeft + mapW * 0.63f, topRoomBottom, wallInnerPaint);
        canvas.drawLine(padLeft, topRoomBottom, padLeft + mapW * 0.82f, topRoomBottom, wallInnerPaint);

        canvas.drawText("준비실", padLeft + mapW * 0.04f, padTop + mapH * 0.14f, roomTextPaint);
        canvas.drawText("훈련실 01", padLeft + mapW * 0.36f, padTop + mapH * 0.14f, roomTextPaint);
        canvas.drawText("훈련실 02", padLeft + mapW * 0.68f, padTop + mapH * 0.14f, roomTextPaint);
        canvas.drawText("중앙 복도 (소방방재 테스트빌딩 A동 1F)", padLeft + mapW * 0.18f, padTop + mapH * 0.50f, roomTextPaint);

        if (settings.isShowSafeRoute() && settings.isShowMovementRoute()) {
            Path safePath = new Path();
            safePath.moveTo(padLeft + mapW * 0.23f, padTop + mapH * 0.81f);
            safePath.lineTo(padLeft + mapW * 0.38f, padTop + mapH * 0.56f);
            safePath.lineTo(padLeft + mapW * 0.50f, padTop + mapH * 0.56f);
            safePath.lineTo(padLeft + mapW * 0.72f, padTop + mapH * 0.24f);
            canvas.drawPath(safePath, routePaint);
        }
    }

    /**
     * 5.4장 세션 지도 렌더링:
     * - bounds.min/max 기준 화면 스케일 맞춤
     * - radar_points: hit_count 로그 스케일로 청록색 농도 조절
     * - trajectory: submap_id가 바뀔 때 경로를 끊어서 그리기 + 진입(0,0)/마지막 위치 표기
     * - source.kind == "public_dataset" 이면 출처·라이선스(CC BY-NC-SA 3.0) 화면 하단 표시
     */
    private void drawSessionRadarMap(Canvas canvas, float padLeft, float padTop, float mapW, float mapH) {
        float minX = -5f, maxX = 8.5f, minY = -9f, maxY = 5f;
        if (sessionMapDetail.bounds != null && sessionMapDetail.bounds.min != null && sessionMapDetail.bounds.max != null
                && sessionMapDetail.bounds.min.size() >= 2 && sessionMapDetail.bounds.max.size() >= 2) {
            minX = sessionMapDetail.bounds.min.get(0);
            minY = sessionMapDetail.bounds.min.get(1);
            maxX = sessionMapDetail.bounds.max.get(0);
            maxY = sessionMapDetail.bounds.max.get(1);
        }
        float spanX = Math.max(1f, maxX - minX);
        float spanY = Math.max(1f, maxY - minY);

        // 1m 격자선
        for (int i = 0; i <= 6; i++) {
            float gx = padLeft + (mapW * i / 6f);
            float gy = padTop + (mapH * i / 6f);
            canvas.drawLine(gx, padTop, gx, padTop + mapH, gridPaint);
            canvas.drawLine(padLeft, gy, padLeft + mapW, gy, gridPaint);
        }

        // 레이더 점군 (hit_count 로그 스케일)
        if (sessionMapDetail.radarPoints != null) {
            int maxHit = 1;
            for (ApiModels.RadarMapPoint p : sessionMapDetail.radarPoints) {
                if (p.hitCount > maxHit) maxHit = p.hitCount;
            }
            for (ApiModels.RadarMapPoint p : sessionMapDetail.radarPoints) {
                float px = padLeft + ((p.x - minX) / spanX) * mapW;
                float py = padTop + mapH - ((p.y - minY) / spanY) * mapH;
                float ratio = (float) (Math.log(Math.max(1, p.hitCount)) / Math.log(maxHit + 1.0));
                int alpha = Math.min(255, (int) (90 + 165 * ratio));
                radarVoxelPaint.setColor(Color.argb(alpha, 56, 189, 248));
                canvas.drawRect(px - 3f, py - 3f, px + 3f, py + 3f, radarVoxelPaint);
            }
        }

        // 이동 경로 (submap_id가 다르면 끊어서 그리기)
        if (sessionMapDetail.trajectory != null && !sessionMapDetail.trajectory.isEmpty()) {
            Path trajPath = new Path();
            List<ApiModels.TrajectoryPoint> tr = sessionMapDetail.trajectory;
            for (int i = 0; i < tr.size(); i++) {
                ApiModels.TrajectoryPoint pt = tr.get(i);
                float px = padLeft + ((pt.x - minX) / spanX) * mapW;
                float py = padTop + mapH - ((pt.y - minY) / spanY) * mapH;
                if (i == 0 || tr.get(i - 1).submapId != pt.submapId) {
                    trajPath.moveTo(px, py);
                } else {
                    trajPath.lineTo(px, py);
                }
            }
            canvas.drawPath(trajPath, routePaint);
        }

        if (sessionMapDetail.source != null && "public_dataset".equals(sessionMapDetail.source.kind)) {
            canvas.drawText(String.format(Locale.KOREA, "출처: %s (%s · 비상업)",
                    sessionMapDetail.source.name, sessionMapDetail.source.license),
                    padLeft + 8f, padTop + mapH - 12f, roomTextPaint);
        }
    }

    private boolean shouldRenderNode(SpatialNode node) {
        if (node.getType() == SpatialNode.NodeType.RESCUE_TARGET && !settings.isShowRescueTarget()) return false;
        if (node.getType() == SpatialNode.NodeType.HIGH_TEMP_ZONE && !settings.isShowHighTempZone()) return false;
        if (node.getType() == SpatialNode.NodeType.OBSTACLE_WARN && !settings.isShowObstacleWarn()) return false;
        if (node.getType() == SpatialNode.NodeType.CAMERA_POS && !settings.isShowCameraPos()) return false;
        return true;
    }

    private void handleTap(float tapX, float tapY) {
        float w = getWidth();
        float h = getHeight();
        float padLeft = w * 0.08f;
        float padTop = h * 0.08f;
        float mapW = w * 0.84f;
        float mapH = h * 0.84f;

        for (SpatialNode node : nodes) {
            if (!shouldRenderNode(node)) continue;
            float cx = padLeft + mapW * node.getMapX();
            float cy = padTop + mapH * node.getMapY();
            if (Math.hypot(tapX - cx, tapY - cy) <= 65f) {
                selectedNode = node;
                if (listener != null) listener.onNodeSelected(node);
                invalidate();
                break;
            }
        }
    }

    public void zoomIn() { scaleFactor = Math.min(scaleFactor + 0.25f, 2.8f); invalidate(); }
    public void zoomOut() { scaleFactor = Math.max(scaleFactor - 0.25f, 0.75f); invalidate(); }
    public void resetCameraCenter() { scaleFactor = 1.0f; translateX = 0f; translateY = 0f; invalidate(); }
    public void setSettingsState(MapSettingsState state) { this.settings = state; invalidate(); }
    public void setOnNodeSelectedListener(OnNodeSelectedListener l) { this.listener = l; }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        scaleDetector.onTouchEvent(event);
        gestureDetector.onTouchEvent(event);
        return true;
    }
}`
  },
  {
    path: 'app/kotlin+java/com.example.capston/SpatialNode.java',
    studioLocation: 'app > kotlin+java > com.example.capston',
    howToCreate: 'com.example.capston 우클릭 → New → Java Class → SpatialNode 입력',
    name: 'SpatialNode.java',
    category: '1. kotlin+java > com.example.capston',
    language: 'java',
    description: '[규격 9.5장 & 9.8장 반영] 서버 assessment_id, poi_type 시맨틱 분류, 2D 프레임 기준 픽셀 좌표(frameCoordX, frameCoordY), 지휘관 행동 권고(actionRecommendation), snapshot_url을 담는 마커 데이터 모델입니다.',
    content: `package com.example.capston;

import androidx.annotation.Nullable;

/**
 * 공간지도 내 표시되는 개별 마커 데이터 모델 (docs/api_specification.md 9.5 & 9.8장 준수)
 * - 가짜 거리(distance_m)나 가짜 온도(ambient_temp) 기본값을 두지 않고,
 *   서버가 실제로 보내는 2D 프레임 픽셀 좌표(coord.x, coord.y)와 행동 권고를 저장합니다.
 */
public class SpatialNode {

    public enum NodeType {
        RESCUE_TARGET,   // PERSON_RESCUE -> Red (#FF4D4F)
        HIGH_TEMP_ZONE,  // FIRE_HOTSPOT -> Orange (#FF8A3D)
        OBSTACLE_WARN,   // OBSTACLE_HAZARD -> Yellow (#F5C542)
        CAMERA_POS,      // 현재 위치 / 진입 원점 -> Blue (#3B82F6)
        DOOR_EXIT        // 문 · 출입구
    }

    public enum RiskLevel {
        EMERGENCY("CRITICAL"),
        HIGH("HIGH"),
        CAUTION("WARNING"),
        NORMAL("NORMAL");

        private final String label;
        RiskLevel(String label) { this.label = label; }
        public String getLabel() { return label; }
    }

    private final String id;
    private final int assessmentId;
    private final String title;
    private final String actionRecommendation;
    private final NodeType type;
    private final RiskLevel riskLevel;
    private final float mapX;
    private final float mapY;
    private final float frameCoordX;
    private final float frameCoordY;
    private final String observedTime;
    @Nullable
    private final String snapshotUrl;

    public SpatialNode(String id, int assessmentId, String title, String actionRecommendation,
                       NodeType type, RiskLevel riskLevel,
                       float mapX, float mapY, float frameCoordX, float frameCoordY,
                       String observedTime, @Nullable String snapshotUrl) {
        this.id = id;
        this.assessmentId = assessmentId;
        this.title = title;
        this.actionRecommendation = actionRecommendation;
        this.type = type;
        this.riskLevel = riskLevel;
        this.mapX = mapX;
        this.mapY = mapY;
        this.frameCoordX = frameCoordX;
        this.frameCoordY = frameCoordY;
        this.observedTime = observedTime;
        this.snapshotUrl = snapshotUrl;
    }

    public String getId() { return id; }
    public int getAssessmentId() { return assessmentId; }
    public String getTitle() { return title; }
    public String getActionRecommendation() { return actionRecommendation; }
    public NodeType getType() { return type; }
    public RiskLevel getRiskLevel() { return riskLevel; }
    public float getMapX() { return mapX; }
    public float getMapY() { return mapY; }
    public float getFrameCoordX() { return frameCoordX; }
    public float getFrameCoordY() { return frameCoordY; }
    public String getObservedTime() { return observedTime; }
    @Nullable
    public String getSnapshotUrl() { return snapshotUrl; }
}`
  },
  {
    path: 'app/kotlin+java/com.example.capston/MapSettingsState.java',
    studioLocation: 'app > kotlin+java > com.example.capston',
    howToCreate: 'com.example.capston 우클릭 → New → Java Class → MapSettingsState 입력',
    name: 'MapSettingsState.java',
    category: '1. kotlin+java > com.example.capston',
    language: 'java',
    description: '설정 탭의 스위치 상태(지도 표시 설정 6종, 필터, 표시 옵션 4종)를 보관하는 클래스입니다.',
    content: `package com.example.capston;

/**
 * 설정 화면의 지도 표시 설정, 필터, 표시 옵션 상태 관리 클래스 (package: com.example.capston)
 */
public class MapSettingsState {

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
    }

    public boolean isShowRescueTarget() { return showRescueTarget; }
    public void setShowRescueTarget(boolean v) { this.showRescueTarget = v; }
    public boolean isShowHighTempZone() { return showHighTempZone; }
    public void setShowHighTempZone(boolean v) { this.showHighTempZone = v; }
    public boolean isShowObstacleWarn() { return showObstacleWarn; }
    public void setShowObstacleWarn(boolean v) { this.showObstacleWarn = v; }
    public boolean isShowSafeRoute() { return showSafeRoute; }
    public void setShowSafeRoute(boolean v) { this.showSafeRoute = v; }
    public boolean isShowCameraPos() { return showCameraPos; }
    public void setShowCameraPos(boolean v) { this.showCameraPos = v; }
    public boolean isShowDoorExit() { return showDoorExit; }
    public void setShowDoorExit(boolean v) { this.showDoorExit = v; }
    public String getRiskFilter() { return riskFilter; }
    public void setRiskFilter(String v) { this.riskFilter = v; }
    public String getObjectTypeFilter() { return objectTypeFilter; }
    public void setObjectTypeFilter(String v) { this.objectTypeFilter = v; }
    public String getTimeFilter() { return timeFilter; }
    public void setTimeFilter(String v) { this.timeFilter = v; }
    public boolean isShowObjectId() { return showObjectId; }
    public void setShowObjectId(boolean v) { this.showObjectId = v; }
    public boolean isShowDistance() { return showDistance; }
    public void setShowDistance(boolean v) { this.showDistance = v; }
    public boolean isShowMovementRoute() { return showMovementRoute; }
    public void setShowMovementRoute(boolean v) { this.showMovementRoute = v; }
    public boolean isShowObservedTime() { return showObservedTime; }
    public void setShowObservedTime(boolean v) { this.showObservedTime = v; }
}`
  },
  {
    path: 'app/kotlin+java/com.example.capston/RescueApiService.java',
    studioLocation: 'app > kotlin+java > com.example.capston',
    howToCreate: 'com.example.capston 우클릭 → New → Java Class (Kind: Interface) → RescueApiService 입력',
    name: 'RescueApiService.java',
    category: '1. kotlin+java > com.example.capston',
    language: 'java',
    description: '[규격 5.4장 & 9.2~9.9장 반영] 삭제된 /telemetry/raw·/batch 를 제거하고, /auth/terminal/check, /auth/login, /missions/active, /map-state, /ai-assessments, /session-maps 엔드포인트를 정의한 Retrofit2 인터페이스입니다.',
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
 * 연암소방대 FastAPI 백엔드 서버 RESTful API 인터페이스 (docs/api_specification.md 5·9장 기준)
 * - 9.9장 반영: 삭제된 /telemetry/raw, /telemetry/batch 제거 완료
 */
public interface RescueApiService {

    // 1. 단말기 MDM 인가 상태 점검 (9.2장 ②)
    @GET("/api/v1/auth/terminal/check")
    Call<ApiModels.TerminalCheckResponse> checkTerminal(
            @Header("X-Terminal-Id") String terminalId
    );

    // 2. 3단계 보안 로그인 및 JWT 발급 (9.3장)
    @POST("/api/v1/auth/login")
    Call<ApiModels.LoginResponse> login(
            @Header("X-Terminal-Id") String terminalId,
            @Body ApiModels.LoginRequest body
    );

    // 3. 진행 중인(ACTIVE) 작전 목록 조회 (9.4장)
    @GET("/api/v1/missions/active")
    Call<List<ApiModels.MissionSummary>> getActiveMissions(
            @Header("Authorization") String bearerToken
    );

    // 4. 지도 화면 초기화용 전체 레이어 조회 (9.5장)
    @GET("/api/v1/missions/{id}/map-state")
    Call<ApiModels.MapStateResponse> getMapState(
            @Header("Authorization") String bearerToken,
            @Path("id") int missionId
    );

    // 5. Gemma 3 4B 상황 판단 이력 타임라인 최신순 조회 (9.6장)
    @GET("/api/v1/missions/{id}/ai-assessments")
    Call<List<ApiModels.AiAssessmentDto>> getAiAssessments(
            @Header("Authorization") String bearerToken,
            @Path("id") int missionId,
            @Query("limit") int limit
    );

    // 6. 임베디드 세션(session.h5) 지도 목록 조회 (5.4.1장)
    @GET("/api/v1/missions/{id}/session-maps")
    Call<List<ApiModels.SessionMapSummary>> listSessionMaps(
            @Header("Authorization") String bearerToken,
            @Path("id") int missionId
    );

    // 7. 임베디드 세션 지도 상세(이동 경로 + 레이더 점군) 조회 (5.4.2장)
    @GET("/api/v1/missions/{id}/session-maps/{session_map_id}")
    Call<ApiModels.SessionMapDetail> getSessionMapDetail(
            @Header("Authorization") String bearerToken,
            @Path("id") int missionId,
            @Path("session_map_id") int sessionMapId,
            @Query("max_points") int maxPoints,
            @Query("min_hits") int minHits
    );
}`
  },
  {
    path: 'app/kotlin+java/com.example.capston/MissionWebSocketClient.java',
    studioLocation: 'app > kotlin+java > com.example.capston',
    howToCreate: 'com.example.capston 우클릭 → New → Java Class → MissionWebSocketClient 입력',
    name: 'MissionWebSocketClient.java',
    category: '1. kotlin+java > com.example.capston',
    language: 'java',
    description: '[규격 9.2, 9.3, 9.7장 반영] 3단계 로그인 토큰 발급·저장 및 WebSocket("type" 키 분기: CONNECTION_ESTABLISHED, LOCATION_UPDATE, AI_MARKER_ALERT, ASSESSMENTS_IMPORTED, PING 전송, null 안전 처리)을 담당합니다.',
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

/**
 * 연암소방대 FastAPI 백엔드 인증 및 실시간 WebSocket 클라이언트 (docs/api_specification.md 9.2~9.7장 완벽 준수)
 * - 메시지 구분 키: "type" (기존 "event" 오작동 수정 완료)
 * - CONNECTION_ESTABLISHED / LOCATION_UPDATE / AI_MARKER_ALERT / ASSESSMENTS_IMPORTED 지원
 * - 가짜 기본값(1.10, 82.0 등) 제거 및 isNull() 검증 적용
 */
public class MissionWebSocketClient {

    private static final String TAG = "MissionWebSocket";
    private static final String PREF_NAME = "rescue_ai_prefs";

    private static String baseUrl = "http://10.0.2.2:8000";
    private static String terminalId = "TAB-HQ-001";
    private static String serviceNumber = "FIRE-CMD-101";
    private static String pinCode = "123456";
    private static int missionId = 1;
    private static String jwtToken = "";

    public interface AuthCallback {
        void onAuthSuccess(ApiModels.LoginResponse loginRes);
        void onAuthError(String message);
    }

    public interface RealtimeEventListener {
        void onConnectionEstablished(String officer, String role, String message);
        void onLocationUpdate(float x, float y, float z, int frameId,
                              @Nullable Float yaw, @Nullable Float maxTemperature);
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

    private final Runnable pingRunnable = new Runnable() {
        @Override
        public void run() {
            if (webSocket != null) {
                webSocket.send("PING");
                mainHandler.postDelayed(this, 20000);
            }
        }
    };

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

    /**
     * 9.2장 호출 순서: ② GET /auth/terminal/check → ③ POST /auth/login → access_token 저장
     */
    public static void authenticateAndConnect(Context context, AuthCallback callback) {
        SharedPreferences prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE);
        baseUrl = prefs.getString("base_url", baseUrl);
        terminalId = prefs.getString("terminal_id", terminalId);
        missionId = prefs.getInt("mission_id", missionId);

        RescueApiService api = createApiService();
        api.checkTerminal(terminalId).enqueue(new Callback<ApiModels.TerminalCheckResponse>() {
            @Override
            public void onResponse(@NonNull Call<ApiModels.TerminalCheckResponse> call,
                                   @NonNull Response<ApiModels.TerminalCheckResponse> response) {
                performLogin(context, api, callback);
            }

            @Override
            public void onFailure(@NonNull Call<ApiModels.TerminalCheckResponse> call, @NonNull Throwable t) {
                if (callback != null) callback.onAuthError("서버 연결 실패: " + t.getMessage());
            }
        });
    }

    private static void performLogin(Context context, RescueApiService api, AuthCallback callback) {
        ApiModels.LoginRequest req = new ApiModels.LoginRequest(serviceNumber, pinCode);
        api.login(terminalId, req).enqueue(new Callback<ApiModels.LoginResponse>() {
            @Override
            public void onResponse(@NonNull Call<ApiModels.LoginResponse> call,
                                   @NonNull Response<ApiModels.LoginResponse> response) {
                if (response.isSuccessful() && response.body() != null && response.body().accessToken != null) {
                    jwtToken = response.body().accessToken;
                    context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
                            .edit()
                            .putString("jwt_token", jwtToken)
                            .putString("base_url", baseUrl)
                            .putString("terminal_id", terminalId)
                            .putInt("mission_id", missionId)
                            .apply();
                    if (callback != null) callback.onAuthSuccess(response.body());
                } else {
                    if (callback != null) callback.onAuthError("로그인 실패 HTTP " + response.code());
                }
            }

            @Override
            public void onFailure(@NonNull Call<ApiModels.LoginResponse> call, @NonNull Throwable t) {
                if (callback != null) callback.onAuthError("로그인 요청 오류: " + t.getMessage());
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
                Log.i(TAG, "WebSocket Connected to Mission #" + targetMissionId);
                mainHandler.post(() -> {
                    if (listener != null) listener.onConnectionStateChanged(true);
                });
                mainHandler.postDelayed(pingRunnable, 20000);
            }

            @Override
            public void onMessage(@NonNull WebSocket ws, @NonNull String text) {
                if ("PONG".equalsIgnoreCase(text)) return;
                parseRealtimeMessage(text);
            }

            @Override
            public void onFailure(@NonNull WebSocket ws, @NonNull Throwable t, @Nullable Response response) {
                mainHandler.removeCallbacks(pingRunnable);
                mainHandler.post(() -> {
                    if (listener != null) listener.onConnectionStateChanged(false);
                });
            }
        });
    }

    /**
     * 9.7장 parseRealtimeMessage 수정 대조표 완벽 반영:
     * - root.optString("type") 로 분기
     * - marker_id -> assessment_id
     * - description -> summary
     * - coord_x/y -> root.getJSONObject("coord").optDouble("x") / ("y")
     * - yaw, max_temperature null 여부 isNull()로 확인 (가짜 기본값 금지)
     */
    private void parseRealtimeMessage(String jsonText) {
        try {
            JSONObject root = new JSONObject(jsonText);
            String type = root.optString("type", "");

            if ("CONNECTION_ESTABLISHED".equals(type)) {
                String officer = root.optString("officer", "");
                String role = root.optString("role", "");
                String message = root.optString("message", "");
                mainHandler.post(() -> {
                    if (listener != null) listener.onConnectionEstablished(officer, role, message);
                });

            } else if ("LOCATION_UPDATE".equals(type)) {
                if (root.isNull("x") || root.isNull("y")) return;
                float x = (float) root.optDouble("x", 0.0);
                float y = (float) root.optDouble("y", 0.0);
                float z = (float) root.optDouble("z", 0.0);
                int frameId = root.optInt("frame_id", 0);
                Float yaw = root.isNull("yaw") ? null : (float) root.optDouble("yaw");
                Float maxTemp = root.isNull("max_temperature") ? null : (float) root.optDouble("max_temperature");

                mainHandler.post(() -> {
                    if (listener != null) listener.onLocationUpdate(x, y, z, frameId, yaw, maxTemp);
                });

            } else if ("AI_MARKER_ALERT".equals(type)) {
                int assessmentId = root.optInt("assessment_id", 0);
                long timestamp = root.optLong("timestamp", System.currentTimeMillis());
                String hazardLevel = root.optString("hazard_level", "UNKNOWN");
                String poiType = root.optString("poi_type", "OBSTACLE_HAZARD");
                String title = root.optString("title", "");
                String summary = root.optString("summary", "");
                String actionRec = root.optString("action_recommendation", "");
                String snapshotUrl = root.isNull("snapshot_url") ? null : root.optString("snapshot_url");

                JSONObject coordObj = root.optJSONObject("coord");
                float cx = (coordObj != null) ? (float) coordObj.optDouble("x", 0.0) : 0f;
                float cy = (coordObj != null) ? (float) coordObj.optDouble("y", 0.0) : 0f;

                mainHandler.post(() -> {
                    if (listener != null) {
                        listener.onAiMarkerAlert(assessmentId, timestamp, hazardLevel, poiType,
                                title, summary, actionRec, cx, cy, snapshotUrl);
                    }
                });

            } else if ("ASSESSMENTS_IMPORTED".equals(type)) {
                int count = root.optInt("count", 0);
                int alertCount = root.optInt("alert_count", 0);
                String msg = root.optString("message", "새 분석 결과가 저장되었습니다.");
                mainHandler.post(() -> {
                    if (listener != null) listener.onAssessmentsImported(count, alertCount, msg);
                });
            }
        } catch (Exception e) {
            Log.e(TAG, "Failed to parse WebSocket JSON: " + e.getMessage());
        }
    }

    public void disconnect() {
        mainHandler.removeCallbacks(pingRunnable);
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
    path: 'app/kotlin+java/com.example.capston/ApiModels.java',
    studioLocation: 'app > kotlin+java > com.example.capston',
    howToCreate: 'com.example.capston 우클릭 → New → Java Class → ApiModels 입력',
    name: 'ApiModels.java',
    category: '1. kotlin+java > com.example.capston',
    language: 'java',
    description: '[규격 5.4장 & 9.3~9.9장 반영] 서버가 실제로 반환하는 LoginResponse(OfficerInfo 중첩), MapStateResponse(active_markers, coord 중첩 객체), AiAssessmentDto(coord_x/y 평면 필드), SessionMapDetail(session.h5 경로·레이더 점군) DTO 모음입니다.',
    content: `package com.example.capston;

import com.google.gson.annotations.SerializedName;
import java.util.List;

/**
 * 연암소방대 FastAPI 백엔드 API 요청/응답 DTO 모음 (docs/api_specification.md 5·9장 규격 100% 일치)
 * - 9.9장 반영: 삭제된 TelemetryPayload / TelemetryResponse 제거 완료
 */
public class ApiModels {

    // -------------------------------------------------------------------------
    // 1. 단말 확인 & 3단계 보안 로그인 (9.3장)
    // -------------------------------------------------------------------------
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
        @SerializedName("role")               public String role;          // ADMIN / COMMANDER / OPERATOR
        @SerializedName("security_clearance") public int securityClearance;
    }

    // -------------------------------------------------------------------------
    // 2. 작전 목록 (9.4장 GET /api/v1/missions/active)
    // -------------------------------------------------------------------------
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

    // -------------------------------------------------------------------------
    // 3. 지도 초기 데이터 (9.5장 GET /api/v1/missions/{id}/map-state)
    // -------------------------------------------------------------------------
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
        @SerializedName("current_location") public Coordinate currentLocation;   // null 가능
        @SerializedName("current_yaw")      public Float currentYaw;             // null 가능
        @SerializedName("trajectory")       public List<Coordinate> trajectory;
        @SerializedName("active_markers")   public List<MapMarker> activeMarkers;
    }

    public static class MapMarker {
        @SerializedName("assessment_id")         public int assessmentId;
        @SerializedName("timestamp")             public long timestamp;          // Unix ms
        @SerializedName("hazard_level")          public String hazardLevel;
        @SerializedName("poi_type")              public String poiType;
        @SerializedName("title")                 public String title;
        @SerializedName("summary")               public String summary;
        @SerializedName("action_recommendation") public String actionRecommendation;
        @SerializedName("coord")                 public Coordinate coord;
        @SerializedName("snapshot_url")          public String snapshotUrl;      // null 가능
        @SerializedName("frame_id")              public Integer frameId;         // null 가능
        @SerializedName("detected_objects")      public List<DetectedObject> detectedObjects;
    }

    public static class DetectedObject {
        @SerializedName("class")       public String objectClass;       // person, fire, smoke, obstacle, door, stairs, fire_extinguisher, other
        @SerializedName("screen_box")  public List<Integer> screenBox;  // [x1, y1, x2, y2] 스냅샷 원본 픽셀
        @SerializedName("description") public String description;

        public DetectedObject(String objectClass, List<Integer> screenBox, String description) {
            this.objectClass = objectClass;
            this.screenBox = screenBox;
            this.description = description;
        }
    }

    // -------------------------------------------------------------------------
    // 4. AI 분석 이력 (9.6장 GET /api/v1/missions/{id}/ai-assessments?limit=50)
    // -------------------------------------------------------------------------
    public static class AiAssessmentDto {
        @SerializedName("assessment_id")         public int assessmentId;
        @SerializedName("mission_id")            public int missionId;
        @SerializedName("device_id")             public String deviceId;
        @SerializedName("timestamp")             public long timestamp;
        @SerializedName("hazard_level")          public String hazardLevel;
        @SerializedName("situation_summary")     public String situationSummary;
        @SerializedName("human_detected")        public boolean humanDetected;
        @SerializedName("human_status")          public String humanStatus;
        @SerializedName("action_recommendation") public String actionRecommendation;
        @SerializedName("poi_type")              public String poiType;
        @SerializedName("coord_x")               public float coordX;
        @SerializedName("coord_y")               public float coordY;
        @SerializedName("coord_z")               public float coordZ;
        @SerializedName("snapshot_url")          public String snapshotUrl;
        @SerializedName("frame_id")              public Integer frameId;
        @SerializedName("detected_objects")      public List<DetectedObject> detectedObjects;
        @SerializedName("created_at")            public String createdAt;
    }

    // -------------------------------------------------------------------------
    // 5. 임베디드 세션 지도: 이동 경로 + 레이더 점군 (5.4장 /session-maps)
    // -------------------------------------------------------------------------
    public static class DataSourceInfo {
        @SerializedName("kind")        public String kind;         // onboard_sensors / public_dataset
        @SerializedName("name")        public String name;
        @SerializedName("url")         public String url;
        @SerializedName("license")     public String license;      // CC BY-NC-SA 3.0 등
        @SerializedName("citation")    public String citation;
        @SerializedName("device_note") public String deviceNote;
    }

    public static class MapBounds {
        @SerializedName("min") public List<Float> min;
        @SerializedName("max") public List<Float> max;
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
        @SerializedName("timestamp") public Long timestamp;
        @SerializedName("x")         public float x;
        @SerializedName("y")         public float y;
        @SerializedName("z")         public float z;
        @SerializedName("yaw_rad")   public float yawRad;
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

  // =========================================================================
  // 2. res > layout (5개 화면 레이아웃 XML 파일)
  // =========================================================================
  {
    path: 'app/res/layout/activity_main.xml',
    studioLocation: 'app > res > layout (폴더 없으면 res 우클릭 → New → Android Resource Directory → Resource type: layout 선택)',
    howToCreate: 'layout 폴더 우클릭 → New → Layout Resource File → File name: activity_main 입력',
    name: 'activity_main.xml',
    category: '2. res > layout',
    language: 'xml',
    description: '메인 화면 레이아웃 (상단 Fragment 영역 + 하단 지도/카메라/설정 3탭 네비게이션 바).',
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
        android:layout_height="68dp"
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
                android:text="지도"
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
    howToCreate: 'layout 폴더 우클릭 → New → Layout Resource File → File name: activity_splash 입력',
    name: 'activity_splash.xml',
    category: '2. res > layout',
    language: 'xml',
    description: '스플래시 화면 레이아웃 (불꽃 아이콘 + AI 소방 공간지도 + 로딩 프로그레스바).',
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
        android:text="AI Fire Safety Spatial Mapping"
        android:textColor="@color/text_secondary"
        android:textSize="13sp" />

    <TextView
        android:layout_width="wrap_content"
        android:layout_height="wrap_content"
        android:layout_marginTop="64dp"
        android:text="공간 데이터 불러오는 중..."
        android:textColor="@color/text_secondary"
        android:textSize="12sp" />

    <ProgressBar
        android:id="@+id/progress_splash"
        style="?android:attr/progressBarStyleHorizontal"
        android:layout_width="200dp"
        android:layout_height="4dp"
        android:layout_marginTop="12dp"
        android:max="100"
        android:progress="45"
        android:progressTint="@color/fire_orange"
        android:progressBackgroundTint="@color/bg_surface_elevated" />

</LinearLayout>`
  },
  {
    path: 'app/res/layout/fragment_map.xml',
    studioLocation: 'app > res > layout',
    howToCreate: 'layout 폴더 우클릭 → New → Layout Resource File → File name: fragment_map 입력',
    name: 'fragment_map.xml',
    category: '2. res > layout',
    language: 'xml',
    description: '지도 화면 레이아웃. 하단 전술 브리핑 카드에 9.8장 규격("화면 위치 X:320, Y:270 (2D 프레임 기준)")이 기본 표시됩니다.',
    content: `<?xml version="1.0" encoding="utf-8"?>
<LinearLayout xmlns:android="http://schemas.android.com/apk/res/android"
    android:layout_width="match_parent"
    android:layout_height="match_parent"
    android:background="@color/bg_primary"
    android:orientation="vertical"
    android:padding="16dp">

    <RelativeLayout
        android:layout_width="match_parent"
        android:layout_height="wrap_content"
        android:paddingBottom="12dp">

        <TextView
            android:id="@+id/tv_header_title"
            android:layout_width="wrap_content"
            android:layout_height="wrap_content"
            android:text="AI 소방 공간지도"
            android:textColor="@color/text_primary"
            android:textSize="18sp"
            android:textStyle="bold" />

        <TextView
            android:id="@+id/tv_header_subtitle"
            android:layout_width="wrap_content"
            android:layout_height="wrap_content"
            android:layout_below="@id/tv_header_title"
            android:layout_marginTop="4dp"
            android:text="작전 #1 테스트 작전 1호 · EDGE-CAM-01"
            android:textColor="@color/text_secondary"
            android:textSize="12sp" />

        <TextView
            android:id="@+id/tv_live_status"
            android:layout_width="wrap_content"
            android:layout_height="wrap_content"
            android:layout_alignParentEnd="true"
            android:layout_centerVertical="true"
            android:text="● LIVE"
            android:textColor="@color/safe_green"
            android:textSize="12sp"
            android:textStyle="bold" />
    </RelativeLayout>

    <FrameLayout
        android:layout_width="match_parent"
        android:layout_height="0dp"
        android:layout_weight="1"
        android:background="@drawable/bg_card_surface"
        android:padding="8dp">

        <com.example.capston.SpatialMapCanvasView
            android:id="@+id/spatial_map_canvas"
            android:layout_width="match_parent"
            android:layout_height="match_parent" />

        <LinearLayout
            android:layout_width="wrap_content"
            android:layout_height="wrap_content"
            android:layout_gravity="top|end"
            android:layout_margin="12dp"
            android:orientation="vertical">

            <ImageButton
                android:id="@+id/btn_zoom_in"
                android:layout_width="40dp"
                android:layout_height="40dp"
                android:background="@drawable/bg_card_surface"
                android:contentDescription="확대"
                android:src="@android:drawable/ic_input_add" />

            <ImageButton
                android:id="@+id/btn_zoom_out"
                android:layout_width="40dp"
                android:layout_height="40dp"
                android:layout_marginTop="6dp"
                android:background="@drawable/bg_card_surface"
                android:contentDescription="축소"
                android:src="@android:drawable/bottom_bar" />

            <ImageButton
                android:id="@+id/btn_my_location"
                android:layout_width="40dp"
                android:layout_height="40dp"
                android:layout_marginTop="6dp"
                android:background="@drawable/bg_card_surface"
                android:contentDescription="새로고침 및 정렬"
                android:src="@android:drawable/ic_menu_mylocation" />

            <ImageButton
                android:id="@+id/btn_layer_toggle"
                android:layout_width="40dp"
                android:layout_height="40dp"
                android:layout_marginTop="6dp"
                android:background="@drawable/bg_card_surface"
                android:contentDescription="세션 레이더 점군 토글"
                android:src="@android:drawable/ic_menu_sort_by_size" />
        </LinearLayout>
    </FrameLayout>

    <LinearLayout
        android:layout_width="match_parent"
        android:layout_height="wrap_content"
        android:layout_marginTop="12dp"
        android:background="@drawable/bg_card_surface"
        android:gravity="center_vertical"
        android:orientation="horizontal"
        android:padding="16dp">

        <FrameLayout
            android:layout_width="40dp"
            android:layout_height="40dp"
            android:background="@color/rescue_red">

            <TextView
                android:id="@+id/tv_card_badge"
                android:layout_width="wrap_content"
                android:layout_height="wrap_content"
                android:layout_gravity="center"
                android:text="R"
                android:textColor="@android:color/white"
                android:textSize="16sp"
                android:textStyle="bold" />
        </FrameLayout>

        <LinearLayout
            android:layout_width="0dp"
            android:layout_height="wrap_content"
            android:layout_marginStart="14dp"
            android:layout_weight="1"
            android:orientation="vertical">

            <TextView
                android:id="@+id/tv_card_title"
                android:layout_width="wrap_content"
                android:layout_height="wrap_content"
                android:text="R-01 · [person] 바닥에 쓰러진 요구조자 발견"
                android:textColor="@color/text_primary"
                android:textSize="14sp"
                android:textStyle="bold" />

            <TextView
                android:id="@+id/tv_card_location"
                android:layout_width="wrap_content"
                android:layout_height="wrap_content"
                android:layout_marginTop="4dp"
                android:text="화면 위치 X:320, Y:270 (2D 프레임 기준)"
                android:textColor="@color/text_secondary"
                android:textSize="12sp" />

            <TextView
                android:id="@+id/tv_card_risk_time"
                android:layout_width="wrap_content"
                android:layout_height="wrap_content"
                android:layout_marginTop="2dp"
                android:text="위험도 CRITICAL   관측 시각 16:34:09"
                android:textColor="@color/text_secondary"
                android:textSize="12sp" />
        </LinearLayout>
    </LinearLayout>
</LinearLayout>`
  },
  {
    path: 'app/res/layout/fragment_camera.xml',
    studioLocation: 'app > res > layout',
    howToCreate: 'layout 폴더 우클릭 → New → Layout Resource File → File name: fragment_camera 입력',
    name: 'fragment_camera.xml',
    category: '2. res > layout',
    language: 'xml',
    description: '[규격 9.9장 반영] SSD 세션 분석 결과(snapshot_url 스냅샷 + screen_box 바운딩 박스 오버레이) 및 /ai-assessments 탐지 이력을 보여주는 레이아웃입니다.',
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
                android:text="세션 분석 프레임 뷰어"
                android:textColor="@color/text_primary"
                android:textSize="20sp"
                android:textStyle="bold" />

            <TextView
                android:layout_width="wrap_content"
                android:layout_height="wrap_content"
                android:layout_below="@id/tv_cam_header"
                android:layout_marginTop="4dp"
                android:text="SSD 세션(import_fire_vision_session.py) · Gemma 3 4B 객체 박스"
                android:textColor="@color/text_secondary"
                android:textSize="12sp" />

            <TextView
                android:id="@+id/tv_badge_session_result"
                android:layout_width="wrap_content"
                android:layout_height="wrap_content"
                android:layout_alignParentEnd="true"
                android:background="@drawable/bg_card_surface"
                android:paddingHorizontal="10dp"
                android:paddingVertical="6dp"
                android:text="● 세션 분석 결과"
                android:textColor="@color/accent_blue"
                android:textSize="11sp"
                android:textStyle="bold" />
        </RelativeLayout>

        <FrameLayout
            android:layout_width="match_parent"
            android:layout_height="250dp"
            android:layout_marginTop="16dp"
            android:background="@drawable/bg_card_surface"
            android:padding="10dp">

            <ImageView
                android:id="@+id/iv_snapshot_preview"
                android:layout_width="match_parent"
                android:layout_height="match_parent"
                android:contentDescription="Gemma 3 4B 분석 스냅샷 및 screen_box 오버레이"
                android:scaleType="fitCenter" />

            <TextView
                android:id="@+id/tv_frame_info"
                android:layout_width="wrap_content"
                android:layout_height="wrap_content"
                android:background="@color/bg_primary"
                android:paddingHorizontal="10dp"
                android:paddingVertical="4dp"
                android:text="Assessment #39 | Frame #15 | CRITICAL"
                android:textColor="@color/text_primary"
                android:textSize="11sp" />
        </FrameLayout>

        <LinearLayout
            android:layout_width="match_parent"
            android:layout_height="wrap_content"
            android:layout_marginTop="14dp"
            android:background="@drawable/bg_card_mode_active"
            android:orientation="vertical"
            android:padding="14dp">

            <TextView
                android:id="@+id/tv_assessment_summary"
                android:layout_width="wrap_content"
                android:layout_height="wrap_content"
                android:text="[person] 바닥에 쓰러진 사람 형태 (36.8℃)"
                android:textColor="@color/text_primary"
                android:textSize="14sp"
                android:textStyle="bold" />

            <TextView
                android:id="@+id/tv_assessment_coord"
                android:layout_width="wrap_content"
                android:layout_height="wrap_content"
                android:layout_marginTop="4dp"
                android:text="화면 위치 X:320, Y:270 (2D 프레임 기준)"
                android:textColor="@color/accent_blue"
                android:textSize="12sp" />

            <TextView
                android:id="@+id/tv_assessment_action"
                android:layout_width="wrap_content"
                android:layout_height="wrap_content"
                android:layout_marginTop="4dp"
                android:text="행동 권고: 구조 대상 후보 식별됨. 즉시 진입하여 인명 상태를 확인하고 구조를 실시하십시오."
                android:textColor="@color/text_secondary"
                android:textSize="12sp" />
        </LinearLayout>

        <TextView
            android:layout_width="wrap_content"
            android:layout_height="wrap_content"
            android:layout_marginTop="18dp"
            android:text="Gemma 3 4B 분석 이력 (/ai-assessments 최신순)"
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
            android:layout_height="52dp"
            android:layout_marginTop="20dp"
            android:backgroundTint="@color/accent_blue"
            android:text="새로고침 (/ai-assessments &amp; /map-state 재조회)"
            android:textColor="#090D16"
            android:textSize="14sp"
            android:textStyle="bold" />
    </LinearLayout>
</ScrollView>`
  },
  {
    path: 'app/res/layout/fragment_settings.xml',
    studioLocation: 'app > res > layout',
    howToCreate: 'layout 폴더 우클릭 → New → Layout Resource File → File name: fragment_settings 입력',
    name: 'fragment_settings.xml',
    category: '2. res > layout',
    language: 'xml',
    description: '[규격 9.2장 반영] 서버 주소/인가 단말 ID/작전 ID 설정 입력창 + 지도 표시 설정 6종 스위치 + 표시 옵션 4종 스위치 레이아웃입니다.',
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
                android:text="설정"
                android:textColor="@color/text_primary"
                android:textSize="18sp"
                android:textStyle="bold" />
        </LinearLayout>

        <TextView
            android:layout_width="wrap_content"
            android:layout_height="wrap_content"
            android:text="서버 및 MDM 단말 연동 설정 (규격 9.2)"
            android:textColor="@color/text_primary"
            android:textSize="14sp"
            android:textStyle="bold" />

        <LinearLayout
            android:layout_width="match_parent"
            android:layout_height="wrap_content"
            android:layout_marginTop="10dp"
            android:background="@drawable/bg_card_surface"
            android:orientation="vertical"
            android:padding="14dp">

            <EditText
                android:id="@+id/et_server_url"
                android:layout_width="match_parent"
                android:layout_height="44dp"
                android:hint="서버 주소 (예: http://10.0.2.2:8000)"
                android:inputType="textUri"
                android:text="http://10.0.2.2:8000"
                android:textColor="@color/text_primary"
                android:textColorHint="@color/text_muted"
                android:textSize="13sp" />

            <EditText
                android:id="@+id/et_terminal_id"
                android:layout_width="match_parent"
                android:layout_height="44dp"
                android:layout_marginTop="6dp"
                android:hint="단말 ID (TAB-HQ-001 또는 TAB-RESCUE-002)"
                android:inputType="text"
                android:text="TAB-HQ-001"
                android:textColor="@color/text_primary"
                android:textColorHint="@color/text_muted"
                android:textSize="13sp" />

            <EditText
                android:id="@+id/et_mission_id"
                android:layout_width="match_parent"
                android:layout_height="44dp"
                android:layout_marginTop="6dp"
                android:hint="작전 ID (기본 1)"
                android:inputType="number"
                android:text="1"
                android:textColor="@color/text_primary"
                android:textColorHint="@color/text_muted"
                android:textSize="13sp" />

            <Button
                android:id="@+id/btn_save_server_config"
                android:layout_width="match_parent"
                android:layout_height="44dp"
                android:layout_marginTop="8dp"
                android:backgroundTint="@color/accent_blue"
                android:text="서버 저장 및 3단계 보안 로그인 검증"
                android:textColor="#090D16"
                android:textSize="13sp"
                android:textStyle="bold" />
        </LinearLayout>

        <TextView
            android:layout_width="wrap_content"
            android:layout_height="wrap_content"
            android:layout_marginTop="18dp"
            android:text="지도 표시 설정"
            android:textColor="@color/text_primary"
            android:textSize="14sp"
            android:textStyle="bold" />

        <LinearLayout
            android:layout_width="match_parent"
            android:layout_height="wrap_content"
            android:layout_marginTop="10dp"
            android:background="@drawable/bg_card_surface"
            android:orientation="vertical"
            android:paddingHorizontal="16dp"
            android:paddingVertical="8dp">

            <androidx.appcompat.widget.SwitchCompat
                android:id="@+id/sw_rescue_target"
                android:layout_width="match_parent"
                android:layout_height="48dp"
                android:checked="true"
                android:text="구조 대상"
                android:textColor="@color/text_primary" />

            <androidx.appcompat.widget.SwitchCompat
                android:id="@+id/sw_high_temp"
                android:layout_width="match_parent"
                android:layout_height="48dp"
                android:checked="true"
                android:text="고온 구역"
                android:textColor="@color/text_primary" />

            <androidx.appcompat.widget.SwitchCompat
                android:id="@+id/sw_obstacle"
                android:layout_width="match_parent"
                android:layout_height="48dp"
                android:checked="true"
                android:text="장애물 · 경고"
                android:textColor="@color/text_primary" />

            <androidx.appcompat.widget.SwitchCompat
                android:id="@+id/sw_safe_route"
                android:layout_width="match_parent"
                android:layout_height="48dp"
                android:checked="true"
                android:text="안전 경로"
                android:textColor="@color/text_primary" />

            <androidx.appcompat.widget.SwitchCompat
                android:id="@+id/sw_camera_pos"
                android:layout_width="match_parent"
                android:layout_height="48dp"
                android:checked="true"
                android:text="카메라 · 현재 위치"
                android:textColor="@color/text_primary" />

            <androidx.appcompat.widget.SwitchCompat
                android:id="@+id/sw_door_exit"
                android:layout_width="match_parent"
                android:layout_height="48dp"
                android:checked="true"
                android:text="문 · 출입구"
                android:textColor="@color/text_primary" />
        </LinearLayout>

        <TextView
            android:layout_width="wrap_content"
            android:layout_height="wrap_content"
            android:layout_marginTop="20dp"
            android:text="표시 옵션"
            android:textColor="@color/text_primary"
            android:textSize="14sp"
            android:textStyle="bold" />

        <LinearLayout
            android:layout_width="match_parent"
            android:layout_height="wrap_content"
            android:layout_marginTop="10dp"
            android:background="@drawable/bg_card_surface"
            android:orientation="vertical"
            android:paddingHorizontal="16dp"
            android:paddingVertical="8dp">

            <androidx.appcompat.widget.SwitchCompat
                android:id="@+id/sw_object_id"
                android:layout_width="match_parent"
                android:layout_height="48dp"
                android:checked="true"
                android:text="물체 ID 표시"
                android:textColor="@color/text_primary" />

            <androidx.appcompat.widget.SwitchCompat
                android:id="@+id/sw_distance"
                android:layout_width="match_parent"
                android:layout_height="48dp"
                android:checked="true"
                android:text="거리 표시"
                android:textColor="@color/text_primary" />

            <androidx.appcompat.widget.SwitchCompat
                android:id="@+id/sw_movement_route"
                android:layout_width="match_parent"
                android:layout_height="48dp"
                android:checked="true"
                android:text="이동 경로 표시"
                android:textColor="@color/text_primary" />

            <androidx.appcompat.widget.SwitchCompat
                android:id="@+id/sw_observed_time"
                android:layout_width="match_parent"
                android:layout_height="48dp"
                android:checked="false"
                android:text="관측 시각 표시"
                android:textColor="@color/text_primary" />
        </LinearLayout>

        <LinearLayout
            android:layout_width="match_parent"
            android:layout_height="wrap_content"
            android:layout_marginTop="20dp"
            android:orientation="horizontal">

            <Button
                android:id="@+id/btn_show_all"
                android:layout_width="0dp"
                android:layout_height="48dp"
                android:layout_marginEnd="6dp"
                android:layout_weight="1"
                android:backgroundTint="@color/accent_blue_bg"
                android:text="전체 표시"
                android:textColor="@color/accent_blue" />

            <Button
                android:id="@+id/btn_reset_default"
                android:layout_width="0dp"
                android:layout_height="48dp"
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
  // 3. res > drawable & values (배경 도형 Drawable 4개 + colors.xml)
  // =========================================================================
  {
    path: 'app/res/drawable/bg_card_surface.xml',
    studioLocation: 'app > res > drawable',
    howToCreate: 'drawable 폴더 우클릭 → New → Drawable Resource File → File name: bg_card_surface 입력',
    name: 'bg_card_surface.xml',
    category: '3. res > drawable & values',
    language: 'xml',
    description: '다크 모드 카드 및 컨테이너의 둥근 테두리 배경(16dp) Drawable입니다.',
    content: `<?xml version="1.0" encoding="utf-8"?>
<shape xmlns:android="http://schemas.android.com/apk/res/android"
    android:shape="rectangle">
    <solid android:color="@color/bg_surface" />
    <corners android:radius="16dp" />
    <stroke
        android:width="1dp"
        android:color="@color/border_subtle" />
</shape>`
  },
  {
    path: 'app/res/drawable/bg_card_mode_active.xml',
    studioLocation: 'app > res > drawable',
    howToCreate: 'drawable 폴더 우클릭 → New → Drawable Resource File → File name: bg_card_mode_active 입력',
    name: 'bg_card_mode_active.xml',
    category: '3. res > drawable & values',
    language: 'xml',
    description: '선택된 카드의 파란색 강조 테두리 Drawable입니다.',
    content: `<?xml version="1.0" encoding="utf-8"?>
<shape xmlns:android="http://schemas.android.com/apk/res/android"
    android:shape="rectangle">
    <solid android:color="@color/accent_blue_bg" />
    <corners android:radius="16dp" />
    <stroke
        android:width="1.5dp"
        android:color="@color/border_active" />
</shape>`
  },
  {
    path: 'app/res/drawable/bg_tab_selected.xml',
    studioLocation: 'app > res > drawable',
    howToCreate: 'drawable 폴더 우클릭 → New → Drawable Resource File → File name: bg_tab_selected 입력',
    name: 'bg_tab_selected.xml',
    category: '3. res > drawable & values',
    language: 'xml',
    description: '하단 네비게이션 바에서 현재 활성화된 탭의 배경 Drawable입니다.',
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
    howToCreate: 'drawable 폴더 우클릭 → New → Drawable Resource File → File name: ic_flame_logo 입력',
    name: 'ic_flame_logo.xml',
    category: '3. res > drawable & values',
    language: 'xml',
    description: '스플래시 화면 및 상단 앱바에 들어가는 주황색 불꽃 벡터 아이콘입니다.',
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
    howToCreate: 'values 폴더 안의 기존 colors.xml 파일을 더블클릭하여 열고 아래 내용으로 교체',
    name: 'colors.xml',
    category: '3. res > drawable & values',
    language: 'xml',
    description: '다크 테마 배경색 및 시맨틱 마커 색상(구조 대상 Red, 고온 구역 Orange, 안전 경로 Green 등) 정의 파일입니다.',
    content: `<?xml version="1.0" encoding="utf-8"?>
<resources>
    <color name="black">#FF000000</color>
    <color name="white">#FFFFFFFF</color>

    <!-- AI 소방 공간지도 다크 테마 컬러 -->
    <color name="bg_primary">#0F1115</color>
    <color name="bg_surface">#161920</color>
    <color name="bg_surface_elevated">#1C2029</color>
    <color name="bg_bottom_nav">#13161C</color>
    <color name="border_subtle">#262B36</color>
    <color name="border_active">#4A90E2</color>

    <!-- 텍스트 컬러 -->
    <color name="text_primary">#F3F5F8</color>
    <color name="text_secondary">#949BA6</color>
    <color name="text_muted">#636B78</color>

    <!-- 시맨틱 포인트 컬러 -->
    <color name="accent_blue">#589BF7</color>
    <color name="accent_blue_bg">#1A2639</color>
    <color name="rescue_red">#EF4444</color>
    <color name="fire_orange">#F97316</color>
    <color name="warning_yellow">#EAB308</color>
    <color name="safe_green">#22C55E</color>
    <color name="camera_cyan">#3B82F6</color>
</resources>`
  },

  // =========================================================================
  // 4. manifests & Gradle Scripts (AndroidManifest.xml + build.gradle)
  // =========================================================================
  {
    path: 'app/manifests/AndroidManifest.xml',
    studioLocation: 'app > manifests > AndroidManifest.xml',
    howToCreate: 'manifests 폴더 안의 기존 AndroidManifest.xml 파일을 열고 아래 내용으로 교체',
    name: 'AndroidManifest.xml',
    category: '4. manifests & Gradle Scripts',
    language: 'xml',
    description: '[규격 9.10장 반영] 불필요한 RECORD_AUDIO 권한을 제거하고 인터넷/네트워크 권한 및 SplashActivity, MainActivity를 등록한 파일입니다.',
    content: `<?xml version="1.0" encoding="utf-8"?>
<manifest xmlns:android="http://schemas.android.com/apk/res/android">

    <uses-feature android:name="android.hardware.camera" android:required="false" />
    <uses-permission android:name="android.permission.CAMERA" />
    <uses-permission android:name="android.permission.INTERNET" />
    <uses-permission android:name="android.permission.ACCESS_NETWORK_STATE" />

    <application
        android:allowBackup="true"
        android:icon="@mipmap/ic_launcher"
        android:label="AI 소방 공간지도"
        android:roundIcon="@mipmap/ic_launcher_round"
        android:supportsRtl="true"
        android:usesCleartextTraffic="true"
        android:theme="@style/Theme.MaterialComponents.DayNight.NoActionBar">

        <!-- 1. 앱 시작 시 실행되는 스플래시 액티비티 -->
        <activity
            android:name=".SplashActivity"
            android:exported="true"
            android:screenOrientation="portrait">
            <intent-filter>
                <action android:name="android.intent.action.MAIN" />
                <category android:name="android.intent.category.LAUNCHER" />
            </intent-filter>
        </activity>

        <!-- 2. 메인 액티비티 (지도 / 카메라 / 설정) -->
        <activity
            android:name=".MainActivity"
            android:exported="false"
            android:screenOrientation="portrait" />

    </application>

</manifest>`
  },
  {
    path: 'Gradle Scripts/build.gradle (Module :app)',
    studioLocation: '좌측 트리 맨 아래 Gradle Scripts > build.gradle.kts (Module :app) 또는 build.gradle (Module :app)',
    howToCreate: 'build.gradle (Module :app) 하단의 dependencies { ... } 블록 안에 아래 Retrofit2 / OkHttp3 라이브러리를 추가 후 상단 Sync Now 클릭',
    name: 'build.gradle (Module :app)',
    category: '4. manifests & Gradle Scripts',
    language: 'groovy',
    description: '연암소방대 FastAPI 서버 통신을 위한 Retrofit2, OkHttp3 WebSocket, Gson 의존성 추가 코드입니다.',
    content: `// [방법 A] 프로젝트가 Groovy (build.gradle) 인 경우 dependencies { ... } 안에 아래 줄 추가:
dependencies {
    implementation 'androidx.appcompat:appcompat:1.6.1'
    implementation 'com.google.android.material:material:1.11.0'
    implementation 'androidx.constraintlayout:constraintlayout:2.1.4'

    // 연암소방대 FastAPI 백엔드 연동 (Retrofit2 + OkHttp3 WebSocket + Gson)
    implementation 'com.squareup.retrofit2:retrofit:2.9.0'
    implementation 'com.squareup.retrofit2:converter-gson:2.9.0'
    implementation 'com.squareup.okhttp3:okhttp:4.12.0'
    implementation 'com.google.code.gson:gson:2.10.1'
}

// -------------------------------------------------------------------------
// [방법 B] 최신 안드로이드 스튜디오 Kotlin DSL (build.gradle.kts) 인 경우 아래처럼 괄호() 사용:
dependencies {
    implementation("androidx.appcompat:appcompat:1.6.1")
    implementation("com.google.android.material:material:1.11.0")
    implementation("androidx.constraintlayout:constraintlayout:2.1.4")

    // 연암소방대 FastAPI 백엔드 연동 (Retrofit2 + OkHttp3 WebSocket + Gson)
    implementation("com.squareup.retrofit2:retrofit:2.9.0")
    implementation("com.squareup.retrofit2:converter-gson:2.9.0")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("com.google.code.gson:gson:2.10.1")
}`
  }
];
