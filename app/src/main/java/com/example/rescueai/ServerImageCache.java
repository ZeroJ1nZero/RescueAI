package com.example.rescueai;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Handler;
import android.os.Looper;
import android.util.LruCache;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;

/**
 * 서버 스냅샷(snapshot_url "/static/snapshots/...jpg") 메모리 캐시.
 * get()은 캐시에 있을 때만 바로 돌려주고, 없으면 fetch()로 받아 메인 스레드에서 콜백한다.
 */
public final class ServerImageCache {

    private static final LruCache<String, Bitmap> CACHE = new LruCache<String, Bitmap>(24 * 1024 * 1024) {
        @Override
        protected int sizeOf(String key, Bitmap value) { return value.getByteCount(); }
    };
    private static final Map<String, List<Runnable>> PENDING = new HashMap<>();
    private static final ExecutorService POOL = Executors.newFixedThreadPool(2);
    private static final OkHttpClient HTTP = new OkHttpClient();
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    private ServerImageCache() {}

    /** 서버에서 받아야 하는 경로인가 ("/static/..." 또는 http(s)) */
    public static boolean isServerPath(String path) {
        return path != null && (path.startsWith("/") || path.startsWith("http://") || path.startsWith("https://"));
    }

    public static String url(String path) {
        return path.startsWith("http") ? path : MissionWebSocketClient.getBaseUrl() + path;
    }

    public static Bitmap get(String path) {
        return path == null ? null : CACHE.get(url(path));
    }

    /** 받아서 캐시에 넣은 뒤 onLoaded (메인 스레드). 실패하면 부르지 않음 */
    public static void fetch(String path, Runnable onLoaded) {
        if (path == null) return;
        final String u = url(path);
        if (CACHE.get(u) != null) {
            if (onLoaded != null) MAIN.post(onLoaded);
            return;
        }
        synchronized (PENDING) {
            List<Runnable> waiting = PENDING.get(u);
            if (waiting != null) {
                if (onLoaded != null) waiting.add(onLoaded);
                return;
            }
            waiting = new ArrayList<>();
            if (onLoaded != null) waiting.add(onLoaded);
            PENDING.put(u, waiting);
        }
        POOL.execute(() -> {
            Bitmap bmp = null;
            try (Response r = HTTP.newCall(new Request.Builder().url(u).build()).execute()) {
                if (r.isSuccessful() && r.body() != null) bmp = BitmapFactory.decodeStream(r.body().byteStream());
            } catch (Exception ignored) {
                // 서버 연결 실패: 썸네일 없이 표시
            }
            List<Runnable> done;
            synchronized (PENDING) { done = PENDING.remove(u); }
            if (bmp != null) {
                CACHE.put(u, bmp);
                if (done != null) for (Runnable cb : done) MAIN.post(cb);
            }
        });
    }
}
