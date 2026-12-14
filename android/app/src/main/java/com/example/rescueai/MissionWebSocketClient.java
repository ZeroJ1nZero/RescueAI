package com.example.rescueai;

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
import retrofit2.Retrofit;
import retrofit2.converter.gson.GsonConverterFactory;

/**
 * 연암소방대 FastAPI 백엔드 연동 매니저 (package: com.example.capston)
 */
public class MissionWebSocketClient {

    private static final String TAG = "MissionWebSocket";
    private static String baseUrl = "http://10.0.2.2:8000";
    private static String terminalId = "TAB-HQ-001";
    private static String jwtToken = "";

    public interface RealtimeEventListener {
        void onLocationUpdate(float x, float y, float z, int frameId, float yaw);
        void onAiMarkerAlert(String markerId, String poiType, String hazardLevel,
                             String description, float x, float y, float distanceM, float tempC);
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
        Retrofit retrofit = new Retrofit.Builder()
                .baseUrl(baseUrl)
                .addConverterFactory(GsonConverterFactory.create())
                .build();
        return retrofit.create(RescueApiService.class);
    }

    public void connect(int missionId, String token, RealtimeEventListener eventListener) {
        this.listener = eventListener;
        jwtToken = token;

        String wsUrl = baseUrl.replace("http://", "ws://").replace("https://", "wss://")
                + "/ws/missions/" + missionId + "/dashboard?token=" + token;

        Request request = new Request.Builder()
                .url(wsUrl)
                .addHeader("X-Terminal-Id", terminalId)
                .build();

        webSocket = okHttpClient.newWebSocket(request, new WebSocketListener() {
            @Override
            public void onOpen(@NonNull WebSocket webSocket, @NonNull Response response) {
                Log.i(TAG, "WebSocket Connected to Mission #" + missionId);
                mainHandler.post(() -> {
                    if (listener != null) listener.onConnectionStateChanged(true);
                });
            }

            @Override
            public void onMessage(@NonNull WebSocket webSocket, @NonNull String text) {
                parseRealtimeMessage(text);
            }

            @Override
            public void onFailure(@NonNull WebSocket webSocket, @NonNull Throwable t, @Nullable Response response) {
                mainHandler.post(() -> {
                    if (listener != null) listener.onConnectionStateChanged(false);
                });
            }
        });
    }

    /** 서버 이벤트는 "type" 키 (명세 6·10장). AI_MARKER_ALERT의 위치는 coord{x,y,z} (m) */
    private void parseRealtimeMessage(String jsonText) {
        try {
            JSONObject root = new JSONObject(jsonText);
            String eventType = root.optString("type", root.optString("event", ""));
            if ("AI_MARKER_ALERT".equals(eventType)) {
                JSONObject coord = root.optJSONObject("coord");
                String markerId = "#" + root.optInt("assessment_id", 0);
                String poiType = root.optString("poi_type", "");
                String hazardLevel = root.optString("hazard_level", "");
                String desc = root.optString("summary", "");
                float x = coord != null ? (float) coord.optDouble("x", 0) : 0f;
                float y = coord != null ? (float) coord.optDouble("y", 0) : 0f;
                mainHandler.post(() -> {
                    if (listener != null) {
                        listener.onAiMarkerAlert(markerId, poiType, hazardLevel, desc, x, y, Float.NaN, Float.NaN);
                    }
                });
            }
        } catch (Exception e) {
            Log.e(TAG, "Failed to parse WebSocket JSON: " + e.getMessage());
        }
    }

    public void disconnect() {
        if (webSocket != null) {
            webSocket.close(1000, "Client closing");
            webSocket = null;
        }
    }

    /** 서버 주소 (에뮬레이터 http://10.0.2.2:8000, 실기기는 서버 PC의 Wi-Fi IP). 설정 화면에서 바꾸고 저장 */
    public static String getBaseUrl() { return baseUrl; }
    public static void setBaseUrl(String url) {
        if (url == null) return;
        String u = url.trim();
        if (u.isEmpty()) return;
        if (!u.startsWith("http://") && !u.startsWith("https://")) u = "http://" + u;
        while (u.endsWith("/")) u = u.substring(0, u.length() - 1);
        baseUrl = u;
    }

    private static final String PREFS = "rescue_server";

    public static void loadBaseUrl(android.content.Context c) {
        setBaseUrl(c.getSharedPreferences(PREFS, android.content.Context.MODE_PRIVATE).getString("base_url", baseUrl));
    }

    public static void saveBaseUrl(android.content.Context c, String url) {
        setBaseUrl(url);
        c.getSharedPreferences(PREFS, android.content.Context.MODE_PRIVATE).edit().putString("base_url", baseUrl).apply();
    }

    public static String getTerminalId() { return terminalId; }
    public static void setTerminalId(String id) { terminalId = id; }
    public static String getJwtToken() { return jwtToken; }
    public static void setJwtToken(String token) { jwtToken = token; }
}