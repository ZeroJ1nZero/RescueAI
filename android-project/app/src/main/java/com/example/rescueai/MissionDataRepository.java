package com.example.rescueai;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Handler;
import android.os.Looper;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.lang.reflect.Type;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import retrofit2.Call;
import retrofit2.Callback;
import retrofit2.Response;

/**
 * 미션 2 공간지도 데이터 저장소 (Offline FakeRepository + Live FastAPI Server 겸용)
 *
 * [오프라인 개발 모드 (useFakeAssets = true)]
 * - app/src/main/assets/api/mission2_session-map_1.json
 * - app/src/main/assets/api/mission2_ai-assessments.json
 * - app/src/main/assets/snapshots/*.jpg (1280x1024)
 *
 * [실서버 연동 모드 (useFakeAssets = false)]
 * 1) POST /api/v1/auth/login (X-Terminal-Id)
 * 2) GET /api/v1/missions/{id}/session-maps (Bearer + X-Terminal-Id)
 * 3) GET /api/v1/missions/{id}/session-maps/{map_id}?max_points=20000&min_hits=1
 * 4) GET /api/v1/missions/{id}/ai-assessments?limit=500
 */
public class MissionDataRepository {

    public interface DataCallback<T> {
        void onSuccess(T data);
        void onError(String message);
    }

    private final Context appContext;
    private final Gson gson = new Gson();
    private final ExecutorService ioExecutor = Executors.newFixedThreadPool(2);
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    private boolean useFakeAssets = true; // 기본값: 서버 없이 assets/api/*.json 개발 모드
    private ApiModels.SessionMapDetail cachedSessionMap;
    private List<ApiModels.AiAssessmentDto> cachedAssessments = Collections.emptyList();

    public MissionDataRepository(Context context) {
        this.appContext = context.getApplicationContext();
    }

    public boolean isUseFakeAssets() {
        return useFakeAssets;
    }

    public void setUseFakeAssets(boolean useFakeAssets) {
        this.useFakeAssets = useFakeAssets;
    }

    @Nullable
    public ApiModels.SessionMapDetail getCachedSessionMap() {
        return cachedSessionMap;
    }

    public List<ApiModels.AiAssessmentDto> getCachedAssessments() {
        return cachedAssessments;
    }

    private final java.util.List<ApiModels.AiAssessmentDto> localCaptures = new java.util.ArrayList<>();

    public void addLocalCaptureAssessment(ApiModels.AiAssessmentDto item) {
        localCaptures.add(0, item);
        java.util.List<ApiModels.AiAssessmentDto> merged = new java.util.ArrayList<>(localCaptures);
        merged.addAll(cachedAssessments);
        cachedAssessments = merged;
    }

    /**
     * 세션 지도 본체 조회 (trajectory + radar_points)
     * - 실서버 모드: JWT가 없으면 자동 로그인 후, GET /session-maps 목록에서 최신 session_map_id를 자동 조회
     */
    public void loadSessionMap(int missionId, int preferredSessionMapId, int minHits,
                               DataCallback<ApiModels.SessionMapDetail> callback) {
        if (useFakeAssets) {
            ioExecutor.execute(() -> {
                try (InputStream is = appContext.getAssets().open("api/mission2_session-map_1.json");
                     InputStreamReader reader = new InputStreamReader(is, StandardCharsets.UTF_8)) {
                    ApiModels.SessionMapDetail detail = gson.fromJson(reader, ApiModels.SessionMapDetail.class);
                    cachedSessionMap = detail;
                    mainHandler.post(() -> callback.onSuccess(detail));
                } catch (Exception e) {
                    mainHandler.post(() -> callback.onError(
                            "assets/api/mission2_session-map_1.json 읽기 실패: " + e.getMessage()));
                }
            });
            return;
        }

        ensureLiveAuthenticated(() -> fetchLiveSessionMap(missionId, preferredSessionMapId, minHits, callback),
                callback::onError);
    }

    private interface ErrorConsumer {
        void onError(String message);
    }

    private void ensureLiveAuthenticated(Runnable onReady, ErrorConsumer onError) {
        String token = MissionWebSocketClient.getJwtToken();
        if (token != null && !token.isEmpty()) {
            onReady.run();
            return;
        }
        MissionWebSocketClient.authenticateAndConnect(appContext, new MissionWebSocketClient.AuthCallback() {
            @Override
            public void onAuthSuccess(ApiModels.LoginResponse loginRes) {
                onReady.run();
            }

            @Override
            public void onAuthError(String message) {
                onError.onError(message);
            }
        });
    }

    private void fetchLiveSessionMap(int missionId, int preferredSessionMapId, int minHits,
                                     DataCallback<ApiModels.SessionMapDetail> callback) {
        RescueApiService api = MissionWebSocketClient.createApiService();
        String bearer = "Bearer " + MissionWebSocketClient.getJwtToken();
        String terminalId = MissionWebSocketClient.getTerminalId();

        // 서버에 embedded(fire_vision) 세션이 어떤 session_map_id로 들어왔는지 목록부터 확인
        api.listSessionMaps(bearer, terminalId, missionId)
                .enqueue(new Callback<List<ApiModels.SessionMapSummary>>() {
                    @Override
                    public void onResponse(@NonNull Call<List<ApiModels.SessionMapSummary>> call,
                                           @NonNull Response<List<ApiModels.SessionMapSummary>> response) {
                        int targetMapId = preferredSessionMapId;
                        if (response.isSuccessful() && response.body() != null && !response.body().isEmpty()) {
                            // 가장 최근에 임포트된 세션 지도 사용
                            List<ApiModels.SessionMapSummary> summaries = response.body();
                            targetMapId = summaries.get(summaries.size() - 1).sessionMapId;
                        }
                        api.getSessionMapDetail(bearer, terminalId, missionId, targetMapId, 20000, Math.max(1, minHits))
                                .enqueue(new Callback<ApiModels.SessionMapDetail>() {
                                    @Override
                                    public void onResponse(@NonNull Call<ApiModels.SessionMapDetail> call2,
                                                           @NonNull Response<ApiModels.SessionMapDetail> res2) {
                                        if (res2.isSuccessful() && res2.body() != null) {
                                            cachedSessionMap = res2.body();
                                            callback.onSuccess(res2.body());
                                        } else {
                                            callback.onError("세션 지도 HTTP 오류 " + res2.code());
                                        }
                                    }

                                    @Override
                                    public void onFailure(@NonNull Call<ApiModels.SessionMapDetail> call2, @NonNull Throwable t) {
                                        callback.onError("세션 지도 네트워크 오류: " + t.getMessage());
                                    }
                                });
                    }

                    @Override
                    public void onFailure(@NonNull Call<List<ApiModels.SessionMapSummary>> call, @NonNull Throwable t) {
                        callback.onError("세션 지도 목록 조회 오류: " + t.getMessage());
                    }
                });
    }

    /**
     * Gemma AI 분석 결과 목록 조회 (미션 2: 168건, limit=500)
     */
    public void loadAiAssessments(int missionId, DataCallback<List<ApiModels.AiAssessmentDto>> callback) {
        if (useFakeAssets) {
            ioExecutor.execute(() -> {
                try (InputStream is = appContext.getAssets().open("api/mission2_ai-assessments.json");
                     InputStreamReader reader = new InputStreamReader(is, StandardCharsets.UTF_8)) {
                    Type listType = new TypeToken<List<ApiModels.AiAssessmentDto>>() {}.getType();
                    List<ApiModels.AiAssessmentDto> list = gson.fromJson(reader, listType);
                    java.util.List<ApiModels.AiAssessmentDto> merged = new java.util.ArrayList<>(localCaptures);
                    if (list != null) merged.addAll(list);
                    cachedAssessments = merged;
                    mainHandler.post(() -> callback.onSuccess(cachedAssessments));
                } catch (Exception e) {
                    mainHandler.post(() -> callback.onError(
                            "assets/api/mission2_ai-assessments.json 읽기 실패: " + e.getMessage()));
                }
            });
            return;
        }

        ensureLiveAuthenticated(() -> {
            RescueApiService api = MissionWebSocketClient.createApiService();
            String bearer = "Bearer " + MissionWebSocketClient.getJwtToken();
            String terminalId = MissionWebSocketClient.getTerminalId();

            api.getAiAssessments(bearer, terminalId, missionId, 500)
                    .enqueue(new Callback<List<ApiModels.AiAssessmentDto>>() {
                        @Override
                        public void onResponse(@NonNull Call<List<ApiModels.AiAssessmentDto>> call,
                                               @NonNull Response<List<ApiModels.AiAssessmentDto>> response) {
                            if (response.isSuccessful() && response.body() != null) {
                                java.util.List<ApiModels.AiAssessmentDto> merged = new java.util.ArrayList<>(localCaptures);
                                merged.addAll(response.body());
                                cachedAssessments = merged;
                                callback.onSuccess(cachedAssessments);
                            } else {
                                callback.onError("AI 분석 이력 HTTP 오류 " + response.code());
                            }
                        }

                        @Override
                        public void onFailure(@NonNull Call<List<ApiModels.AiAssessmentDto>> call, @NonNull Throwable t) {
                            callback.onError("AI 분석 이력 네트워크 오류: " + t.getMessage());
                        }
                    });
        }, callback::onError);
    }

    /**
     * 3.5장 스냅샷 이미지 로드
     * - 오프라인 패키지: snapshot_url("/static/snapshots/xxx.jpg")에서 파일명만 추출 → assets/snapshots/xxx.jpg 로드
     * - 실서버: http://<서버>:8000 + snapshot_url 로드
     */
    public void loadSnapshotBitmap(@Nullable String snapshotUrl, DataCallback<Bitmap> callback) {
        if (snapshotUrl == null || snapshotUrl.isEmpty()) {
            callback.onError("snapshot_url이 비어 있습니다.");
            return;
        }
        ioExecutor.execute(() -> {
            Bitmap bmp = null;
            if (useFakeAssets) {
                String fileName = snapshotUrl.substring(snapshotUrl.lastIndexOf('/') + 1);
                try (InputStream is = appContext.getAssets().open("snapshots/" + fileName)) {
                    bmp = BitmapFactory.decodeStream(is);
                } catch (Exception ignored) {
                }
            } else {
                try {
                    String fullUrl = snapshotUrl.startsWith("http")
                            ? snapshotUrl
                            : MissionWebSocketClient.getBaseUrl() + snapshotUrl;
                    HttpURLConnection conn = (HttpURLConnection) new URL(fullUrl).openConnection();
                    conn.setConnectTimeout(3000);
                    conn.setReadTimeout(3000);
                    try (InputStream is = conn.getInputStream()) {
                        bmp = BitmapFactory.decodeStream(is);
                    }
                } catch (Exception ignored) {
                }
            }
            Bitmap result = bmp;
            mainHandler.post(() -> {
                if (result != null) callback.onSuccess(result);
                else callback.onError("스냅샷 이미지를 불러올 수 없습니다: " + snapshotUrl);
            });
        });
    }
}