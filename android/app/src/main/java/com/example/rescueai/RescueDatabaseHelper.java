package com.example.rescueai;

import android.content.Context;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

/**
 * 서버 MariaDB 스키마(buildings, spatial_maps, missions, session_maps,
 * session_trajectory_points, session_map_points, session_map_alignments,
 * ai_assessments, detection_events)와 동일한 구조의 로컬 SQLite 데이터베이스.
 */
public class RescueDatabaseHelper extends SQLiteOpenHelper {

    public static final String DATABASE_NAME = "rescue_ai_local.db";
    public static final int DATABASE_VERSION = 1;

    public static final String TABLE_BUILDINGS = "buildings";
    public static final String TABLE_SPATIAL_MAPS = "spatial_maps";
    public static final String TABLE_MISSIONS = "missions";
    public static final String TABLE_SESSION_MAPS = "session_maps";
    public static final String TABLE_SESSION_TRAJECTORY = "session_trajectory_points";
    public static final String TABLE_SESSION_MAP_POINTS = "session_map_points";
    public static final String TABLE_SESSION_ALIGNMENTS = "session_map_alignments";
    public static final String TABLE_AI_ASSESSMENTS = "ai_assessments";
    public static final String TABLE_DETECTION_EVENTS = "detection_events";

    private static volatile RescueDatabaseHelper instance;

    public static RescueDatabaseHelper getInstance(Context context) {
        if (instance == null) {
            synchronized (RescueDatabaseHelper.class) {
                if (instance == null) {
                    instance = new RescueDatabaseHelper(context.getApplicationContext());
                }
            }
        }
        return instance;
    }

    private RescueDatabaseHelper(Context context) {
        super(context, DATABASE_NAME, null, DATABASE_VERSION);
    }

    @Override
    public void onConfigure(SQLiteDatabase db) {
        super.onConfigure(db);
        db.setForeignKeyConstraintsEnabled(true);
    }

    @Override
    public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE " + TABLE_BUILDINGS + " ("
                + "building_id INTEGER PRIMARY KEY AUTOINCREMENT, "
                + "name TEXT NOT NULL, "
                + "address TEXT NOT NULL, "
                + "floors_count INTEGER NOT NULL DEFAULT 1, "
                + "description TEXT, "
                + "latitude REAL, "
                + "longitude REAL, "
                + "layout_preset TEXT NOT NULL DEFAULT 'TRAINING_A', "
                + "created_at TEXT NOT NULL"
                + ")");

        db.execSQL("CREATE TABLE " + TABLE_SPATIAL_MAPS + " ("
                + "map_id INTEGER PRIMARY KEY AUTOINCREMENT, "
                + "building_id INTEGER NOT NULL, "
                + "floor INTEGER NOT NULL DEFAULT 1, "
                + "file_path TEXT, "
                + "floor_plan_image TEXT, "
                + "width_meter REAL NOT NULL DEFAULT 30.0, "
                + "height_meter REAL NOT NULL DEFAULT 20.0, "
                + "scale_factor REAL NOT NULL DEFAULT 1.0, "
                + "origin_x REAL NOT NULL DEFAULT 0.0, "
                + "origin_y REAL NOT NULL DEFAULT 0.0, "
                + "origin_z REAL NOT NULL DEFAULT 0.0, "
                + "created_at TEXT NOT NULL, "
                + "FOREIGN KEY(building_id) REFERENCES " + TABLE_BUILDINGS + "(building_id) ON DELETE CASCADE"
                + ")");

        db.execSQL("CREATE TABLE " + TABLE_MISSIONS + " ("
                + "mission_id INTEGER PRIMARY KEY AUTOINCREMENT, "
                + "building_id INTEGER NOT NULL, "
                + "device_id TEXT NOT NULL, "
                + "commander_id INTEGER NOT NULL DEFAULT 2, "
                + "title TEXT NOT NULL, "
                + "start_time TEXT NOT NULL, "
                + "end_time TEXT, "
                + "status TEXT NOT NULL DEFAULT 'ACTIVE', "
                + "FOREIGN KEY(building_id) REFERENCES " + TABLE_BUILDINGS + "(building_id)"
                + ")");

        db.execSQL("CREATE TABLE " + TABLE_SESSION_MAPS + " ("
                + "session_map_id INTEGER PRIMARY KEY AUTOINCREMENT, "
                + "mission_id INTEGER NOT NULL, "
                + "session_key TEXT NOT NULL UNIQUE, "
                + "schema_version TEXT NOT NULL, "
                + "result_status TEXT NOT NULL, "
                + "synthetic INTEGER NOT NULL DEFAULT 0, "
                + "hdf5_sha256 TEXT, "
                + "source_kind TEXT, "
                + "source_name TEXT, "
                + "device_note TEXT, "
                + "coordinate_frame TEXT NOT NULL, "
                + "origin_note TEXT NOT NULL, "
                + "trajectory_source TEXT, "
                + "trajectory_count INTEGER NOT NULL DEFAULT 0, "
                + "trajectory_length_m REAL NOT NULL DEFAULT 0.0, "
                + "radar_point_count INTEGER NOT NULL DEFAULT 0, "
                + "radar_raw_point_count INTEGER NOT NULL DEFAULT 0, "
                + "radar_voxel_m REAL, "
                + "created_at TEXT NOT NULL, "
                + "FOREIGN KEY(mission_id) REFERENCES " + TABLE_MISSIONS + "(mission_id) ON DELETE CASCADE"
                + ")");

        db.execSQL("CREATE TABLE " + TABLE_SESSION_TRAJECTORY + " ("
                + "point_id INTEGER PRIMARY KEY AUTOINCREMENT, "
                + "session_map_id INTEGER NOT NULL, "
                + "seq INTEGER NOT NULL, "
                + "submap_id INTEGER NOT NULL DEFAULT 0, "
                + "time_us INTEGER NOT NULL, "
                + "timestamp INTEGER NOT NULL, "
                + "x REAL NOT NULL, "
                + "y REAL NOT NULL, "
                + "z REAL NOT NULL, "
                + "yaw_rad REAL NOT NULL, "
                + "FOREIGN KEY(session_map_id) REFERENCES " + TABLE_SESSION_MAPS + "(session_map_id) ON DELETE CASCADE"
                + ")");

        db.execSQL("CREATE TABLE " + TABLE_SESSION_MAP_POINTS + " ("
                + "point_id INTEGER PRIMARY KEY AUTOINCREMENT, "
                + "session_map_id INTEGER NOT NULL, "
                + "sensor TEXT NOT NULL DEFAULT 'radar', "
                + "submap_id INTEGER NOT NULL DEFAULT 0, "
                + "x REAL NOT NULL, "
                + "y REAL NOT NULL, "
                + "z REAL NOT NULL, "
                + "hit_count INTEGER NOT NULL DEFAULT 1, "
                + "mean_intensity REAL, "
                + "first_time_us INTEGER NOT NULL DEFAULT 0, "
                + "last_time_us INTEGER NOT NULL DEFAULT 0, "
                + "FOREIGN KEY(session_map_id) REFERENCES " + TABLE_SESSION_MAPS + "(session_map_id) ON DELETE CASCADE"
                + ")");

        db.execSQL("CREATE TABLE " + TABLE_SESSION_ALIGNMENTS + " ("
                + "session_map_id INTEGER PRIMARY KEY, "
                + "status TEXT NOT NULL DEFAULT 'unset', "
                + "entry_latitude REAL, "
                + "entry_longitude REAL, "
                + "entry_heading_deg REAL NOT NULL DEFAULT 0.0, "
                + "offset_east_m REAL NOT NULL DEFAULT 7.5, "
                + "offset_north_m REAL NOT NULL DEFAULT 1.5, "
                + "building_id INTEGER NOT NULL DEFAULT 1, "
                + "floor INTEGER NOT NULL DEFAULT 1, "
                + "outline_source TEXT, "
                + "note TEXT, "
                + "updated_at TEXT NOT NULL, "
                + "FOREIGN KEY(session_map_id) REFERENCES " + TABLE_SESSION_MAPS + "(session_map_id) ON DELETE CASCADE, "
                + "FOREIGN KEY(building_id) REFERENCES " + TABLE_BUILDINGS + "(building_id)"
                + ")");

        db.execSQL("CREATE TABLE " + TABLE_AI_ASSESSMENTS + " ("
                + "assessment_id INTEGER PRIMARY KEY, "
                + "session_key TEXT NOT NULL, "
                + "frame_id INTEGER NOT NULL DEFAULT 0, "
                + "timestamp INTEGER NOT NULL, "
                + "device_id TEXT, "
                + "hazard_level TEXT NOT NULL, "
                + "poi_type TEXT, "
                + "human_detected INTEGER NOT NULL DEFAULT 0, "
                + "title TEXT, "
                + "situation_summary TEXT, "
                + "human_status TEXT, "
                + "action_recommendation TEXT, "
                + "coord_x REAL, "
                + "coord_y REAL, "
                + "coord_z REAL, "
                + "coord_unit TEXT, "
                + "image_width INTEGER DEFAULT 640, "
                + "image_height INTEGER DEFAULT 480, "
                + "detected_objects_json TEXT, "
                + "confidence REAL DEFAULT 0.0, "
                + "snapshot_file TEXT, "
                + "model TEXT"
                + ")");

        db.execSQL("CREATE TABLE " + TABLE_DETECTION_EVENTS + " ("
                + "event_id INTEGER PRIMARY KEY, "
                + "mission_id INTEGER NOT NULL, "
                + "device_id TEXT, "
                + "timestamp INTEGER NOT NULL, "
                + "event_type TEXT NOT NULL, "
                + "confidence REAL, "
                + "coord_x REAL NOT NULL, "
                + "coord_y REAL NOT NULL, "
                + "coord_z REAL NOT NULL, "
                + "max_temperature REAL, "
                + "snapshot_path TEXT, "
                + "created_at TEXT, "
                + "snapshot_file TEXT"
                + ")");

        db.execSQL("CREATE INDEX idx_traj_session_seq ON " + TABLE_SESSION_TRAJECTORY + "(session_map_id, seq)");
        db.execSQL("CREATE INDEX idx_points_session ON " + TABLE_SESSION_MAP_POINTS + "(session_map_id, sensor)");
        db.execSQL("CREATE INDEX idx_ai_session_time ON " + TABLE_AI_ASSESSMENTS + "(session_key, timestamp)");
        db.execSQL("CREATE INDEX idx_events_mission_time ON " + TABLE_DETECTION_EVENTS + "(mission_id, timestamp)");
    }

    @Override
    public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        db.execSQL("DROP TABLE IF EXISTS " + TABLE_DETECTION_EVENTS);
        db.execSQL("DROP TABLE IF EXISTS " + TABLE_AI_ASSESSMENTS);
        db.execSQL("DROP TABLE IF EXISTS " + TABLE_SESSION_ALIGNMENTS);
        db.execSQL("DROP TABLE IF EXISTS " + TABLE_SESSION_MAP_POINTS);
        db.execSQL("DROP TABLE IF EXISTS " + TABLE_SESSION_TRAJECTORY);
        db.execSQL("DROP TABLE IF EXISTS " + TABLE_SESSION_MAPS);
        db.execSQL("DROP TABLE IF EXISTS " + TABLE_MISSIONS);
        db.execSQL("DROP TABLE IF EXISTS " + TABLE_SPATIAL_MAPS);
        db.execSQL("DROP TABLE IF EXISTS " + TABLE_BUILDINGS);
        onCreate(db);
    }

    public void clearAllTables() {
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            db.delete(TABLE_DETECTION_EVENTS, null, null);
            db.delete(TABLE_AI_ASSESSMENTS, null, null);
            db.delete(TABLE_SESSION_ALIGNMENTS, null, null);
            db.delete(TABLE_SESSION_MAP_POINTS, null, null);
            db.delete(TABLE_SESSION_TRAJECTORY, null, null);
            db.delete(TABLE_SESSION_MAPS, null, null);
            db.delete(TABLE_MISSIONS, null, null);
            db.delete(TABLE_SPATIAL_MAPS, null, null);
            db.delete(TABLE_BUILDINGS, null, null);
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }
}
