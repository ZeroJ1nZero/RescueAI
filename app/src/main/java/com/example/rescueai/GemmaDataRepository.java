
package com.example.rescueai;

import android.content.Context;

import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.lang.reflect.Type;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

public class GemmaDataRepository {

    private final Context context;
    private final Gson gson = new Gson();

    public GemmaDataRepository(Context context) {
        this.context = context.getApplicationContext();
    }

    public List<GemmaAssessment> loadAssessments() {
        List<GemmaAssessment> result = new ArrayList<>();

        try (InputStream input = context.getAssets()
                .open("gemma/map_data_20261213.json");
             InputStreamReader reader = new InputStreamReader(
                     input, StandardCharsets.UTF_8)) {

            Type type = new TypeToken<GemmaMapData>() {}.getType();
            GemmaMapData data = gson.fromJson(reader, type);

            if (data != null && data.markers != null) {
                result.addAll(data.markers);
            }

            android.util.Log.e(
                    "GemmaMap",
                    "JSON 로딩 확인: "
                            + (data == null ? "data=null"
                            : data.markers == null ? "markers=null"
                            : "탐지 건수=" + data.markers.size())
            );

            Collections.sort(result, Comparator.comparingLong(
                    item -> item.timestamp
            ));

        } catch (Exception e) {
            android.util.Log.e(
                    "GemmaRepository",
                    "Gemma 데이터 읽기 실패",
                    e
            );
        }

        return result;
    }

    public static class GemmaMapData {
        public List<GemmaAssessment> markers;
    }

    public InputStream openSnapshot(String snapshotFile)
            throws Exception {

        if (snapshotFile == null || snapshotFile.contains("..")
                || snapshotFile.startsWith("/")) {
            throw new IllegalArgumentException("잘못된 스냅샷 경로");
        }

        return context.getAssets().open(
                "gemma/" + snapshotFile
        );
    }
}
