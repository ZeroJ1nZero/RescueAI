package com.example.rescueai;

import android.app.AlertDialog;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.SeekBar;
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
 * - 로컬 SQLite DB(RescueMapRepository)에서 서버와 동일한 형식의 모의/실측 데이터를 읽어 공간지도 렌더링
 * - 현장지휘관 건물 설정 다이얼로그 및 지도 상 실시간 진입지점·진입방향 지정 모드 제공
 * - MapSettingsState 변경 시 지도·마커 목록·상세 카드 즉시 반영
 */
public class MapFragment extends Fragment {

    private SpatialMapCanvasView mapCanvasView;
    private TextView tvBuildingSubtitle;
    private TextView tvLiveStatus;

    private FrameLayout badgeCardContainer;
    private TextView tvCardBadge;
    private TextView tvCardTitle;
    private TextView tvCardLocation;
    private TextView tvCardRiskTime;
    private TextView tvCardSummary;
    private ImageView ivCardSnapshot;

    private LinearLayout gemmaMarkerList;
    private View scrollMarkerList;
    private View cardBottomDetail;

    // 현장지휘관 진입지점 · 방향 설정 UI
    private Button btnBuildingConfig;
    private Button btnEntryConfig;
    private Button btnSessionPicker;
    private LinearLayout panelEntrySetup;
    private TextView tvEntryCoords;
    private TextView tvHeadingValue;
    private SeekBar seekEntryHeading;
    private LinearLayout layoutDoorPresets;

    private RescueMapRepository mapRepository;
    private MapSettingsState settings;
    private SpatialMapModels.SpatialMapSnapshot currentSnapshot;
    private final List<GemmaAssessment> visibleAssessments = new ArrayList<>();
    private SpatialNode lastDisplayedNode;

    private final MissionWebSocketClient wsClient = new MissionWebSocketClient();
    private final int currentMissionId = 1;
    private boolean isUpdatingSeekBar = false;

    private final MapSettingsState.OnSettingsChangedListener settingsChangedListener = state -> {
        if (mapCanvasView != null) {
            mapCanvasView.setSettingsState(state);
        }
        rebuildMarkerChips();
        if (lastDisplayedNode != null) {
            updateBottomDetailCard(lastDisplayedNode);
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

        if (getActivity() instanceof MainActivity) {
            MainActivity activity = (MainActivity) getActivity();
            settings = activity.getSettingsState();
            mapRepository = activity.getMapRepository();
        } else {
            settings = new MapSettingsState();
            settings.attachContext(requireContext());
            mapRepository = new RescueMapRepository(requireContext());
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
        ivCardSnapshot = view.findViewById(R.id.iv_card_snapshot);

        gemmaMarkerList = view.findViewById(R.id.gemma_marker_list);
        scrollMarkerList = view.findViewById(R.id.scroll_marker_list);
        cardBottomDetail = view.findViewById(R.id.card_bottom_detail);

        btnBuildingConfig = view.findViewById(R.id.btn_building_config);
        btnEntryConfig = view.findViewById(R.id.btn_entry_config);
        btnSessionPicker = view.findViewById(R.id.btn_session_picker);
        panelEntrySetup = view.findViewById(R.id.panel_entry_setup);
        tvEntryCoords = view.findViewById(R.id.tv_entry_coords);
        tvHeadingValue = view.findViewById(R.id.tv_heading_value);
        seekEntryHeading = view.findViewById(R.id.seek_entry_heading);
        layoutDoorPresets = view.findViewById(R.id.layout_door_presets);

        ImageButton btnZoomIn = view.findViewById(R.id.btn_zoom_in);
        ImageButton btnZoomOut = view.findViewById(R.id.btn_zoom_out);
        ImageButton btnMyLocation = view.findViewById(R.id.btn_my_location);
        ImageButton btnLayerToggle = view.findViewById(R.id.btn_layer_toggle);

        mapCanvasView.setSettingsState(settings);
        mapCanvasView.setOnNodeSelectedListener(this::updateBottomDetailCard);
        mapCanvasView.setOnEntryPreviewChangedListener((eastM, northM, headingDeg) ->
                updateEntrySetupLabels(eastM, northM, headingDeg));

        btnZoomIn.setOnClickListener(v -> mapCanvasView.zoomIn());
        btnZoomOut.setOnClickListener(v -> mapCanvasView.zoomOut());
        btnMyLocation.setOnClickListener(v -> {
            mapCanvasView.resetCameraCenter();
            Toast.makeText(getContext(), "공간지도 중심 및 배율 초기화됨", Toast.LENGTH_SHORT).show();
        });
        btnLayerToggle.setOnClickListener(v -> {
            if (getActivity() instanceof MainActivity) {
                ((MainActivity) getActivity()).switchTab(2);
            }
        });

        setupCommanderControls(view);
        reloadMapFromDatabase();

        if (getActivity() instanceof MainActivity
                && ((MainActivity) getActivity()).consumePendingOpenEntrySetup()) {
            enterEntryPlacementMode();
        }

        fetchInitialMapState();
        connectRealtimeStream();
    }

    private void setupCommanderControls(View view) {
        btnBuildingConfig.setOnClickListener(v ->
                BuildingSetupDialog.show(requireContext(), mapRepository, openEntryMode -> {
                    reloadMapFromDatabase();
                    if (openEntryMode) {
                        enterEntryPlacementMode();
                    }
                })
        );

        btnEntryConfig.setOnClickListener(v -> {
            if (mapCanvasView.isEntryPlacementMode()) {
                exitEntryPlacementMode(false);
            } else {
                enterEntryPlacementMode();
            }
        });

        btnSessionPicker.setOnClickListener(v -> showSessionPickerDialog());

        View.OnClickListener openSnapshotListener = v -> {
            if (lastDisplayedNode != null && lastDisplayedNode.getSnapshotFile() != null) {
                SnapshotPreviewDialog.show(requireContext(), lastDisplayedNode);
            }
        };
        cardBottomDetail.setOnClickListener(openSnapshotListener);
        ivCardSnapshot.setOnClickListener(openSnapshotListener);

        seekEntryHeading.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                if (!fromUser || isUpdatingSeekBar) return;
                mapCanvasView.setEntryPreview(
                        mapCanvasView.getEntryEastM(),
                        mapCanvasView.getEntryNorthM(),
                        progress);
                updateEntrySetupLabels(
                        mapCanvasView.getEntryEastM(),
                        mapCanvasView.getEntryNorthM(),
                        progress);
            }

            @Override
            public void onStartTrackingTouch(SeekBar seekBar) {}

            @Override
            public void onStopTrackingTouch(SeekBar seekBar) {}
        });

        View.OnClickListener dirClick = v -> {
            float deg = 0f;
            int id = v.getId();
            if (id == R.id.btn_dir_east) deg = 90f;
            else if (id == R.id.btn_dir_south) deg = 180f;
            else if (id == R.id.btn_dir_west) deg = 270f;
            applyHeadingPreview(deg);
        };
        view.findViewById(R.id.btn_dir_north).setOnClickListener(dirClick);
        view.findViewById(R.id.btn_dir_east).setOnClickListener(dirClick);
        view.findViewById(R.id.btn_dir_south).setOnClickListener(dirClick);
        view.findViewById(R.id.btn_dir_west).setOnClickListener(dirClick);

        view.findViewById(R.id.btn_cancel_entry).setOnClickListener(v -> exitEntryPlacementMode(false));
        view.findViewById(R.id.btn_save_entry).setOnClickListener(v -> saveEntryAlignmentAndExit());
    }

    private void applyHeadingPreview(float headingDeg) {
        float normalized = CoordinateTransform.normalizeHeadingDeg(headingDeg);
        mapCanvasView.setEntryPreview(
                mapCanvasView.getEntryEastM(),
                mapCanvasView.getEntryNorthM(),
                normalized);
        updateEntrySetupLabels(
                mapCanvasView.getEntryEastM(),
                mapCanvasView.getEntryNorthM(),
                normalized);
    }

    private void enterEntryPlacementMode() {
        mapCanvasView.setEntryPlacementMode(true);
        panelEntrySetup.setVisibility(View.VISIBLE);
        scrollMarkerList.setVisibility(View.GONE);
        cardBottomDetail.setVisibility(View.GONE);
        btnEntryConfig.setText("진입 설정 중...");

        populateDoorSnapButtons();
        updateEntrySetupLabels(
                mapCanvasView.getEntryEastM(),
                mapCanvasView.getEntryNorthM(),
                mapCanvasView.getEntryHeadingDeg());
    }

    private void exitEntryPlacementMode(boolean saved) {
        mapCanvasView.setEntryPlacementMode(false);
        panelEntrySetup.setVisibility(View.GONE);
        scrollMarkerList.setVisibility(View.VISIBLE);
        cardBottomDetail.setVisibility(View.VISIBLE);
        btnEntryConfig.setText("진입 · 방향");
        if (!saved) {
            // DB에 저장된 원래 정렬로 복원
            reloadMapFromDatabase();
        }
    }

    private void showSessionPickerDialog() {
        if (mapRepository == null || getContext() == null) return;
        List<SpatialMapModels.SessionMapRecord> sessions = mapRepository.getAllSessions();
        if (sessions.isEmpty()) {
            Toast.makeText(getContext(), "DB에 저장된 공간지도 세션이 없습니다.", Toast.LENGTH_SHORT).show();
            return;
        }
        int activeId = mapRepository.getActiveSessionMapId();
        String[] labels = new String[sessions.size()];
        int checkedIdx = 0;
        for (int i = 0; i < sessions.size(); i++) {
            SpatialMapModels.SessionMapRecord s = sessions.get(i);
            String title = (s.sourceName != null && !s.sourceName.isEmpty()) ? s.sourceName : s.sessionKey;
            labels[i] = String.format(Locale.KOREA, "%s (경로 %d점)", title, s.trajectoryCount);
            if (s.sessionMapId == activeId) {
                checkedIdx = i;
            }
        }
        new AlertDialog.Builder(requireContext())
                .setTitle("공간지도 세션 선택 (로컬 DB)")
                .setSingleChoiceItems(labels, checkedIdx, (dialog, which) -> {
                    SpatialMapModels.SessionMapRecord picked = sessions.get(which);
                    mapRepository.setActiveSessionMapId(picked.sessionMapId);
                    reloadMapFromDatabase();
                    dialog.dismiss();
                    Toast.makeText(getContext(),
                            "세션 전환: " + (picked.sourceName != null ? picked.sourceName : picked.sessionKey),
                            Toast.LENGTH_SHORT).show();
                })
                .setNeutralButton("스냅샷 지도 재생성", (d, w) -> {
                    mapRepository.buildAndActivateSnapshotSpatialMap(true);
                    reloadMapFromDatabase();
                    Toast.makeText(getContext(), "82장 스냅샷 기반 공간지도를 DB에 재생성했습니다.", Toast.LENGTH_SHORT).show();
                })
                .setNegativeButton("닫기", null)
                .show();
    }

    private void saveEntryAlignmentAndExit() {
        if (currentSnapshot == null || mapRepository == null) return;
        SpatialMapModels.SessionAlignmentRecord alignment = currentSnapshot.alignment != null
                ? currentSnapshot.alignment
                : new SpatialMapModels.SessionAlignmentRecord();
        alignment.sessionMapId = currentSnapshot.session != null
                ? currentSnapshot.session.sessionMapId
                : mapRepository.getActiveSessionMapId();
        alignment.buildingId = currentSnapshot.building != null ? currentSnapshot.building.buildingId : 1;
        alignment.floor = currentSnapshot.floorPlan != null ? currentSnapshot.floorPlan.floor : 1;
        alignment.offsetEastM = mapCanvasView.getEntryEastM();
        alignment.offsetNorthM = mapCanvasView.getEntryNorthM();
        alignment.entryHeadingDeg = mapCanvasView.getEntryHeadingDeg();
        alignment.status = "confirmed";
        alignment.outlineSource = "commander_manual";
        alignment.note = String.format(Locale.KOREA,
                "지휘관 지정 진입 (%.1fm, %.1fm) · %.0f° %s",
                alignment.offsetEastM, alignment.offsetNorthM, alignment.entryHeadingDeg,
                CoordinateTransform.headingToKoreanLabel(alignment.entryHeadingDeg));

        mapRepository.saveAlignment(alignment);
        exitEntryPlacementMode(true);
        reloadMapFromDatabase();
        Toast.makeText(getContext(), "진입지점과 방향이 DB에 저장되어 공간지도에 반영되었습니다.", Toast.LENGTH_SHORT).show();
    }

    private void populateDoorSnapButtons() {
        if (getContext() == null) return;
        layoutDoorPresets.removeAllViews();
        List<SpatialMapModels.DoorMarker> doors = mapCanvasView.getDoorMarkersForCurrentBuilding();
        for (SpatialMapModels.DoorMarker door : doors) {
            TextView chip = new TextView(requireContext());
            chip.setText("출입구: " + door.label);
            chip.setTextSize(11f);
            chip.setTextColor(Color.parseColor("#7DD3FC"));
            chip.setPadding(22, 12, 22, 12);
            chip.setBackgroundResource(R.drawable.bg_card_surface);

            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            lp.setMargins(0, 0, 10, 0);
            chip.setLayoutParams(lp);

            chip.setOnClickListener(v -> {
                float eastM = mapCanvasView.getWidthMeter() * door.entryEastRatio;
                float northM = mapCanvasView.getHeightMeter() * door.entryNorthRatio;
                mapCanvasView.setEntryPreview(eastM, northM, door.defaultHeadingDeg);
                updateEntrySetupLabels(eastM, northM, door.defaultHeadingDeg);
            });
            layoutDoorPresets.addView(chip);
        }
    }

    private void updateEntrySetupLabels(float eastM, float northM, float headingDeg) {
        float normDeg = CoordinateTransform.normalizeHeadingDeg(headingDeg);
        tvEntryCoords.setText(String.format(Locale.KOREA,
                "진입지점: X %.1fm, Y %.1fm   |   방향: %.0f° %s",
                eastM, northM, normDeg, CoordinateTransform.headingToKoreanLabel(normDeg)));
        tvHeadingValue.setText(String.format(Locale.KOREA, "%.0f°", normDeg));

        isUpdatingSeekBar = true;
        seekEntryHeading.setProgress(Math.round(normDeg) % 360);
        isUpdatingSeekBar = false;
    }

    /**
     * 로컬 SQLite DB에서 활성 공간지도 스냅샷을 읽어 캔버스·헤더·마커칩·상세카드를 모두 갱신한다.
     */
    private void reloadMapFromDatabase() {
        if (mapRepository == null || mapCanvasView == null) return;

        currentSnapshot = mapRepository.loadActiveSpatialMapSnapshot();
        mapCanvasView.setSettingsState(settings);
        mapCanvasView.setSpatialMapSnapshot(currentSnapshot);

        if (currentSnapshot.building != null && currentSnapshot.floorPlan != null && currentSnapshot.alignment != null) {
            tvBuildingSubtitle.setText(String.format(Locale.KOREA,
                    "%s · %dF | 진입 (%.1f, %.1f) · %.0f° %s",
                    currentSnapshot.building.name,
                    currentSnapshot.floorPlan.floor,
                    currentSnapshot.alignment.offsetEastM,
                    currentSnapshot.alignment.offsetNorthM,
                    currentSnapshot.alignment.entryHeadingDeg,
                    CoordinateTransform.headingToKoreanLabel(currentSnapshot.alignment.entryHeadingDeg)));
        }

        rebuildMarkerChips();

        SpatialNode selected = mapCanvasView.getSelectedNode();
        if (selected != null && settings.shouldRenderNode(selected.getType(), selected.getRiskLevel())) {
            updateBottomDetailCard(selected);
        } else {
            SpatialNode firstVisible = findFirstVisibleNode();
            if (firstVisible != null) {
                updateBottomDetailCard(firstVisible);
            } else {
                tvCardTitle.setText("표시 중인 마커 없음");
                tvCardLocation.setText("설정에서 표시할 레이어를 켜주세요.");
                tvCardRiskTime.setText("현재 모든 마커 레이어가 비활성화되었습니다.");
                tvCardSummary.setText("");
            }
        }
    }

    private SpatialNode findFirstVisibleNode() {
        for (SpatialNode node : mapCanvasView.getNodes()) {
            if (settings.shouldRenderNode(node.getType(), node.getRiskLevel())) {
                return node;
            }
        }
        return null;
    }

    private void rebuildMarkerChips() {
        if (getContext() == null || gemmaMarkerList == null || currentSnapshot == null) return;

        visibleAssessments.clear();
        gemmaMarkerList.removeAllViews();

        int visibleCount = 0;
        for (GemmaAssessment item : currentSnapshot.assessments) {
            if (item == null || !settings.shouldRenderPoiType(item.poiType)) {
                continue;
            }
            visibleAssessments.add(item);
            visibleCount++;

            TextView chip = new TextView(requireContext());
            String shortType = "PERSON_RESCUE".equals(item.poiType) ? "구조"
                    : "FIRE_HOTSPOT".equals(item.poiType) ? "화점"
                    : "OBSTACLE_HAZARD".equals(item.poiType) ? "장애물" : "탐지";

            chip.setText(String.format(Locale.KOREA, "%s #%d", shortType, item.assessmentId));
            chip.setTextSize(11f);
            chip.setTextColor(Color.WHITE);
            chip.setPadding(22, 12, 22, 12);
            chip.setBackgroundResource(R.drawable.bg_card_surface);

            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            params.setMargins(4, 2, 6, 2);
            chip.setLayoutParams(params);

            chip.setOnClickListener(v -> {
                if (!mapCanvasView.selectNodeByAssessmentId(item.assessmentId)) {
                    showGemmaDetail(item);
                }
            });
            gemmaMarkerList.addView(chip);
        }

        if (tvLiveStatus != null) {
            tvLiveStatus.setText(String.format(Locale.KOREA, "● DB %d건", visibleCount));
        }
    }

    private void updateBottomDetailCard(SpatialNode node) {
        if (node == null) return;
        lastDisplayedNode = node;

        // 배지 색상 및 문자 동기화
        if (node.getType() == SpatialNode.NodeType.RESCUE_TARGET) {
            badgeCardContainer.setBackgroundColor(requireContext().getColor(R.color.rescue_red));
            tvCardBadge.setText("R");
        } else if (node.getType() == SpatialNode.NodeType.HIGH_TEMP_ZONE) {
            badgeCardContainer.setBackgroundColor(requireContext().getColor(R.color.fire_orange));
            tvCardBadge.setText("H");
        } else if (node.getType() == SpatialNode.NodeType.OBSTACLE_WARN) {
            badgeCardContainer.setBackgroundColor(requireContext().getColor(R.color.warning_yellow));
            tvCardBadge.setText("O");
        } else {
            badgeCardContainer.setBackgroundColor(requireContext().getColor(R.color.camera_cyan));
            tvCardBadge.setText("C");
        }

        if (settings.isShowObjectId()) {
            tvCardTitle.setText(String.format(Locale.KOREA, "%s · %s", node.getId(), node.getTitle()));
        } else {
            tvCardTitle.setText(node.getTitle());
        }

        StringBuilder loc = new StringBuilder();
        loc.append(String.format(Locale.KOREA, "건물 좌표 X %.1fm / Y %.1fm",
                node.getPosXMeter(), node.getPosYMeter()));
        if (settings.isShowDistance() && node.getType() != SpatialNode.NodeType.CAMERA_POS) {
            loc.append(String.format(Locale.KOREA, "   거리 %.1fm", node.getCameraDistM()));
        }
        if (node.getType() == SpatialNode.NodeType.HIGH_TEMP_ZONE && node.getTemperatureC() > 0f) {
            loc.append(String.format(Locale.KOREA, "   온도 %.1f°C", node.getTemperatureC()));
        }
        tvCardLocation.setText(loc.toString());

        StringBuilder riskLine = new StringBuilder();
        riskLine.append("위험도 ").append(node.getRiskLevel().getLabel());
        if (settings.isShowObservedTime() && node.getObservedTime() != null && !node.getObservedTime().isEmpty()) {
            riskLine.append("   관측 시각 ").append(node.getObservedTime());
        }
        tvCardRiskTime.setText(riskLine.toString());

        StringBuilder summary = new StringBuilder();
        if (!node.getSummary().isEmpty()) {
            summary.append(node.getSummary());
        }
        if (!node.getActionRecommendation().isEmpty()) {
            if (summary.length() > 0) summary.append(" | ");
            summary.append("권고: ").append(node.getActionRecommendation());
        }
        if (summary.length() == 0 && node.getSnapshotFile() != null) {
            summary.append("스냅샷 터치 시 탐지 이미지 크게 보기");
        }
        tvCardSummary.setText(summary.toString());

        if (ivCardSnapshot != null) {
            if (node.getSnapshotFile() != null && !node.getSnapshotFile().isEmpty()) {
                Bitmap thumb = SnapshotPreviewDialog.loadAnnotatedSnapshot(
                        requireContext(),
                        node.getSnapshotFile(),
                        node.getImageWidth(),
                        node.getImageHeight(),
                        node.getDetectedObjects());
                if (thumb != null) {
                    ivCardSnapshot.setImageBitmap(thumb);
                    ivCardSnapshot.setVisibility(View.VISIBLE);
                } else {
                    ivCardSnapshot.setVisibility(View.GONE);
                }
            } else {
                ivCardSnapshot.setVisibility(View.GONE);
            }
        }
    }

    private void showGemmaDetail(GemmaAssessment item) {
        tvCardTitle.setText(item.title != null ? item.title : item.poiType);
        if (item.coord != null) {
            tvCardLocation.setText(String.format(Locale.KOREA,
                    "원본 좌표 X %.1f / Y %.1f (%s)",
                    item.coord.x, item.coord.y,
                    item.coord.unit != null ? item.coord.unit : "m"));
        } else {
            tvCardLocation.setText("좌표 정보 없음");
        }
        tvCardRiskTime.setText(String.format(Locale.KOREA,
                "위험도 %s | 프레임 #%d", item.hazardLevel, item.frameId));
        tvCardSummary.setText(item.situationSummary != null ? item.situationSummary : "");
    }

    private void fetchInitialMapState() {
        RescueApiService api = MissionWebSocketClient.createApiService();
        String bearer = "Bearer " + MissionWebSocketClient.getJwtToken();

        api.getMapState(bearer, currentMissionId).enqueue(new Callback<ApiModels.MapStateResponse>() {
            @Override
            public void onResponse(@NonNull Call<ApiModels.MapStateResponse> call,
                                   @NonNull Response<ApiModels.MapStateResponse> response) {
                if (response.isSuccessful() && response.body() != null && mapCanvasView != null) {
                    mapCanvasView.invalidate();
                }
            }

            @Override
            public void onFailure(@NonNull Call<ApiModels.MapStateResponse> call, @NonNull Throwable t) {
                // 오프라인/로컬 환경에서는 로컬 SQLite DB 모의/세션 데이터 유지
            }
        });
    }

    private void connectRealtimeStream() {
        wsClient.connect(currentMissionId, MissionWebSocketClient.getJwtToken(),
                new MissionWebSocketClient.RealtimeEventListener() {
                    @Override
                    public void onLocationUpdate(float x, float y, float z, int frameId, float yaw) {
                        if (mapCanvasView != null) {
                            mapCanvasView.invalidate();
                        }
                    }

                    @Override
                    public void onAiMarkerAlert(String markerId, String poiType, String hazardLevel,
                                                String description, float x, float y, float distanceM, float tempC) {
                        if (mapRepository == null || currentSnapshot == null) return;
                        GemmaAssessment incoming = new GemmaAssessment();
                        incoming.assessmentId = (int) (System.currentTimeMillis() % 100000);
                        incoming.sessionKey = currentSnapshot.session != null
                                ? currentSnapshot.session.sessionKey : "20261215T000500-mock01";
                        incoming.timestamp = System.currentTimeMillis();
                        incoming.deviceId = "EDGE-CAM-01";
                        incoming.hazardLevel = hazardLevel;
                        incoming.poiType = poiType;
                        incoming.humanDetected = "PERSON_RESCUE".equals(poiType);
                        incoming.title = markerId + " · " + description;
                        incoming.situationSummary = description;
                        incoming.coord = new GemmaAssessment.Coord();
                        incoming.coord.x = x;
                        incoming.coord.y = y;
                        incoming.coord.z = 0f;
                        incoming.coord.unit = "m (map_local)";
                        mapRepository.upsertAssessment(incoming);
                        reloadMapFromDatabase();
                    }

                    @Override
                    public void onConnectionStateChanged(boolean isConnected) {
                        if (tvLiveStatus != null && isConnected) {
                            tvLiveStatus.setText("● LIVE + DB");
                        }
                    }
                });
    }

    @Override
    public void onStart() {
        super.onStart();
        if (settings != null) {
            settings.addListener(settingsChangedListener);
        }
    }

    @Override
    public void onResume() {
        super.onResume();
        if (settings != null) {
            settings.loadFromPrefs();
        }
        reloadMapFromDatabase();
    }

    @Override
    public void onStop() {
        super.onStop();
        if (settings != null) {
            settings.removeListener(settingsChangedListener);
        }
    }

    @Override
    public void onDestroyView() {
        super.onDestroyView();
        wsClient.disconnect();
    }
}
