package com.example.rescueai;

import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.ImageButton;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.widget.SwitchCompat;
import androidx.fragment.app.Fragment;

import java.util.Locale;

/**
 * [관제 계층 - Layer 03] 설정 프래그먼트
 * - 현장지휘관 건물 · 진입지점 · 방향 설정 진입점 및 요약 표시
 * - 지도 레이어 / 표시 옵션 on/off 즉시 저장 및 공간지도 반영
 * - 로컬 SQLite DB 모의 데이터 초기화 및 Gemma 세션 전환
 */
public class SettingsFragment extends Fragment {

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

    private TextView tvBuildingSummary;
    private TextView tvEntrySummary;
    private TextView tvDbStats;

    private MapSettingsState settings;
    private RescueMapRepository mapRepository;
    private boolean isSyncingUi = false;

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
            MainActivity activity = (MainActivity) getActivity();
            settings = activity.getSettingsState();
            mapRepository = activity.getMapRepository();
        } else {
            settings = new MapSettingsState();
            settings.attachContext(requireContext());
            mapRepository = new RescueMapRepository(requireContext());
        }

        ImageButton btnBack = view.findViewById(R.id.btn_settings_back);
        btnBack.setOnClickListener(v -> {
            if (getActivity() instanceof MainActivity) {
                ((MainActivity) getActivity()).switchTab(0);
            }
        });

        tvBuildingSummary = view.findViewById(R.id.tv_settings_building_summary);
        tvEntrySummary = view.findViewById(R.id.tv_settings_entry_summary);
        tvDbStats = view.findViewById(R.id.tv_db_stats);

        Button btnOpenBuildingSetup = view.findViewById(R.id.btn_open_building_setup);
        Button btnOpenEntrySetup = view.findViewById(R.id.btn_open_entry_setup);
        btnOpenBuildingSetup.setOnClickListener(v ->
                BuildingSetupDialog.show(requireContext(), mapRepository, openEntryMode -> {
                    refreshCommanderSummary();
                    if (openEntryMode && getActivity() instanceof MainActivity) {
                        ((MainActivity) getActivity()).openMapEntrySetup();
                    }
                })
        );
        btnOpenEntrySetup.setOnClickListener(v -> {
            if (getActivity() instanceof MainActivity) {
                ((MainActivity) getActivity()).openMapEntrySetup();
            }
        });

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

        swRescueTarget.setOnCheckedChangeListener((b, checked) -> {
            if (!isSyncingUi) settings.setShowRescueTarget(checked);
        });
        swHighTemp.setOnCheckedChangeListener((b, checked) -> {
            if (!isSyncingUi) settings.setShowHighTempZone(checked);
        });
        swObstacle.setOnCheckedChangeListener((b, checked) -> {
            if (!isSyncingUi) settings.setShowObstacleWarn(checked);
        });
        swSafeRoute.setOnCheckedChangeListener((b, checked) -> {
            if (!isSyncingUi) settings.setShowSafeRoute(checked);
        });
        swCameraPos.setOnCheckedChangeListener((b, checked) -> {
            if (!isSyncingUi) settings.setShowCameraPos(checked);
        });
        swDoorExit.setOnCheckedChangeListener((b, checked) -> {
            if (!isSyncingUi) settings.setShowDoorExit(checked);
        });

        swObjectId.setOnCheckedChangeListener((b, checked) -> {
            if (!isSyncingUi) settings.setShowObjectId(checked);
        });
        swDistance.setOnCheckedChangeListener((b, checked) -> {
            if (!isSyncingUi) settings.setShowDistance(checked);
        });
        swMovementRoute.setOnCheckedChangeListener((b, checked) -> {
            if (!isSyncingUi) settings.setShowMovementRoute(checked);
        });
        swObservedTime.setOnCheckedChangeListener((b, checked) -> {
            if (!isSyncingUi) settings.setShowObservedTime(checked);
        });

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

        Button btnResetMockDb = view.findViewById(R.id.btn_reset_mock_db);
        Button btnImportGemma = view.findViewById(R.id.btn_import_gemma_session);

        btnResetMockDb.setOnClickListener(v -> {
            mapRepository.resetToMockDatabase();
            refreshCommanderSummary();
            Toast.makeText(getContext(), "모의 공간지도 데이터를 SQLite DB에 다시 저장했습니다.", Toast.LENGTH_SHORT).show();
        });

        btnImportGemma.setOnClickListener(v -> {
            int importedId = mapRepository.buildAndActivateSnapshotSpatialMap(true);
            refreshCommanderSummary();
            if (importedId > 0) {
                Toast.makeText(getContext(), "82장 스냅샷 기반 공간지도를 DB에 생성하고 활성화했습니다.", Toast.LENGTH_SHORT).show();
            } else {
                Toast.makeText(getContext(), "스냅샷 공간지도 생성에 실패했습니다.", Toast.LENGTH_SHORT).show();
            }
        });

        refreshCommanderSummary();
    }

    @Override
    public void onResume() {
        super.onResume();
        syncUiFromState();
        refreshCommanderSummary();
    }

    private void refreshCommanderSummary() {
        if (mapRepository == null) return;
        SpatialMapModels.SpatialMapSnapshot snapshot = mapRepository.loadActiveSpatialMapSnapshot();
        if (snapshot.building != null && snapshot.floorPlan != null) {
            tvBuildingSummary.setText(String.format(Locale.KOREA,
                    "건물: %s · %dF (%.1fm × %.1fm)",
                    snapshot.building.name,
                    snapshot.floorPlan.floor,
                    snapshot.floorPlan.widthMeter,
                    snapshot.floorPlan.heightMeter));
        }
        if (snapshot.alignment != null) {
            tvEntrySummary.setText(String.format(Locale.KOREA,
                    "진입지점: X %.1fm / Y %.1fm   |   진입방향: %.0f° %s",
                    snapshot.alignment.offsetEastM,
                    snapshot.alignment.offsetNorthM,
                    snapshot.alignment.entryHeadingDeg,
                    CoordinateTransform.headingToKoreanLabel(snapshot.alignment.entryHeadingDeg)));
        }
        String sessionKey = snapshot.session != null ? snapshot.session.sessionKey : "-";
        tvDbStats.setText(String.format(Locale.KOREA,
                "세션: %s\nDB 저장 현황: 경로 %d점 · 레이더 %d점 · AI 탐지 %d건",
                sessionKey,
                snapshot.trajectory.size(),
                snapshot.radarPoints.size(),
                snapshot.assessments.size()));
    }

    private void syncUiFromState() {
        if (swRescueTarget == null || settings == null) return;
        isSyncingUi = true;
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
        isSyncingUi = false;
    }
}
