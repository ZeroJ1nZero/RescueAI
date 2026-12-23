package com.example.rescueai;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;

import java.util.concurrent.TimeUnit;

import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;

/**
 * 카메라 탭: 지도 탭에서 고른 작전의 현장 장비 카메라를 실시간으로 보여 줌
 */
public class CameraFragment extends Fragment {

    private LinearLayout cardModeLive;
    private ImageView ivSnapshotPreview;
    private TextView tvPreviewBadge;

    private static final OkHttpClient HTTP = new OkHttpClient.Builder()
            .connectTimeout(3, TimeUnit.SECONDS).readTimeout(3, TimeUnit.SECONDS).build();

    private final Handler main = new Handler(Looper.getMainLooper());
    private TextView tvCamStatus;
    private boolean paused = false;
    private Thread liveThread;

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
        ivSnapshotPreview = view.findViewById(R.id.iv_camera_snapshot_preview);
        tvPreviewBadge = view.findViewById(R.id.tv_camera_preview_badge);

        View btnShutterPhoto = view.findViewById(R.id.btn_shutter_photo);

        tvCamStatus = view.findViewById(R.id.tv_cam_status);
        showLiveMode();

        cardModeLive.setOnClickListener(v -> {
            showLiveMode();
            startLive();
        });

        btnShutterPhoto.setOnClickListener(v -> {  // 누르면 화면 멈춤, 다시 누르면 이어서 재생
            paused = !paused;
            if (paused) setBadge("Ⅱ 화면 멈춤 (다시 누르면 재생)");
        });
    }

    private void showLiveMode() {
        paused = false;
        cardModeLive.setBackgroundResource(R.drawable.bg_card_mode_active);
        ivSnapshotPreview.setScaleType(ImageView.ScaleType.FIT_CENTER);
        ivSnapshotPreview.setImageDrawable(null);
        setBadge("○ 카메라 연결 중");
        tvCamStatus.setText("○ 확인 중");
    }

    private void setBadge(String text) {
        if (tvPreviewBadge != null) tvPreviewBadge.setText(text);
    }

    @Override
    public void onResume() {
        super.onResume();
        startLive();
    }

    @Override
    public void onPause() {
        stopLive();
        super.onPause();
    }

    private void stopLive() {
        Thread t = liveThread;
        liveThread = null;
        if (t != null) t.interrupt();
    }

    /** 지도 탭에서 고른 작전의 카메라 화면을 서버에서 계속 받아 보여 줌 (GET /missions/{id}/live/camera) */
    private void startLive() {
        if (liveThread != null) return;
        final Context app = requireContext().getApplicationContext();
        Thread t = new Thread(() -> pollLive(app), "live-camera");
        liveThread = t;
        t.start();
    }

    private void pollLive(Context app) {
        final Thread me = Thread.currentThread();
        long seq = 0;
        while (liveThread == me) {
            long wait = 60;
            int mission = app.getSharedPreferences("rescue_map_server", Context.MODE_PRIVATE).getInt("mission_id", -1);
            String token = MissionWebSocketClient.getJwtToken();
            if (mission < 0 || token == null || token.isEmpty()) {
                post(me, null, "○ 서버 미연결", "지도 탭에서 서버에 먼저 연결하세요", true);
                wait = 1000;
            } else {
                Request req = new Request.Builder().header("Authorization", "Bearer " + token)
                        .url(MissionWebSocketClient.getBaseUrl() + "/api/v1/missions/" + mission + "/live/camera?after=" + seq).build();
                try (Response r = HTTP.newCall(req).execute()) {
                    if (r.code() == 200 && r.body() != null) {
                        Bitmap bmp = BitmapFactory.decodeStream(r.body().byteStream());
                        seq = Long.parseLong(r.header("X-Camera-Seq", "0"));
                        if (bmp != null) post(me, bmp, "● 카메라 연결됨", "● LIVE · 작전 #" + mission, false);
                    } else if (r.code() == 204) {
                        if (!"1".equals(r.header("X-Camera-Live"))) {
                            seq = 0;
                            post(me, null, "○ 영상 없음", "작전 #" + mission + " 카메라가 촬영 중이 아닙니다", true);
                            wait = 1000;
                        }
                    } else {
                        post(me, null, "○ 서버 오류", r.code() == 401 ? "지도 탭에서 서버에 다시 연결하세요" : "서버 응답 " + r.code(), true);
                        wait = 1000;
                    }
                } catch (Exception e) {
                    post(me, null, "○ 서버 미연결", "서버에 연결할 수 없습니다", true);
                    wait = 1000;
                }
            }
            try {
                Thread.sleep(wait);
            } catch (InterruptedException e) {
                return;
            }
        }
    }

    /** 오래된 화면을 실시간으로 오해하지 않도록, 영상이 끊기면 화면을 지움 */
    private void post(Thread from, Bitmap bmp, String status, String badge, boolean clear) {
        main.post(() -> {
            if (liveThread != from || getView() == null) return;
            tvCamStatus.setText(status);
            if (paused) return;
            if (bmp != null) ivSnapshotPreview.setImageBitmap(bmp);
            else if (clear) ivSnapshotPreview.setImageDrawable(null);
            setBadge(badge);
        });
    }
}
