package com.example.rescueai;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.RadioGroup;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.widget.SwitchCompat;
import androidx.fragment.app.Fragment;


/**
 * [관제 계층 - Layer 03] 설정 프래그먼트
 * - 현장지휘관 건물 · 진입지점 · 방향 설정 진입점(서버 SiteSetupActivity) 및 요약 표시
 * - 지도 레이어 / 필터 / 표시 옵션 13개 항목 즉시 저장 및 공간지도 반영
 * - 서버 주소 설정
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

    private RadioGroup rgRisk;
    private RadioGroup rgType;
    private RadioGroup rgTime;

    private MapSettingsState settings;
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
        } else {
            settings = new MapSettingsState();
            settings.attachContext(requireContext());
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
        btnOpenBuildingSetup.setOnClickListener(v -> {
            if (getActivity() instanceof MainActivity) {
                ((MainActivity) getActivity()).openMapSetup(MainActivity.SETUP_BUILDING);
            }
        });
        btnOpenEntrySetup.setOnClickListener(v -> {
            if (getActivity() instanceof MainActivity) {
                ((MainActivity) getActivity()).openMapSetup(MainActivity.SETUP_ENTRY);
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

        rgRisk = view.findViewById(R.id.rg_risk);
        rgType = view.findViewById(R.id.rg_type);
        rgTime = view.findViewById(R.id.rg_time);

        syncUiFromState();

        rgRisk.setOnCheckedChangeListener((g, id) -> {
            if (isSyncingUi) return;
            settings.setRiskFilter(id == R.id.rb_risk_critical ? MapSettingsState.RISK_CRITICAL
                    : id == R.id.rb_risk_warning ? MapSettingsState.RISK_WARNING : MapSettingsState.RISK_ALL);
        });
        rgType.setOnCheckedChangeListener((g, id) -> {
            if (isSyncingUi) return;
            settings.setObjectTypeFilter(id == R.id.rb_type_person ? MapSettingsState.TYPE_PERSON
                    : id == R.id.rb_type_fire ? MapSettingsState.TYPE_FIRE
                    : id == R.id.rb_type_obstacle ? MapSettingsState.TYPE_OBSTACLE : MapSettingsState.TYPE_ALL);
        });
        rgTime.setOnCheckedChangeListener((g, id) -> {
            if (isSyncingUi) return;
            settings.setTimeFilter(id == R.id.rb_time_all ? MapSettingsState.TIME_ALL : MapSettingsState.TIME_LATEST);
        });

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

        EditText etServer = view.findViewById(R.id.et_server_url);
        etServer.setText(MissionWebSocketClient.getBaseUrl());
        view.findViewById(R.id.btn_server_apply).setOnClickListener(v -> {
            MissionWebSocketClient.saveBaseUrl(requireContext(), etServer.getText().toString());
            MissionWebSocketClient.setJwtToken("");  // 새 서버에 다시 로그인
            etServer.setText(MissionWebSocketClient.getBaseUrl());
            Toast.makeText(getContext(), "서버 주소를 저장했습니다. 지도 탭에서 다시 연결합니다.", Toast.LENGTH_SHORT).show();
        });

        refreshCommanderSummary();
    }

    @Override
    public void onResume() {
        super.onResume();
        syncUiFromState();
        refreshCommanderSummary();
    }

    /** 지도 탭이 서버에서 받은 내용을 저장해 둔 요약 (MapFragment.saveSummaryForSettings) */
    private void refreshCommanderSummary() {
        if (getContext() == null) return;
        SharedPreferences p = requireContext().getSharedPreferences("rescue_map_server", Context.MODE_PRIVATE);
        tvBuildingSummary.setText(p.getString("sum_building", "건물: 지도 탭에서 서버 자료를 받으면 표시됩니다"));
        tvEntrySummary.setText(p.getString("sum_entry", "진입지점: -"));
        tvDbStats.setText(p.getString("sum_server", "서버: " + MissionWebSocketClient.getBaseUrl()));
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

        String risk = settings.getRiskFilter();
        rgRisk.check(MapSettingsState.RISK_CRITICAL.equals(risk) ? R.id.rb_risk_critical
                : MapSettingsState.RISK_WARNING.equals(risk) ? R.id.rb_risk_warning : R.id.rb_risk_all);
        String type = settings.getObjectTypeFilter();
        rgType.check(MapSettingsState.TYPE_PERSON.equals(type) ? R.id.rb_type_person
                : MapSettingsState.TYPE_FIRE.equals(type) ? R.id.rb_type_fire
                : MapSettingsState.TYPE_OBSTACLE.equals(type) ? R.id.rb_type_obstacle : R.id.rb_type_all);
        rgTime.check(MapSettingsState.TIME_ALL.equals(settings.getTimeFilter()) ? R.id.rb_time_all : R.id.rb_time_latest);
        isSyncingUi = false;
    }
}
