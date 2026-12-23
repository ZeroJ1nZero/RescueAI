package com.example.rescueai;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;

import com.google.gson.JsonObject;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.TreeSet;

import retrofit2.Call;
import retrofit2.Callback;
import retrofit2.Response;

/**
 * [관제 계층 - Layer 03] 실내 공간지도 프래그먼트 — 서버 데이터
 *
 * 데이터 출처(실장비·공개 데이터셋)를 구분하지 않고 같은 서버 API로 받는다.
 *  - GET /missions/{id}/map-state   Gemma 마커 (active_markers, coord = 세션 좌표 m)
 *  - GET /missions/{id}/live        건물 외곽선, 세션(정렬·층), 이동 경로, 마커의 층·세션
 *  - WebSocket /ws/missions/{id}/dashboard   LIVE_POSE · AI_MARKER_ALERT · ALIGNMENT_UPDATED … → 다시 조회
 * 받은 것을 ServerSnapshotBuilder로 공간지도 스냅샷으로 바꿔 SpatialMapCanvasView가 그린다.
 *
 * 현장 설정(현장지휘관): SiteSetupActivity — OSM 위 외곽선·층수(PUT /live/building),
 * 진입점·방향·층(POST /live/sessions/{sid}/alignment).
 * MapSettingsState(13개 항목)가 바뀌면 서버 재조회 없이 즉시 다시 그린다.
 */
public class MapFragment extends Fragment {

    // 개발용 시드 계정 (server/app/scripts/init_db.py). 로그인 화면이 아직 없어 여기서 로그인한다.
    private static final String DEV_SERVICE_NUMBER = "FIRE-CMD-101";
    private static final String DEV_PIN = "123456";
    private static final String PREFS = "rescue_map_server";
    private static final String KEY_MISSION = "mission_id";
    private static final long REFRESH_DEBOUNCE_MS = 700;
    /** 레이더 감지는 시연 목표(감지 후 약 2초 안에 표시) 때문에 거의 바로 다시 조회 */
    private static final long RADAR_REFRESH_MS = 100;
    private static final int RADAR_COLOR = Color.parseColor("#A855F7");
    private static final long RETRY_MS = 3000;

    private SpatialMapCanvasView mapCanvasView;
    private TextView tvBuildingSubtitle;
    private TextView tvLiveStatus;

    private FrameLayout badgeCardContainer;
    private TextView tvCardBadge;
    private TextView tvCardTitle;
    private TextView tvCardLocation;
    private TextView tvCardRiskTime;
    private TextView tvCardSummary;
    private TextView btnCardResolve;
    private ImageView ivCardSnapshot;

    private LinearLayout gemmaMarkerList;
    private View cardBottomDetail;
    private Button btnEntryConfig;

    private MapSettingsState settings;
    private SpatialNode lastDisplayedNode;

    private final Handler main = new Handler(Looper.getMainLooper());
    private RescueApiService api;
    private LiveMapSocket socket;
    private boolean socketConnected;
    private boolean destroyed;

    private int missionId = -1;
    private String missionTitle = "";
    private ApiModels.MapStateResponse mapState;
    private LiveMapModels.LiveState liveState;
    private ServerSnapshotBuilder.Result current;
    private Integer viewFloor;
    private boolean focusedOnData;
    private String lastFocusKey;          // null = 세션의 현재 층
    private boolean refreshQueued;
    private long refreshDueAt;
    private Integer pendingRadarFocus;
    private boolean refetchAfter;    // 새 레이더 마커: 다시 그린 뒤 선택해 카드에 띄움
    private boolean fetching;
    private String lastError;

    private final MapSettingsState.OnSettingsChangedListener settingsChangedListener = state -> rebuild();
    private final Runnable refreshRunnable = () -> { refreshQueued = false; fetchAll(); };

    private ActivityResultLauncher<android.content.Intent> setupLauncher;

    @Override
    public void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setupLauncher = registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), r -> {
            if (r.getResultCode() == Activity.RESULT_OK) fetchAll();
        });
    }

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        return inflater.inflate(R.layout.fragment_map, container, false);
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        destroyed = false;
        lastFocusKey = null;   // 탭을 오가면 지도 뷰가 새로 만들어져 확대가 풀리므로 다시 맞춤

        if (getActivity() instanceof MainActivity) {
            settings = ((MainActivity) getActivity()).getSettingsState();
        } else {
            settings = new MapSettingsState();
            settings.attachContext(requireContext());
        }

        mapCanvasView = view.findViewById(R.id.spatial_map_canvas);
        tvBuildingSubtitle = view.findViewById(R.id.tv_building_subtitle);
        tvLiveStatus = view.findViewById(R.id.tv_live_status);
        badgeCardContainer = view.findViewById(R.id.badge_card_container);
        tvCardBadge = view.findViewById(R.id.tv_card_badge);
        tvCardTitle = view.findViewById(R.id.tv_card_title);
        tvCardLocation = view.findViewById(R.id.tv_card_location);
        tvCardRiskTime = view.findViewById(R.id.tv_card_risk_time);
        tvCardSummary = view.findViewById(R.id.tv_card_summary);
        btnCardResolve = view.findViewById(R.id.btn_card_resolve);
        btnCardResolve.setOnClickListener(v -> confirmResolve(lastDisplayedNode));
        ivCardSnapshot = view.findViewById(R.id.iv_card_snapshot);
        gemmaMarkerList = view.findViewById(R.id.gemma_marker_list);
        cardBottomDetail = view.findViewById(R.id.card_bottom_detail);
        view.findViewById(R.id.panel_entry_setup).setVisibility(View.GONE);

        Button btnBuildingConfig = view.findViewById(R.id.btn_building_config);
        btnEntryConfig = view.findViewById(R.id.btn_entry_config);
        Button btnMission = view.findViewById(R.id.btn_session_picker);
        btnMission.setText("작전 선택");

        mapCanvasView.setSettingsState(settings);
        mapCanvasView.setOnNodeSelectedListener(this::updateBottomDetailCard);

        ((ImageButton) view.findViewById(R.id.btn_zoom_in)).setOnClickListener(v -> mapCanvasView.zoomIn());
        ((ImageButton) view.findViewById(R.id.btn_zoom_out)).setOnClickListener(v -> mapCanvasView.zoomOut());
        ((ImageButton) view.findViewById(R.id.btn_my_location)).setOnClickListener(v -> {
            // 한 번: 자료(경로·마커)에 맞춰 확대, 다시: 건물 전체
            focusedOnData = !focusedOnData;
            if (focusedOnData) mapCanvasView.focusOnData(); else mapCanvasView.resetCameraCenter();
        });
        ((ImageButton) view.findViewById(R.id.btn_layer_toggle)).setOnClickListener(v -> {
            if (getActivity() instanceof MainActivity) ((MainActivity) getActivity()).switchTab(2);
        });

        btnBuildingConfig.setOnClickListener(v -> openBuildingSetup());
        btnEntryConfig.setOnClickListener(v -> openEntrySetup());
        btnMission.setOnClickListener(v -> showMissionPicker());
        tvBuildingSubtitle.setOnClickListener(v -> showFloorPicker());

        View.OnClickListener openSnapshot = v -> {
            if (lastDisplayedNode != null && lastDisplayedNode.getSnapshotFile() != null) {
                SnapshotPreviewDialog.show(requireContext(), lastDisplayedNode);
            }
        };
        cardBottomDetail.setOnClickListener(openSnapshot);
        ivCardSnapshot.setOnClickListener(openSnapshot);

        api = MissionWebSocketClient.createApiService();
        missionId = prefs().getInt(KEY_MISSION, -1);
        setStatus("● 서버 연결 중", "#94A3B8");
        tvCardTitle.setText("서버에서 공간지도를 불러오는 중");
        tvCardLocation.setText(MissionWebSocketClient.getBaseUrl());
        tvCardRiskTime.setText("");
        tvCardSummary.setText("");
        start();
    }

    // ------------------------------------------------------------------ 로그인 → 작전 → 조회

    private void start() {
        if (destroyed) return;
        if (MissionWebSocketClient.getJwtToken() == null || MissionWebSocketClient.getJwtToken().isEmpty()) {
            api.login(MissionWebSocketClient.getTerminalId(), new ApiModels.LoginRequest(DEV_SERVICE_NUMBER, DEV_PIN))
                    .enqueue(new Callback<ApiModels.LoginResponse>() {
                        @Override
                        public void onResponse(@NonNull Call<ApiModels.LoginResponse> call,
                                               @NonNull Response<ApiModels.LoginResponse> r) {
                            if (r.isSuccessful() && r.body() != null) {
                                MissionWebSocketClient.setJwtToken(r.body().accessToken);
                                start();
                            } else {
                                fail("로그인 실패 HTTP " + r.code());
                            }
                        }

                        @Override
                        public void onFailure(@NonNull Call<ApiModels.LoginResponse> call, @NonNull Throwable t) {
                            fail("서버 연결 실패: " + MissionWebSocketClient.getBaseUrl());
                        }
                    });
            return;
        }
        if (missionId < 0) {
            api.getActiveMissions(bearer()).enqueue(new Callback<List<ApiModels.MissionDto>>() {
                @Override
                public void onResponse(@NonNull Call<List<ApiModels.MissionDto>> call,
                                       @NonNull Response<List<ApiModels.MissionDto>> r) {
                    List<ApiModels.MissionDto> ms = r.body();
                    if (!r.isSuccessful() || ms == null || ms.isEmpty()) {
                        fail(r.isSuccessful() ? "진행 중인 작전이 없습니다" : "작전 목록 HTTP " + r.code());
                        return;
                    }
                    ApiModels.MissionDto latest = ms.get(0);
                    for (ApiModels.MissionDto m : ms) if (m.missionId > latest.missionId) latest = m;
                    selectMission(latest.missionId, latest.title);
                }

                @Override
                public void onFailure(@NonNull Call<List<ApiModels.MissionDto>> call, @NonNull Throwable t) {
                    fail("서버 연결 실패: " + MissionWebSocketClient.getBaseUrl());
                }
            });
            return;
        }
        openSocket();
        fetchAll();
    }

    private void fail(String why) {
        if (destroyed) return;
        lastError = why;
        setStatus("○ 연결 안 됨", "#F97316");
        tvCardTitle.setText(why);
        tvCardLocation.setText("설정 탭에서 서버 주소를 확인하세요. " + (RETRY_MS / 1000) + "초 뒤 다시 시도합니다.");
        main.postDelayed(this::start, RETRY_MS);
    }

    private void selectMission(int id, @Nullable String title) {
        if (id != missionId) {
            missionId = id;
            viewFloor = null;
            mapState = null;
            liveState = null;
            prefs().edit().putInt(KEY_MISSION, id).apply();
            closeSocket();
        }
        if (title != null) missionTitle = title;
        openSocket();
        fetchAll();
    }

    private void fetchAll() {
        if (destroyed || missionId < 0) return;
        if (fetching) { refetchAfter = true; return; }  // 받는 중에 온 변경: 끝나자마자 한 번 더
        fetching = true;
        final int mid = missionId;
        final boolean[] done = new boolean[2];
        final ApiModels.MapStateResponse[] ms = new ApiModels.MapStateResponse[1];
        final LiveMapModels.LiveState[] ls = new LiveMapModels.LiveState[1];
        final String[] err = new String[1];
        Runnable maybeDone = () -> {
            if (!done[0] || !done[1] || destroyed) return;
            fetching = false;
            if (mid != missionId) { fetchAll(); return; }
            if (err[0] != null) {
                if (err[0].contains("401")) MissionWebSocketClient.setJwtToken("");
                if (err[0].contains("404")) {  // 작전이 없어짐 → 다시 고르기
                    missionId = -1;
                    prefs().edit().remove(KEY_MISSION).apply();
                }
                fail(err[0]);
                return;
            }
            mapState = ms[0];
            liveState = ls[0];
            if (mapState != null && mapState.title != null) missionTitle = mapState.title;
            lastError = null;
            rebuild();
            if (refetchAfter) { refetchAfter = false; fetchAll(); }
        };
        api.getMapState(bearer(), mid).enqueue(new Callback<ApiModels.MapStateResponse>() {
            @Override
            public void onResponse(@NonNull Call<ApiModels.MapStateResponse> c, @NonNull Response<ApiModels.MapStateResponse> r) {
                if (r.isSuccessful()) ms[0] = r.body(); else err[0] = "map-state HTTP " + r.code();
                done[0] = true;
                maybeDone.run();
            }

            @Override
            public void onFailure(@NonNull Call<ApiModels.MapStateResponse> c, @NonNull Throwable t) {
                err[0] = "서버 연결 실패: " + MissionWebSocketClient.getBaseUrl();
                done[0] = true;
                maybeDone.run();
            }
        });
        api.getLiveState(bearer(), mid, null, null, null).enqueue(new Callback<LiveMapModels.LiveState>() {
            @Override
            public void onResponse(@NonNull Call<LiveMapModels.LiveState> c, @NonNull Response<LiveMapModels.LiveState> r) {
                if (r.isSuccessful()) ls[0] = r.body(); else if (err[0] == null) err[0] = "live HTTP " + r.code();
                done[1] = true;
                maybeDone.run();
            }

            @Override
            public void onFailure(@NonNull Call<LiveMapModels.LiveState> c, @NonNull Throwable t) {
                if (err[0] == null) err[0] = "서버 연결 실패: " + MissionWebSocketClient.getBaseUrl();
                done[1] = true;
                maybeDone.run();
            }
        });
    }

    private void scheduleRefresh() {
        scheduleRefresh(REFRESH_DEBOUNCE_MS);
    }

    /** 이미 예약된 조회가 더 늦으면 앞당긴다 (레이더 감지) */
    private void scheduleRefresh(long delayMs) {
        if (destroyed) return;
        long due = android.os.SystemClock.uptimeMillis() + delayMs;
        if (refreshQueued && refreshDueAt <= due) return;
        main.removeCallbacks(refreshRunnable);
        refreshQueued = true;
        refreshDueAt = due;
        main.postAtTime(refreshRunnable, due);
    }

    private void onRadarAlert(JsonObject e) {
        boolean updated = e.has("updated") && !e.get("updated").isJsonNull() && e.get("updated").getAsBoolean();
        if (!updated && e.has("assessment_id")) {
            pendingRadarFocus = e.get("assessment_id").getAsInt();
            String where = "";
            if (e.has("radar") && e.get("radar").isJsonObject()) {
                JsonObject r = e.getAsJsonObject("radar");
                if (r.has("range_m") && !r.get("range_m").isJsonNull()) {
                    where = String.format(Locale.KOREA, " · 장치에서 %.1f m", r.get("range_m").getAsDouble());
                }
            }
            toast("📡 레이더 감지" + where);
        }
        scheduleRefresh(RADAR_REFRESH_MS);
    }

    // ------------------------------------------------------------------ WebSocket

    private void openSocket() {
        if (socket != null || missionId < 0) return;
        socket = new LiveMapSocket(MissionWebSocketClient.getBaseUrl(), missionId, MissionWebSocketClient.getJwtToken(),
                new LiveMapSocket.Listener() {
                    @Override
                    public void onConnected(boolean connected, boolean reconnect) {
                        socketConnected = connected;
                        updateStatus();
                        if (connected && reconnect) fetchAll();  // 끊긴 동안 쌓인 것 받기
                    }

                    @Override
                    public void onEvent(String type, JsonObject e) {
                        if ("AI_MARKER_ALERT".equals(type) && e.has("source") && !e.get("source").isJsonNull()
                                && ApiModels.MARKER_SOURCE_RADAR.equals(e.get("source").getAsString())) {
                            onRadarAlert(e);
                            return;
                        }
                        switch (type) {
                            case "AI_MARKER_ALERT":
                            case "ASSESSMENTS_IMPORTED":
                            case "LIVE_POSE":
                            case "LIVE_SESSION_STARTED":
                            case "LIVE_SESSION_ENDED":
                            case "ALIGNMENT_UPDATED":
                            case "FLOOR_CHANGED":
                            case "TRACKING_STATE":
                            case "BUILDING_UPDATED":
                            case "MARKER_RESOLVED":
                                scheduleRefresh();
                                break;
                            default:
                                break;
                        }
                    }
                });
        socket.connect();
    }

    private void closeSocket() {
        if (socket != null) socket.close();
        socket = null;
        socketConnected = false;
    }

    // ------------------------------------------------------------------ 그리기

    /** 받아 둔 서버 응답 + 지금 설정으로 지도 다시 그리기 (설정 변경 시 서버 재조회 없음) */
    private void rebuild() {
        if (destroyed || mapCanvasView == null || (mapState == null && liveState == null)) return;
        current = ServerSnapshotBuilder.build(missionTitle, mapState, liveState, null, viewFloor, settings);
        mapCanvasView.setSettingsState(settings);
        mapCanvasView.setSpatialMapSnapshot(current.snapshot);
        String focusKey = missionId + "/" + current.floor + "/" + current.snapshot.building.layoutPreset + "/"
                + current.snapshot.floorPlan.widthMeter + "x" + current.snapshot.floorPlan.heightMeter;
        if (!focusKey.equals(lastFocusKey) && !current.snapshot.trajectory.isEmpty()) {
            // 처음 받거나 건물·정렬·층이 바뀌면 자료가 있는 곳으로 맞춤 (그 뒤 실시간 갱신에는 사용자 확대 유지)
            lastFocusKey = focusKey;
            focusedOnData = true;
            mapCanvasView.post(mapCanvasView::focusOnData);
        }

        String building = current.snapshot.building != null ? current.snapshot.building.name : "건물 미설정";
        String floor = current.floor != null ? LiveMapModels.floorLabel(current.floor) : "-";
        StringBuilder sub = new StringBuilder();
        sub.append(building).append(" · ").append(floor).append(" ▾");
        if (current.session == null) sub.append(" | 실시간 세션 없음");
        else if (!current.hasBuilding) sub.append(" | 건물 설정 필요");
        else if (!current.aligned || current.session.needsAlignment) sub.append(" | 진입점 설정 필요");
        tvBuildingSubtitle.setText(sub.toString());
        btnEntryConfig.setText(current.session != null && current.session.needsAlignment
                && current.session.alignments != null && !current.session.alignments.isEmpty()
                ? "위치 다시 찍기" : "진입 · 방향");
        updateStatus();
        rebuildMarkerChips();
        saveSummaryForSettings();
        openPendingSetup();

        if (pendingRadarFocus != null) {
            int aid = pendingRadarFocus;
            pendingRadarFocus = null;
            if (mapCanvasView.selectNodeByAssessmentId(aid)) return;  // 리스너가 카드를 채움
        }
        SpatialNode selected = mapCanvasView.getSelectedNode();
        if (selected != null && settings.shouldRenderNode(selected.getType(), selected.getRiskLevel())) {
            updateBottomDetailCard(selected);
        } else {
            SpatialNode first = findFirstVisibleNode();
            if (first != null) updateBottomDetailCard(first);
            else showEmptyCard();
        }
    }

    private void updateStatus() {
        if (tvLiveStatus == null) return;
        if (lastError != null) return;
        int markers = current != null ? current.placedMarkers : 0;
        if (socketConnected) setStatus(String.format(Locale.KOREA, "● LIVE · 마커 %d", markers), "#22C55E");
        else setStatus(String.format(Locale.KOREA, "○ 재연결 중 · 마커 %d", markers), "#F97316");
    }

    private void setStatus(String text, String color) {
        if (tvLiveStatus == null) return;
        tvLiveStatus.setText(text);
        tvLiveStatus.setTextColor(Color.parseColor(color));
    }

    private void showEmptyCard() {
        lastDisplayedNode = null;
        btnCardResolve.setVisibility(View.GONE);
        badgeCardContainer.setBackgroundColor(requireContext().getColor(R.color.camera_cyan));
        tvCardBadge.setText("-");
        tvCardTitle.setText("표시 중인 마커 없음");
        StringBuilder why = new StringBuilder();
        if (current != null && current.filteredMarkers > 0) why.append("필터로 숨김 ").append(current.filteredMarkers).append("개. ");
        if (current != null && current.otherLayer > 0) why.append("다른 층·세션 ").append(current.otherLayer).append("개. ");
        if (current != null && current.noPosition > 0) why.append("공간 위치 없는 마커 ").append(current.noPosition).append("개. ");
        tvCardLocation.setText(why.length() > 0 ? why.toString() : "아직 Gemma 마커가 없습니다.");
        tvCardRiskTime.setText("설정에서 표시할 레이어·필터를 확인하세요.");
        tvCardSummary.setText("");
        ivCardSnapshot.setVisibility(View.GONE);
    }

    private SpatialNode findFirstVisibleNode() {
        for (SpatialNode node : mapCanvasView.getNodes()) {
            if (node.getType() != SpatialNode.NodeType.CAMERA_POS
                    && settings.shouldRenderNode(node.getType(), node.getRiskLevel())) return node;
        }
        for (SpatialNode node : mapCanvasView.getNodes()) {
            if (settings.shouldRenderNode(node.getType(), node.getRiskLevel())) return node;
        }
        return null;
    }

    private void rebuildMarkerChips() {
        if (getContext() == null || gemmaMarkerList == null) return;
        gemmaMarkerList.removeAllViews();
        for (SpatialNode node : mapCanvasView.getNodes()) {
            if (node.getType() == SpatialNode.NodeType.CAMERA_POS
                    || !settings.shouldRenderNode(node.getType(), node.getRiskLevel())) continue;
            String shortType = node.isRadar() ? "📡 레이더"
                    : node.getType() == SpatialNode.NodeType.RESCUE_TARGET ? "구조"
                    : node.getType() == SpatialNode.NodeType.HIGH_TEMP_ZONE ? "화점" : "장애물";
            TextView chip = new TextView(requireContext());
            chip.setText(settings.isShowObjectId() ? node.getId() + " " + shortType : shortType);
            chip.setTextSize(11f);
            chip.setTextColor(node.isRadar() ? Color.parseColor("#E9D5FF") : Color.WHITE);
            chip.setPadding(22, 12, 22, 12);
            chip.setBackgroundResource(R.drawable.bg_card_surface);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            lp.setMargins(4, 2, 6, 2);
            chip.setLayoutParams(lp);
            final int aid = node.getAssessmentId();
            chip.setOnClickListener(v -> mapCanvasView.selectNodeByAssessmentId(aid));
            gemmaMarkerList.addView(chip);
        }
    }

    /** 구조(처리)한 대상을 지도에서 지움. 실수로 누른 것을 막으려고 한 번 묻는다 */
    private void confirmResolve(SpatialNode node) {
        if (node == null || node.getAssessmentId() <= 0 || getContext() == null) return;
        final int mid = missionId;
        final int aid = node.getAssessmentId();
        final String action = resolveLabel(node);
        new AlertDialog.Builder(requireContext())
                .setTitle(action)
                .setMessage(node.getId() + " 마커를 지도에서 지울까요?\n서버 기록은 남습니다.")
                .setNegativeButton("취소", null)
                .setPositiveButton(action, (d, w) -> api.resolveMarker(bearer(), mid, aid, false).enqueue(new Callback<JsonObject>() {
                    @Override
                    public void onResponse(@NonNull Call<JsonObject> c, @NonNull Response<JsonObject> r) {
                        if (destroyed) return;
                        toast(r.isSuccessful() ? action + ": 지도에서 지웠습니다" : "지우지 못했습니다 (HTTP " + r.code() + ")");
                        if (r.isSuccessful()) fetchAll();
                    }

                    @Override
                    public void onFailure(@NonNull Call<JsonObject> c, @NonNull Throwable t) {
                        if (!destroyed) toast("지우지 못했습니다: 서버 연결 실패");
                    }
                }))
                .show();
    }

    private static String resolveLabel(SpatialNode node) {
        return node.isRadar() || node.getType() == SpatialNode.NodeType.RESCUE_TARGET ? "구조 완료" : "처리 완료";
    }

    private void updateBottomDetailCard(SpatialNode node) {
        if (node == null || getContext() == null) return;
        lastDisplayedNode = node;
        btnCardResolve.setVisibility(node.getAssessmentId() > 0 ? View.VISIBLE : View.GONE);
        btnCardResolve.setText(resolveLabel(node));

        if (node.isRadar()) {
            badgeCardContainer.setBackgroundColor(RADAR_COLOR);
            tvCardBadge.setText("RD");
        } else if (node.getType() == SpatialNode.NodeType.RESCUE_TARGET) {
            badgeCardContainer.setBackgroundColor(requireContext().getColor(R.color.rescue_red));
            tvCardBadge.setText("R");
        } else if (node.getType() == SpatialNode.NodeType.HIGH_TEMP_ZONE) {
            badgeCardContainer.setBackgroundColor(requireContext().getColor(R.color.fire_orange));
            tvCardBadge.setText("F");
        } else if (node.getType() == SpatialNode.NodeType.OBSTACLE_WARN) {
            badgeCardContainer.setBackgroundColor(requireContext().getColor(R.color.warning_yellow));
            tvCardBadge.setText("O");
        } else {
            badgeCardContainer.setBackgroundColor(requireContext().getColor(R.color.camera_cyan));
            tvCardBadge.setText("C");
        }

        tvCardTitle.setText(settings.isShowObjectId()
                ? String.format(Locale.KOREA, "%s · %s", node.getId(), node.getTitle()) : node.getTitle());

        StringBuilder loc = new StringBuilder();
        loc.append(String.format(Locale.KOREA, "지도 좌표 X %.1fm / Y %.1fm", node.getPosXMeter(), node.getPosYMeter()));
        if (settings.isShowDistance() && node.getType() != SpatialNode.NodeType.CAMERA_POS) {
            loc.append(String.format(Locale.KOREA, "   현재 위치에서 %.1fm", node.getCameraDistM()));
        }
        tvCardLocation.setText(loc.toString());

        StringBuilder riskLine = new StringBuilder("위험도 ").append(node.getRiskLevel().getLabel());
        if (node.getFrameId() > 0) riskLine.append("   프레임 #").append(node.getFrameId());
        if (settings.isShowObservedTime() && node.getObservedTime() != null && !node.getObservedTime().isEmpty()) {
            riskLine.append("   관측 시각 ").append(node.getObservedTime());
        }
        tvCardRiskTime.setText(riskLine.toString());

        StringBuilder summary = new StringBuilder();
        if (!node.getSummary().isEmpty()) summary.append(node.getSummary());
        if (!node.getActionRecommendation().isEmpty()) {
            if (summary.length() > 0) summary.append(" | ");
            summary.append("권고: ").append(node.getActionRecommendation());
        }
        tvCardSummary.setText(summary.toString());

        String snap = node.getSnapshotFile();
        if (snap == null || snap.isEmpty()) {
            ivCardSnapshot.setVisibility(View.GONE);
            return;
        }
        Bitmap thumb = SnapshotPreviewDialog.loadAnnotatedSnapshot(requireContext(), snap,
                node.getImageWidth(), node.getImageHeight(), node.getDetectedObjects());
        if (thumb != null) {
            ivCardSnapshot.setImageBitmap(thumb);
            ivCardSnapshot.setVisibility(View.VISIBLE);
        } else {
            ivCardSnapshot.setVisibility(View.GONE);
            if (ServerImageCache.isServerPath(snap)) {
                ServerImageCache.fetch(snap, () -> {
                    if (!destroyed && lastDisplayedNode == node) updateBottomDetailCard(node);
                });
            }
        }
    }

    // ------------------------------------------------------------------ 현장 설정 · 작전 · 층

    /** 설정 탭에서 누른 건물·진입 설정: 서버 자료를 받은 뒤 연다 */
    private void openPendingSetup() {
        if (!(getActivity() instanceof MainActivity) || liveState == null) return;
        String which = ((MainActivity) getActivity()).consumePendingSetup();
        if (MainActivity.SETUP_BUILDING.equals(which)) openBuildingSetup();
        else if (MainActivity.SETUP_ENTRY.equals(which)) openEntrySetup();
    }

    /** 설정 탭 요약 카드용 (설정 탭은 서버를 따로 부르지 않음) */
    private void saveSummaryForSettings() {
        if (current == null || getContext() == null) return;
        LiveMapModels.Building b = liveState != null ? liveState.building : null;
        String building;
        if (b != null && b.outline != null && b.outline.size() >= 3) {
            building = String.format(Locale.KOREA, "건물: %s · 지상 %d층%s · 외곽선 %d점",
                    b.name != null && !b.name.isEmpty() ? b.name : "이름 없음", b.floorsAbove,
                    b.floorsBelow > 0 ? " / 지하 " + b.floorsBelow + "층" : "", b.outline.size());
        } else {
            building = "건물: 외곽선 미설정 (OSM 지도 위에 그려 주세요)";
        }
        String entry;
        LiveMapModels.Alignment al = ServerSnapshotBuilder.pickAlignment(current.session);
        if (current.session == null) entry = "진입지점: 실시간 세션 없음";
        else if (al == null) entry = "진입지점: 미설정 (세션 #" + current.session.liveSessionId + ")";
        else entry = String.format(Locale.KOREA, "진입지점: %.6f, %.6f · %s   |   진입방향: %.0f° %s",
                    al.entryLatitude, al.entryLongitude, LiveMapModels.floorLabel(al.floor), al.headingDeg,
                    CoordinateTransform.headingToKoreanLabel((float) al.headingDeg));
        String server = String.format(Locale.KOREA,
                "서버: %s\n작전 #%d %s\n세션: %s · 경로 %d점 · 지도 마커 %d개 (필터 숨김 %d · 다른 층/세션 %d · 위치 없음 %d)",
                MissionWebSocketClient.getBaseUrl(), missionId, missionTitle,
                current.session != null ? "#" + current.session.liveSessionId : "-",
                current.snapshot.trajectory.size(), current.placedMarkers, current.filteredMarkers,
                current.otherLayer, current.noPosition);
        requireContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putString("sum_building", building).putString("sum_entry", entry).putString("sum_server", server).apply();
    }

    private void openBuildingSetup() {
        if (missionId < 0) { toast("아직 서버 작전을 받지 못했습니다"); return; }
        setupLauncher.launch(SiteSetupActivity.buildingIntent(requireContext(), missionId,
                liveState != null ? liveState.building : null));
    }

    private void openEntrySetup() {
        if (missionId < 0 || liveState == null) { toast("아직 서버 작전을 받지 못했습니다"); return; }
        if (liveState.building == null || liveState.building.outline == null || liveState.building.outline.size() < 3) {
            toast("먼저 건물 외곽선을 저장하세요");
            openBuildingSetup();
            return;
        }
        LiveMapModels.LiveSession s = current != null ? current.session : null;
        if (s == null) { toast("실시간 세션이 아직 없습니다. 대원 카메라 송신이 시작된 뒤 찍어 주세요."); return; }
        LiveMapModels.Geo hint = null;
        if (liveState.trajectory != null) {
            for (int i = liveState.trajectory.size() - 1; i >= 0; i--) {
                LiveMapModels.LivePoint p = liveState.trajectory.get(i);
                if (p.liveSessionId == s.liveSessionId && p.geo != null) { hint = p.geo; break; }
            }
        }
        boolean realign = s.needsAlignment && s.alignments != null && !s.alignments.isEmpty();
        setupLauncher.launch(SiteSetupActivity.entryIntent(requireContext(), missionId, liveState.building,
                s.liveSessionId, s.currentFloor, hint, realign));
    }

    private void showMissionPicker() {
        api.getActiveMissions(bearer()).enqueue(new Callback<List<ApiModels.MissionDto>>() {
            @Override
            public void onResponse(@NonNull Call<List<ApiModels.MissionDto>> call,
                                   @NonNull Response<List<ApiModels.MissionDto>> r) {
                List<ApiModels.MissionDto> ms = r.body();
                if (destroyed || getContext() == null) return;
                if (ms == null || ms.isEmpty()) { toast("진행 중인 작전이 없습니다"); return; }
                String[] labels = new String[ms.size()];
                int checked = -1;
                for (int i = 0; i < ms.size(); i++) {
                    labels[i] = "#" + ms.get(i).missionId + "  " + ms.get(i).title;
                    if (ms.get(i).missionId == missionId) checked = i;
                }
                new AlertDialog.Builder(requireContext())
                        .setTitle("작전 선택")
                        .setSingleChoiceItems(labels, checked, (d, which) -> {
                            selectMission(ms.get(which).missionId, ms.get(which).title);
                            d.dismiss();
                        })
                        .setNegativeButton("닫기", null)
                        .show();
            }

            @Override
            public void onFailure(@NonNull Call<List<ApiModels.MissionDto>> call, @NonNull Throwable t) {
                toast("서버 연결 실패");
            }
        });
    }

    private void showFloorPicker() {
        if (current == null || getContext() == null) return;
        TreeSet<Integer> floors = new TreeSet<>(current.floorsWithData);
        if (liveState != null && liveState.building != null && liveState.building.floors != null) {
            floors.addAll(liveState.building.floors);
        }
        if (current.floor != null) floors.add(current.floor);
        if (floors.isEmpty()) return;
        List<Integer> list = new ArrayList<>(floors);
        String[] labels = new String[list.size()];
        int checked = -1;
        for (int i = 0; i < list.size(); i++) {
            int f = list.get(i);
            boolean worker = current.session != null && current.session.currentFloor == f;
            labels[i] = LiveMapModels.floorLabel(f) + (worker ? "  (대원 현재 층)" : "")
                    + (current.floorsWithData.contains(f) ? "" : "  · 자료 없음");
            if (current.floor != null && current.floor == f) checked = i;
        }
        new AlertDialog.Builder(requireContext())
                .setTitle("볼 층")
                .setSingleChoiceItems(labels, checked, (d, which) -> {
                    viewFloor = list.get(which);
                    rebuild();
                    d.dismiss();
                })
                .setNeutralButton("대원 층 따라가기", (d, w) -> { viewFloor = null; rebuild(); })
                .setNegativeButton("닫기", null)
                .show();
    }

    // ------------------------------------------------------------------ 기타

    private SharedPreferences prefs() {
        return requireContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    private String bearer() { return "Bearer " + MissionWebSocketClient.getJwtToken(); }

    private void toast(String s) {
        if (getContext() != null) Toast.makeText(getContext(), s, Toast.LENGTH_SHORT).show();
    }

    @Override
    public void onStart() {
        super.onStart();
        if (settings != null) settings.addListener(settingsChangedListener);
    }

    @Override
    public void onResume() {
        super.onResume();
        if (settings != null) settings.loadFromPrefs();
        rebuild();
    }

    @Override
    public void onStop() {
        super.onStop();
        if (settings != null) settings.removeListener(settingsChangedListener);
    }

    @Override
    public void onDestroyView() {
        super.onDestroyView();
        destroyed = true;
        main.removeCallbacksAndMessages(null);
        refreshQueued = false;
        pendingRadarFocus = null;
        refetchAfter = false;
        fetching = false;
        closeSocket();
    }
}
