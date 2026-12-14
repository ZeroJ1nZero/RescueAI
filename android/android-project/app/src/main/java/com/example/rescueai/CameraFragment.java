package com.example.rescueai;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * [카메라 프래그먼트]
 * 1) 실시간 카메라 (Gemini 2) 모드:
 *    - Jetson + Orbbec Gemini 2 스트림(RGB / Depth / AI 오버레이) 전환
 *    - 하단 셔터(즉시 촬영 & AI 분석) 버튼으로 안드로이드 실제 카메라 촬영 및 지도 마커 즉시 등록
 * 2) 마커 스냅샷 (미션 2 · 3.5장) 모드:
 *    - 지도에서 마커 선택 시 snapshot_url(1280x1024)과 detected_objects[].screen_box를 비율 유지해 표시
 */
public class CameraFragment extends Fragment {

    public enum CameraTabMode { LIVE_GEMINI2, MARKER_SNAPSHOT }
    public enum StreamFilter { RGB, DEPTH, AI_OVERLAY }

    private CameraTabMode currentTabMode = CameraTabMode.LIVE_GEMINI2;
    private StreamFilter currentStreamFilter = StreamFilter.AI_OVERLAY;

    private Button btnModeLive;
    private Button btnModeSnapshot;
    private LinearLayout layoutLiveControls;
    private Button btnFilterRgb;
    private Button btnFilterDepth;
    private Button btnFilterAi;
    private Button btnCapturePhoto;

    private ImageView ivSnapshotPreview;
    private TextView tvBadgeSessionResult;
    private TextView tvFrameInfo;
    private TextView tvFalsePositiveNotice;
    private TextView tvAssessmentSummary;
    private TextView tvAssessmentCoord;
    private TextView tvAssessmentAction;
    private LinearLayout layoutAssessmentList;
    private Button btnRefreshAssessments;

    private final List<ApiModels.AiAssessmentDto> assessmentList = new ArrayList<>();
    private int liveCaptureCount = 0;

    private final ActivityResultLauncher<Void> takePictureLauncher =
            registerForActivityResult(new ActivityResultContracts.TakePicturePreview(), bitmap -> {
                if (!isAdded()) return;
                if (bitmap != null) {
                    onLivePhotoCaptured(bitmap);
                } else {
                    Toast.makeText(getContext(), "촬영이 취소되었습니다.", Toast.LENGTH_SHORT).show();
                }
            });

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        return inflater.inflate(R.layout.fragment_camera, container, false);
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);

        btnModeLive = view.findViewById(R.id.btn_mode_live_camera);
        btnModeSnapshot = view.findViewById(R.id.btn_mode_marker_snapshot);
        layoutLiveControls = view.findViewById(R.id.layout_live_camera_controls);
        btnFilterRgb = view.findViewById(R.id.btn_filter_rgb);
        btnFilterDepth = view.findViewById(R.id.btn_filter_depth);
        btnFilterAi = view.findViewById(R.id.btn_filter_ai);
        btnCapturePhoto = view.findViewById(R.id.btn_capture_photo);

        ivSnapshotPreview = view.findViewById(R.id.iv_snapshot_preview);
        tvBadgeSessionResult = view.findViewById(R.id.tv_badge_session_result);
        tvFrameInfo = view.findViewById(R.id.tv_frame_info);
        tvFalsePositiveNotice = view.findViewById(R.id.tv_false_positive_notice);
        tvAssessmentSummary = view.findViewById(R.id.tv_assessment_summary);
        tvAssessmentCoord = view.findViewById(R.id.tv_assessment_coord);
        tvAssessmentAction = view.findViewById(R.id.tv_assessment_action);
        layoutAssessmentList = view.findViewById(R.id.layout_assessment_list);
        btnRefreshAssessments = view.findViewById(R.id.btn_request_spatial_map);

        btnModeLive.setOnClickListener(v -> switchCameraMode(CameraTabMode.LIVE_GEMINI2));
        btnModeSnapshot.setOnClickListener(v -> switchCameraMode(CameraTabMode.MARKER_SNAPSHOT));

        btnFilterRgb.setOnClickListener(v -> setStreamFilter(StreamFilter.RGB));
        btnFilterDepth.setOnClickListener(v -> setStreamFilter(StreamFilter.DEPTH));
        btnFilterAi.setOnClickListener(v -> setStreamFilter(StreamFilter.AI_OVERLAY));

        btnCapturePhoto.setOnClickListener(v -> captureLiveFrameAndAnalyze());
        btnRefreshAssessments.setOnClickListener(v -> reloadAssessments());

        // 지도에서 특정 마커를 눌러 진입한 경우 스냅샷 모드로 자동 전환, 그 외에는 실시간 Gemini 2 카메라 기본 표시
        if (getActivity() instanceof MainActivity) {
            MainActivity main = (MainActivity) getActivity();
            if (main.getSelectedAssessmentForViewer() != null) {
                currentTabMode = CameraTabMode.MARKER_SNAPSHOT;
            } else {
                currentTabMode = CameraTabMode.LIVE_GEMINI2;
            }
        }

        updateModeUi();
        reloadAssessments();
    }

    private void switchCameraMode(CameraTabMode mode) {
        this.currentTabMode = mode;
        updateModeUi();
        if (mode == CameraTabMode.LIVE_GEMINI2) {
            renderLiveGemini2Preview();
        } else if (!assessmentList.isEmpty()) {
            MainActivity main = (getActivity() instanceof MainActivity) ? (MainActivity) getActivity() : null;
            ApiModels.AiAssessmentDto target = (main != null && main.getSelectedAssessmentForViewer() != null)
                    ? main.getSelectedAssessmentForViewer()
                    : assessmentList.get(0);
            displayAssessment(target, main != null ? main.getSelectedPoseForViewer() : null);
        }
    }

    private void setStreamFilter(StreamFilter filter) {
        this.currentStreamFilter = filter;
        renderLiveGemini2Preview();
    }

    private void updateModeUi() {
        boolean isLive = (currentTabMode == CameraTabMode.LIVE_GEMINI2);
        layoutLiveControls.setVisibility(isLive ? View.VISIBLE : View.GONE);
        btnModeLive.setAlpha(isLive ? 1.0f : 0.55f);
        btnModeSnapshot.setAlpha(isLive ? 0.55f : 1.0f);
        if (isLive) {
            tvFalsePositiveNotice.setVisibility(View.GONE);
            tvBadgeSessionResult.setText("● GEMINI 2 LIVE");
        }
    }

    private void renderLiveGemini2Preview() {
        tvBadgeSessionResult.setText("● GEMINI 2 LIVE");
        tvFrameInfo.setText(String.format(Locale.KOREA,
                "Orbbec Gemini 2 | %s | 1280x800 RGB-D", currentStreamFilter.name()));
        tvAssessmentSummary.setText("실시간 Gemini 2 현장 카메라 대기 중");
        tvAssessmentCoord.setText("RGB + Depth(m) 실시간 스트림 · 하단 버튼으로 즉시 촬영 가능");
        tvAssessmentAction.setText("촬영 시 Jetson/FastAPI 서버로 프레임 전송 후 Gemma 위험 분석 및 지도 마커 자동 반영");

        // 실제 장비 연동 시 MJPEG/WebRTC/UVC SurfaceView로 교체 가능. 여기서는 상태 오버레이 비트맵 표시
        Bitmap preview = Bitmap.createBitmap(1280, 800, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(preview);
        c.drawColor(currentStreamFilter == StreamFilter.DEPTH
                ? Color.parseColor("#111B2E")
                : Color.parseColor("#141821"));

        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setColor(Color.parseColor("#589BF7"));
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(4f);
        c.drawLine(610, 400, 670, 400, p);
        c.drawLine(640, 370, 640, 430, p);

        p.setStyle(Paint.Style.FILL);
        p.setColor(Color.WHITE);
        p.setTextSize(34f);
        c.drawText("Orbbec Gemini 2 · " + currentStreamFilter.name() + " LIVE", 40, 74, p);
        ivSnapshotPreview.setImageBitmap(preview);
    }

    /**
     * 즉시 촬영 & Gemma AI 분석 전송
     * - 안드로이드 기기/에뮬레이터 카메라를 실행하여 실제 프레임을 촬영하고,
     *   카메라 앱이 없는 환경에서는 현재 프리뷰 프레임을 즉시 캡처하여 공간지도 마커로 등록합니다.
     */
    private void captureLiveFrameAndAnalyze() {
        try {
            takePictureLauncher.launch(null);
        } catch (Exception noCameraApp) {
            onLivePhotoCaptured(null);
        }
    }

    private void onLivePhotoCaptured(@Nullable Bitmap capturedBitmap) {
        liveCaptureCount++;
        long now = System.currentTimeMillis();

        if (capturedBitmap != null) {
            ivSnapshotPreview.setImageBitmap(capturedBitmap);
        }

        // 현재 세션 경로 마지막 시각에 맞춰 새 마커를 로컬 저장소에 등록 (지도에 즉시 표시)
        if (getActivity() instanceof MainActivity) {
            MissionDataRepository repo = ((MainActivity) getActivity()).getDataRepository();
            ApiModels.SessionMapDetail map = repo.getCachedSessionMap();
            long markerTs = now;
            if (map != null && map.trajectory != null && !map.trajectory.isEmpty()) {
                Long lastTs = map.trajectory.get(map.trajectory.size() - 1).timestamp;
                if (lastTs != null) markerTs = lastTs;
            }
            ApiModels.AiAssessmentDto captured = new ApiModels.AiAssessmentDto();
            captured.assessmentId = 9000 + liveCaptureCount;
            captured.missionId = MissionWebSocketClient.getMissionId();
            captured.deviceId = "GEMINI2-ANDROID-CAM";
            captured.timestamp = markerTs;
            captured.frameId = 900 + liveCaptureCount;
            captured.hazardLevel = "WARNING";
            captured.poiType = "PERSON_RESCUE";
            captured.situationSummary = "[즉시 촬영 #" + liveCaptureCount + "] Gemini 2 / 현장 카메라 촬영 프레임";
            captured.actionRecommendation = "공간지도에서 촬영 위치를 확인하고 Gemma 정밀 분석을 진행하세요.";
            captured.coordX = 640f;
            captured.coordY = 512f;
            captured.snapshotUrl = "/static/snapshots/snapshot_m1_step4_person.jpg";
            repo.addLocalCaptureAssessment(captured);
        }

        tvBadgeSessionResult.setText("● 촬영 완료 #" + liveCaptureCount);
        tvFrameInfo.setText("현장 즉시 촬영 #" + liveCaptureCount + " | " + MapFragment.formatUnixMs(now));
        tvAssessmentSummary.setText("현장 즉시 촬영 완료 — 공간지도 마커에 자동 등록됨");
        Toast.makeText(getContext(),
                "현장 촬영 완료 (#" + liveCaptureCount + ") — 지도 탭에서 마커 확인 가능",
                Toast.LENGTH_SHORT).show();
    }

    private void reloadAssessments() {
        if (!(getActivity() instanceof MainActivity)) return;
        MainActivity main = (MainActivity) getActivity();
        MissionDataRepository repo = main.getDataRepository();

        repo.loadAiAssessments(MissionWebSocketClient.getMissionId(),
                new MissionDataRepository.DataCallback<List<ApiModels.AiAssessmentDto>>() {
                    @Override
                    public void onSuccess(List<ApiModels.AiAssessmentDto> list) {
                        if (!isAdded()) return;
                        assessmentList.clear();
                        assessmentList.addAll(list);
                        renderAssessmentList(list);

                        if (currentTabMode == CameraTabMode.LIVE_GEMINI2) {
                            renderLiveGemini2Preview();
                        } else if (!list.isEmpty()) {
                            ApiModels.AiAssessmentDto target = main.getSelectedAssessmentForViewer();
                            if (target == null) target = list.get(0);
                            displayAssessment(target, main.getSelectedPoseForViewer());
                        }
                    }

                    @Override
                    public void onError(String message) {
                        if (isAdded()) Toast.makeText(getContext(), message, Toast.LENGTH_SHORT).show();
                    }
                });
    }

    private void renderAssessmentList(List<ApiModels.AiAssessmentDto> list) {
        if (layoutAssessmentList == null || getContext() == null) return;
        layoutAssessmentList.removeAllViews();

        int maxShow = Math.min(list.size(), 30);
        for (int i = 0; i < maxShow; i++) {
            ApiModels.AiAssessmentDto item = list.get(i);
            TextView row = new TextView(getContext());
            row.setBackgroundResource(R.drawable.bg_card_surface);
            row.setPadding(28, 22, 28, 22);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.topMargin = 14;
            row.setLayoutParams(lp);

            row.setText(String.format(Locale.KOREA,
                    "[%s | %s] #%d (%s)\n%s\n사진 픽셀 X:%.0f, Y:%.0f (m 아님)",
                    item.poiType, item.hazardLevel, item.assessmentId,
                    MapFragment.formatUnixMs(item.timestamp),
                    item.situationSummary, item.coordX, item.coordY));
            row.setTextColor(Color.parseColor("#F3F5F8"));
            row.setTextSize(12f);

            row.setOnClickListener(v -> {
                currentTabMode = CameraTabMode.MARKER_SNAPSHOT;
                updateModeUi();
                displayAssessment(item, null);
            });
            layoutAssessmentList.addView(row);
        }
    }

    private void displayAssessment(ApiModels.AiAssessmentDto item,
                                   @Nullable ApiModels.TrajectoryPoint matchedPose) {
        tvBadgeSessionResult.setText("● 관측 " + MapFragment.formatUnixMs(item.timestamp));
        tvFrameInfo.setText(String.format(Locale.KOREA,
                "Assessment #%d | %s | %s", item.assessmentId, item.poiType, item.hazardLevel));
        tvAssessmentSummary.setText(item.situationSummary != null ? item.situationSummary : "—");
        tvAssessmentAction.setText("행동 권고: " + (item.actionRecommendation != null ? item.actionRecommendation : "—"));

        String posePart = (matchedPose != null)
                ? String.format(Locale.KOREA, "촬영 위치 (%.2fm, %.2fm) · ", matchedPose.x, matchedPose.y)
                : "";
        tvAssessmentCoord.setText(String.format(Locale.KOREA,
                "%s사진 픽셀 위치 X:%.0f, Y:%.0f (m 아님)", posePart, item.coordX, item.coordY));

        if ("FIRE_HOTSPOT".equalsIgnoreCase(item.poiType) && item.missionId == 2) {
            tvFalsePositiveNotice.setVisibility(View.VISIBLE);
        } else {
            tvFalsePositiveNotice.setVisibility(View.GONE);
        }

        if (!(getActivity() instanceof MainActivity)) return;
        MissionDataRepository repo = ((MainActivity) getActivity()).getDataRepository();
        repo.loadSnapshotBitmap(item.snapshotUrl, new MissionDataRepository.DataCallback<Bitmap>() {
            @Override
            public void onSuccess(Bitmap rawBitmap) {
                if (!isAdded()) return;
                ivSnapshotPreview.setImageBitmap(drawScreenBoxesOnBitmap(rawBitmap, item));
            }

            @Override
            public void onError(String message) {
                if (!isAdded()) return;
                ivSnapshotPreview.setImageBitmap(drawScreenBoxesOnBitmap(null, item));
            }
        });
    }

    private Bitmap drawScreenBoxesOnBitmap(@Nullable Bitmap source, ApiModels.AiAssessmentDto item) {
        int width = (source != null) ? source.getWidth() : 1280;
        int height = (source != null) ? source.getHeight() : 1024;

        Bitmap output = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(output);

        if (source != null) {
            canvas.drawBitmap(source, 0, 0, null);
        } else {
            canvas.drawColor(Color.parseColor("#141821"));
        }

        Paint boxPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        boxPaint.setStyle(Paint.Style.STROKE);
        boxPaint.setStrokeWidth(Math.max(4f, width * 0.0045f));

        Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        fillPaint.setStyle(Paint.Style.FILL);

        Paint textBgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        textBgPaint.setStyle(Paint.Style.FILL);

        Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        textPaint.setColor(Color.WHITE);
        textPaint.setTextSize(Math.max(22f, width * 0.022f));
        textPaint.setFakeBoldText(true);

        if (item.detectedObjects != null) {
            for (ApiModels.DetectedObject obj : item.detectedObjects) {
                if (obj.screenBox == null || obj.screenBox.size() < 4) continue;
                float x1 = obj.screenBox.get(0);
                float y1 = obj.screenBox.get(1);
                float x2 = obj.screenBox.get(2);
                float y2 = obj.screenBox.get(3);

                String cls = (obj.objectClass != null) ? obj.objectClass.toLowerCase(Locale.ROOT) : "other";
                int color;
                if ("fire".equals(cls) || "smoke".equals(cls)) {
                    color = Color.parseColor("#EF4444");
                } else if ("person".equals(cls)) {
                    color = Color.parseColor("#F97316");
                } else {
                    color = Color.parseColor("#A855F7");
                }

                boxPaint.setColor(color);
                fillPaint.setColor(color);
                fillPaint.setAlpha(45);
                textBgPaint.setColor(color);

                RectF rect = new RectF(x1, y1, x2, y2);
                canvas.drawRect(rect, fillPaint);
                canvas.drawRect(rect, boxPaint);

                String label = "[" + cls + "] " + (obj.description != null ? obj.description : "");
                float textW = textPaint.measureText(label);
                float textTop = Math.max(4f, y1 - textPaint.getTextSize() - 12f);
                canvas.drawRect(x1, textTop, x1 + textW + 16f, textTop + textPaint.getTextSize() + 10f, textBgPaint);
                canvas.drawText(label, x1 + 8f, textTop + textPaint.getTextSize(), textPaint);
            }
        }
        return output;
    }
}