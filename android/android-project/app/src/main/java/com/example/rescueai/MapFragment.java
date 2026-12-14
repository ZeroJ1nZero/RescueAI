
package com.example.rescueai;

import android.graphics.Color;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;

public class MapFragment extends Fragment {

    private SpatialMapCanvasView mapCanvasView;
    private TextView tvLiveStatus;
    private TextView tvCardTitle;
    private TextView tvCardLocation;
    private TextView tvCardRiskTime;
    private LinearLayout gemmaMarkerList;

    private List<GemmaAssessment> gemmaAssessments;

    @Nullable
    @Override
    public View onCreateView(
            @NonNull LayoutInflater inflater,
            @Nullable ViewGroup container,
            @Nullable Bundle savedInstanceState) {

        return inflater.inflate(R.layout.fragment_map, container, false);
    }

    @Override
    public void onViewCreated(
            @NonNull View view,
            @Nullable Bundle savedInstanceState) {

        super.onViewCreated(view, savedInstanceState);

        mapCanvasView = view.findViewById(R.id.spatial_map_canvas);
        if (mapCanvasView == null) {
            throw new IllegalStateException(
                    "spatial_map_canvas를 fragment_map.xml에서 찾을 수 없습니다."
            );
        }

        mapCanvasView.setBackgroundColor(Color.RED);

        tvLiveStatus = view.findViewById(R.id.tv_live_status);

        tvCardTitle = view.findViewById(R.id.tv_card_title);
        tvCardLocation = view.findViewById(R.id.tv_card_location);
        tvCardRiskTime = view.findViewById(R.id.tv_card_risk_time);

        gemmaMarkerList = view.findViewById(R.id.gemma_marker_list);

        ImageButton btnZoomIn = view.findViewById(R.id.btn_zoom_in);
        ImageButton btnZoomOut = view.findViewById(R.id.btn_zoom_out);
        ImageButton btnMyLocation = view.findViewById(R.id.btn_my_location);
        ImageButton btnLayerToggle = view.findViewById(R.id.btn_layer_toggle);

        if (getActivity() instanceof MainActivity) {
            mapCanvasView.setSettingsState(
                    ((MainActivity) getActivity()).getSettingsState()
            );
        }

        btnZoomIn.setOnClickListener(v -> mapCanvasView.zoomIn());
        btnZoomOut.setOnClickListener(v -> mapCanvasView.zoomOut());
        btnMyLocation.setOnClickListener(v -> mapCanvasView.resetCameraCenter());

        btnLayerToggle.setOnClickListener(v -> {
            if (getActivity() instanceof MainActivity) {
                ((MainActivity) getActivity()).switchTab(2);
            }
        });

        loadGemmaData();
    }

    private void loadGemmaData() {

        GemmaDataRepository repository =
                new GemmaDataRepository(requireContext());

        gemmaAssessments = repository.loadAssessments();

        if (gemmaAssessments == null || gemmaAssessments.isEmpty()) {
            tvLiveStatus.setText("● DATA LOAD ERROR");
            Toast.makeText(
                    requireContext(),
                    "Gemma 데이터가 없습니다. assets/gemma 경로를 확인하세요.",
                    Toast.LENGTH_LONG
            ).show();
            return;
        }

        tvLiveStatus.setText(
                "● GEMMA DATA · " + gemmaAssessments.size() + "건"
        );

        gemmaMarkerList.removeAllViews();

        for (GemmaAssessment assessment : gemmaAssessments) {

            Button markerButton = new Button(requireContext());

            String markerName = getMarkerShortName(assessment);

            markerButton.setText(
                    "#" + assessment.assessmentId + " " + markerName
            );

            markerButton.setTextSize(11);
            markerButton.setAllCaps(false);

            LinearLayout.LayoutParams params =
                    new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT
                    );

            params.setMargins(4, 0, 4, 0);
            markerButton.setLayoutParams(params);

            markerButton.setOnClickListener(v ->
                    showAssessmentDetail(assessment)
            );

            gemmaMarkerList.addView(markerButton);
        }

        showAssessmentDetail(gemmaAssessments.get(0));
    }

    private String getMarkerShortName(GemmaAssessment assessment) {

        if (assessment.poiType == null) return "AI";

        switch (assessment.poiType) {
            case "PERSON_RESCUE":
                return "구조대상";

            case "OBSTACLE_HAZARD":
                return "장애물";

            case "FIRE_HOTSPOT":
                return "화점";

            default:
                return "분석";
        }
    }

    private void showAssessmentDetail(GemmaAssessment assessment) {

        if (assessment == null) return;

        String title = assessment.title;

        if (title == null || title.isEmpty()) {
            title = assessment.situationSummary;
        }

        if (title == null) {
            title = "AI 분석 결과";
        }

        tvCardTitle.setText(title);

        String location = "사진 픽셀 좌표: 확인 불가";

        if (assessment.coord != null) {
            location = String.format(
                    Locale.KOREA,
                    "사진 픽셀 X: %.0f / Y: %.0f (실제 공간 좌표 아님)",
                    assessment.coord.x,
                    assessment.coord.y
            );
        }

        tvCardLocation.setText(location);

        String time = new SimpleDateFormat(
                "HH:mm:ss",
                Locale.KOREA
        ).format(new Date(assessment.timestamp));

        tvCardRiskTime.setText(
                "위험도 " + assessment.hazardLevel
                        + " · 신뢰도 "
                        + String.format(
                        Locale.KOREA,
                        "%.0f%%",
                        assessment.confidence * 100
                )
                        + " · 관측 " + time
        );
    }

    @Override
    public void onDestroyView() {
        super.onDestroyView();

        mapCanvasView = null;
        tvLiveStatus = null;
        tvCardTitle = null;
        tvCardLocation = null;
        tvCardRiskTime = null;
        gemmaMarkerList = null;
    }
}
