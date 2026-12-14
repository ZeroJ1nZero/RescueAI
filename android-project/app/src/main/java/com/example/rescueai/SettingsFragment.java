package com.example.rescueai;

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
}