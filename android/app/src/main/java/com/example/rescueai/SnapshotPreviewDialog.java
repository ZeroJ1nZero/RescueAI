package com.example.rescueai;

import android.app.AlertDialog;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.InputStream;
import java.util.List;
import java.util.Locale;

/**
 * 공간지도 마커에 연결된 실제 현장 스냅샷(.jpg)과 Gemma 탐지 바운딩 박스(screen_box)를
 * 오버레이하여 보여주는 확대 미리보기 다이얼로그.
 */
public final class SnapshotPreviewDialog {

    private SnapshotPreviewDialog() {
    }

    public static Bitmap loadAnnotatedSnapshot(Context context,
                                               String snapshotFile,
                                               int srcImageWidth,
                                               int srcImageHeight,
                                               List<GemmaAssessment.DetectedObject> detectedObjects) {
        if (context == null || snapshotFile == null || snapshotFile.trim().isEmpty()) {
            return null;
        }
        try {
            Bitmap mutable;
            if (ServerImageCache.isServerPath(snapshotFile)) {
                // 서버 스냅샷: 캐시에 있을 때만 (없으면 호출한 쪽이 ServerImageCache.fetch 후 다시 부름)
                Bitmap cached = ServerImageCache.get(snapshotFile);
                if (cached == null) return null;
                mutable = cached.copy(Bitmap.Config.ARGB_8888, true);
            } else {
                String assetPath = snapshotFile.startsWith("gemma/") ? snapshotFile : ("gemma/" + snapshotFile);
                try (InputStream is = context.getAssets().open(assetPath)) {
                    Bitmap decoded = BitmapFactory.decodeStream(is);
                    if (decoded == null) return null;
                    mutable = decoded.copy(Bitmap.Config.ARGB_8888, true);
                    if (decoded != mutable) decoded.recycle();
                }
            }

            if (detectedObjects != null && !detectedObjects.isEmpty()) {
                Canvas canvas = new Canvas(mutable);
                float sx = mutable.getWidth() / (float) (srcImageWidth > 0 ? srcImageWidth : 640);
                float sy = mutable.getHeight() / (float) (srcImageHeight > 0 ? srcImageHeight : 480);

                Paint boxPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
                boxPaint.setStyle(Paint.Style.STROKE);
                boxPaint.setStrokeWidth(3.5f);

                Paint textBgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
                textBgPaint.setStyle(Paint.Style.FILL);

                Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
                textPaint.setColor(Color.WHITE);
                textPaint.setTextSize(20f);
                textPaint.setFakeBoldText(true);

                for (GemmaAssessment.DetectedObject obj : detectedObjects) {
                    if (obj == null || obj.screenBox == null || obj.screenBox.length < 4) continue;
                    float x1 = obj.screenBox[0] * sx;
                    float y1 = obj.screenBox[1] * sy;
                    float x2 = obj.screenBox[2] * sx;
                    float y2 = obj.screenBox[3] * sy;

                    int color = colorForClass(obj.objectClass);
                    boxPaint.setColor(color);
                    textBgPaint.setColor(color);

                    canvas.drawRect(x1, y1, x2, y2, boxPaint);
                    String label = obj.objectClass != null ? obj.objectClass : "object";
                    float tw = textPaint.measureText(label);
                    float labelTop = Math.max(0f, y1 - 26f);
                    canvas.drawRect(new RectF(x1, labelTop, x1 + tw + 12f, labelTop + 26f), textBgPaint);
                    canvas.drawText(label, x1 + 6f, labelTop + 20f, textPaint);
                }
            }
            return mutable;
        } catch (Exception e) {
            return null;
        }
    }

    public static void show(Context context, SpatialNode node) {
        if (context == null || node == null) return;
        int dp = (int) context.getResources().getDisplayMetrics().density;

        ScrollView scroll = new ScrollView(context);
        LinearLayout root = new LinearLayout(context);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(16 * dp, 12 * dp, 16 * dp, 12 * dp);
        scroll.addView(root);

        Bitmap bmp = loadAnnotatedSnapshot(
                context,
                node.getSnapshotFile(),
                node.getImageWidth(),
                node.getImageHeight(),
                node.getDetectedObjects());

        if (bmp != null) {
            ImageView iv = new ImageView(context);
            iv.setAdjustViewBounds(true);
            iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
            iv.setImageBitmap(bmp);
            root.addView(iv);
        } else {
            TextView tvNoImg = new TextView(context);
            tvNoImg.setText("연결된 스냅샷 이미지가 없습니다.");
            tvNoImg.setPadding(0, 12 * dp, 0, 12 * dp);
            root.addView(tvNoImg);
        }

        TextView tvMeta = new TextView(context);
        tvMeta.setPadding(0, 10 * dp, 0, 4 * dp);
        tvMeta.setTextSize(13f);
        tvMeta.setText(String.format(Locale.KOREA,
                "지도 좌표: X %.1fm / Y %.1fm (현재 위치에서 %.1fm)\n위험도: %s | 프레임 #%d | 관측 시각: %s",
                node.getPosXMeter(), node.getPosYMeter(), node.getCameraDistM(),
                node.getRiskLevel().getLabel(), node.getFrameId(), node.getObservedTime()));
        root.addView(tvMeta);

        if (!node.getSummary().isEmpty()) {
            TextView tvSummary = new TextView(context);
            tvSummary.setPadding(0, 6 * dp, 0, 4 * dp);
            tvSummary.setTextSize(13f);
            tvSummary.setText("상황 요약: " + node.getSummary());
            root.addView(tvSummary);
        }

        if (!node.getActionRecommendation().isEmpty()) {
            TextView tvRec = new TextView(context);
            tvRec.setPadding(0, 4 * dp, 0, 4 * dp);
            tvRec.setTextSize(13f);
            tvRec.setTextColor(Color.parseColor("#2563EB"));
            tvRec.setText("행동 권고: " + node.getActionRecommendation());
            root.addView(tvRec);
        }

        if (node.getSnapshotFile() != null) {
            TextView tvFile = new TextView(context);
            tvFile.setPadding(0, 6 * dp, 0, 0);
            tvFile.setTextSize(11f);
            tvFile.setTextColor(Color.GRAY);
            tvFile.setText("파일: " + node.getSnapshotFile());
            root.addView(tvFile);
        }

        new AlertDialog.Builder(context)
                .setTitle(node.getId() + " · " + node.getTitle())
                .setView(scroll)
                .setPositiveButton("닫기", null)
                .show();
    }

    private static int colorForClass(String cls) {
        if (cls == null) return Color.parseColor("#38BDF8");
        String lower = cls.toLowerCase(Locale.US);
        if (lower.contains("person") || lower.contains("human")) return Color.parseColor("#EF4444");
        if (lower.contains("fire") && !lower.contains("extinguisher")) return Color.parseColor("#F97316");
        return Color.parseColor("#EAB308");
    }
}
