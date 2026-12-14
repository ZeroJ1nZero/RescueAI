package com.example.rescueai;

import android.app.AlertDialog;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.ImageButton;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * [관제 계층 - Layer 03] 미션 2 공간지도 프래그먼트
 * - hit_count 슬라이더(기본 5)로 레이더 잡음 제거 및 벽 윤곽 확인
 * - 시간 재생(168초) 슬라이더 + 재생/일시정지
 * - UPO 출처/라이선스(CC BY-NC-SA 3.0) 및 warnings(화점 32건 오탐 안내) 상시 표기
 * - 마커 클러스터 클릭 시 "촬영 위치 (m)"와 "화면 픽셀 X/Y (m 아님)" 구분 표시 + 스냅샷 열기
 */
public class MapFragment extends Fragment {

    private SpatialMapCanvasView mapCanvasView;
    private TextView tvHeaderSubtitle;
    private TextView tvLiveStatus;
    private TextView tvRadarFilterInfo;
    private SeekBar seekMinHits;
    private TextView tvPlaybackTime;
    private SeekBar seekPlayback;
    private Button btnPlayPause;
    private TextView tvSourceAttribution;

    private TextView tvCardBadge;
    private TextView tvCardTitle;
    private TextView tvCardLocation;
    private TextView tvCardRiskTime;
    private Button btnOpenSnapshot;

    private ApiModels.SessionMapDetail currentMap;
    private SpatialMapCanvasView.MarkerCluster currentCluster;
    private int currentClusterIndex = 0;

    private long trajStartMs = 0L;
    private long trajEndMs = 0L;
    private boolean isPlaying = false;
    private final Handler playbackHandler = new Handler(Looper.getMainLooper());

    private final Runnable playbackTick = new Runnable() {
        @Override
        public void run() {
            if (!isPlaying || seekPlayback == null) return;
            int nextSec = seekPlayback.getProgress() + 2;
            if (nextSec >= seekPlayback.getMax()) {
                nextSec = seekPlayback.getMax();
                isPlaying = false;
                btnPlayPause.setText("▶ 재생");
            }
            seekPlayback.setProgress(nextSec);
            updatePlaybackTime(nextSec);
            if (isPlaying) {
                playbackHandler.postDelayed(this, 180);
            }
        }
    };

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        return inflater.inflate(R.layout.fragment_map, container, false);
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);

        mapCanvasView = view.findViewById(R.id.spatial_map_canvas);
        tvHeaderSubtitle = view.findViewById(R.id.tv_header_subtitle);
        tvLiveStatus = view.findViewById(R.id.tv_live_status);
        tvRadarFilterInfo = view.findViewById(R.id.tv_radar_filter_info);
        seekMinHits = view.findViewById(R.id.seek_min_hits);
        tvPlaybackTime = view.findViewById(R.id.tv_playback_time);
        seekPlayback = view.findViewById(R.id.seek_playback);
        btnPlayPause = view.findViewById(R.id.btn_play_pause);
        tvSourceAttribution = view.findViewById(R.id.tv_source_attribution);

        tvCardBadge = view.findViewById(R.id.tv_card_badge);
        tvCardTitle = view.findViewById(R.id.tv_card_title);
        tvCardLocation = view.findViewById(R.id.tv_card_location);
        tvCardRiskTime = view.findViewById(R.id.tv_card_risk_time);
        btnOpenSnapshot = view.findViewById(R.id.btn_open_snapshot);

        ImageButton btnZoomIn = view.findViewById(R.id.btn_zoom_in);
        ImageButton btnZoomOut = view.findViewById(R.id.btn_zoom_out);
        ImageButton btnResetCenter = view.findViewById(R.id.btn_my_location);
        ImageButton btnLayerSettings = view.findViewById(R.id.btn_layer_toggle);

        if (getActivity() instanceof MainActivity) {
            mapCanvasView.setSettingsState(((MainActivity) getActivity()).getSettingsState());
        }

        // hit_count 필터 슬라이더 (1 ~ 15, 기본값 5)
        seekMinHits.setMax(14);
        seekMinHits.setProgress(4); // 1 + 4 = 5
        mapCanvasView.setMinHits(5);
        seekMinHits.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                int minHits = progress + 1;
                mapCanvasView.setMinHits(minHits);
                updateRadarCountText();
            }
            @Override public void onStartTrackingTouch(SeekBar seekBar) {}
            @Override public void onStopTrackingTouch(SeekBar seekBar) {}
        });

        // 3.6장 시간 재생 슬라이더
        seekPlayback.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                if (fromUser) updatePlaybackTime(progress);
            }
            @Override public void onStartTrackingTouch(SeekBar seekBar) {}
            @Override public void onStopTrackingTouch(SeekBar seekBar) {}
        });

        btnPlayPause.setOnClickListener(v -> {
            if (isPlaying) {
                isPlaying = false;
                btnPlayPause.setText("▶ 재생");
                playbackHandler.removeCallbacks(playbackTick);
            } else {
                if (seekPlayback.getProgress() >= seekPlayback.getMax()) {
                    seekPlayback.setProgress(0);
                }
                isPlaying = true;
                btnPlayPause.setText("❚❚ 정지");
                playbackHandler.post(playbackTick);
            }
        });

        // UPO 출처 · warnings 상세 다이얼로그
        tvSourceAttribution.setOnClickListener(v -> showDatasetWarningsDialog());

        // 마커 클러스터 터치 처리
        mapCanvasView.setOnClusterSelectedListener(cluster -> {
            currentCluster = cluster;
            currentClusterIndex = 0;
            updateBottomDetailCard();
        });

        btnOpenSnapshot.setOnClickListener(v -> {
            if (currentCluster == null || currentCluster.items.isEmpty()) return;
            SpatialMapCanvasView.PlacedAssessment selected = currentCluster.items.get(currentClusterIndex);
            if (getActivity() instanceof MainActivity) {
                ((MainActivity) getActivity()).openAssessmentSnapshot(selected.assessment, selected.pose);
            }
        });

        btnZoomIn.setOnClickListener(v -> mapCanvasView.zoomIn());
        btnZoomOut.setOnClickListener(v -> mapCanvasView.zoomOut());
        btnResetCenter.setOnClickListener(v -> mapCanvasView.resetCameraCenter());
        btnLayerSettings.setOnClickListener(v -> {
            if (getActivity() instanceof MainActivity) ((MainActivity) getActivity()).switchTab(2);
        });

        loadMission2Data();
    }

    private void loadMission2Data() {
        if (!(getActivity() instanceof MainActivity)) return;
        MissionDataRepository repo = ((MainActivity) getActivity()).getDataRepository();
        int missionId = MissionWebSocketClient.getMissionId();

        tvLiveStatus.setText(repo.isUseFakeAssets() ? "● OFFLINE (assets)" : "● LIVE SERVER");

        repo.loadSessionMap(missionId, 1, 1, new MissionDataRepository.DataCallback<ApiModels.SessionMapDetail>() {
            @Override
            public void onSuccess(ApiModels.SessionMapDetail mapDetail) {
                if (!isAdded()) return;
                currentMap = mapDetail;
                initPlaybackRange(mapDetail);
                updateSourceBanner(mapDetail);

                repo.loadAiAssessments(missionId, new MissionDataRepository.DataCallback<List<ApiModels.AiAssessmentDto>>() {
                    @Override
                    public void onSuccess(List<ApiModels.AiAssessmentDto> assessments) {
                        if (!isAdded()) return;
                        mapCanvasView.setMissionData(mapDetail, assessments);
                        tvHeaderSubtitle.setText(String.format(Locale.KOREA,
                                "미션 #%d · 경로 %.1fm · 마커 %d건 (경로 매칭)",
                                mapDetail.missionId, mapDetail.trajectoryLengthM, mapCanvasView.getPlacedMarkerCount()));
                        updateRadarCountText();
                        connectRealtimeWebSocketIfLive(repo, missionId);
                    }

                    @Override
                    public void onError(String message) {
                        if (isAdded()) Toast.makeText(getContext(), message, Toast.LENGTH_SHORT).show();
                    }
                });
            }

            @Override
            public void onError(String message) {
                if (isAdded()) Toast.makeText(getContext(), message, Toast.LENGTH_LONG).show();
            }
        });
    }

    private void initPlaybackRange(ApiModels.SessionMapDetail mapDetail) {
        if (mapDetail.trajectory == null || mapDetail.trajectory.isEmpty()) return;
        Long t0 = mapDetail.trajectory.get(0).timestamp;
        Long t1 = mapDetail.trajectory.get(mapDetail.trajectory.size() - 1).timestamp;
        if (t0 != null && t1 != null && t1 > t0) {
            trajStartMs = t0;
            trajEndMs = t1;
            int totalSec = (int) Math.ceil((t1 - t0) / 1000.0);
            seekPlayback.setMax(totalSec);
            seekPlayback.setProgress(totalSec);
            updatePlaybackTime(totalSec);
        }
    }

    private void updatePlaybackTime(int elapsedSec) {
        if (trajStartMs <= 0L) return;
        int totalSec = seekPlayback.getMax();
        long cutoff = (elapsedSec >= totalSec) ? Long.MAX_VALUE : (trajStartMs + elapsedSec * 1000L);
        mapCanvasView.setPlaybackCutoffMs(cutoff);
        tvPlaybackTime.setText(String.format(Locale.KOREA, "%ds / %ds", elapsedSec, totalSec));
    }

    private void updateRadarCountText() {
        int filtered = mapCanvasView.getFilteredRadarCount();
        int total = (currentMap != null && currentMap.radarPoints != null) ? currentMap.radarPoints.size() : 0;
        tvRadarFilterInfo.setText(String.format(Locale.KOREA,
                "레이더 hit_count ≥ %d  |  표시 %,d / %,d점", mapCanvasView.getMinHits(), filtered, total));
    }

    private void updateSourceBanner(ApiModels.SessionMapDetail mapDetail) {
        if (mapDetail.source != null && "public_dataset".equals(mapDetail.source.kind)) {
            tvSourceAttribution.setText(String.format(Locale.KOREA,
                    "출처: %s (%s · 비상업) · 화점 32건 오탐 주의 [자세히]",
                    mapDetail.source.name, mapDetail.source.license));
        }
    }

    private void updateBottomDetailCard() {
        if (currentCluster == null || currentCluster.items.isEmpty()) return;
        SpatialMapCanvasView.PlacedAssessment pa = currentCluster.items.get(currentClusterIndex);
        ApiModels.AiAssessmentDto a = pa.assessment;

        tvCardBadge.setText(currentCluster.items.size() > 1
                ? String.valueOf(currentCluster.items.size()) : "AI");
        tvCardBadge.setBackgroundColor(SpatialMapCanvasView.getPoiColor(a.poiType));

        tvCardTitle.setText(String.format(Locale.KOREA, "[%s] #%d · %s",
                a.poiType, a.assessmentId, a.situationSummary));

        // 3.4 & 5장 규칙: m 단위는 오직 경로(촬영 위치)에만, coord_x/y에는 픽셀(m 아님) 표기!
        tvCardLocation.setText(String.format(Locale.KOREA,
                "촬영 위치 (%.2fm, %.2fm) · 사진 픽셀 X:%.0f, Y:%.0f (m 아님)",
                pa.pose.x, pa.pose.y, a.coordX, a.coordY));

        tvCardRiskTime.setText(String.format(Locale.KOREA,
                "위험도 %s · 관측 %s (경로 오차 %dms) · 겹친 마커 %d건",
                a.hazardLevel, formatUnixMs(a.timestamp), pa.deltaMs, currentCluster.items.size()));
    }

    private void showDatasetWarningsDialog() {
        if (currentMap == null || getContext() == null) return;
        StringBuilder sb = new StringBuilder();
        if (currentMap.source != null) {
            sb.append("• 데이터셋: ").append(currentMap.source.name).append("\n");
            sb.append("• 라이선스: ").append(currentMap.source.license).append(" (비상업 시험용)\n");
            sb.append("• 인용: ").append(currentMap.source.citation).append("\n");
            sb.append("• 장비 참고: ").append(currentMap.source.deviceNote).append("\n\n");
        }
        sb.append("[데이터 한계 및 주의사항]\n");
        sb.append("• 미션 2 화점(FIRE_HOTSPOT) 32건은 Gemma 프롬프트 개선 전 오탐입니다.\n");
        sb.append("• 마커 위치는 물체 위치가 아니라 카메라 '촬영 위치'입니다.\n");
        if (currentMap.warnings != null) {
            for (String w : currentMap.warnings) {
                sb.append("• ").append(w).append("\n");
            }
        }
        new AlertDialog.Builder(getContext())
                .setTitle("데이터 출처 · 라이선스 · 주의사항")
                .setMessage(sb.toString())
                .setPositiveButton("확인", null)
                .show();
    }

    public static String formatUnixMs(long timestampMs) {
        if (timestampMs <= 0) return "—";
        return new SimpleDateFormat("HH:mm:ss", Locale.KOREA).format(new Date(timestampMs));
    }

    private final MissionWebSocketClient wsClient = new MissionWebSocketClient();

    private void connectRealtimeWebSocketIfLive(MissionDataRepository repo, int missionId) {
        if (repo.isUseFakeAssets()) {
            wsClient.disconnect();
            return;
        }
        String token = MissionWebSocketClient.getJwtToken();
        if (token == null || token.isEmpty()) return;

        wsClient.connect(missionId, token, new MissionWebSocketClient.RealtimeEventListener() {
            @Override
            public void onConnectionEstablished(String officer, String role, String message) {
                if (isAdded()) {
                    tvLiveStatus.setText("● LIVE WS (" + officer + ")");
                }
            }

            @Override
            public void onAiMarkerAlert(int assessmentId, long timestamp, String hazardLevel,
                                        String poiType, String title, String summary,
                                        String actionRecommendation, float coordX, float coordY,
                                        @Nullable String snapshotUrl) {
                if (isAdded()) loadMission2Data();
            }

            @Override
            public void onAssessmentsImported(int count, int alertCount, String message) {
                if (isAdded()) {
                    Toast.makeText(getContext(), message, Toast.LENGTH_SHORT).show();
                    loadMission2Data();
                }
            }

            @Override
            public void onConnectionStateChanged(boolean isConnected) {
                if (isAdded() && !repo.isUseFakeAssets()) {
                    tvLiveStatus.setText(isConnected ? "● LIVE SERVER" : "● WS RECONNECT");
                }
            }
        });
    }

    @Override
    public void onDestroyView() {
        super.onDestroyView();
        isPlaying = false;
        playbackHandler.removeCallbacks(playbackTick);
        wsClient.disconnect();
    }
}