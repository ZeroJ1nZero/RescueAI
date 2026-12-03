"""
연암소방대 - 세션 지도 가져오기 (session.h5 → 경로·점군 DB 저장)

규격: docs/contracts/ssd_session/README.md (HDF5 v1.1.0 확장: 플랫폼 경로·레이더 점군)
서버는 임베디드 코드를 import하지 않고 h5를 직접 읽습니다.

- 경로: /derived/platform_poses(v1.1.0, 로봇·드론 몸체 자세)가 있으면 그것을, 없으면
        /derived/poses 중 status=tracked인 카메라 자세를 씁니다. 위치(T의 이동 성분)와 yaw만 저장.
- 레이더 점군: /map/radar_points (세션 좌표). 점이 많아서 voxel_m 격자로 묶어 평균 위치·점 수·평균 세기를 저장.
  원본 점 전체는 session.h5에 남아 있습니다.
- 좌표는 세션 자체 좌표(진입 지점 원점, m). 건물 외곽선 정렬은 session_map_alignments에 따로 둡니다.
"""
from dataclasses import dataclass
from typing import Dict, List, Optional

import h5py
import numpy as np
from sqlalchemy.orm import Session

from app.models.mission import Mission
from app.models.session_map import SessionMap, SessionMapPoint, SessionTrajectoryPoint

DEFAULT_VOXEL_M = 0.1
BLOCK = 262_144


def _decode(v):
    return v.decode("utf-8") if isinstance(v, (bytes, np.bytes_)) else v


@dataclass
class MapImportResult:
    session_map_id: Optional[int] = None
    already_imported: bool = False
    trajectory_points: int = 0
    trajectory_source: Optional[str] = None
    radar_points_raw: int = 0
    radar_voxels: int = 0


def read_trajectory(f: h5py.File):
    """(time_us, submap_id, xyz[N,3], yaw[N], source) — 추적 성공 자세만, 시간순"""
    if "/derived/platform_poses" in f:
        rows = f["/derived/platform_poses"][:]
        key, source = "T_map_from_base", None
    elif "/derived/poses" in f:
        rows = f["/derived/poses"][:]
        key, source = "T_map_from_depth", "camera_pose"
    else:
        return np.empty(0, np.int64), np.empty(0, np.int64), np.empty((0, 3)), np.empty(0), None
    mask = np.array([_decode(s) == "tracked" for s in rows["status"]], bool)
    rows = rows[mask]
    if len(rows) == 0:
        return np.empty(0, np.int64), np.empty(0, np.int64), np.empty((0, 3)), np.empty(0), source
    order = np.argsort(rows["time_us"], kind="stable")
    rows = rows[order]
    mats = rows[key]
    if key == "T_map_from_base":
        sources = sorted({_decode(s) for s in rows["source"]})
        source = ",".join(sources)
        forward = mats[:, :3, 0]   # 몸체 X(앞) 축
    else:
        forward = mats[:, :3, 2]   # 카메라 광축(Z 앞)
    yaw = np.arctan2(forward[:, 1], forward[:, 0])
    return rows["time_us"].astype(np.int64), rows["submap_id"].astype(np.int64), mats[:, :3, 3], yaw, source


def voxelize_radar(f: h5py.File, voxel_m: float):
    """/map/radar_points → 복셀 목록. 반환: (raw_count, dict 배열들)"""
    if "/map/radar_points/positions" not in f:
        return 0, None
    pos_ds = f["/map/radar_points/positions"]
    n = len(pos_ds)
    if n == 0:
        return 0, None
    scans = f["/raw/radar/scans"][:]
    acc: Dict[tuple, list] = {}
    for start in range(0, n, BLOCK):
        end = min(n, start + BLOCK)
        pos = pos_ds[start:end].astype(np.float64)
        sid = f["/map/radar_points/submap_id"][start:end]
        inten = f["/map/radar_points/intensity"][start:end].astype(np.float64)
        t = scans["time_us"][f["/map/radar_points/scan_index"][start:end]]
        cells = np.floor(pos / voxel_m).astype(np.int64)
        keys = np.concatenate([sid[:, None], cells], axis=1)
        uniq, inv = np.unique(keys, axis=0, return_inverse=True)
        inv = inv.reshape(-1)
        cnt = np.bincount(inv, minlength=len(uniq))
        sums = np.stack([np.bincount(inv, pos[:, k], len(uniq)) for k in range(3)], axis=1)
        finite = np.isfinite(inten)
        isum = np.bincount(inv, np.where(finite, inten, 0.0), len(uniq))
        icnt = np.bincount(inv, finite.astype(float), len(uniq))
        tmin = np.full(len(uniq), np.iinfo(np.int64).max)
        tmax = np.full(len(uniq), np.iinfo(np.int64).min)
        np.minimum.at(tmin, inv, t)
        np.maximum.at(tmax, inv, t)
        for i, k in enumerate(map(tuple, uniq)):
            a = acc.get(k)
            if a is None:
                acc[k] = [int(cnt[i]), sums[i], float(isum[i]), float(icnt[i]), int(tmin[i]), int(tmax[i])]
            else:
                a[0] += int(cnt[i]); a[1] = a[1] + sums[i]; a[2] += float(isum[i]); a[3] += float(icnt[i])
                a[4] = min(a[4], int(tmin[i])); a[5] = max(a[5], int(tmax[i]))
    return n, acc


def import_session_map(db: Session, mission: Mission, session, voxel_m: float = DEFAULT_VOXEL_M) -> MapImportResult:
    """session: fire_vision_importer.FireVisionSession. 같은 session_id는 한 번만 저장."""
    if voxel_m <= 0:
        raise ValueError("voxel_m은 0보다 커야 합니다")
    result = MapImportResult()
    existing = db.query(SessionMap).filter(SessionMap.session_key == session.session_key).first()
    if existing:
        if existing.mission_id != mission.mission_id:
            raise ValueError(f"이 세션 지도는 이미 작전 #{existing.mission_id}으로 가져왔습니다")
        result.session_map_id = existing.session_map_id
        result.already_imported = True
        result.trajectory_points = existing.trajectory_count
        result.trajectory_source = existing.trajectory_source
        result.radar_points_raw = existing.radar_raw_point_count
        result.radar_voxels = existing.radar_point_count
        return result

    m = session.manifest
    with h5py.File(session.h5_path, "r") as f:
        t_us, sub, xyz, yaw, traj_source = read_trajectory(f)
        raw_count, voxels = voxelize_radar(f, voxel_m)

    source = m.get("source") or {}
    coords = m.get("coordinates") or {}
    length = float(np.linalg.norm(np.diff(xyz, axis=0), axis=1)[np.diff(sub) == 0].sum()) if len(xyz) > 1 else 0.0
    all_pts = [xyz] if len(xyz) else []
    if voxels:
        all_pts.append(np.array([v[1] / v[0] for v in voxels.values()]))
    bounds = None
    if all_pts:
        stacked = np.concatenate(all_pts)
        bounds = {"min": [round(float(v), 3) for v in stacked.min(axis=0)],
                  "max": [round(float(v), 3) for v in stacked.max(axis=0)]}

    smap = SessionMap(
        mission_id=mission.mission_id, session_key=session.session_key,
        schema_version=m.get("schema_version"), result_status=m.get("status"), synthetic=bool(m.get("synthetic")),
        hdf5_sha256=(m.get("hdf5") or {}).get("sha256"),
        source_kind=source.get("kind", "onboard_sensors"), source_name=source.get("name"),
        source_url=source.get("url"), source_license=source.get("license"), source_citation=source.get("citation"),
        device_note=source.get("device_note"),
        coordinate_frame=f"session map_local ({coords.get('map_local', 'X forward, Y left, Z up')}), m",
        origin_note=coords.get("origin", "")[:255],
        trajectory_source=traj_source, trajectory_count=len(t_us), trajectory_length_m=round(length, 3),
        radar_point_count=len(voxels or {}), radar_raw_point_count=raw_count,
        radar_voxel_m=voxel_m if voxels else None, bounds=bounds,
        features=m.get("features") or {}, warnings=(m.get("quality") or {}).get("warnings") or [],
        session_dir=str(session.root),
    )
    db.add(smap)
    db.flush()
    sid = smap.session_map_id
    traj_rows: List[dict] = [
        {"session_map_id": sid, "seq": i, "submap_id": int(sub[i]), "time_us": int(t_us[i]),
         "timestamp": session.base_ms + int(t_us[i]) // 1000,
         "x": round(float(xyz[i, 0]), 4), "y": round(float(xyz[i, 1]), 4), "z": round(float(xyz[i, 2]), 4),
         "yaw_rad": round(float(yaw[i]), 5)}
        for i in range(len(t_us))
    ]
    if traj_rows:
        db.bulk_insert_mappings(SessionTrajectoryPoint, traj_rows)
    if voxels:
        rows = []
        for (submap, *_), (cnt, s, isum, icnt, tmin, tmax) in voxels.items():
            c = s / cnt
            rows.append({"session_map_id": sid, "sensor": "radar", "submap_id": int(submap),
                         "x": round(float(c[0]), 3), "y": round(float(c[1]), 3), "z": round(float(c[2]), 3),
                         "hit_count": cnt, "mean_intensity": round(isum / icnt, 3) if icnt else None,
                         "first_time_us": tmin, "last_time_us": tmax})
        for i in range(0, len(rows), 5000):
            db.bulk_insert_mappings(SessionMapPoint, rows[i:i + 5000])
    db.commit()
    result.session_map_id = sid
    result.trajectory_points = len(traj_rows)
    result.trajectory_source = traj_source
    result.radar_points_raw = raw_count
    result.radar_voxels = len(voxels or {})
    return result
