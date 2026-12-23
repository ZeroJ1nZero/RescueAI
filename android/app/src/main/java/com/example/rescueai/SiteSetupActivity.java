package com.example.rescueai;

import android.Manifest;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.os.Bundle;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

import retrofit2.Call;
import retrofit2.Callback;
import retrofit2.Response;

/**
 * 현장 설정 (현장지휘관) — OpenStreetMap 위에서, 스크립트 없이 앱만으로.
 *
 * MODE_BUILDING  건물 외곽선·층수: 휴대폰 GPS로 현재 위치를 가운데 두고, 건물 모서리를 차례로 탭해 외곽선을 그린 뒤
 *                지상·지하 층수를 넣어 저장 → PUT /live/building
 * MODE_ENTRY     진입점·방향·층: 외곽선 위(가까우면 벽에 붙음)에 대원 위치를 탭, 화살표 끝을 끌어 바라보는 방향,
 *                층을 골라 저장 → POST /live/sessions/{sid}/alignment.
 *                위치 추정이 끊겨 새 submap이 생기면(정렬 필요) 같은 화면에서 무전으로 들은 위치를 다시 찍는다.
 */
public class SiteSetupActivity extends AppCompatActivity {

    public static final String EXTRA_MODE = "mode";
    public static final String MODE_BUILDING = "building";
    public static final String MODE_ENTRY = "entry";
    public static final String EXTRA_MISSION = "mission_id";
    public static final String EXTRA_BUILDING_JSON = "building_json";
    public static final String EXTRA_SESSION = "session_id";
    public static final String EXTRA_WORKER_FLOOR = "worker_floor";
    public static final String EXTRA_HINT = "hint";        // double[]{lat, lon} 마지막 대원 위치
    public static final String EXTRA_HINT_HEADING = "hint_heading";
    public static final String EXTRA_REALIGN = "realign";  // 새 submap 다시 찍기

    private static final int REQ_LOCATION = 41;
    private static final double EARTH_R = 6378137.0;

    private final Gson gson = new Gson();
    private RescueApiService api;
    private OsmMapView map;
    private TextView guide, headingText;
    private Button save;
    private String mode;
    private int missionId;

    // 건물
    private final List<double[]> outline = new ArrayList<>();
    private EditText name, above, below;
    private LocationManager locationManager;
    private boolean centeredOnMe;
    private double[] me;

    // 진입점
    private LiveMapModels.Building building;
    private int sessionId = -1;
    private double[] entry;
    private double heading = 0;
    private boolean headingSet;
    private Integer floor;
    private LinearLayout floorBar;

    private final LocationListener locationListener = new LocationListener() {
        @Override public void onLocationChanged(@NonNull Location l) { onLocation(l); }
        @Override public void onStatusChanged(String provider, int status, Bundle extras) { }
        @Override public void onProviderEnabled(@NonNull String provider) { }
        @Override public void onProviderDisabled(@NonNull String provider) { }
    };

    public static Intent buildingIntent(Context c, int missionId, @Nullable LiveMapModels.Building current) {
        Intent i = new Intent(c, SiteSetupActivity.class).putExtra(EXTRA_MODE, MODE_BUILDING).putExtra(EXTRA_MISSION, missionId);
        if (current != null) i.putExtra(EXTRA_BUILDING_JSON, new Gson().toJson(current));
        return i;
    }

    public static Intent entryIntent(Context c, int missionId, LiveMapModels.Building building, int sessionId,
                                     @Nullable Integer workerFloor, @Nullable LiveMapModels.Geo hint, boolean realign) {
        Intent i = new Intent(c, SiteSetupActivity.class).putExtra(EXTRA_MODE, MODE_ENTRY).putExtra(EXTRA_MISSION, missionId)
                .putExtra(EXTRA_BUILDING_JSON, new Gson().toJson(building)).putExtra(EXTRA_SESSION, sessionId)
                .putExtra(EXTRA_REALIGN, realign);
        if (workerFloor != null) i.putExtra(EXTRA_WORKER_FLOOR, (int) workerFloor);
        if (hint != null) {
            i.putExtra(EXTRA_HINT, new double[]{hint.lat, hint.lon});
            if (hint.headingDeg != null) i.putExtra(EXTRA_HINT_HEADING, (double) hint.headingDeg);
        }
        return i;
    }

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_site_setup);
        api = MissionWebSocketClient.createApiService();
        mode = getIntent().getStringExtra(EXTRA_MODE);
        missionId = getIntent().getIntExtra(EXTRA_MISSION, 1);
        map = findViewById(R.id.osm_map);
        guide = findViewById(R.id.tv_setup_guide);
        headingText = findViewById(R.id.tv_heading);
        save = findViewById(R.id.btn_save);
        findViewById(R.id.btn_back).setOnClickListener(v -> finish());
        ((ImageButton) findViewById(R.id.btn_map_zoom_in)).setOnClickListener(v -> map.zoomBy(1));
        ((ImageButton) findViewById(R.id.btn_map_zoom_out)).setOnClickListener(v -> map.zoomBy(-1));
        ((ImageButton) findViewById(R.id.btn_my_location)).setOnClickListener(v -> {
            if (me != null) map.setCenter(me[0], me[1], 18.0);
            else if (!outline.isEmpty() || building != null) map.fitOutline();
            else Toast.makeText(this, "아직 GPS 위치가 없습니다", Toast.LENGTH_SHORT).show();
        });
        String bj = getIntent().getStringExtra(EXTRA_BUILDING_JSON);
        if (bj != null) building = gson.fromJson(bj, LiveMapModels.Building.class);

        if (MODE_ENTRY.equals(mode)) setupEntry(); else setupBuilding();
        startLocation();
    }

    // ------------------------------------------------------------ (1) 건물 외곽선·층수

    private void setupBuilding() {
        ((TextView) findViewById(R.id.tv_setup_title)).setText("건물 외곽선 · 층수");
        findViewById(R.id.panel_building).setVisibility(View.VISIBLE);
        findViewById(R.id.panel_entry).setVisibility(View.GONE);
        name = findViewById(R.id.et_building_name);
        above = findViewById(R.id.et_floors_above);
        below = findViewById(R.id.et_floors_below);
        if (building != null && building.outline != null) {
            for (List<Double> c : building.outline) outline.add(new double[]{c.get(0), c.get(1)});
            if (building.name != null) name.setText(building.name);
            above.setText(String.valueOf(building.floorsAbove));
            below.setText(String.valueOf(building.floorsBelow));
            centeredOnMe = true;  // 기존 외곽선을 보여 주므로 GPS로 옮기지 않음
            map.post(() -> map.fitOutline());
        }
        findViewById(R.id.btn_undo).setOnClickListener(v -> {
            if (!outline.isEmpty()) outline.remove(outline.size() - 1);
            refreshOutline();
        });
        findViewById(R.id.btn_clear).setOnClickListener(v -> { outline.clear(); refreshOutline(); });
        map.setListener((lat, lon) -> {
            outline.add(new double[]{lat, lon});
            refreshOutline();
        });
        save.setText("건물 저장");
        save.setOnClickListener(v -> saveBuilding());
        refreshOutline();
    }

    private void refreshOutline() {
        map.setOutline(outline, outline.size() >= 3);
        int n = outline.size();
        guide.setText(n < 3
                ? String.format(Locale.KOREA, "지도에서 건물 모서리를 차례로 탭하세요 (%d/3 이상). 끌면 이동, 두 손가락으로 확대합니다.", n)
                : String.format(Locale.KOREA, "꼭짓점 %d개 · 둘레 %.0f m — 층수를 확인하고 저장하세요.", n, perimeter(outline)));
        save.setEnabled(n >= 3);
    }

    private void saveBuilding() {
        int a = parse(above, 1), b = parse(below, 0);
        if (a < 1 || a > 200 || b < 0 || b > 20) {
            Toast.makeText(this, "지상 1~200층, 지하 0~20층으로 넣어 주세요", Toast.LENGTH_LONG).show();
            return;
        }
        LiveMapModels.BuildingIn body = new LiveMapModels.BuildingIn();
        body.name = name.getText().toString().trim().isEmpty() ? null : name.getText().toString().trim();
        body.floorsAbove = a;
        body.floorsBelow = b;
        body.outline = new ArrayList<>();
        for (double[] p : outline) body.outline.add(Arrays.asList(p[0], p[1]));
        save.setEnabled(false);
        api.putBuilding(bearer(), missionId, body).enqueue(done("건물을 저장했습니다 (지상 " + a + "층 · 지하 " + b + "층)"));
    }

    // ------------------------------------------------------------ (2) 진입점·방향·층

    private void setupEntry() {
        boolean realign = getIntent().getBooleanExtra(EXTRA_REALIGN, false);
        ((TextView) findViewById(R.id.tv_setup_title)).setText(realign ? "대원 위치 다시 찍기" : "진입점 · 방향 · 층");
        findViewById(R.id.panel_building).setVisibility(View.GONE);
        findViewById(R.id.panel_entry).setVisibility(View.VISIBLE);
        sessionId = getIntent().getIntExtra(EXTRA_SESSION, -1);
        if (building == null || building.outline == null || building.outline.size() < 3) {
            Toast.makeText(this, "먼저 건물 외곽선을 저장하세요", Toast.LENGTH_LONG).show();
            finish();
            return;
        }
        for (List<Double> c : building.outline) outline.add(new double[]{c.get(0), c.get(1)});
        map.setOutline(outline, true);
        centeredOnMe = true;
        map.post(() -> map.fitOutline());
        double[] hint = getIntent().getDoubleArrayExtra(EXTRA_HINT);
        if (hint != null) {
            map.setHint(hint, "마지막 위치");
            if (getIntent().hasExtra(EXTRA_HINT_HEADING)) heading = getIntent().getDoubleExtra(EXTRA_HINT_HEADING, 0);
        }
        floor = getIntent().hasExtra(EXTRA_WORKER_FLOOR) ? getIntent().getIntExtra(EXTRA_WORKER_FLOOR, 1) : 1;
        floorBar = findViewById(R.id.entry_floor_bar);
        buildFloorBar();
        guide.setText(realign
                ? "위치 추정이 끊겼다가 다시 이어졌습니다. 무전으로 들은 대원의 지금 위치를 탭하고, 화살표 끝을 끌어 바라보는 방향을 맞춘 뒤 저장하세요."
                : "대원이 들어간(지금 서 있는) 지점을 외곽선 위에 탭하세요. 벽 가까이 탭하면 벽에 붙습니다. 화살표 끝을 끌어 바라보는 방향을 맞추고, 층을 고른 뒤 저장하세요.");
        map.setListener(new OsmMapView.Listener() {
            @Override
            public void onTap(double lat, double lon) { placeEntry(lat, lon); }

            @Override
            public void onHeadingChanged(double h) { heading = h; headingSet = true; showHeading(); }
        });
        findViewById(R.id.btn_rotate_left).setOnClickListener(v -> rotate(-15));
        findViewById(R.id.btn_rotate_right).setOnClickListener(v -> rotate(15));
        save.setText("진입점 저장");
        save.setEnabled(false);
        save.setOnClickListener(v -> saveEntry());
        showHeading();
    }

    private void placeEntry(double lat, double lon) {
        double snapM = Math.max(3.0, 40 * map.metersPerPixel());
        double[] snapped = nearestOnOutline(lat, lon);
        if (snapped != null && snapped[2] <= snapM) {
            entry = new double[]{snapped[0], snapped[1]};
            if (!headingSet) heading = snapped[3];  // 처음엔 벽에서 건물 안쪽을 보는 방향
        } else {
            entry = new double[]{lat, lon};
        }
        map.setEntry(entry, heading);
        save.setEnabled(true);
        showHeading();
    }

    private void rotate(double d) {
        heading = ((heading + d) % 360 + 360) % 360;
        headingSet = true;
        if (entry != null) map.setEntry(entry, heading);
        showHeading();
    }

    private void showHeading() {
        String[] names = {"북", "북동", "동", "남동", "남", "남서", "서", "북서"};
        headingText.setText(entry == null ? "먼저 대원 위치를 탭하세요"
                : String.format(Locale.KOREA, "방향 %.0f° (%s) · %s", heading, names[(int) Math.round(heading / 45) % 8],
                LiveMapModels.floorLabel(floor)));
    }

    private void buildFloorBar() {
        floorBar.removeAllViews();
        List<Integer> floors = building.floors != null && !building.floors.isEmpty() ? building.floors
                : LiveMapModels.floorList(Math.max(1, building.floorsAbove), building.floorsBelow);
        for (int f : floors) {
            Button b = new Button(this, null, android.R.attr.buttonStyleSmall);
            boolean sel = floor != null && f == floor;
            b.setText(LiveMapModels.floorLabel(f));
            b.setAllCaps(false);
            b.setTextColor(sel ? Color.WHITE : getColor(R.color.text_secondary));
            b.setBackgroundColor(getColor(sel ? R.color.accent_blue : R.color.bg_surface_elevated));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.setMarginEnd(10);
            b.setMinimumWidth(140);
            b.setOnClickListener(v -> { floor = f; buildFloorBar(); showHeading(); });
            floorBar.addView(b, lp);
        }
    }

    private void saveEntry() {
        if (entry == null) return;
        if (sessionId < 0) {
            Toast.makeText(this, "실시간 세션이 아직 없습니다. 대원 카메라 송신이 시작된 뒤 찍어 주세요.", Toast.LENGTH_LONG).show();
            return;
        }
        LiveMapModels.AlignmentIn body = new LiveMapModels.AlignmentIn();
        body.latitude = entry[0];
        body.longitude = entry[1];
        body.headingDeg = heading;
        body.floor = floor;
        save.setEnabled(false);
        api.postAlignment(bearer(), missionId, sessionId, body).enqueue(done(String.format(Locale.KOREA,
                "%s에 진입점을 찍었습니다 (방향 %.0f°)", LiveMapModels.floorLabel(floor), heading)));
    }

    // ------------------------------------------------------------ 공통

    private Callback<JsonObject> done(String okMessage) {
        return new Callback<JsonObject>() {
            @Override
            public void onResponse(@NonNull Call<JsonObject> call, @NonNull Response<JsonObject> r) {
                if (r.isSuccessful()) {
                    Toast.makeText(SiteSetupActivity.this, okMessage, Toast.LENGTH_SHORT).show();
                    setResult(RESULT_OK);
                    finish();
                } else {
                    save.setEnabled(true);
                    guide.setText("저장 실패 (HTTP " + r.code() + "): " + detail(r));
                    guide.setTextColor(getColor(R.color.fire_orange));
                }
            }

            @Override
            public void onFailure(@NonNull Call<JsonObject> call, @NonNull Throwable t) {
                save.setEnabled(true);
                guide.setText("서버 연결 실패: " + t.getMessage());
                guide.setTextColor(getColor(R.color.fire_orange));
            }
        };
    }

    static String detail(Response<?> r) {
        try {
            String s = r.errorBody() != null ? r.errorBody().string() : "";
            JsonObject o = JsonParser.parseString(s).getAsJsonObject();
            return o.has("detail") ? o.get("detail").toString().replace("\"", "") : s;
        } catch (IOException | RuntimeException e) {
            return "";
        }
    }

    private String bearer() { return "Bearer " + MissionWebSocketClient.getJwtToken(); }

    private static int parse(EditText e, int fallback) {
        try { return Integer.parseInt(e.getText().toString().trim()); } catch (NumberFormatException ex) { return fallback; }
    }

    // 지역 평면 (m): 기준점에서 동·북
    private static double[] en(double lat0, double lon0, double lat, double lon) {
        return new double[]{Math.toRadians(lon - lon0) * EARTH_R * Math.cos(Math.toRadians(lat0)), Math.toRadians(lat - lat0) * EARTH_R};
    }

    private static double perimeter(List<double[]> pts) {
        if (pts.size() < 2) return 0;
        double sum = 0;
        for (int i = 0; i < pts.size(); i++) {
            double[] a = pts.get(i), b = pts.get((i + 1) % pts.size());
            double[] d = en(a[0], a[1], b[0], b[1]);
            sum += Math.hypot(d[0], d[1]);
        }
        return sum;
    }

    /** 외곽선에서 가장 가까운 점: {lat, lon, 거리 m, 그 벽에서 건물 안쪽을 보는 방위(도)} */
    @Nullable
    private double[] nearestOnOutline(double lat, double lon) {
        if (outline.size() < 2) return null;
        double lat0 = lat, lon0 = lon;
        List<double[]> p = new ArrayList<>();
        for (double[] c : outline) p.add(en(lat0, lon0, c[0], c[1]));
        double area = 0;
        for (int i = 0; i < p.size(); i++) {
            double[] a = p.get(i), b = p.get((i + 1) % p.size());
            area += a[0] * b[1] - b[0] * a[1];
        }
        double[] best = null;
        for (int i = 0; i < p.size(); i++) {
            double[] a = p.get(i), b = p.get((i + 1) % p.size());
            double dx = b[0] - a[0], dy = b[1] - a[1], len2 = dx * dx + dy * dy;
            double t = len2 > 0 ? Math.max(0, Math.min(1, -(a[0] * dx + a[1] * dy) / len2)) : 0;
            double qx = a[0] + t * dx, qy = a[1] + t * dy, d = Math.hypot(qx, qy);
            if (best == null || d < best[2]) {
                // 반시계(넓이 +)면 안쪽이 왼쪽 (-dy, dx), 시계면 오른쪽 (dy, -dx)
                double nx = area > 0 ? -dy : dy, ny = area > 0 ? dx : -dx;
                double h = (Math.toDegrees(Math.atan2(nx, ny)) + 360) % 360;
                double qLat = lat0 + Math.toDegrees(qy / EARTH_R);
                double qLon = lon0 + Math.toDegrees(qx / (EARTH_R * Math.cos(Math.toRadians(lat0))));
                best = new double[]{qLat, qLon, d, h};
            }
        }
        return best;
    }

    // ------------------------------------------------------------ GPS (현재 위치를 가운데)

    private void startLocation() {
        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED
                && checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.ACCESS_FINE_LOCATION,
                    Manifest.permission.ACCESS_COARSE_LOCATION}, REQ_LOCATION);
            return;
        }
        locationManager = (LocationManager) getSystemService(LOCATION_SERVICE);
        if (locationManager == null) return;
        try {
            Location best = null;
            for (String provider : locationManager.getProviders(true)) {
                Location l = locationManager.getLastKnownLocation(provider);
                if (l != null && (best == null || l.getTime() > best.getTime())) best = l;
            }
            if (best != null) onLocation(best);
            for (String provider : new String[]{LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER}) {
                if (locationManager.isProviderEnabled(provider)) {
                    locationManager.requestLocationUpdates(provider, 2000, 1f, locationListener);
                }
            }
        } catch (SecurityException | IllegalArgumentException e) {
            guide.setText(guide.getText() + "\n(GPS를 쓸 수 없습니다: " + e.getMessage() + ")");
        }
    }

    private void onLocation(Location l) {
        me = new double[]{l.getLatitude(), l.getLongitude()};
        map.setMyLocation(me);
        if (!centeredOnMe) {
            centeredOnMe = true;
            map.setCenter(me[0], me[1], 18.0);
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, @NonNull String[] permissions, @NonNull int[] results) {
        super.onRequestPermissionsResult(requestCode, permissions, results);
        if (requestCode == REQ_LOCATION) {
            boolean granted = false;
            for (int r : results) granted |= r == PackageManager.PERMISSION_GRANTED;
            if (granted) startLocation();
            else Toast.makeText(this, "위치 권한이 없어 지도를 직접 옮겨 건물을 찾아 주세요", Toast.LENGTH_LONG).show();
        }
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (locationManager != null) locationManager.removeUpdates(locationListener);
    }
}
