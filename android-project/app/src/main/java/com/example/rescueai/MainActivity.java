package com.example.rescueai;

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
}