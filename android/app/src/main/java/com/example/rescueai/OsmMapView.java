package com.example.rescueai;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.RectF;
import android.os.Handler;
import android.os.Looper;
import android.util.AttributeSet;
import android.util.LruCache;
import android.view.GestureDetector;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;

import androidx.annotation.Nullable;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;

/**
 * OpenStreetMap 타일 지도 (API 키 불필요) + 현장 설정용 덧그림.
 *
 * - 배경: tile.openstreetmap.org 래스터 타일 (Web Mercator). 19단계까지 받고 그 이상은 확대해 그린다.
 *   OSM 타일 이용 정책에 따라 앱을 밝히는 User-Agent를 보내고, 받은 타일은 메모리에 두며 "© OpenStreetMap" 표기를 한다.
 * - 덧그림: 건물 외곽선(그리는 중이면 열린 선), 내 위치(GPS), 진입점 + 방향 화살표, 참고 점(마지막 대원 위치).
 * - 손가락: 끌기 = 이동, 두 손가락 = 확대·축소, 탭 = 리스너(위경도). 방향 화살표 끝을 끌면 방향이 돈다.
 */
public class OsmMapView extends View {

    public interface Listener {
        /** 지도를 탭함 (끌기·확대가 아닌 짧은 탭) */
        void onTap(double lat, double lon);

        /** 화살표 끝을 끌어 방향이 바뀜 (진북 기준 시계 방향, 도) */
        default void onHeadingChanged(double headingDeg) { }
    }

    private static final String TILE_URL = "https://tile.openstreetmap.org/%d/%d/%d.png";
    private static final String USER_AGENT = "RescueAI-FireCommand/1.0 (capstone student project; Android)";
    private static final int TILE = 256;
    private static final int MAX_TILE_ZOOM = 19;
    private static final double MAX_ZOOM = 22, MIN_ZOOM = 3;

    private final OkHttpClient http = new OkHttpClient();
    private final ExecutorService pool = Executors.newFixedThreadPool(4);
    private final Handler main = new Handler(Looper.getMainLooper());
    private final LruCache<String, Bitmap> tiles = new LruCache<String, Bitmap>(48 * 1024 * 1024) {
        @Override
        protected int sizeOf(String key, Bitmap value) { return value.getByteCount(); }
    };
    private final Set<String> loading = new HashSet<>();
    private final Set<String> failed = new HashSet<>();

    private double centerLat = 37.5665, centerLon = 126.9780, zoom = 17;

    private final Paint tilePaint = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final Paint emptyTile = new Paint();
    private final Paint outlineStroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint outlineFill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint vertexPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint mePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint entryPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint arrowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint hintPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pathPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint attribution = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint attributionBg = new Paint();

    private List<double[]> outline = new ArrayList<>();
    private boolean outlineClosed = true;
    private double[] me;           // 내 위치 (GPS)
    private double[] entry;        // 진입점 / 찍은 대원 위치
    private Double headingDeg;     // 화살표 방향
    private double[] hint;         // 참고 점 (마지막 대원 위치)
    private String hintLabel;
    private List<double[]> path = new ArrayList<>();
    private boolean draggingArrow;

    private final ScaleGestureDetector scaleDetector;
    private final GestureDetector gestureDetector;
    private Listener listener;

    public OsmMapView(Context context) { this(context, null); }

    public OsmMapView(Context context, @Nullable AttributeSet attrs) {
        super(context, attrs);
        emptyTile.setColor(Color.parseColor("#E5E3DF"));
        outlineStroke.setStyle(Paint.Style.STROKE);
        outlineStroke.setStrokeWidth(6f);
        outlineStroke.setColor(Color.parseColor("#E8590C"));
        outlineFill.setStyle(Paint.Style.FILL);
        outlineFill.setColor(Color.parseColor("#33E8590C"));
        vertexPaint.setColor(Color.parseColor("#E8590C"));
        mePaint.setStyle(Paint.Style.FILL);
        entryPaint.setStyle(Paint.Style.FILL);
        entryPaint.setColor(Color.parseColor("#1971C2"));
        arrowPaint.setColor(Color.parseColor("#1971C2"));
        arrowPaint.setStrokeWidth(8f);
        arrowPaint.setStrokeCap(Paint.Cap.ROUND);
        arrowPaint.setStyle(Paint.Style.FILL_AND_STROKE);
        hintPaint.setColor(Color.parseColor("#7048E8"));
        hintPaint.setTextSize(30f);
        hintPaint.setFakeBoldText(true);
        pathPaint.setColor(Color.parseColor("#AA7048E8"));
        pathPaint.setStyle(Paint.Style.STROKE);
        pathPaint.setStrokeWidth(5f);
        attribution.setColor(Color.parseColor("#333333"));
        attribution.setTextSize(24f);
        attributionBg.setColor(Color.parseColor("#CCFFFFFF"));

        scaleDetector = new ScaleGestureDetector(context, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
            @Override
            public boolean onScale(ScaleGestureDetector d) {
                zoomAround(Math.log(d.getScaleFactor()) / Math.log(2), d.getFocusX(), d.getFocusY());
                return true;
            }
        });
        gestureDetector = new GestureDetector(context, new GestureDetector.SimpleOnGestureListener() {
            @Override
            public boolean onScroll(MotionEvent e1, MotionEvent e2, float dx, float dy) {
                double[] c = toWorld(centerLat, centerLon);
                double[] ll = fromWorld(c[0] + dx, c[1] + dy);
                centerLat = ll[0];
                centerLon = ll[1];
                invalidate();
                return true;
            }

            @Override
            public boolean onSingleTapUp(MotionEvent e) {
                if (listener != null) {
                    double[] ll = screenToLatLon(e.getX(), e.getY());
                    listener.onTap(ll[0], ll[1]);
                }
                return true;
            }

            @Override
            public boolean onDoubleTap(MotionEvent e) {
                zoomAround(1, e.getX(), e.getY());
                return true;
            }
        });
    }

    // ------------------------------------------------------------ 상태

    public void setListener(Listener l) { listener = l; }

    public void setCenter(double lat, double lon, @Nullable Double z) {
        centerLat = lat;
        centerLon = lon;
        if (z != null) zoom = Math.max(MIN_ZOOM, Math.min(MAX_ZOOM, z));
        invalidate();
    }

    public double centerLat() { return centerLat; }
    public double centerLon() { return centerLon; }

    public void setOutline(List<double[]> pts, boolean closed) {
        outline = new ArrayList<>(pts);
        outlineClosed = closed;
        invalidate();
    }

    public void setMyLocation(@Nullable double[] latLon) { me = latLon; invalidate(); }

    public void setEntry(@Nullable double[] latLon, @Nullable Double heading) {
        entry = latLon;
        headingDeg = heading;
        invalidate();
    }

    public void setHint(@Nullable double[] latLon, @Nullable String label) {
        hint = latLon;
        hintLabel = label;
        invalidate();
    }

    public void setPath(List<double[]> pts) { path = new ArrayList<>(pts); invalidate(); }

    /** 외곽선 전체가 보이게 */
    public void fitOutline() {
        if (outline.size() < 2 || getWidth() == 0) return;
        double minX = Double.MAX_VALUE, minY = Double.MAX_VALUE, maxX = -Double.MAX_VALUE, maxY = -Double.MAX_VALUE;
        double saved = zoom;
        zoom = 20;
        for (double[] p : outline) {
            double[] w = toWorld(p[0], p[1]);
            minX = Math.min(minX, w[0]); maxX = Math.max(maxX, w[0]);
            minY = Math.min(minY, w[1]); maxY = Math.max(maxY, w[1]);
        }
        double fit = Math.min((getWidth() * 0.7) / Math.max(maxX - minX, 1), (getHeight() * 0.7) / Math.max(maxY - minY, 1));
        double[] c = fromWorld((minX + maxX) / 2, (minY + maxY) / 2);
        zoom = Math.max(MIN_ZOOM, Math.min(MAX_ZOOM, 20 + Math.log(fit) / Math.log(2)));
        if (Double.isNaN(zoom)) zoom = saved;
        centerLat = c[0];
        centerLon = c[1];
        invalidate();
    }

    // ------------------------------------------------------------ 좌표 (Web Mercator, 현재 zoom의 세계 픽셀)

    private double worldSize() { return TILE * Math.pow(2, zoom); }

    private double[] toWorld(double lat, double lon) {
        double s = worldSize();
        double x = (lon + 180) / 360 * s;
        double sin = Math.sin(Math.toRadians(Math.max(-85.0511, Math.min(85.0511, lat))));
        double y = (0.5 - Math.log((1 + sin) / (1 - sin)) / (4 * Math.PI)) * s;
        return new double[]{x, y};
    }

    private double[] fromWorld(double x, double y) {
        double s = worldSize();
        double lon = x / s * 360 - 180;
        double n = Math.PI - 2 * Math.PI * y / s;
        double lat = Math.toDegrees(Math.atan(Math.sinh(n)));
        return new double[]{lat, lon};
    }

    public float[] toScreen(double lat, double lon) {
        double[] c = toWorld(centerLat, centerLon), w = toWorld(lat, lon);
        return new float[]{(float) (w[0] - c[0] + getWidth() / 2.0), (float) (w[1] - c[1] + getHeight() / 2.0)};
    }

    public double[] screenToLatLon(float x, float y) {
        double[] c = toWorld(centerLat, centerLon);
        return fromWorld(c[0] + x - getWidth() / 2.0, c[1] + y - getHeight() / 2.0);
    }

    /** 화면 1픽셀이 몇 m인지 (중심 위도 기준) */
    public double metersPerPixel() {
        return Math.cos(Math.toRadians(centerLat)) * 2 * Math.PI * 6378137.0 / worldSize();
    }

    private void zoomAround(double dz, float fx, float fy) {
        double[] before = screenToLatLon(fx, fy);
        zoom = Math.max(MIN_ZOOM, Math.min(MAX_ZOOM, zoom + dz));
        // 손가락 아래 지점이 그대로 있게 중심을 옮김
        float[] after = toScreen(before[0], before[1]);
        double[] c = toWorld(centerLat, centerLon);
        double[] ll = fromWorld(c[0] + after[0] - fx, c[1] + after[1] - fy);
        centerLat = ll[0];
        centerLon = ll[1];
        invalidate();
    }

    public void zoomBy(double dz) { zoomAround(dz, getWidth() / 2f, getHeight() / 2f); }

    // ------------------------------------------------------------ 그리기

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        drawTiles(canvas);
        drawPath(canvas);
        drawOutline(canvas);
        if (hint != null) {
            float[] h = toScreen(hint[0], hint[1]);
            canvas.drawCircle(h[0], h[1], 14f, hintPaint);
            if (hintLabel != null) canvas.drawText(hintLabel, h[0] + 20f, h[1] - 14f, hintPaint);
        }
        if (me != null) {
            float[] m = toScreen(me[0], me[1]);
            mePaint.setColor(Color.WHITE);
            canvas.drawCircle(m[0], m[1], 16f, mePaint);
            mePaint.setColor(Color.parseColor("#2F9E44"));
            canvas.drawCircle(m[0], m[1], 11f, mePaint);
        }
        drawEntry(canvas);
        String text = "© OpenStreetMap contributors";
        float w = attribution.measureText(text);
        canvas.drawRect(getWidth() - w - 20f, getHeight() - 36f, getWidth(), getHeight(), attributionBg);
        canvas.drawText(text, getWidth() - w - 10f, getHeight() - 10f, attribution);
    }

    private void drawTiles(Canvas canvas) {
        int tz = (int) Math.min(MAX_TILE_ZOOM, Math.floor(zoom));
        double scale = Math.pow(2, zoom - tz);
        double size = TILE * scale;
        double[] c = toWorld(centerLat, centerLon);
        double left = c[0] - getWidth() / 2.0, top = c[1] - getHeight() / 2.0;
        int n = 1 << tz;
        int x0 = (int) Math.floor(left / size), x1 = (int) Math.floor((left + getWidth()) / size);
        int y0 = (int) Math.max(0, Math.floor(top / size)), y1 = (int) Math.min(n - 1, Math.floor((top + getHeight()) / size));
        Rect src = new Rect(0, 0, TILE, TILE);
        for (int ty = y0; ty <= y1; ty++) {
            for (int tx = x0; tx <= x1; tx++) {
                int wx = ((tx % n) + n) % n;
                RectF dst = new RectF((float) (tx * size - left), (float) (ty * size - top),
                        (float) ((tx + 1) * size - left) + 1, (float) ((ty + 1) * size - top) + 1);
                Bitmap b = tile(tz, wx, ty);
                if (b != null) canvas.drawBitmap(b, src, dst, tilePaint);
                else canvas.drawRect(dst, emptyTile);
            }
        }
    }

    @Nullable
    private Bitmap tile(int z, int x, int y) {
        String key = z + "/" + x + "/" + y;
        Bitmap b = tiles.get(key);
        if (b != null || loading.contains(key) || failed.contains(key)) return b;
        loading.add(key);
        pool.execute(() -> {
            Bitmap got = null;
            Request req = new Request.Builder().url(String.format(java.util.Locale.ROOT, TILE_URL, z, x, y))
                    .header("User-Agent", USER_AGENT).build();
            try (Response r = http.newCall(req).execute()) {
                if (r.isSuccessful() && r.body() != null) got = BitmapFactory.decodeStream(r.body().byteStream());
            } catch (IOException ignored) {
                // 오프라인: 회색 타일로 둠 (외곽선·진입점 찍기는 계속 가능)
            }
            final Bitmap result = got;
            main.post(() -> {
                loading.remove(key);
                if (result != null) tiles.put(key, result); else failed.add(key);
                invalidate();
            });
        });
        return null;
    }

    private void drawOutline(Canvas canvas) {
        if (outline.isEmpty()) return;
        Path p = new Path();
        for (int i = 0; i < outline.size(); i++) {
            float[] s = toScreen(outline.get(i)[0], outline.get(i)[1]);
            if (i == 0) p.moveTo(s[0], s[1]); else p.lineTo(s[0], s[1]);
        }
        if (outlineClosed && outline.size() >= 3) {
            p.close();
            canvas.drawPath(p, outlineFill);
        }
        canvas.drawPath(p, outlineStroke);
        if (!outlineClosed) {
            for (int i = 0; i < outline.size(); i++) {
                float[] s = toScreen(outline.get(i)[0], outline.get(i)[1]);
                canvas.drawCircle(s[0], s[1], i == 0 ? 14f : 10f, vertexPaint);
            }
        }
    }

    private void drawPath(Canvas canvas) {
        if (path.size() < 2) return;
        Path p = new Path();
        for (int i = 0; i < path.size(); i++) {
            float[] s = toScreen(path.get(i)[0], path.get(i)[1]);
            if (i == 0) p.moveTo(s[0], s[1]); else p.lineTo(s[0], s[1]);
        }
        canvas.drawPath(p, pathPaint);
    }

    private float[] arrowTip() {
        float[] s = toScreen(entry[0], entry[1]);
        double h = Math.toRadians(headingDeg);
        return new float[]{s[0] + (float) Math.sin(h) * 130f, s[1] - (float) Math.cos(h) * 130f};
    }

    private void drawEntry(Canvas canvas) {
        if (entry == null) return;
        float[] s = toScreen(entry[0], entry[1]);
        if (headingDeg != null) {
            float[] t = arrowTip();
            canvas.drawLine(s[0], s[1], t[0], t[1], arrowPaint);
            double h = Math.toRadians(headingDeg);
            float dx = (float) Math.sin(h), dy = (float) -Math.cos(h);
            Path head = new Path();
            head.moveTo(t[0] + dx * 30f, t[1] + dy * 30f);
            head.lineTo(t[0] - dy * 22f, t[1] + dx * 22f);
            head.lineTo(t[0] + dy * 22f, t[1] - dx * 22f);
            head.close();
            canvas.drawPath(head, arrowPaint);
            entryPaint.setColor(Color.parseColor("#331971C2"));
            canvas.drawCircle(t[0], t[1], 46f, entryPaint);  // 끌 수 있는 손잡이
        }
        entryPaint.setColor(Color.WHITE);
        canvas.drawCircle(s[0], s[1], 20f, entryPaint);
        entryPaint.setColor(Color.parseColor("#1971C2"));
        canvas.drawCircle(s[0], s[1], 14f, entryPaint);
    }

    // ------------------------------------------------------------ 터치

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (entry != null && headingDeg != null) {
            int action = event.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN) {
                float[] t = arrowTip();
                draggingArrow = Math.hypot(event.getX() - t[0], event.getY() - t[1]) < 70;
            }
            if (draggingArrow) {
                if (action == MotionEvent.ACTION_MOVE || action == MotionEvent.ACTION_UP) {
                    float[] s = toScreen(entry[0], entry[1]);
                    double h = Math.toDegrees(Math.atan2(event.getX() - s[0], -(event.getY() - s[1])));
                    headingDeg = (h + 360) % 360;
                    if (listener != null) listener.onHeadingChanged(headingDeg);
                    invalidate();
                }
                if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) draggingArrow = false;
                return true;
            }
        }
        scaleDetector.onTouchEvent(event);
        gestureDetector.onTouchEvent(event);
        return true;
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        pool.shutdownNow();
        main.removeCallbacksAndMessages(null);
    }
}
