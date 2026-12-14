package com.example.rescueai;

import android.app.AlertDialog;
import android.content.Context;
import android.graphics.Color;
import android.text.InputType;
import android.view.View;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 현장지휘관용 건물 등록·선택 및 층/크기/진입지점 기본 설정 다이얼로그.
 * 모든 변경 사항은 로컬 SQLite DB(buildings, spatial_maps, session_map_alignments)에 저장된다.
 */
public class BuildingSetupDialog {

    public interface OnBuildingConfiguredListener {
        void onBuildingSaved(boolean openEntryPlacementMode);
    }

    private static final String[] PRESET_KEYS = {
            "SNAPSHOT_INFERRED",
            "TRAINING_A",
            "CORRIDOR_B",
            "OPEN_HALL_C",
            "CUSTOM"
    };

    private static final String[] PRESET_LABELS = {
            "스냅샷 사진 기반 자동 추론 도면 (실측 형상)",
            "훈련동 A형 (상단 3실 · 중앙 복도 · 장비실)",
            "복도 다실형 B (중앙 복도 · 양측 구획실)",
            "대형 개방 홀형 C (개방 홀 · 다중 출입구)",
            "사용자 정의 개방형 (외벽 · 격자)"
    };

    public static void show(Context context,
                            RescueMapRepository repository,
                            OnBuildingConfiguredListener listener) {
        if (context == null || repository == null) return;

        SpatialMapModels.SpatialMapSnapshot snapshot = repository.loadActiveSpatialMapSnapshot();
        List<SpatialMapModels.BuildingRecord> buildings = repository.getAllBuildings();

        int dp = (int) context.getResources().getDisplayMetrics().density;
        ScrollView scrollView = new ScrollView(context);
        LinearLayout root = new LinearLayout(context);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(20 * dp, 14 * dp, 20 * dp, 8 * dp);
        scrollView.addView(root);

        // 1. 기존 건물 선택 또는 신규 등록
        root.addView(makeLabel(context, "대상 건물 선택 (DB 등록 목록)", dp));
        Spinner spBuilding = new Spinner(context);
        List<String> buildingNames = new ArrayList<>();
        int selectedIndex = 0;
        for (int i = 0; i < buildings.size(); i++) {
            SpatialMapModels.BuildingRecord b = buildings.get(i);
            buildingNames.add(String.format(Locale.KOREA, "#%d %s (%d층)", b.buildingId, b.name, b.floorsCount));
            if (snapshot.building != null && b.buildingId == snapshot.building.buildingId) {
                selectedIndex = i;
            }
        }
        buildingNames.add("+ 새 현장 건물 직접 등록");
        ArrayAdapter<String> buildingAdapter = new ArrayAdapter<>(
                context, android.R.layout.simple_spinner_dropdown_item, buildingNames);
        spBuilding.setAdapter(buildingAdapter);
        spBuilding.setSelection(selectedIndex);
        root.addView(spBuilding);

        // 2. 건물명
        root.addView(makeLabel(context, "건물 명칭", dp));
        EditText etName = makeEditText(context, "예: 연암소방훈련센터 A동", InputType.TYPE_CLASS_TEXT, dp);
        root.addView(etName);

        // 3. 주소
        root.addView(makeLabel(context, "건물 주소 / 위치 메모", dp));
        EditText etAddress = makeEditText(context, "예: 서울특별시 소방훈련센터 1호", InputType.TYPE_CLASS_TEXT, dp);
        root.addView(etAddress);

        // 4. 도면 구조 프리셋
        root.addView(makeLabel(context, "건물 내부 도면 구조", dp));
        Spinner spPreset = new Spinner(context);
        ArrayAdapter<String> presetAdapter = new ArrayAdapter<>(
                context, android.R.layout.simple_spinner_dropdown_item, PRESET_LABELS);
        spPreset.setAdapter(presetAdapter);
        root.addView(spPreset);

        // 5. 층수 / 작전 층
        LinearLayout floorRow = new LinearLayout(context);
        floorRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout colFloor = new LinearLayout(context);
        colFloor.setOrientation(LinearLayout.VERTICAL);
        colFloor.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        colFloor.addView(makeLabel(context, "작전 층 (F)", dp));
        EditText etActiveFloor = makeEditText(context, "1", InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_SIGNED, dp);
        colFloor.addView(etActiveFloor);

        LinearLayout colTotalFloors = new LinearLayout(context);
        colTotalFloors.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams rightParams = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        rightParams.setMarginStart(10 * dp);
        colTotalFloors.setLayoutParams(rightParams);
        colTotalFloors.addView(makeLabel(context, "전체 층수", dp));
        EditText etFloorsCount = makeEditText(context, "2", InputType.TYPE_CLASS_NUMBER, dp);
        colTotalFloors.addView(etFloorsCount);

        floorRow.addView(colFloor);
        floorRow.addView(colTotalFloors);
        root.addView(floorRow);

        // 6. 가로/세로 크기 (m)
        LinearLayout dimRow = new LinearLayout(context);
        dimRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout colWidth = new LinearLayout(context);
        colWidth.setOrientation(LinearLayout.VERTICAL);
        colWidth.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        colWidth.addView(makeLabel(context, "가로 폭 (동서, m)", dp));
        EditText etWidth = makeEditText(context, "30.0", InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL, dp);
        colWidth.addView(etWidth);

        LinearLayout colHeight = new LinearLayout(context);
        colHeight.setOrientation(LinearLayout.VERTICAL);
        colHeight.setLayoutParams(rightParams);
        colHeight.addView(makeLabel(context, "세로 깊이 (남북, m)", dp));
        EditText etHeight = makeEditText(context, "20.0", InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL, dp);
        colHeight.addView(etHeight);

        dimRow.addView(colWidth);
        dimRow.addView(colHeight);
        root.addView(dimRow);

        // 7. 진입지점 & 진입방향 요약 입력
        root.addView(makeLabel(context, "진입지점 X(동, m) / Y(북, m) / 방향(°)", dp));
        LinearLayout entryRow = new LinearLayout(context);
        entryRow.setOrientation(LinearLayout.HORIZONTAL);
        EditText etEntryX = makeEditText(context, "7.5", InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL, dp);
        etEntryX.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        EditText etEntryY = makeEditText(context, "1.5", InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL, dp);
        LinearLayout.LayoutParams midParams = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        midParams.setMarginStart(6 * dp);
        etEntryY.setLayoutParams(midParams);
        EditText etHeading = makeEditText(context, "0", InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL, dp);
        etHeading.setLayoutParams(midParams);
        entryRow.addView(etEntryX);
        entryRow.addView(etEntryY);
        entryRow.addView(etHeading);
        root.addView(entryRow);

        TextView tvHint = new TextView(context);
        tvHint.setText("※ 방향 기준: 0° 북(위) · 90° 동(오른쪽) · 180° 남(아래) · 270° 서(왼쪽)\n   저장 후 지도 화면에서 터치/슬라이더로 미세 조정할 수 있습니다.");
        tvHint.setTextSize(11f);
        tvHint.setTextColor(Color.parseColor("#949BA6"));
        tvHint.setPadding(0, 8 * dp, 0, 4 * dp);
        root.addView(tvHint);

        // 선택 시 폼 채우기
        Runnable fillFromSelection = () -> {
            int pos = spBuilding.getSelectedItemPosition();
            if (pos >= 0 && pos < buildings.size()) {
                SpatialMapModels.BuildingRecord b = buildings.get(pos);
                int floor = (snapshot.alignment != null && snapshot.alignment.buildingId == b.buildingId)
                        ? snapshot.alignment.floor : 1;
                SpatialMapModels.FloorPlanRecord fp = repository.getFloorPlan(b.buildingId, floor);
                etName.setText(b.name);
                etAddress.setText(b.address);
                etActiveFloor.setText(String.valueOf(floor));
                etFloorsCount.setText(String.valueOf(Math.max(1, b.floorsCount)));
                etWidth.setText(String.format(Locale.US, "%.1f", fp.widthMeter));
                etHeight.setText(String.format(Locale.US, "%.1f", fp.heightMeter));
                spPreset.setSelection(presetIndex(b.layoutPreset));

                if (snapshot.alignment != null && snapshot.alignment.buildingId == b.buildingId) {
                    etEntryX.setText(String.format(Locale.US, "%.1f", snapshot.alignment.offsetEastM));
                    etEntryY.setText(String.format(Locale.US, "%.1f", snapshot.alignment.offsetNorthM));
                    etHeading.setText(String.format(Locale.US, "%.0f", snapshot.alignment.entryHeadingDeg));
                } else {
                    etEntryX.setText(String.format(Locale.US, "%.1f", fp.widthMeter * 0.25f));
                    etEntryY.setText(String.format(Locale.US, "%.1f", Math.min(2.0f, fp.heightMeter * 0.1f)));
                    etHeading.setText("0");
                }
            } else {
                // 신규 건물 등록
                etName.setText("");
                etAddress.setText("");
                etActiveFloor.setText("1");
                etFloorsCount.setText("2");
                etWidth.setText("28.0");
                etHeight.setText("18.0");
                spPreset.setSelection(0);
                etEntryX.setText("7.0");
                etEntryY.setText("1.5");
                etHeading.setText("0");
            }
        };

        fillFromSelection.run();
        spBuilding.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                fillFromSelection.run();
            }

            @Override
            public void onNothingSelected(AdapterView<?> parent) {
            }
        });

        AlertDialog.Builder builder = new AlertDialog.Builder(context)
                .setTitle("현장지휘관 건물 · 진입 설정")
                .setView(scrollView)
                .setNegativeButton("취소", null)
                .setNeutralButton("지도에서 진입 지정", (d, w) -> {
                    if (saveForm(context, repository, snapshot, buildings, spBuilding, spPreset,
                            etName, etAddress, etActiveFloor, etFloorsCount, etWidth, etHeight,
                            etEntryX, etEntryY, etHeading)) {
                        if (listener != null) listener.onBuildingSaved(true);
                    }
                })
                .setPositiveButton("DB 저장 적용", (d, w) -> {
                    if (saveForm(context, repository, snapshot, buildings, spBuilding, spPreset,
                            etName, etAddress, etActiveFloor, etFloorsCount, etWidth, etHeight,
                            etEntryX, etEntryY, etHeading)) {
                        if (listener != null) listener.onBuildingSaved(false);
                    }
                });

        builder.show();
    }

    private static boolean saveForm(Context context,
                                    RescueMapRepository repository,
                                    SpatialMapModels.SpatialMapSnapshot snapshot,
                                    List<SpatialMapModels.BuildingRecord> buildings,
                                    Spinner spBuilding,
                                    Spinner spPreset,
                                    EditText etName,
                                    EditText etAddress,
                                    EditText etActiveFloor,
                                    EditText etFloorsCount,
                                    EditText etWidth,
                                    EditText etHeight,
                                    EditText etEntryX,
                                    EditText etEntryY,
                                    EditText etHeading) {
        String name = etName.getText().toString().trim();
        if (name.isEmpty()) {
            Toast.makeText(context, "건물 명칭을 입력해주세요.", Toast.LENGTH_SHORT).show();
            return false;
        }
        String address = etAddress.getText().toString().trim();
        if (address.isEmpty()) {
            address = "현장지휘관 지정 건물";
        }

        int activeFloor = parseIntSafe(etActiveFloor.getText().toString(), 1);
        int floorsCount = Math.max(Math.abs(activeFloor), parseIntSafe(etFloorsCount.getText().toString(), 1));
        float widthM = CoordinateTransform.clamp(parseFloatSafe(etWidth.getText().toString(), 30.0f), 6.0f, 150.0f);
        float heightM = CoordinateTransform.clamp(parseFloatSafe(etHeight.getText().toString(), 20.0f), 6.0f, 150.0f);
        float entryX = CoordinateTransform.clamp(parseFloatSafe(etEntryX.getText().toString(), widthM * 0.25f), 0f, widthM);
        float entryY = CoordinateTransform.clamp(parseFloatSafe(etEntryY.getText().toString(), 1.5f), 0f, heightM);
        float headingDeg = CoordinateTransform.normalizeHeadingDeg(parseFloatSafe(etHeading.getText().toString(), 0f));

        int pos = spBuilding.getSelectedItemPosition();
        SpatialMapModels.BuildingRecord target;
        if (pos >= 0 && pos < buildings.size()) {
            target = buildings.get(pos);
        } else {
            target = new SpatialMapModels.BuildingRecord();
            target.buildingId = 0; // INSERT 신규 건물
        }
        target.name = name;
        target.address = address;
        target.floorsCount = floorsCount;
        int presetIdx = Math.max(0, Math.min(PRESET_KEYS.length - 1, spPreset.getSelectedItemPosition()));
        target.layoutPreset = PRESET_KEYS[presetIdx];

        int savedBuildingId = repository.saveOrUpdateBuilding(target, activeFloor, widthM, heightM);

        SpatialMapModels.SessionAlignmentRecord alignment = snapshot.alignment != null
                ? snapshot.alignment
                : new SpatialMapModels.SessionAlignmentRecord();
        alignment.sessionMapId = snapshot.session != null
                ? snapshot.session.sessionMapId
                : repository.getActiveSessionMapId();
        alignment.buildingId = savedBuildingId;
        alignment.floor = activeFloor;
        alignment.offsetEastM = entryX;
        alignment.offsetNorthM = entryY;
        alignment.entryHeadingDeg = headingDeg;
        alignment.status = "confirmed";
        alignment.outlineSource = "commander_manual";
        alignment.note = String.format(Locale.KOREA,
                "%s %dF 진입 (%.1fm, %.1fm) · %.0f° %s",
                name, activeFloor, entryX, entryY, headingDeg,
                CoordinateTransform.headingToKoreanLabel(headingDeg));

        repository.saveAlignment(alignment);
        Toast.makeText(context, "건물 및 진입 기준이 DB에 저장되었습니다.", Toast.LENGTH_SHORT).show();
        return true;
    }

    private static int presetIndex(String preset) {
        if (preset != null) {
            for (int i = 0; i < PRESET_KEYS.length; i++) {
                if (PRESET_KEYS[i].equalsIgnoreCase(preset)) {
                    return i;
                }
            }
        }
        return 0;
    }

    private static TextView makeLabel(Context context, String text, int dp) {
        TextView tv = new TextView(context);
        tv.setText(text);
        tv.setTextSize(12f);
        tv.setPadding(0, 10 * dp, 0, 2 * dp);
        return tv;
    }

    private static EditText makeEditText(Context context, String hint, int inputType, int dp) {
        EditText et = new EditText(context);
        et.setHint(hint);
        et.setInputType(inputType);
        et.setTextSize(14f);
        et.setPadding(8 * dp, 8 * dp, 8 * dp, 8 * dp);
        return et;
    }

    private static int parseIntSafe(String raw, int fallback) {
        try {
            return Integer.parseInt(raw.trim());
        } catch (Exception e) {
            return fallback;
        }
    }

    private static float parseFloatSafe(String raw, float fallback) {
        try {
            return Float.parseFloat(raw.trim());
        } catch (Exception e) {
            return fallback;
        }
    }
}
