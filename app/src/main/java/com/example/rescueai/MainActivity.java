package com.example.rescueai;

import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.fragment.app.Fragment;
import androidx.fragment.app.FragmentTransaction;

/**
 * 메인 액티비티
 * - 하단 커스텀 탭 네비게이션 (지도 / 카메라 / 설정) 관리
 * - MapSettingsState(SharedPreferences 영구 저장) 및 RescueMapRepository(로컬 SQLite DB) 공유
 */
public class MainActivity extends AppCompatActivity {

    private final MapSettingsState settingsState = new MapSettingsState();
    private RescueMapRepository mapRepository;

    private MapFragment mapFragment;
    private CameraFragment cameraFragment;
    private SettingsFragment settingsFragment;

    private LinearLayout tabMap;
    private LinearLayout tabCamera;
    private LinearLayout tabSettings;

    private TextView tvTabMap;
    private TextView tvTabCamera;
    private TextView tvTabSettings;

    public static final String SETUP_BUILDING = "building";
    public static final String SETUP_ENTRY = "entry";
    private String pendingSetup = null;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        View rootView = findViewById(R.id.main_root_container);
        if (rootView != null) {
            ViewCompat.setOnApplyWindowInsetsListener(rootView, (v, windowInsets) -> {
                Insets bars = windowInsets.getInsets(WindowInsetsCompat.Type.systemBars());
                v.setPadding(bars.left, bars.top, bars.right, bars.bottom);
                return windowInsets;
            });
        }

        settingsState.attachContext(this);
        MissionWebSocketClient.loadBaseUrl(this);
        requestLocalNetworkIfNeeded();
        mapRepository = new RescueMapRepository(this);
        mapRepository.ensureSeeded();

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

    /** Android 17+: 같은 Wi-Fi의 서버(사설 IP)에 붙으려면 근거리 네트워크 권한이 필요 */
    private void requestLocalNetworkIfNeeded() {
        final String permission = "android.permission.ACCESS_LOCAL_NETWORK";
        if (Build.VERSION.SDK_INT >= 37 && checkSelfPermission(permission) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{permission}, 37);
        }
    }

    /**
     * 설정 화면에서 호출: 지도 탭으로 가서 현장 설정(SiteSetupActivity)을 연다.
     * 지도가 서버 자료(건물·세션)를 받은 뒤에 열어야 하므로 지도 쪽이 꺼내 간다.
     */
    public void openMapSetup(String which) {
        pendingSetup = which;
        switchTab(0);
    }

    /** 진입지점 설정 (이전 호출 이름 유지) */
    public void openMapEntrySetup() {
        openMapSetup(SETUP_ENTRY);
    }

    public String consumePendingSetup() {
        String v = pendingSetup;
        pendingSetup = null;
        return v;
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

    public RescueMapRepository getMapRepository() {
        return mapRepository;
    }
}
