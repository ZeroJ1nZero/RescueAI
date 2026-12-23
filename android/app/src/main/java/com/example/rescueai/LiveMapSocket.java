package com.example.rescueai;

import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.util.concurrent.TimeUnit;

import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.WebSocket;
import okhttp3.WebSocketListener;

/**
 * 작전 WebSocket (명세 6장 URL, 10.5 이벤트). 끊기면 2초 뒤 다시 연결하고, 다시 열리면 onConnected(true, reconnect=true).
 * 이벤트는 메인 스레드로 넘긴다.
 */
public class LiveMapSocket {

    public interface Listener {
        void onConnected(boolean connected, boolean reconnect);
        void onEvent(String type, JsonObject event);
    }

    private static final String TAG = "LiveMapSocket";
    private static final long RETRY_MS = 2000;

    private final OkHttpClient client = new OkHttpClient.Builder()
            .readTimeout(0, TimeUnit.MILLISECONDS)
            .pingInterval(15, TimeUnit.SECONDS)
            .build();
    private final Handler main = new Handler(Looper.getMainLooper());
    private final String url;
    private final Listener listener;
    private WebSocket socket;
    private boolean closed;
    private boolean everOpened;

    public LiveMapSocket(String baseUrl, int missionId, String token, Listener listener) {
        this.url = baseUrl.replace("http://", "ws://").replace("https://", "wss://")
                + "/ws/missions/" + missionId + "/dashboard?token=" + token;
        this.listener = listener;
    }

    public void connect() {
        closed = false;
        open();
    }

    private void open() {
        if (closed) return;
        socket = client.newWebSocket(new Request.Builder().url(url).build(), new WebSocketListener() {
            @Override
            public void onOpen(@NonNull WebSocket ws, @NonNull Response response) {
                boolean reconnect = everOpened;
                everOpened = true;
                main.post(() -> { if (!closed) listener.onConnected(true, reconnect); });
            }

            @Override
            public void onMessage(@NonNull WebSocket ws, @NonNull String text) {
                JsonObject e;
                try {
                    e = JsonParser.parseString(text).getAsJsonObject();
                } catch (Exception ex) {
                    return;  // "PONG" 등
                }
                String type = e.has("type") && !e.get("type").isJsonNull() ? e.get("type").getAsString() : "";
                main.post(() -> { if (!closed) listener.onEvent(type, e); });
            }

            @Override
            public void onClosed(@NonNull WebSocket ws, int code, @NonNull String reason) {
                lost(ws, "closed " + code);
            }

            @Override
            public void onFailure(@NonNull WebSocket ws, @NonNull Throwable t, @Nullable Response response) {
                lost(ws, t.getClass().getSimpleName() + ": " + t.getMessage());
            }
        });
    }

    private void lost(WebSocket ws, String why) {
        Log.w(TAG, "WebSocket lost: " + why);
        main.post(() -> {
            if (closed || ws != socket) return;
            listener.onConnected(false, false);
            main.postDelayed(this::open, RETRY_MS);
        });
    }

    public void close() {
        closed = true;
        main.removeCallbacksAndMessages(null);
        if (socket != null) socket.close(1000, "bye");
        socket = null;
    }
}
