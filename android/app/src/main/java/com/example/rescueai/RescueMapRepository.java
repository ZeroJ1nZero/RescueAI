package com.example.rescueai;

import android.content.ContentValues;
import android.content.Context;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.util.Log;

import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.lang.reflect.Type;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * 서버/Gemma와 동일한 데이터 형식을 로컬 SQLite DB에 적재·조회·수정하는 리포지토리.
 * - 최초 실행 시 모의 공간지도 데이터(gemma/mock_spatial_map_data.json)를 DB에 저장
 * - 기존 Gemma 촬영 데이터(gemma/map_data_20261213.json)도 동일 형식으로 DB 임포트 지원
 * - 현장지휘관의 건물 등록/편집 및 진입지점·진입방향(alignment) 설정을 DB에 영구 저장
 */
public class RescueMapRepository {

    private static final String TAG = "RescueMapRepository";
    public static final String ASSET_MOCK_SPATIAL_DATA = "gemma/mock_spatial_map_data.json";
    public static final String ASSET_GEMMA_CAPTURE_DATA = "gemma/map_data_20261213.json";

    private static final String PREFS_NAME = "rescue_map_repo_prefs";
    private static final String KEY_ACTIVE_SESSION_ID = "active_session_map_id";

    private final Context context;
    private final RescueDatabaseHelper dbHelper;
    private final Gson gson = new Gson();
    private final SharedPreferences prefs;

    public RescueMapRepository(Context context) {
        this.context = context.getApplicationContext();
        this.dbHelper = RescueDatabaseHelper.getInstance(this.context);
        this.prefs = this.context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }

    /**
     * DB가 비어 있거나 스냅샷 통합 세션(#200)이 없으면 모의 데이터 + 실제 스냅샷 공간지도를 DB에 저장한다.
     */
    public synchronized void ensureSeeded() {
        if (getSessionCount() == 0) {
            importBundleFromAsset(ASSET_MOCK_SPATIAL_DATA, false);
        }
        if (!sessionExists(SnapshotSpatialMapBuilder.COMBINED_SNAPSHOT_SESSION_ID)) {
            buildAndActivateSnapshotSpatialMap(false);
            if (prefs.getInt(KEY_ACTIVE_SESSION_ID, -1) <= 0) {
                setActiveSessionMapId(SnapshotSpatialMapBuilder.COMBINED_SNAPSHOT_SESSION_ID);
            }
        }
    }

    /**
     * DB를 초기화하고 모의 데이터 및 스냅샷 공간지도를 다시 적재한다.
     */
    public synchronized void resetToMockDatabase() {
        dbHelper.clearAllTables();
        int mockId = importBundleFromAsset(ASSET_MOCK_SPATIAL_DATA, false);
        buildAndActivateSnapshotSpatialMap(false);
        if (mockId > 0) {
            setActiveSessionMapId(mockId);
        }
    }

    /**
     * assets/gemma/map_data_20261213.json + 82장 스냅샷 이미지로부터
     * IMU·객체 박스 기반 2D 공간지도를 생성해 동일 DB 형식으로 저장한다.
     */
    public synchronized int buildAndActivateSnapshotSpatialMap(boolean activate) {
        try (InputStream input = context.getAssets().open(ASSET_GEMMA_CAPTURE_DATA);
             InputStreamReader reader = new InputStreamReader(input, StandardCharsets.UTF_8)) {
            SpatialMapModels.ExportBundle raw = gson.fromJson(reader, SpatialMapModels.ExportBundle.class);
            if (raw == null) return -1;
            SpatialMapModels.ExportBundle enriched = SnapshotSpatialMapBuilder.buildFromSnapshotBundle(raw);
            if (enriched == null) return -1;
            int primarySessionId = saveBundleToDatabase(enriched);
            if (activate && primarySessionId > 0) {
                setActiveSessionMapId(primarySessionId);
            }
            return primarySessionId;
        } catch (Exception e) {
            Log.e(TAG, "Failed to build snapshot spatial map", e);
            return -1;
        }
    }

    /**
     * map_data JSON 규격(모의 데이터 또는 실제 서버 export JSON)을 파싱해 SQLite DB에 저장한다.
     */
    public synchronized int importBundleFromAsset(String assetPath, boolean setAsActive) {
        try (InputStream input = context.getAssets().open(assetPath);
             InputStreamReader reader = new InputStreamReader(input, StandardCharsets.UTF_8)) {
            SpatialMapModels.ExportBundle bundle = gson.fromJson(reader, SpatialMapModels.ExportBundle.class);
            if (bundle == null) {
                return -1;
            }
            int primarySessionId = saveBundleToDatabase(bundle);
            if (setAsActive && primarySessionId > 0) {
                setActiveSessionMapId(primarySessionId);
            }
            return primarySessionId;
        } catch (Exception e) {
            Log.e(TAG, "Failed to import spatial data asset: " + assetPath, e);
            return -1;
        }
    }

    public synchronized int saveBundleToDatabase(SpatialMapModels.ExportBundle bundle) {
        SQLiteDatabase db = dbHelper.getWritableDatabase();
        String nowIso = nowIso();
        int primarySessionId = -1;

        db.beginTransaction();
        try {
            // 1. buildings 저장
            List<SpatialMapModels.BuildingRecord> buildingList = new ArrayList<>();
            if (bundle.buildings != null && !bundle.buildings.isEmpty()) {
                buildingList.addAll(bundle.buildings);
            } else if (bundle.building != null) {
                buildingList.add(bundle.building);
            }

            int defaultBuildingId = 1;
            for (SpatialMapModels.BuildingRecord b : buildingList) {
                if (b == null) continue;
                ContentValues cv = new ContentValues();
                if (b.buildingId > 0) cv.put("building_id", b.buildingId);
                cv.put("name", nonEmpty(b.name, "소방방재 테스트빌딩 A동"));
                cv.put("address", nonEmpty(b.address, "주소 미입력"));
                cv.put("floors_count", Math.max(1, b.floorsCount));
                cv.put("description", b.description);
                cv.put("latitude", b.latitude);
                cv.put("longitude", b.longitude);
                cv.put("layout_preset", nonEmpty(b.layoutPreset, inferPresetFromBuildingId(b.buildingId)));
                cv.put("created_at", nonEmpty(b.createdAt, nowIso));
                long rowId = db.insertWithOnConflict(
                        RescueDatabaseHelper.TABLE_BUILDINGS, null, cv, SQLiteDatabase.CONFLICT_REPLACE);
                if (defaultBuildingId == 1 && b.buildingId > 0) {
                    defaultBuildingId = b.buildingId;
                } else if (defaultBuildingId == 1 && rowId > 0) {
                    defaultBuildingId = (int) rowId;
                }
            }

            // 2. spatial_maps (floor_plans) 저장
            if (bundle.floorPlans != null) {
                for (SpatialMapModels.FloorPlanRecord fp : bundle.floorPlans) {
                    if (fp == null) continue;
                    ContentValues cv = new ContentValues();
                    if (fp.mapId > 0) cv.put("map_id", fp.mapId);
                    cv.put("building_id", fp.buildingId > 0 ? fp.buildingId : defaultBuildingId);
                    cv.put("floor", fp.floor != 0 ? fp.floor : 1);
                    cv.put("file_path", fp.filePath);
                    cv.put("floor_plan_image", fp.floorPlanImage);
                    cv.put("width_meter", fp.widthMeter > 0f ? fp.widthMeter : 30.0f);
                    cv.put("height_meter", fp.heightMeter > 0f ? fp.heightMeter : 20.0f);
                    cv.put("scale_factor", fp.scaleFactor > 0f ? fp.scaleFactor : 1.0f);
                    cv.put("origin_x", fp.originX);
                    cv.put("origin_y", fp.originY);
                    cv.put("origin_z", fp.originZ);
                    cv.put("created_at", nonEmpty(fp.createdAt, nowIso));
                    db.insertWithOnConflict(
                            RescueDatabaseHelper.TABLE_SPATIAL_MAPS, null, cv, SQLiteDatabase.CONFLICT_REPLACE);
                }
            }

            // 3. mission 저장
            int missionId = 1;
            if (bundle.mission != null) {
                missionId = bundle.mission.missionId > 0 ? bundle.mission.missionId : 1;
                ContentValues cv = new ContentValues();
                cv.put("mission_id", missionId);
                cv.put("building_id", bundle.mission.buildingId > 0 ? bundle.mission.buildingId : defaultBuildingId);
                cv.put("device_id", nonEmpty(bundle.mission.deviceId, "EDGE-CAM-01"));
                cv.put("commander_id", bundle.mission.commanderId > 0 ? bundle.mission.commanderId : 2);
                cv.put("title", nonEmpty(bundle.mission.title, "현장 작전"));
                cv.put("start_time", nonEmpty(bundle.mission.startTime, nowIso));
                cv.put("end_time", bundle.mission.endTime);
                cv.put("status", nonEmpty(bundle.mission.status, "ACTIVE"));
                db.insertWithOnConflict(
                        RescueDatabaseHelper.TABLE_MISSIONS, null, cv, SQLiteDatabase.CONFLICT_REPLACE);
            }

            // 4. sessions + trajectory + radar_points + alignment 저장
            if (bundle.sessions != null) {
                for (SpatialMapModels.SessionMapRecord s : bundle.sessions) {
                    if (s == null || s.sessionKey == null) continue;
                    int sessionId = s.sessionMapId > 0 ? s.sessionMapId : Math.abs(s.sessionKey.hashCode() % 100000) + 100;

                    ContentValues cv = new ContentValues();
                    cv.put("session_map_id", sessionId);
                    cv.put("mission_id", s.missionId > 0 ? s.missionId : missionId);
                    cv.put("session_key", s.sessionKey);
                    cv.put("schema_version", nonEmpty(s.schemaVersion, "1.1.0"));
                    cv.put("result_status", nonEmpty(s.resultStatus, "partial"));
                    cv.put("synthetic", s.synthetic);
                    cv.put("hdf5_sha256", s.hdf5Sha256);
                    cv.put("source_kind", nonEmpty(s.sourceKind, "onboard_sensors"));
                    cv.put("source_name", s.sourceName);
                    cv.put("device_note", s.deviceNote);
                    cv.put("coordinate_frame", nonEmpty(s.coordinateFrame, "session map_local (X forward, Y left, Z up), m"));
                    cv.put("origin_note", nonEmpty(s.originNote, "entry point (0, 0, 0)"));
                    cv.put("trajectory_source", nonEmpty(s.trajectorySource, "camera_pose"));
                    cv.put("trajectory_count", s.trajectory != null ? s.trajectory.size() : s.trajectoryCount);
                    cv.put("trajectory_length_m", s.trajectoryLengthM);
                    cv.put("radar_point_count", s.radarPoints != null ? s.radarPoints.size() : s.radarPointCount);
                    cv.put("radar_raw_point_count", s.radarRawPointCount);
                    cv.put("radar_voxel_m", s.radarVoxelM);
                    cv.put("created_at", nonEmpty(s.createdAt, nowIso));

                    db.insertWithOnConflict(
                            RescueDatabaseHelper.TABLE_SESSION_MAPS, null, cv, SQLiteDatabase.CONFLICT_REPLACE);

                    if (primarySessionId < 0) {
                        primarySessionId = sessionId;
                    }

                    db.delete(RescueDatabaseHelper.TABLE_SESSION_TRAJECTORY, "session_map_id=?",
                            new String[]{String.valueOf(sessionId)});
                    if (s.trajectory != null) {
                        for (SpatialMapModels.TrajectoryPointRecord tp : s.trajectory) {
                            if (tp == null) continue;
                            ContentValues tcv = new ContentValues();
                            tcv.put("session_map_id", sessionId);
                            tcv.put("seq", tp.seq);
                            tcv.put("submap_id", tp.submapId);
                            tcv.put("time_us", tp.timeUs);
                            tcv.put("timestamp", tp.timestamp);
                            tcv.put("x", tp.x);
                            tcv.put("y", tp.y);
                            tcv.put("z", tp.z);
                            tcv.put("yaw_rad", tp.yawRad);
                            db.insert(RescueDatabaseHelper.TABLE_SESSION_TRAJECTORY, null, tcv);
                        }
                    }

                    db.delete(RescueDatabaseHelper.TABLE_SESSION_MAP_POINTS, "session_map_id=?",
                            new String[]{String.valueOf(sessionId)});
                    if (s.radarPoints != null) {
                        for (SpatialMapModels.RadarPointRecord rp : s.radarPoints) {
                            if (rp == null) continue;
                            ContentValues rcv = new ContentValues();
                            rcv.put("session_map_id", sessionId);
                            rcv.put("sensor", nonEmpty(rp.sensor, "radar"));
                            rcv.put("submap_id", rp.submapId);
                            rcv.put("x", rp.x);
                            rcv.put("y", rp.y);
                            rcv.put("z", rp.z);
                            rcv.put("hit_count", Math.max(1, rp.hitCount));
                            rcv.put("mean_intensity", rp.meanIntensity);
                            rcv.put("first_time_us", rp.firstTimeUs);
                            rcv.put("last_time_us", rp.lastTimeUs);
                            db.insert(RescueDatabaseHelper.TABLE_SESSION_MAP_POINTS, null, rcv);
                        }
                    }

                    SpatialMapModels.SessionAlignmentRecord al = s.alignment;
                    if (al == null) {
                        al = new SpatialMapModels.SessionAlignmentRecord();
                        al.sessionMapId = sessionId;
                        al.status = "estimated";
                        al.buildingId = defaultBuildingId;
                        al.floor = 1;
                        al.offsetEastM = 7.5f;
                        al.offsetNorthM = 1.5f;
                        al.entryHeadingDeg = 0f;
                        al.outlineSource = "default_entry";
                        al.note = "기본 진입지점(남측 출입구, 북쪽 0°)";
                        al.updatedAt = nowIso;
                    }
                    al.sessionMapId = sessionId;
                    insertAlignmentInternal(db, al, nowIso);
                }
            }

            // 5. markers (ai_assessments) 저장
            if (bundle.markers != null) {
                for (GemmaAssessment item : bundle.markers) {
                    if (item == null) continue;
                    insertAssessmentInternal(db, item);
                }
            }

            // 6. detection_events 저장
            if (bundle.detectionEvents != null) {
                for (SpatialMapModels.DetectionEventRecord ev : bundle.detectionEvents) {
                    if (ev == null) continue;
                    ContentValues cv = new ContentValues();
                    cv.put("event_id", ev.eventId);
                    cv.put("mission_id", ev.missionId > 0 ? ev.missionId : missionId);
                    cv.put("device_id", nonEmpty(ev.deviceId, "EDGE-CAM-01"));
                    cv.put("timestamp", ev.timestamp);
                    cv.put("event_type", nonEmpty(ev.eventType, "HAZARD"));
                    if (ev.confidence != null) cv.put("confidence", ev.confidence);
                    cv.put("coord_x", ev.coordX);
                    cv.put("coord_y", ev.coordY);
                    cv.put("coord_z", ev.coordZ);
                    if (ev.maxTemperature != null) cv.put("max_temperature", ev.maxTemperature);
                    cv.put("snapshot_path", ev.snapshotPath);
                    cv.put("created_at", nonEmpty(ev.createdAt, nowIso));
                    cv.put("snapshot_file", ev.snapshotFile);
                    db.insertWithOnConflict(
                            RescueDatabaseHelper.TABLE_DETECTION_EVENTS, null, cv, SQLiteDatabase.CONFLICT_REPLACE);
                }
            }

            db.setTransactionSuccessful();
            Log.i(TAG, "Saved spatial bundle to SQLite DB. primarySessionId=" + primarySessionId);
        } finally {
            db.endTransaction();
        }
        return primarySessionId;
    }

    private void insertAlignmentInternal(SQLiteDatabase db,
                                         SpatialMapModels.SessionAlignmentRecord al,
                                         String fallbackIso) {
        ContentValues cv = new ContentValues();
        cv.put("session_map_id", al.sessionMapId);
        cv.put("status", nonEmpty(al.status, "confirmed"));
        cv.put("entry_latitude", al.entryLatitude);
        cv.put("entry_longitude", al.entryLongitude);
        cv.put("entry_heading_deg", CoordinateTransform.normalizeHeadingDeg(al.entryHeadingDeg));
        cv.put("offset_east_m", al.offsetEastM);
        cv.put("offset_north_m", al.offsetNorthM);
        cv.put("building_id", al.buildingId > 0 ? al.buildingId : 1);
        cv.put("floor", al.floor != 0 ? al.floor : 1);
        cv.put("outline_source", nonEmpty(al.outlineSource, "commander_manual"));
        cv.put("note", al.note);
        cv.put("updated_at", nonEmpty(al.updatedAt, fallbackIso));
        db.insertWithOnConflict(
                RescueDatabaseHelper.TABLE_SESSION_ALIGNMENTS, null, cv, SQLiteDatabase.CONFLICT_REPLACE);
    }

    private void insertAssessmentInternal(SQLiteDatabase db, GemmaAssessment item) {
        ContentValues cv = new ContentValues();
        cv.put("assessment_id", item.assessmentId);
        cv.put("session_key", nonEmpty(item.sessionKey, "20261215T000500-mock01"));
        cv.put("frame_id", item.frameId);
        cv.put("timestamp", item.timestamp);
        cv.put("device_id", nonEmpty(item.deviceId, "EDGE-CAM-01"));
        cv.put("hazard_level", nonEmpty(item.hazardLevel, "WARNING"));
        cv.put("poi_type", item.poiType);
        cv.put("human_detected", item.humanDetected ? 1 : 0);
        cv.put("title", item.title);
        cv.put("situation_summary", item.situationSummary);
        cv.put("human_status", item.humanStatus);
        cv.put("action_recommendation", item.actionRecommendation);
        if (item.coord != null) {
            cv.put("coord_x", item.coord.x);
            cv.put("coord_y", item.coord.y);
            cv.put("coord_z", item.coord.z);
            cv.put("coord_unit", item.coord.unit);
        }
        int imgW = (item.imageSize != null && item.imageSize.length >= 2) ? item.imageSize[0] : 640;
        int imgH = (item.imageSize != null && item.imageSize.length >= 2) ? item.imageSize[1] : 480;
        cv.put("image_width", imgW);
        cv.put("image_height", imgH);
        cv.put("detected_objects_json", item.detectedObjects != null ? gson.toJson(item.detectedObjects) : "[]");
        cv.put("confidence", item.confidence);
        cv.put("snapshot_file", item.snapshotFile);
        cv.put("model", nonEmpty(item.model, "gemma3:4b"));
        db.insertWithOnConflict(
                RescueDatabaseHelper.TABLE_AI_ASSESSMENTS, null, cv, SQLiteDatabase.CONFLICT_REPLACE);
    }

    public int getSessionCount() {
        SQLiteDatabase db = dbHelper.getReadableDatabase();
        try (Cursor c = db.rawQuery("SELECT COUNT(*) FROM " + RescueDatabaseHelper.TABLE_SESSION_MAPS, null)) {
            return c.moveToFirst() ? c.getInt(0) : 0;
        }
    }

    public int getActiveSessionMapId() {
        ensureSeeded();
        int saved = prefs.getInt(KEY_ACTIVE_SESSION_ID, -1);
        if (saved > 0 && sessionExists(saved)) {
            return saved;
        }
        List<SpatialMapModels.SessionMapRecord> sessions = getAllSessions();
        if (!sessions.isEmpty()) {
            int firstId = sessions.get(0).sessionMapId;
            setActiveSessionMapId(firstId);
            return firstId;
        }
        return -1;
    }

    public void setActiveSessionMapId(int sessionMapId) {
        prefs.edit().putInt(KEY_ACTIVE_SESSION_ID, sessionMapId).apply();
    }

    private boolean sessionExists(int sessionMapId) {
        SQLiteDatabase db = dbHelper.getReadableDatabase();
        try (Cursor c = db.rawQuery(
                "SELECT 1 FROM " + RescueDatabaseHelper.TABLE_SESSION_MAPS + " WHERE session_map_id=?",
                new String[]{String.valueOf(sessionMapId)})) {
            return c.moveToFirst();
        }
    }

    public List<SpatialMapModels.SessionMapRecord> getAllSessions() {
        List<SpatialMapModels.SessionMapRecord> list = new ArrayList<>();
        SQLiteDatabase db = dbHelper.getReadableDatabase();
        try (Cursor c = db.rawQuery(
                "SELECT session_map_id, mission_id, session_key, schema_version, result_status, synthetic, "
                        + "source_kind, source_name, device_note, coordinate_frame, origin_note, "
                        + "trajectory_source, trajectory_count, trajectory_length_m, radar_point_count, "
                        + "radar_raw_point_count, radar_voxel_m, created_at "
                        + "FROM " + RescueDatabaseHelper.TABLE_SESSION_MAPS
                        + " ORDER BY session_map_id ASC", null)) {
            while (c.moveToNext()) {
                SpatialMapModels.SessionMapRecord s = new SpatialMapModels.SessionMapRecord();
                s.sessionMapId = c.getInt(0);
                s.missionId = c.getInt(1);
                s.sessionKey = c.getString(2);
                s.schemaVersion = c.getString(3);
                s.resultStatus = c.getString(4);
                s.synthetic = c.getInt(5);
                s.sourceKind = c.getString(6);
                s.sourceName = c.getString(7);
                s.deviceNote = c.getString(8);
                s.coordinateFrame = c.getString(9);
                s.originNote = c.getString(10);
                s.trajectorySource = c.getString(11);
                s.trajectoryCount = c.getInt(12);
                s.trajectoryLengthM = c.getFloat(13);
                s.radarPointCount = c.getInt(14);
                s.radarRawPointCount = c.getInt(15);
                s.radarVoxelM = c.getFloat(16);
                s.createdAt = c.getString(17);
                list.add(s);
            }
        }
        return list;
    }

    public List<SpatialMapModels.BuildingRecord> getAllBuildings() {
        ensureSeeded();
        List<SpatialMapModels.BuildingRecord> list = new ArrayList<>();
        SQLiteDatabase db = dbHelper.getReadableDatabase();
        try (Cursor c = db.rawQuery(
                "SELECT building_id, name, address, floors_count, description, latitude, longitude, layout_preset, created_at "
                        + "FROM " + RescueDatabaseHelper.TABLE_BUILDINGS + " ORDER BY building_id ASC", null)) {
            while (c.moveToNext()) {
                list.add(readBuilding(c));
            }
        }
        return list;
    }

    public SpatialMapModels.BuildingRecord getBuildingById(int buildingId) {
        SQLiteDatabase db = dbHelper.getReadableDatabase();
        try (Cursor c = db.rawQuery(
                "SELECT building_id, name, address, floors_count, description, latitude, longitude, layout_preset, created_at "
                        + "FROM " + RescueDatabaseHelper.TABLE_BUILDINGS + " WHERE building_id=?",
                new String[]{String.valueOf(buildingId)})) {
            if (c.moveToFirst()) {
                return readBuilding(c);
            }
        }
        List<SpatialMapModels.BuildingRecord> all = getAllBuildings();
        return all.isEmpty() ? null : all.get(0);
    }

    private SpatialMapModels.BuildingRecord readBuilding(Cursor c) {
        SpatialMapModels.BuildingRecord b = new SpatialMapModels.BuildingRecord();
        b.buildingId = c.getInt(0);
        b.name = c.getString(1);
        b.address = c.getString(2);
        b.floorsCount = c.getInt(3);
        b.description = c.getString(4);
        b.latitude = c.getDouble(5);
        b.longitude = c.getDouble(6);
        b.layoutPreset = nonEmpty(c.getString(7), "TRAINING_A");
        b.createdAt = c.getString(8);
        return b;
    }

    public SpatialMapModels.FloorPlanRecord getFloorPlan(int buildingId, int floor) {
        SQLiteDatabase db = dbHelper.getReadableDatabase();
        try (Cursor c = db.rawQuery(
                "SELECT map_id, building_id, floor, file_path, floor_plan_image, width_meter, height_meter, "
                        + "scale_factor, origin_x, origin_y, origin_z, created_at "
                        + "FROM " + RescueDatabaseHelper.TABLE_SPATIAL_MAPS
                        + " WHERE building_id=? AND floor=? LIMIT 1",
                new String[]{String.valueOf(buildingId), String.valueOf(floor)})) {
            if (c.moveToFirst()) {
                return readFloorPlan(c);
            }
        }
        // 해당 층이 없으면 같은 건물의 첫 도면을 반환하되 층 번호만 반영
        try (Cursor c = db.rawQuery(
                "SELECT map_id, building_id, floor, file_path, floor_plan_image, width_meter, height_meter, "
                        + "scale_factor, origin_x, origin_y, origin_z, created_at "
                        + "FROM " + RescueDatabaseHelper.TABLE_SPATIAL_MAPS
                        + " WHERE building_id=? ORDER BY floor ASC LIMIT 1",
                new String[]{String.valueOf(buildingId)})) {
            if (c.moveToFirst()) {
                SpatialMapModels.FloorPlanRecord fp = readFloorPlan(c);
                fp.floor = floor;
                return fp;
            }
        }
        SpatialMapModels.FloorPlanRecord fallback = new SpatialMapModels.FloorPlanRecord();
        fallback.buildingId = buildingId;
        fallback.floor = floor;
        fallback.widthMeter = 30.0f;
        fallback.heightMeter = 20.0f;
        return fallback;
    }

    private SpatialMapModels.FloorPlanRecord readFloorPlan(Cursor c) {
        SpatialMapModels.FloorPlanRecord fp = new SpatialMapModels.FloorPlanRecord();
        fp.mapId = c.getInt(0);
        fp.buildingId = c.getInt(1);
        fp.floor = c.getInt(2);
        fp.filePath = c.getString(3);
        fp.floorPlanImage = c.getString(4);
        fp.widthMeter = c.getFloat(5);
        fp.heightMeter = c.getFloat(6);
        fp.scaleFactor = c.getFloat(7);
        fp.originX = c.getFloat(8);
        fp.originY = c.getFloat(9);
        fp.originZ = c.getFloat(10);
        fp.createdAt = c.getString(11);
        return fp;
    }

    /**
     * 현장지휘관이 신규 건물을 등록하거나 기존 건물 정보·층·크기(m)를 수정한다.
     */
    public synchronized int saveOrUpdateBuilding(SpatialMapModels.BuildingRecord building,
                                                 int activeFloor,
                                                 float widthMeter,
                                                 float heightMeter) {
        SQLiteDatabase db = dbHelper.getWritableDatabase();
        String nowIso = nowIso();
        int buildingId = building.buildingId;

        db.beginTransaction();
        try {
            ContentValues bcv = new ContentValues();
            bcv.put("name", nonEmpty(building.name, "현장 건물"));
            bcv.put("address", nonEmpty(building.address, "현장 지정 위치"));
            bcv.put("floors_count", Math.max(1, building.floorsCount));
            bcv.put("description", nonEmpty(building.description, "현장지휘관 등록 건물"));
            bcv.put("latitude", building.latitude != 0.0 ? building.latitude : 37.5724);
            bcv.put("longitude", building.longitude != 0.0 ? building.longitude : 126.9770);
            bcv.put("layout_preset", nonEmpty(building.layoutPreset, "TRAINING_A"));
            bcv.put("created_at", nonEmpty(building.createdAt, nowIso));

            if (buildingId > 0) {
                int updated = db.update(
                        RescueDatabaseHelper.TABLE_BUILDINGS, bcv,
                        "building_id=?", new String[]{String.valueOf(buildingId)});
                if (updated == 0) {
                    bcv.put("building_id", buildingId);
                    db.insert(RescueDatabaseHelper.TABLE_BUILDINGS, null, bcv);
                }
            } else {
                buildingId = (int) db.insert(RescueDatabaseHelper.TABLE_BUILDINGS, null, bcv);
                building.buildingId = buildingId;
            }

            float safeW = Math.max(5.0f, Math.min(200.0f, widthMeter));
            float safeH = Math.max(5.0f, Math.min(200.0f, heightMeter));

            int existingMapId = -1;
            try (Cursor c = db.rawQuery(
                    "SELECT map_id FROM " + RescueDatabaseHelper.TABLE_SPATIAL_MAPS
                            + " WHERE building_id=? AND floor=? LIMIT 1",
                    new String[]{String.valueOf(buildingId), String.valueOf(activeFloor)})) {
                if (c.moveToFirst()) {
                    existingMapId = c.getInt(0);
                }
            }

            ContentValues fcv = new ContentValues();
            fcv.put("building_id", buildingId);
            fcv.put("floor", activeFloor);
            fcv.put("width_meter", safeW);
            fcv.put("height_meter", safeH);
            fcv.put("scale_factor", 1.0f);
            fcv.put("origin_x", 0f);
            fcv.put("origin_y", 0f);
            fcv.put("origin_z", (activeFloor - 1) * 3.5f);
            fcv.put("created_at", nowIso);

            if (existingMapId > 0) {
                db.update(RescueDatabaseHelper.TABLE_SPATIAL_MAPS, fcv,
                        "map_id=?", new String[]{String.valueOf(existingMapId)});
            } else {
                db.insert(RescueDatabaseHelper.TABLE_SPATIAL_MAPS, null, fcv);
            }

            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
        return buildingId;
    }

    /**
     * 현장지휘관이 설정한 건물·층·진입지점·진입방향을 session_map_alignments 테이블에 저장한다.
     */
    public synchronized void saveAlignment(SpatialMapModels.SessionAlignmentRecord alignment) {
        if (alignment == null) return;
        SQLiteDatabase db = dbHelper.getWritableDatabase();
        String nowIso = nowIso();
        alignment.updatedAt = nowIso;
        alignment.status = nonEmpty(alignment.status, "confirmed");
        alignment.entryHeadingDeg = CoordinateTransform.normalizeHeadingDeg(alignment.entryHeadingDeg);

        db.beginTransaction();
        try {
            insertAlignmentInternal(db, alignment, nowIso);
            // missions 테이블의 대상 건물도 함께 동기화
            ContentValues mcv = new ContentValues();
            mcv.put("building_id", alignment.buildingId);
            db.update(RescueDatabaseHelper.TABLE_MISSIONS, mcv, "mission_id=1", null);
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }

    public synchronized void upsertAssessment(GemmaAssessment assessment) {
        if (assessment == null) return;
        SQLiteDatabase db = dbHelper.getWritableDatabase();
        insertAssessmentInternal(db, assessment);
    }

    public SpatialMapModels.SpatialMapSnapshot loadActiveSpatialMapSnapshot() {
        ensureSeeded();
        int activeId = getActiveSessionMapId();
        return loadSpatialMapSnapshot(activeId);
    }

    public SpatialMapModels.SpatialMapSnapshot loadSpatialMapSnapshot(int sessionMapId) {
        ensureSeeded();
        SpatialMapModels.SpatialMapSnapshot snapshot = new SpatialMapModels.SpatialMapSnapshot();
        SQLiteDatabase db = dbHelper.getReadableDatabase();

        // 1. session_maps
        try (Cursor c = db.rawQuery(
                "SELECT session_map_id, mission_id, session_key, schema_version, result_status, synthetic, "
                        + "source_kind, source_name, device_note, coordinate_frame, origin_note, "
                        + "trajectory_source, trajectory_count, trajectory_length_m, radar_point_count, "
                        + "radar_raw_point_count, radar_voxel_m, created_at "
                        + "FROM " + RescueDatabaseHelper.TABLE_SESSION_MAPS + " WHERE session_map_id=?",
                new String[]{String.valueOf(sessionMapId)})) {
            if (c.moveToFirst()) {
                SpatialMapModels.SessionMapRecord s = new SpatialMapModels.SessionMapRecord();
                s.sessionMapId = c.getInt(0);
                s.missionId = c.getInt(1);
                s.sessionKey = c.getString(2);
                s.schemaVersion = c.getString(3);
                s.resultStatus = c.getString(4);
                s.synthetic = c.getInt(5);
                s.sourceKind = c.getString(6);
                s.sourceName = c.getString(7);
                s.deviceNote = c.getString(8);
                s.coordinateFrame = c.getString(9);
                s.originNote = c.getString(10);
                s.trajectorySource = c.getString(11);
                s.trajectoryCount = c.getInt(12);
                s.trajectoryLengthM = c.getFloat(13);
                s.radarPointCount = c.getInt(14);
                s.radarRawPointCount = c.getInt(15);
                s.radarVoxelM = c.getFloat(16);
                s.createdAt = c.getString(17);
                snapshot.session = s;
            }
        }

        // 2. alignment
        SpatialMapModels.SessionAlignmentRecord alignment = new SpatialMapModels.SessionAlignmentRecord();
        alignment.sessionMapId = sessionMapId;
        try (Cursor c = db.rawQuery(
                "SELECT session_map_id, status, entry_latitude, entry_longitude, entry_heading_deg, "
                        + "offset_east_m, offset_north_m, building_id, floor, outline_source, note, updated_at "
                        + "FROM " + RescueDatabaseHelper.TABLE_SESSION_ALIGNMENTS + " WHERE session_map_id=?",
                new String[]{String.valueOf(sessionMapId)})) {
            if (c.moveToFirst()) {
                alignment.sessionMapId = c.getInt(0);
                alignment.status = c.getString(1);
                alignment.entryLatitude = c.getDouble(2);
                alignment.entryLongitude = c.getDouble(3);
                alignment.entryHeadingDeg = c.getFloat(4);
                alignment.offsetEastM = c.getFloat(5);
                alignment.offsetNorthM = c.getFloat(6);
                alignment.buildingId = c.getInt(7);
                alignment.floor = c.getInt(8);
                alignment.outlineSource = c.getString(9);
                alignment.note = c.getString(10);
                alignment.updatedAt = c.getString(11);
            }
        }
        snapshot.alignment = alignment;

        // 3. building & floorPlan
        snapshot.building = getBuildingById(alignment.buildingId);
        if (snapshot.building == null) {
            snapshot.building = new SpatialMapModels.BuildingRecord();
            snapshot.building.buildingId = 1;
            snapshot.building.name = "소방방재 테스트빌딩 A동";
            snapshot.building.floorsCount = 2;
            snapshot.building.layoutPreset = "TRAINING_A";
        }
        snapshot.floorPlan = getFloorPlan(snapshot.building.buildingId, alignment.floor);

        // 4. trajectory
        try (Cursor c = db.rawQuery(
                "SELECT seq, submap_id, time_us, timestamp, x, y, z, yaw_rad "
                        + "FROM " + RescueDatabaseHelper.TABLE_SESSION_TRAJECTORY
                        + " WHERE session_map_id=? ORDER BY seq ASC",
                new String[]{String.valueOf(sessionMapId)})) {
            while (c.moveToNext()) {
                SpatialMapModels.TrajectoryPointRecord tp = new SpatialMapModels.TrajectoryPointRecord();
                tp.seq = c.getInt(0);
                tp.submapId = c.getInt(1);
                tp.timeUs = c.getLong(2);
                tp.timestamp = c.getLong(3);
                tp.x = c.getFloat(4);
                tp.y = c.getFloat(5);
                tp.z = c.getFloat(6);
                tp.yawRad = c.getFloat(7);
                snapshot.trajectory.add(tp);
            }
        }

        // 5. radar_points
        try (Cursor c = db.rawQuery(
                "SELECT sensor, submap_id, x, y, z, hit_count, mean_intensity, first_time_us, last_time_us "
                        + "FROM " + RescueDatabaseHelper.TABLE_SESSION_MAP_POINTS
                        + " WHERE session_map_id=?",
                new String[]{String.valueOf(sessionMapId)})) {
            while (c.moveToNext()) {
                SpatialMapModels.RadarPointRecord rp = new SpatialMapModels.RadarPointRecord();
                rp.sensor = c.getString(0);
                rp.submapId = c.getInt(1);
                rp.x = c.getFloat(2);
                rp.y = c.getFloat(3);
                rp.z = c.getFloat(4);
                rp.hitCount = c.getInt(5);
                rp.meanIntensity = c.getFloat(6);
                rp.firstTimeUs = c.getLong(7);
                rp.lastTimeUs = c.getLong(8);
                snapshot.radarPoints.add(rp);
            }
        }

        // 6. ai_assessments
        String sessionKey = snapshot.session != null ? snapshot.session.sessionKey : null;
        String assessmentSql = sessionKey != null
                ? "SELECT assessment_id, session_key, frame_id, timestamp, device_id, hazard_level, poi_type, "
                + "human_detected, title, situation_summary, human_status, action_recommendation, "
                + "coord_x, coord_y, coord_z, coord_unit, image_width, image_height, detected_objects_json, "
                + "confidence, snapshot_file, model FROM " + RescueDatabaseHelper.TABLE_AI_ASSESSMENTS
                + " WHERE session_key=? ORDER BY timestamp ASC"
                : "SELECT assessment_id, session_key, frame_id, timestamp, device_id, hazard_level, poi_type, "
                + "human_detected, title, situation_summary, human_status, action_recommendation, "
                + "coord_x, coord_y, coord_z, coord_unit, image_width, image_height, detected_objects_json, "
                + "confidence, snapshot_file, model FROM " + RescueDatabaseHelper.TABLE_AI_ASSESSMENTS
                + " ORDER BY timestamp ASC";
        String[] assessmentArgs = sessionKey != null ? new String[]{sessionKey} : null;

        Type objListType = new TypeToken<List<GemmaAssessment.DetectedObject>>() {}.getType();
        try (Cursor c = db.rawQuery(assessmentSql, assessmentArgs)) {
            while (c.moveToNext()) {
                GemmaAssessment a = new GemmaAssessment();
                a.assessmentId = c.getInt(0);
                a.sessionKey = c.getString(1);
                a.frameId = c.getInt(2);
                a.timestamp = c.getLong(3);
                a.deviceId = c.getString(4);
                a.hazardLevel = c.getString(5);
                a.poiType = c.getString(6);
                a.humanDetected = c.getInt(7) == 1;
                a.title = c.getString(8);
                a.situationSummary = c.getString(9);
                a.humanStatus = c.getString(10);
                a.actionRecommendation = c.getString(11);
                if (!c.isNull(12) && !c.isNull(13)) {
                    GemmaAssessment.Coord coord = new GemmaAssessment.Coord();
                    coord.x = c.getFloat(12);
                    coord.y = c.getFloat(13);
                    coord.z = c.isNull(14) ? 0f : c.getFloat(14);
                    coord.unit = c.getString(15);
                    a.coord = coord;
                }
                a.imageSize = new int[]{c.getInt(16), c.getInt(17)};
                String objJson = c.getString(18);
                if (objJson != null && !objJson.isEmpty()) {
                    try {
                        a.detectedObjects = gson.fromJson(objJson, objListType);
                    } catch (Exception ignored) {
                    }
                }
                a.confidence = c.getDouble(19);
                a.snapshotFile = c.getString(20);
                a.model = c.getString(21);
                snapshot.assessments.add(a);
            }
        }

        // 7. detection_events
        int missionId = snapshot.session != null ? snapshot.session.missionId : 1;
        try (Cursor c = db.rawQuery(
                "SELECT event_id, mission_id, device_id, timestamp, event_type, confidence, "
                        + "coord_x, coord_y, coord_z, max_temperature, snapshot_path, created_at, snapshot_file "
                        + "FROM " + RescueDatabaseHelper.TABLE_DETECTION_EVENTS
                        + " WHERE mission_id=? ORDER BY timestamp ASC",
                new String[]{String.valueOf(missionId)})) {
            while (c.moveToNext()) {
                SpatialMapModels.DetectionEventRecord ev = new SpatialMapModels.DetectionEventRecord();
                ev.eventId = c.getInt(0);
                ev.missionId = c.getInt(1);
                ev.deviceId = c.getString(2);
                ev.timestamp = c.getLong(3);
                ev.eventType = c.getString(4);
                ev.confidence = c.isNull(5) ? null : c.getFloat(5);
                ev.coordX = c.getFloat(6);
                ev.coordY = c.getFloat(7);
                ev.coordZ = c.getFloat(8);
                ev.maxTemperature = c.isNull(9) ? null : c.getFloat(9);
                ev.snapshotPath = c.getString(10);
                ev.createdAt = c.getString(11);
                ev.snapshotFile = c.getString(12);
                snapshot.detectionEvents.add(ev);
            }
        }

        return snapshot;
    }

    private static String inferPresetFromBuildingId(int buildingId) {
        if (buildingId == 2) return "CORRIDOR_B";
        if (buildingId == 3) return "OPEN_HALL_C";
        return "TRAINING_A";
    }

    private static String nonEmpty(String value, String fallback) {
        return (value == null || value.trim().isEmpty()) ? fallback : value.trim();
    }

    private static String nowIso() {
        return new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.KOREA).format(new Date());
    }
}
