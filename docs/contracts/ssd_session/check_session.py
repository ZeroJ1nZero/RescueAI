"""
SSD 세션 폴더 규격 검사기 (session.h5 HDF5 v1.0.0/v1.1.0 + map.json 1.0.0/1.1.0)

임베디드 → 서버로 넘기는 세션 폴더가 README.md의 규격 중 **서버가 읽는 부분**을 지키는지 검사합니다.
  - map.json 검사: 표준 라이브러리만 사용 (Python 3.10+)
  - session.h5 내부 검사: h5py·numpy가 있을 때만 수행 (서버 가상환경에는 있음). 없으면 건너뛰었다고 표시
v1.1.0 확장(플랫폼 경로 /derived/platform_poses, 레이더 /raw/radar·/map/radar_points)은 서버가 지도로 쓰므로 검사합니다.
카메라 기준 물체 위치(objects, /derived/observations, /map/points)는 서버가 쓰지 않으므로 검사하지 않습니다.
map.json 전체 스키마 검증은 임베디드의 map.schema.json / Reader 몫입니다.

  python check_session.py <세션 폴더>            # 규격 검사
  python check_session.py <세션 폴더> --no-hash  # sha256 재계산 생략 (크기만 확인, 큰 세션을 빠르게)

종료 코드: 0 = 통과, 1 = 규격 위반, 2 = 사용법 오류
"""

import argparse
import hashlib
import json
import sys
from pathlib import Path

SCHEMA_VERSIONS = ("1.0.0", "1.1.0")
SHA_HEX = set("0123456789abcdef")


def sha256_file(path: Path) -> str:
    h = hashlib.sha256()
    with open(path, "rb") as f:
        for chunk in iter(lambda: f.read(1 << 20), b""):
            h.update(chunk)
    return h.hexdigest()


def check_map(root: Path, verify_hash: bool):
    """map.json 검사. (오류 목록, map 내용, h5 경로) 반환"""
    errors = []
    err = errors.append
    mpath = root / "map.json"
    if not mpath.is_file():
        if any(root.glob("*.partial")):
            return [f"map.json이 없고 .partial 파일만 있습니다 (완료되지 않은 세션): {root}"], None, None
        return [f"map.json이 없습니다: {root}"], None, None
    try:
        m = json.loads(mpath.read_text(encoding="utf-8"),
                       parse_constant=lambda c: (_ for _ in ()).throw(ValueError(f"{c}는 JSON 값이 아닙니다")))
    except (UnicodeDecodeError, ValueError) as e:
        return [f"map.json을 읽을 수 없습니다: {e}"], None, None
    if not isinstance(m, dict):
        return ["map.json 최상위가 객체가 아닙니다"], None, None

    if m.get("schema_version") not in SCHEMA_VERSIONS:
        err(f"schema_version이 {'/'.join(SCHEMA_VERSIONS)} 중 하나가 아닙니다: {m.get('schema_version')!r}")
    src = m.get("source")
    if src is not None:
        if m.get("schema_version") != "1.1.0":
            err("source는 schema_version 1.1.0부터 쓸 수 있습니다")
        elif not isinstance(src, dict) or src.get("kind") not in ("onboard_sensors", "public_dataset")                 or not src.get("name") or not src.get("device_note"):
            err("source에 kind(onboard_sensors/public_dataset)·name·device_note가 필요합니다")
        elif src["kind"] == "public_dataset" and (not src.get("license") or not src.get("url")):
            err("공개 데이터셋(source.kind=public_dataset)은 license와 url이 필요합니다 (출처 표기)")
    if not isinstance(m.get("session_id"), str) or not m["session_id"]:
        err("session_id가 비어 있지 않은 문자열이 아닙니다")
    if m.get("status") not in ("complete", "partial", "failed"):
        err(f"status가 complete/partial/failed 중 하나가 아닙니다: {m.get('status')!r}")
    elif m["status"] == "failed":
        err("status가 failed입니다 (서버는 실패한 세션을 가져오지 않음)")
    if type(m.get("result_revision")) is not int or m["result_revision"] < 1:
        err(f"result_revision이 1 이상의 정수가 아닙니다: {m.get('result_revision')!r}")
    if not isinstance(m.get("synthetic"), bool):
        err(f"synthetic이 true/false가 아닙니다: {m.get('synthetic')!r}")

    h5 = m.get("hdf5")
    if not isinstance(h5, dict):
        err("hdf5 객체가 없습니다")
        return errors, m, None
    rel, size, digest = h5.get("path"), h5.get("size_bytes"), h5.get("sha256")
    if not (isinstance(digest, str) and len(digest) == 64 and set(digest) <= SHA_HEX):
        err(f"hdf5.sha256이 소문자 16진수 64자가 아닙니다: {digest!r}")
    if type(size) is not int or size < 0:
        err(f"hdf5.size_bytes가 0 이상의 정수가 아닙니다: {size!r}")
    if not isinstance(rel, str) or not rel:
        err("hdf5.path가 없습니다")
        return errors, m, None
    p = (root / rel).resolve()
    if not p.is_relative_to(root):
        err(f"hdf5.path가 세션 폴더 밖을 가리킵니다: {rel}")
        return errors, m, None
    if not p.is_file():
        err(f"hdf5.path 파일이 없습니다: {rel}")
        return errors, m, None
    if type(size) is int and p.stat().st_size != size:
        err(f"hdf5.size_bytes({size})가 실제 크기({p.stat().st_size})와 다릅니다: {rel}")
    if verify_hash and isinstance(digest, str) and sha256_file(p) != digest:
        err(f"hdf5.sha256이 파일과 다릅니다: {rel}")
    return errors, m, p


def check_h5(path: Path):
    """session.h5 중 서버가 읽는 부분 검사. (오류 목록, 요약) 반환. h5py가 없으면 (None, 사유)"""
    try:
        import h5py
        import numpy as np
    except ImportError:
        return None, "h5py/numpy가 없어 session.h5 내부 검사를 건너뜀 (pip install h5py)"
    errors = []
    err = errors.append
    try:
        f = h5py.File(path, "r")
    except OSError as e:
        return [f"session.h5를 HDF5로 열 수 없습니다: {e}"], ""
    with f:
        if "/raw/color/data" not in f:
            return ["/raw/color/data가 없습니다"], ""
        data = f["/raw/color/data"]
        if data.dtype != np.uint8 or data.ndim != 4 or data.shape[3] != 3:
            err(f"/raw/color/data가 uint8 [N,H,W,3]이 아닙니다: dtype={data.dtype}, shape={data.shape}")
        n = data.shape[0]
        if n == 0:
            err("/raw/color/data에 프레임이 없습니다 (RGB 프레임 최소 1개 필요)")
        order = f["/raw/color"].attrs.get("channel_order")
        if isinstance(order, bytes):
            order = order.decode()
        if order is not None and order != "RGB":
            err(f"/raw/color attrs channel_order가 RGB가 아닙니다: {order!r}")
        if "/raw/color/time_us" not in f:
            err("/raw/color/time_us가 없습니다")
        else:
            t = f["/raw/color/time_us"]
            if t.dtype != np.int64 or t.shape != (n,):
                err(f"/raw/color/time_us가 int64 [N={n}]이 아닙니다: dtype={t.dtype}, shape={t.shape}")
            elif n > 1 and np.any(np.diff(t[:]) < 0):
                err("/raw/color/time_us가 시간순이 아닙니다")
        imu_counts = []
        for k in ("accel", "gyro"):
            d, tt = f.get(f"/raw/imu/{k}/data"), f.get(f"/raw/imu/{k}/time_us")
            if d is None and tt is None:
                imu_counts.append(f"{k} 없음")
                continue
            if d is None or tt is None:
                err(f"/raw/imu/{k}의 data와 time_us 중 하나만 있습니다")
                continue
            if d.ndim != 2 or d.shape[1] != 3 or tt.shape != (d.shape[0],):
                err(f"/raw/imu/{k}가 data [M,3] + time_us [M]이 아닙니다: {d.shape}, {tt.shape}")
            elif d.shape[0] > 1 and np.any(np.diff(tt[:]) < 0):
                err(f"/raw/imu/{k}/time_us가 시간순이 아닙니다")
            imu_counts.append(f"{k} {d.shape[0]}개")
        summary = f"RGB {n}프레임 {data.shape[2]}x{data.shape[1]}, " + ", ".join(imu_counts)
        summary += check_extension(f, err, np)
    return errors, summary


def check_extension(f, err, np) -> str:
    """v1.1.0 확장: 플랫폼 경로·레이더 점군 (있을 때만)"""
    notes = []
    if "/derived/platform_poses" in f:
        rows = f["/derived/platform_poses"][:]
        need = {"time_us", "submap_id", "status", "T_map_from_base", "source"}
        if rows.dtype.names is None or not need <= set(rows.dtype.names):
            err(f"/derived/platform_poses 필드가 {sorted(need)}가 아닙니다")
        else:
            if len(rows) > 1 and np.any(np.diff(rows["time_us"]) <= 0):
                err("/derived/platform_poses/time_us가 엄격한 시간순이 아닙니다")
            tracked = np.array([s == b"tracked" for s in rows["status"]], bool)
            if tracked.any() and not np.isfinite(rows["T_map_from_base"][tracked]).all():
                err("tracked 플랫폼 자세에 NaN/Inf가 있습니다")
            notes.append(f"플랫폼 경로 {int(tracked.sum())}점")
    if "/map/radar_points/positions" in f:
        pos = f["/map/radar_points/positions"]
        if pos.dtype != np.float32 or pos.ndim != 2 or pos.shape[1] != 3:
            err(f"/map/radar_points/positions가 float32 [Q,3]이 아닙니다: {pos.dtype}, {pos.shape}")
        else:
            for name in ("submap_id", "scan_index", "point_index", "intensity"):
                d = f.get(f"/map/radar_points/{name}")
                if d is None or d.shape != (pos.shape[0],):
                    err(f"/map/radar_points/{name}가 없거나 길이가 positions와 다릅니다")
            for i in range(0, pos.shape[0], 262144):
                if not np.isfinite(pos[i:i + 262144]).all():
                    err("/map/radar_points/positions에 NaN/Inf가 있습니다")
                    break
            if "/raw/radar/scans" not in f or "/derived/platform_poses" not in f:
                err("/map/radar_points에는 /raw/radar/scans와 /derived/platform_poses가 함께 있어야 합니다")
            notes.append(f"레이더 지도 점 {pos.shape[0]}개")
    return (", " + ", ".join(notes)) if notes else ""


def main() -> int:
    ap = argparse.ArgumentParser(description="SSD 세션 폴더 규격(session.h5 + map.json) 검사")
    ap.add_argument("session", help="세션 폴더 (map.json과 session.h5가 있는 폴더)")
    ap.add_argument("--no-hash", action="store_true", help="sha256 재계산 생략 (크기만 확인)")
    args = ap.parse_args()
    if hasattr(sys.stdout, "reconfigure"):
        sys.stdout.reconfigure(errors="replace")

    root = Path(args.session).resolve()
    if not root.is_dir():
        print(f"[오류] 폴더가 아닙니다: {root}")
        return 2
    errors, m, h5_path = check_map(root, verify_hash=not args.no_hash)
    summary = note = None
    if h5_path is not None:
        h5_errors, info = check_h5(h5_path)
        if h5_errors is None:
            note = info
        else:
            errors += h5_errors
            summary = info
    if errors:
        print(f"[실패] 규격 위반 {len(errors)}건: {root}")
        for e in errors[:50]:
            print(f"  - {e}")
        if len(errors) > 50:
            print(f"  ... 외 {len(errors) - 50}건")
        return 1
    print(f"[통과] {root}")
    print(f"  session_id {m['session_id']}, status {m['status']}, revision {m['result_revision']}"
          f"{', synthetic(실측 아님)' if m['synthetic'] else ''}")
    if summary:
        print(f"  {summary}")
    if note:
        print(f"  [주의] {note}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
