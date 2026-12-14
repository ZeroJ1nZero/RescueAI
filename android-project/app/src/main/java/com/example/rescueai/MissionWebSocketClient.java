package com.example.rescueai;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.json.JSONObject;

import java.util.concurrent.TimeUnit;

import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.WebSocket;
import okhttp3.WebSocketListener;
import retrofit2.Call;
import retrofit2.Callback;
import retrofit2.Retrofit;
import retrofit2.converter.gson.GsonConverterFactory;

public class MissionWebSocketClient {

    private static final String TAG = "MissionWebSocket";
    private static final String PREF_NAME = "rescue_ai_prefs";

    private static String baseUrl = "http://10.0.2.2:8000";
    private static String terminalId = "TAB-HQ-001";
    private static String serviceNumber = "FIRE-CMD-101";
    private static String pinCode = "123456";
    private static int missionId = 2; // 미션 2 ("UPO 연기 레이더 시험") 기본값
    private static String jwtToken = "";

    public interface AuthCallback {
        void onAuthSuccess(ApiModels.LoginResponse loginRes);
        void onAuthError(String message);
    }

    public interface RealtimeEventListener {
        void onConnectionEstablished(String officer, String role, String message);
        void onAiMarkerAlert(int assessmentId, long timestamp, String hazardLevel,
                             String poiType, String title, String summary,
                             String actionRecommendation, float coordX, float coordY,
                             @Nullable String snapshotUrl);
        void onAssessmentsImported(int count, int alertCount, String message);
        void onConnectionStateChanged(boolean isConnected);
    }

    private final OkHttpClient okHttpClient;
    private WebSocket webSocket;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private RealtimeEventListener listener;

    public MissionWebSocketClient() {
        this.okHttpClient = new OkHttpClient.Builder()
                .readTimeout(0, TimeUnit.MILLISECONDS)
                .pingInterval(15, TimeUnit.SECONDS)
                .build();
    }

    public static RescueApiService createApiService() {
        String safeUrl = baseUrl.endsWith("/") ? baseUrl : (baseUrl + "/");
        Retrofit retrofit = new Retrofit.Builder()
                .baseUrl(safeUrl)
                .addConverterFactory(GsonConverterFactory.create())
                .build();
        return retrofit.create(RescueApiService.class);
    }

    public static void loadSavedConfig(Context context) {
        SharedPreferences prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE);
        baseUrl = prefs.getString("base_url", baseUrl);
        terminalId = prefs.getString("terminal_id", terminalId);
        missionId = prefs.getInt("mission_id", missionId);
        jwtToken = prefs.getString("jwt_token", jwtToken);
    }

    public static void authenticateAndConnect(Context context, AuthCallback callback) {
        SharedPreferences prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE);
        prefs.edit()
                .putString("base_url", baseUrl)
                .putString("terminal_id", terminalId)
                .putInt("mission_id", missionId)
                .apply();

        RescueApiService api = createApiService();
        api.login(terminalId, new ApiModels.LoginRequest(serviceNumber, pinCode))
                .enqueue(new Callback<ApiModels.LoginResponse>() {
                    @Override
                    public void onResponse(@NonNull Call<ApiModels.LoginResponse> call,
                                           @NonNull retrofit2.Response<ApiModels.LoginResponse> response) {
                        if (response.isSuccessful() && response.body() != null && response.body().accessToken != null) {
                            jwtToken = response.body().accessToken;
                            prefs.edit()
                                    .putString("jwt_token", jwtToken)
                                    .putString("base_url", baseUrl)
                                    .putString("terminal_id", terminalId)
                                    .putInt("mission_id", missionId)
                                    .apply();
                            if (callback != null) callback.onAuthSuccess(response.body());
                        } else if (callback != null) {
                            callback.onAuthError("로그인 실패 HTTP " + response.code());
                        }
                    }

                    @Override
                    public void onFailure(@NonNull Call<ApiModels.LoginResponse> call, @NonNull Throwable t) {
                        if (callback != null) callback.onAuthError("네트워크 오류: " + t.getMessage());
                    }
                });
    }

    public void connect(int targetMissionId, String token, RealtimeEventListener eventListener) {
        this.listener = eventListener;
        jwtToken = token;
        disconnect();

        String cleanBase = baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
        String wsUrl = cleanBase.replace("http://", "ws://").replace("https://", "wss://")
                + "/ws/missions/" + targetMissionId + "/dashboard?token=" + token;

        Request request = new Request.Builder()
                .url(wsUrl)
                .addHeader("X-Terminal-Id", terminalId)
                .build();

        webSocket = okHttpClient.newWebSocket(request, new WebSocketListener() {
            @Override
            public void onOpen(@NonNull WebSocket ws, @NonNull Response response) {
                mainHandler.post(() -> { if (listener != null) listener.onConnectionStateChanged(true); });
            }

            @Override
            public void onMessage(@NonNull WebSocket ws, @NonNull String text) {
                if ("PONG".equalsIgnoreCase(text)) return;
                parseRealtimeMessage(text);
            }

            @Override
            public void onFailure(@NonNull WebSocket ws, @NonNull Throwable t, @Nullable Response response) {
                mainHandler.post(() -> { if (listener != null) listener.onConnectionStateChanged(false); });
            }
        });
    }

    private void parseRealtimeMessage(String jsonText) {
        try {
            JSONObject root = new JSONObject(jsonText);
            String type = root.optString("type", "");

            if ("CONNECTION_ESTABLISHED".equals(type)) {
                String officer = root.optString("officer", "");
                String role = root.optString("role", "");
                String msg = root.optString("message", "");
                mainHandler.post(() -> { if (listener != null) listener.onConnectionEstablished(officer, role, msg); });
            } else if ("AI_MARKER_ALERT".equals(type)) {
                int id = root.optInt("assessment_id", 0);
                long ts = root.optLong("timestamp", System.currentTimeMillis());
                String hazard = root.optString("hazard_level", "UNKNOWN");
                String poi = root.optString("poi_type", "OBSTACLE_HAZARD");
                String title = root.optString("title", "");
                String summary = root.optString("summary", "");
                String action = root.optString("action_recommendation", "");
                String snap = root.isNull("snapshot_url") ? null : root.optString("snapshot_url");
                JSONObject coord = root.optJSONObject("coord");
                float cx = (coord != null) ? (float) coord.optDouble("x", 0.0) : 0f;
                float cy = (coord != null) ? (float) coord.optDouble("y", 0.0) : 0f;

                mainHandler.post(() -> {
                    if (listener != null) {
                        listener.onAiMarkerAlert(id, ts, hazard, poi, title, summary, action, cx, cy, snap);
                    }
                });
            } else if ("ASSESSMENTS_IMPORTED".equals(type)) {
                int count = root.optInt("count", 0);
                int alertCount = root.optInt("alert_count", 0);
                String msg = root.optString("message", "새 분석 결과가 저장되었습니다.");
                mainHandler.post(() -> { if (listener != null) listener.onAssessmentsImported(count, alertCount, msg); });
            }
        } catch (Exception e) {
            Log.e(TAG, "WebSocket JSON parse error: " + e.getMessage());
        }
    }

    public void disconnect() {
        if (webSocket != null) {
            webSocket.close(1000, "Client closing");
            webSocket = null;
        }
    }

    public static String getBaseUrl() { return baseUrl; }
    public static void setBaseUrl(String url) { baseUrl = url; }
    public static String getTerminalId() { return terminalId; }
    public static void setTerminalId(String id) { terminalId = id; }
    public static int getMissionId() { return missionId; }
    public static void setMissionId(int id) { missionId = id; }
    public static String getJwtToken() { return jwtToken; }
    public static void setJwtToken(String token) { jwtToken = token; }
}