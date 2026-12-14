package com.example.rescueai;

import android.graphics.Bitmap;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;

import java.util.Locale;

/**
 * [수집 계층 - Layer 01] 카메라 및 현장 스냅샷 기반 공간지도 생성 프래그먼트
 */
public class CameraFragment extends Fragment {

    private LinearLayout cardModeLive;
    private LinearLayout cardModeUpload;
    private ImageView ivSnapshotPreview;
    private TextView tvPreviewBadge;
    private Button btnRequestSpatialMap;

    private static final String[] SAMPLE_SNAPSHOTS = {
            "snapshots/snapshot_m1_1797147131029_e4708cb2_0.jpg",
            "snapshots/snapshot_m1_1797147467033_1d2fe4a1_0.jpg",
            "snapshots/snapshot_m1_1797147535023_fbdbcc58_418.jpg",
            "snapshots/snapshot_m1_1797147613025_5714cf0c_449.jpg"
    };

    private static final String[] SAMPLE_LABELS = {
            "세션 #3 작업실 스냅샷",
            "세션 #4 장비구역 스냅샷",
            "세션 #5 암전복도·소화기",
            "세션 #6 방화셔터·소화전"
    };

    private int previewIndex = 0;

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        return inflater.inflate(R.layout.fragment_camera, container, false);
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);

        cardModeLive = view.findViewById(R.id.card_mode_live);
        cardModeUpload = view.findViewById(R.id.card_mode_upload);
        ivSnapshotPreview = view.findViewById(R.id.iv_camera_snapshot_preview);
        tvPreviewBadge = view.findViewById(R.id.tv_camera_preview_badge);
        btnRequestSpatialMap = view.findViewById(R.id.btn_request_spatial_map);

        View btnShutterPhoto = view.findViewById(R.id.btn_shutter_photo);
        View btnRecordVideo = view.findViewById(R.id.btn_record_video);

        updateSnapshotPreview();

        cardModeLive.setOnClickListener(v -> {
            cardModeLive.setBackgroundResource(R.drawable.bg_card_mode_active);
            cardModeUpload.setBackgroundResource(R.drawable.bg_card_surface);
        });

        cardModeUpload.setOnClickListener(v -> {
            cardModeUpload.setBackgroundResource(R.drawable.bg_card_mode_active);
            cardModeLive.setBackgroundResource(R.drawable.bg_card_surface);
            Toast.makeText(getContext(), "gemma/snapshots (82장) + map_data_20261213.json 선택됨", Toast.LENGTH_SHORT).show();
        });

        btnShutterPhoto.setOnClickListener(v -> {
            previewIndex = (previewIndex + 1) % SAMPLE_SNAPSHOTS.length;
            updateSnapshotPreview();
            Toast.makeText(getContext(), "스냅샷 전환: " + SAMPLE_LABELS[previewIndex], Toast.LENGTH_SHORT).show();
        });

        btnRecordVideo.setOnClickListener(v ->
                Toast.makeText(getContext(), "현장 프레임 샘플링 세션(82장) 준비 완료", Toast.LENGTH_SHORT).show()
        );

        btnRequestSpatialMap.setOnClickListener(v -> buildSpatialMapFromSnapshots());
    }

    private void updateSnapshotPreview() {
        if (getContext() == null || ivSnapshotPreview == null) return;
        Bitmap bmp = SnapshotPreviewDialog.loadAnnotatedSnapshot(
                requireContext(), SAMPLE_SNAPSHOTS[previewIndex], 640, 480, null);
        if (bmp != null) {
            ivSnapshotPreview.setImageBitmap(bmp);
        }
        if (tvPreviewBadge != null) {
            tvPreviewBadge.setText(String.format(Locale.KOREA,
                    "● %s (%d/%d)", SAMPLE_LABELS[previewIndex], previewIndex + 1, SAMPLE_SNAPSHOTS.length));
        }
    }

    private void buildSpatialMapFromSnapshots() {
        btnRequestSpatialMap.setEnabled(false);
        btnRequestSpatialMap.setText("스냅샷 82장 기반 공간지도 생성 및 DB 저장 중...");

        RescueMapRepository repo = (getActivity() instanceof MainActivity)
                ? ((MainActivity) getActivity()).getMapRepository()
                : new RescueMapRepository(requireContext());

        int sessionId = repo.buildAndActivateSnapshotSpatialMap(true);

        btnRequestSpatialMap.setEnabled(true);
        btnRequestSpatialMap.setText("스냅샷으로 공간지도 생성");

        if (sessionId > 0) {
            Toast.makeText(getContext(),
                    "스냅샷 82장으로 2D 공간지도를 생성해 DB에 저장했습니다.",
                    Toast.LENGTH_SHORT).show();
            if (getActivity() instanceof MainActivity) {
                ((MainActivity) getActivity()).switchTab(0);
            }
        } else {
            Toast.makeText(getContext(), "스냅샷 공간지도 생성에 실패했습니다.", Toast.LENGTH_SHORT).show();
        }
    }
}
