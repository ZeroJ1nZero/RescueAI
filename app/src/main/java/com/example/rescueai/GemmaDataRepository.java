package com.example.rescueai;

import android.content.Context;

import java.io.InputStream;
import java.util.List;

/**
 * 로컬 SQLite DB에 저장된 Gemma AI 상황 판단 데이터를 조회하는 어댑터.
 */
public class GemmaDataRepository {

    private final Context context;
    private final RescueMapRepository mapRepository;

    public GemmaDataRepository(Context context) {
        this.context = context.getApplicationContext();
        this.mapRepository = new RescueMapRepository(this.context);
    }

    public List<GemmaAssessment> loadAssessments() {
        SpatialMapModels.SpatialMapSnapshot snapshot = mapRepository.loadActiveSpatialMapSnapshot();
        return snapshot.assessments;
    }

    public static class GemmaMapData {
        public List<GemmaAssessment> markers;
    }

    public InputStream openSnapshot(String snapshotFile) throws Exception {
        if (snapshotFile == null || snapshotFile.contains("..")
                || snapshotFile.startsWith("/")) {
            throw new IllegalArgumentException("잘못된 스냅샷 경로");
        }
        return context.getAssets().open("gemma/" + snapshotFile);
    }
}
