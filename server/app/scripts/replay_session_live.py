"""
실제 녹화 세션(session.h5)을 replay해 실시간 공간지도로 보내기 — 안드로이드 앱 지도 확인용

한 번 실행하면 다음을 차례로 합니다. 외곽선·진입점은 임의 값이며 실제 건물과 관계없습니다.
  [앱 대신]  로그인 → 임의 사각형 건물 외곽선 등록 (기본 40 m × 30 m, 지상 3층/지하 1층)
             --no-app-setup이면 건너뜀: 앱 설정 화면에서 현장책임자가 직접 외곽선·진입점·층을 정함
  [송신]     edge/fire_vision `spatial replay --realtime` 실행: 녹화 속도대로 Open3D 위치 추정을 다시 계산해 서버로 송신
  [앱 대신]  TRACKING_STATE needs_alignment → 임의 진입점(외곽선 서쪽 벽 가운데, 동쪽 방향)·시작 층 찍기
             끊김 뒤 새 submap → 직전 submap의 마지막 위치·방향으로 다시 찍기
             --floor-at 초:층 → 그 시각에 층 전환 (12-13 세션은 한 층에서 찍었으므로 층 선택 확인용)
  [보고]     위치 추정 결과(추적 성공 비율, 끊김 횟수, 이동 거리) — replay 출력 session.h5의 derived/poses 기준
             송신 측 디스크 버퍼(로컬 버퍼)와 서버 저장 수 비교 — 서버를 잠시 꺼도 빠짐없이 저장됐는지

서버가 replay 도중 잠시 꺼져도(로컬 버퍼 시험) 이 스크립트는 WebSocket·API를 다시 붙여 계속합니다.

사용 (server/ 폴더, 서버 실행 중, 작전이 ACTIVE·장비 EDGE-CAM-01):
  python app/scripts/replay_session_live.py \\
      ../../RescueAI-Embedded/edge/fire_vision/configs/results/pc-sessions/20261213T073841-724d9fc9d6d1/session.h5 \\
      --mission 1 --floor-at 15:2
  옵션: --no-realtime (가능한 빨리) / --keep-output / --keep-compression / --lat 37.5665 --lon 126.9780 / --heading 90 / --start-floor 1
        --edge-dir ../edge/fire_vision (fire-vision 설치 위치) / --report-json <파일> / --no-floor-change / --no-app-setup

파트 간 코드 import 없이 edge CLI를 프로세스로 실행합니다.
"""
import argparse
import asyncio
import json
import math
import os
import sys
import tempfile
import time
from pathlib import Path
from typing import Any, Dict, List, Optional

import requests

R = 6378137.0


def offset(lat: float, lon: float, east: float, north: float):
    return lat + math.degrees(north / R), lon + math.degrees(east / (R * math.cos(math.radians(lat))))


def floor_label(f: int) -> str:
    return f"B{-f}" if f < 0 else f"{f}F"


class Driver:
    def __init__(self, a):
        self.a = a
        self.base = a.server.rstrip("/")
        self.http = requests.Session()
        self.events: List[Dict[str, Any]] = []
        self.sid: Optional[int] = None
        self.aligned_submaps = set()
        self.last_geo: Optional[Dict[str, Any]] = None  # 정렬된 마지막 경로 점의 geo
        self.current_floor = a.start_floor
        self.timeline: List[str] = []
        self.t0 = time.monotonic()
        self.backfill_markers = 0

    def log(self, msg: str):
        line = f"[{time.monotonic() - self.t0:6.1f}s] {msg}"
        self.timeline.append(line)
        print(line, flush=True)

    def app(self, method: str, path: str, retry_s: float = 60.0, **kw):
        """앱 대신 부르는 API. 서버가 잠시 꺼져 있으면 retry_s 동안 다시 시도"""
        deadline = time.monotonic() + retry_s
        while True:
            try:
                r = self.http.request(method, self.base + "/api/v1" + path,
                                      headers={"Authorization": f"Bearer {self.token}"}, timeout=10, **kw)
                break
            except requests.ConnectionError:
                if time.monotonic() >= deadline:
                    raise
                time.sleep(0.5)
        if r.status_code >= 400:
            raise RuntimeError(f"{method} {path} → HTTP {r.status_code}: {r.text[:300]}")
        return r.json()

    # ------------------------------------------------------------ WebSocket
    async def listen(self):
        """서버가 잠시 꺼져도(로컬 버퍼 시험) 다시 붙음"""
        import websockets
        url = self.base.replace("http", "ws", 1) + f"/ws/missions/{self.a.mission}/dashboard?token={self.token}"
        down_since = None
        while True:
            try:
                async with websockets.connect(url, max_size=None) as ws:
                    if down_since is not None:
                        self.log(f"WebSocket 다시 연결 (서버 응답 없음 {time.monotonic() - down_since:.1f}s)")
                        down_since = None
                    self.ws_ready.set()
                    async for msg in ws:
                        try:
                            e = json.loads(msg)
                        except ValueError:
                            continue
                        if isinstance(e, dict):
                            await self.on_event(e)
            except (OSError, websockets.exceptions.WebSocketException) as ex:
                if down_since is None:
                    down_since = time.monotonic()
                    self.log(f"WebSocket 끊김: {type(ex).__name__} — 다시 연결 시도")
            await asyncio.sleep(0.5)

    async def on_event(self, e: Dict[str, Any]):
        kind = e.get("type")
        if kind == "LIVE_SESSION_STARTED" and self.sid is None:
            s = e.get("session") or {}
            self.sid = s.get("live_session_id")
            self.log(f"LIVE_SESSION_STARTED live_session_id={self.sid} key={s.get('session_key')}")
            return
        if self.sid is None or e.get("live_session_id") != self.sid:
            return
        self.events.append(e)
        if kind == "LIVE_POSE":
            for p in e.get("points") or []:
                if p.get("geo"):
                    self.last_geo = p["geo"]
        elif kind == "TRACKING_STATE":
            self.log(f"TRACKING_STATE {e.get('state')} submap={e.get('submap_id')} "
                     f"needs_alignment={e.get('needs_alignment')} reason={e.get('reason')}")
            if (self.a.app_setup and e.get("state") == "tracked" and e.get("needs_alignment")
                    and e.get("submap_id") not in self.aligned_submaps):
                await self.align(e.get("submap_id"))
        elif kind == "FLOOR_CHANGED":
            self.current_floor = e.get("floor", self.current_floor)
            self.log(f"FLOOR_CHANGED {floor_label(e['previous_floor'])} → {floor_label(e['floor'])} (from_seq {e.get('from_seq')})")
        elif kind == "FLOOR_CHANGE_SUSPECTED":
            self.log(f"FLOOR_CHANGE_SUSPECTED dz={e.get('dz_m')} m (안내만, 층은 스크립트 일정대로)")
        elif kind == "AI_MARKER_ALERT":
            self.backfill_markers += int(bool(e.get("backfill")))
            self.log(f"AI_MARKER_ALERT {e.get('hazard_level')} {e.get('poi_type')} floor={e.get('floor')} "
                     f"geo={'있음' if e.get('geo') else '없음'}{' (밀린 것 메우기)' if e.get('backfill') else ''}")
        elif kind == "ALIGNMENT_UPDATED":
            self.log(f"ALIGNMENT_UPDATED submap={e['alignment']['submap_id']} relabeled={e.get('relabeled_points')}")

    async def align(self, submap_id: int):
        a = self.a
        if self.last_geo is None:  # 첫 submap: 임의 진입점
            lat, lon = offset(a.lat, a.lon, 0.0, 0.0)
            heading = a.heading
            why = "진입점"
        else:  # 끊김 뒤: 직전 submap 마지막 위치·방향 (현장에서는 무전으로 들은 위치)
            lat, lon, heading = self.last_geo["lat"], self.last_geo["lon"], self.last_geo["heading_deg"]
            why = "직전 submap 마지막 위치"
        self.aligned_submaps.add(submap_id)
        for attempt in range(5):
            try:
                await asyncio.to_thread(self.app, "POST", f"/missions/{a.mission}/live/sessions/{self.sid}/alignment",
                                        json={"latitude": lat, "longitude": lon, "heading_deg": heading,
                                              "floor": self.current_floor})
                self.log(f"정렬 찍기 submap={submap_id} ({why}) {floor_label(self.current_floor)} heading={heading:.0f}°")
                return
            except RuntimeError as ex:
                self.log(f"정렬 실패, 다시 시도: {ex}")
                await asyncio.sleep(0.5)

    async def floor_schedule(self):
        for at_s, floor in self.a.floor_at:
            while time.monotonic() - self.replay_t0 < at_s:
                if self.proc.returncode is not None:
                    return
                await asyncio.sleep(0.1)
            if self.sid is None:
                self.log(f"층 전환 {floor_label(floor)} 건너뜀: 세션 없음")
                continue
            await asyncio.to_thread(self.app, "POST", f"/missions/{self.a.mission}/live/sessions/{self.sid}/floor",
                                    json={"floor": floor, "note": f"replay 스크립트: {at_s:.0f}초에 층 전환"})
            self.log(f"층 전환 요청 → {floor_label(floor)}")

    # ------------------------------------------------------------ 실행
    def edge_config(self) -> str:
        a = self.a
        edge = Path(a.edge_dir).resolve()
        cfg_path = (edge / a.config).resolve()
        cfg = json.loads(cfg_path.read_text(encoding="utf-8"))
        # replay 출력은 위치 추정을 다시 계산하려고 만드는 사본: 압축하면 이 PC에서 쓰기가 30 fps를 못 따라가
        # 분석 결과가 밀리고(분석 ~0.4 Hz) 압축을 끄면 ~3 Hz. 보고 뒤 지움 (--keep-output으로 보관)
        cfg["storage"]["path"] = str((Path(a.edge_dir).resolve() / "results" / ("live-sessions" if a.live_seconds else "replay-live-sessions")))
        if not a.keep_compression:
            cfg["hdf5"]["compression"] = None
        cfg["live"].update(enabled=True, server_url=a.server, mission_id=a.mission)
        fd, path = tempfile.mkstemp(prefix="replay-live-", suffix=".json")
        with os.fdopen(fd, "w", encoding="utf-8") as f:
            json.dump(cfg, f, ensure_ascii=False, indent=2)
        return path

    async def run(self) -> int:
        a = self.a
        r = self.http.post(self.base + "/api/v1/auth/login", headers={"X-Terminal-Id": a.terminal},
                           json={"service_number": a.service_number, "pin": a.pin}, timeout=10)
        r.raise_for_status()
        self.token = r.json()["access_token"]
        if a.new_mission:
            m = self.app("POST", "/missions", json={"title": "카메라 실시간" if a.live_seconds else f"실제 세션 replay {Path(a.session).parent.name}",
                                                    "building_id": 1, "device_id": a.device_id})
            a.mission = m["mission_id"]
            self.log(f"새 작전 #{a.mission}")
        m = self.app("GET", f"/missions/{a.mission}")
        if m.get("status") != "ACTIVE" or m.get("device_id") != a.device_id:
            print(f"작전 #{a.mission}이 ACTIVE·{a.device_id}가 아닙니다: {m.get('status')} {m.get('device_id')}")
            return 2

        if a.app_setup:
            corners = [offset(a.lat, a.lon, e, n) for e, n in
                       ((-2, -a.depth_m / 2), (a.width_m - 2, -a.depth_m / 2), (a.width_m - 2, a.depth_m / 2), (-2, a.depth_m / 2))]
            b = self.app("PUT", f"/missions/{a.mission}/live/building", json={
                "source": "manual", "name": f"임의 외곽선 ({a.width_m:.0f} m × {a.depth_m:.0f} m, 실제 건물 아님)",
                "outline": [list(c) for c in corners], "floors_above": a.floors_above, "floors_below": a.floors_below})
            self.log(f"건물 외곽선 등록: 층 {[floor_label(f) for f in b['floors']]}")
        else:
            self.log("앱 설정 화면에서 외곽선·진입점·층을 정합니다 (스크립트는 정렬·층 전환을 하지 않음)")

        self.ws_ready = asyncio.Event()
        listener = asyncio.create_task(self.listen())
        await asyncio.wait_for(self.ws_ready.wait(), 10)

        cfg = self.edge_config()
        exe = Path(a.edge_dir).resolve() / ".venv" / "Scripts" / "fire-vision.exe"
        if not exe.exists():
            exe = Path(a.edge_dir).resolve() / ".venv" / "bin" / "fire-vision"
        if a.live_seconds:
            cmd = [str(exe), "spatial", "record", "--config", cfg, "--duration", str(a.live_seconds)]
        else:
            cmd = [str(exe), "spatial", "replay", "--config", cfg, str(Path(a.session).resolve())]
        if not a.live_seconds and not a.no_realtime:
            cmd[3:3] = ["--realtime", "--speed", str(a.speed)]
        self.log(f"카메라 실시간 촬영 시작: {a.live_seconds:.0f}초" if a.live_seconds else
                 "replay 시작: " + " ".join(cmd[1:4]) + f" {Path(a.session).parent.name}")
        self.replay_t0 = time.monotonic()
        self.proc = await asyncio.create_subprocess_exec(*cmd, stdout=asyncio.subprocess.PIPE,
                                                         stderr=asyncio.subprocess.PIPE, cwd=str(Path(a.edge_dir).resolve()))
        sched = asyncio.create_task(self.floor_schedule())
        statuses: List[Dict[str, Any]] = []

        async def pump_out():
            async for raw in self.proc.stdout:
                try:
                    statuses.append(json.loads(raw))
                except ValueError:
                    pass

        async def pump_err():
            warned = 0
            async for raw in self.proc.stderr:
                line = raw.decode("utf-8", "replace").rstrip()
                if "live uplink:" in line and "WARNING" in line:
                    warned += 1  # 서버가 꺼진 동안 2초마다 나옴: 처음과 50번째마다만 보임
                    if warned != 1 and warned % 50:
                        continue
                if any(k in line for k in ("ERROR", "WARNING", "live uplink", "Traceback")):
                    self.log("edge: " + line[-220:])

        await asyncio.gather(pump_out(), pump_err(), self.proc.wait())
        replay_s = time.monotonic() - self.replay_t0
        await asyncio.sleep(1.0)
        sched.cancel()
        os.unlink(cfg)
        final = statuses[-1] if statuses else {}
        self.log(f"replay 끝: state={final.get('state')} rc={self.proc.returncode} ({replay_s:.1f}s)")

        # Gemma 마커가 늦게 올 수 있음 (밀린 스냅샷 메우기 포함)
        if self.sid is not None and a.wait_markers > 0:
            self.log(f"Gemma 마커 {a.wait_markers:.0f}초 대기")
            await asyncio.sleep(a.wait_markers)
        listener.cancel()

        report = {"session": "카메라 실시간" if a.live_seconds else Path(a.session).parent.name, "replay_seconds": round(replay_s, 1),
                  "replay_state": final.get("state"), "replay_error": final.get("error"),
                  "live_session_id": self.sid, "uplink": final.get("live"),
                  "health": final.get("health"), "timeline": self.timeline}
        out_dir = final.get("session_directory")
        if out_dir and (Path(out_dir) / "session.h5").exists():
            report["pose"] = pose_report(Path(out_dir) / "session.h5")
            report["replay_output"] = out_dir
            if not a.keep_output and not a.live_seconds:
                import shutil
                shutil.rmtree(out_dir, ignore_errors=True)
                report["replay_output"] = None
        if self.sid is not None:
            live = self.app("GET", f"/missions/{a.mission}/live?session_id={self.sid}")
            s = live["sessions"][0] if live["sessions"] else {}
            traj = live["trajectory"]
            per_floor: Dict[int, int] = {}
            for p in traj:
                per_floor[p["floor"]] = per_floor.get(p["floor"], 0) + 1
            report["server"] = {"trajectory_points": live["trajectory_total"],
                                "points_with_geo": sum(1 for p in traj if p["geo"]),
                                "points_per_floor": {floor_label(f): n for f, n in sorted(per_floor.items())},
                                "frames_received": s.get("frame_count"), "frames_analyzed": s.get("frames_analyzed"),
                                "markers": len(live["markers"]),
                                "markers_per_floor": _count(live["markers"], "floor"),
                                "backfill_markers_broadcast": self.backfill_markers,
                                "alignments": len(s.get("alignments") or []), "current_floor": s.get("current_floor"),
                                "analyzer": live["analyzer"]}
            u = report.get("uplink") or {}
            if u:
                report["local_buffer"] = {
                    "tracked_poses_offered": u.get("tracked_poses_offered"),
                    "trajectory_points_saved": live["trajectory_total"],
                    "frames_spooled": u.get("frames_spooled"), "frames_received": s.get("frame_count"),
                    "longest_offline_s": u.get("longest_offline_s"), "max_spool_files": u.get("max_spool_files"),
                    "left_in_spool": (u.get("spool_pending_poses") or 0) + (u.get("spool_pending_frames") or 0),
                    "nothing_lost": (u.get("tracked_poses_offered") == live["trajectory_total"]
                                     and u.get("frames_spooled") == s.get("frame_count")),
                }
        print_report(report)
        if a.report_json:
            Path(a.report_json).write_text(json.dumps(report, ensure_ascii=False, indent=2), encoding="utf-8")
            print(f"보고서: {a.report_json}")
        return 0 if final.get("state") == "DONE" else 1


def _count(items, key):
    out: Dict[str, int] = {}
    for it in items:
        k = floor_label(it[key]) if isinstance(it.get(key), int) else str(it.get(key))
        out[k] = out.get(k, 0) + 1
    return out


def loop_gap(poses) -> Optional[Dict[str, Any]]:
    """시작점-끝점 간격 (한 바퀴 돌아온 촬영 확인용). 끊긴 곳은 끊기기 직전 자세에서 이어진다고 봄"""
    import numpy as np
    world, last, sub, first = np.eye(4), None, None, None
    for p in poses:
        if p["status"] not in (b"tracked", "tracked"):
            continue
        T = np.asarray(p["T_map_from_depth"], float)
        if last is not None and int(p["submap_id"]) != sub:
            world = last @ np.linalg.inv(T)
        sub, last = int(p["submap_id"]), world @ T
        first = last[:3, 3].copy() if first is None else first
    if last is None:
        return None
    d = last[:3, 3] - first
    return {"gap_m": round(float(np.linalg.norm(d[:2])), 2), "height_gap_m": round(float(abs(d[2])), 2)}


def pose_report(h5_path: Path) -> Dict[str, Any]:
    """replay 출력의 derived/poses: 분석된 깊이 프레임마다 한 줄 (status, submap_id, T_map_from_depth)"""
    import h5py
    import numpy as np
    with h5py.File(h5_path, "r") as f:
        poses = f["derived/poses"][:]
        depth_frames = len(f["raw/depth/time_us"])
    status = [s.decode() if isinstance(s, bytes) else str(s) for s in poses["status"]]
    tracked = np.array([s == "tracked" for s in status])
    reasons: Dict[str, int] = {}
    for s in status:
        if s != "tracked":
            reasons[s] = reasons.get(s, 0) + 1
    # 끊김: tracked → 그 외로 바뀐 횟수, submap 수
    drops = int(sum(1 for i in range(1, len(tracked)) if tracked[i - 1] and not tracked[i]))
    submaps = sorted({int(v) for v, t in zip(poses["submap_id"], tracked) if t})
    dist = 0.0
    prev = None
    for i in np.flatnonzero(tracked):
        p = poses[i]
        xyz = p["T_map_from_depth"][:3, 3]
        if prev is not None and prev[0] == int(p["submap_id"]):
            dist += float(np.linalg.norm(xyz - prev[1]))
        prev = (int(p["submap_id"]), xyz)
    t = poses["time_us"]
    return {"depth_frames_recorded": depth_frames, "frames_analyzed": int(len(poses)),
            "frames_tracked": int(tracked.sum()),
            "tracked_ratio_of_analyzed": round(float(tracked.mean()), 3) if len(poses) else None,
            "tracked_ratio_of_recorded": round(float(tracked.sum()) / depth_frames, 3) if depth_frames else None,
            "tracking_drops": drops, "submaps": len(submaps), "new_submaps_after_break": max(0, len(submaps) - 1),
            "not_tracked_reasons": reasons, "distance_m": round(dist, 2), "loop_gap": loop_gap(poses),
            "duration_s": round(float(t[-1] - t[0]) / 1e6, 1) if len(t) else None}


def print_report(r: Dict[str, Any]):
    print("\n===== 위치 추정 결과 =====")
    print(f"세션 {r['session']}  replay {r['replay_seconds']} s  상태 {r['replay_state']}")
    p = r.get("pose")
    if p:
        print(f"  녹화 깊이 프레임 {p['depth_frames_recorded']} / 분석 {p['frames_analyzed']} / 추적 성공 {p['frames_tracked']}")
        print(f"  추적 성공 비율: 분석 프레임 중 {p['tracked_ratio_of_analyzed']:.1%}, 녹화 프레임 중 {p['tracked_ratio_of_recorded']:.1%}")
        print(f"  끊김 {p['tracking_drops']}회, submap {p['submaps']}개, 실패 이유 {p['not_tracked_reasons']}")
        print(f"  이동 거리(같은 submap 안 누적) {p['distance_m']} m  / 시간 {p['duration_s']} s")
        if p.get("loop_gap"):
            print(f"  시작점-끝점 간격 {p['loop_gap']['gap_m']} m (높이 차 {p['loop_gap']['height_gap_m']} m)")
    u = r.get("uplink") or {}
    if u:
        print(f"  송신: 자세 {u.get('poses_sent')} (버림 {u.get('poses_dropped')}), 스냅샷 {u.get('frames_sent')} "
              f"(버림 {u.get('frames_dropped')}), 오류 {u.get('errors')}")
    s = r.get("server")
    if s:
        print(f"  서버: 경로 점 {s['trajectory_points']} (geo 있음 {s['points_with_geo']}), 층별 {s['points_per_floor']}, "
              f"스냅샷 {s['frames_received']} (Gemma 분석 {s['frames_analyzed']}), "
              f"마커 {s['markers']} {s['markers_per_floor']}, 정렬 {s['alignments']}회")
        an = s["analyzer"]
        print(f"  Gemma: 분석 {an.get('analyzed')}, 그중 밀린 것 메우기 {an.get('backfilled')}, 오류 {an.get('last_error')}")
    lb = r.get("local_buffer")
    if lb:
        print("\n===== 로컬 버퍼 =====")
        print(f"  가장 긴 끊김 {lb['longest_offline_s']} s, 버퍼 최대 {lb['max_spool_files']}개 파일, 남은 것 {lb['left_in_spool']}")
        print(f"  추적 자세 {lb['tracked_poses_offered']} → 서버 경로 점 {lb['trajectory_points_saved']}")
        print(f"  스냅샷 {lb['frames_spooled']} → 서버 저장 {lb['frames_received']}")
        print(f"  빠짐없이 저장: {'예' if lb['nothing_lost'] else '아니오'}")


def main():
    p = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    p.add_argument("session", nargs="?", help="녹화 세션의 session.h5 (--live-seconds면 생략)")
    p.add_argument("--live-seconds", type=float, help="녹화 파일 대신 연결된 카메라로 N초 동안 실시간 촬영 (촬영본은 results/live-sessions에 보관)")
    p.add_argument("--server", default="http://127.0.0.1:8000")
    p.add_argument("--mission", type=int, default=1)
    p.add_argument("--new-mission", action="store_true", help="EDGE-CAM-01로 새 작전을 만들어 사용 (앱 작전 번호도 맞출 것)")
    p.add_argument("--edge-dir", default=str(Path(__file__).resolve().parents[3] / "edge" / "fire_vision"))
    p.add_argument("--config", default="configs/spatial-pc-live.json", help="edge-dir 기준")
    p.add_argument("--no-realtime", action="store_true", help="녹화 속도 대신 가능한 빨리 재생")
    p.add_argument("--speed", type=float, default=1.0, help="재생 속도 (0.5 = 절반 속도: 분석이 건너뛰는 프레임이 줄어 추적이 덜 끊김)")
    p.add_argument("--lat", type=float, default=37.5665)
    p.add_argument("--lon", type=float, default=126.9780)
    p.add_argument("--heading", type=float, default=90.0, help="진입 방향 (진북 기준 시계 방향, 도)")
    p.add_argument("--width-m", type=float, default=40.0)
    p.add_argument("--depth-m", type=float, default=30.0)
    p.add_argument("--floors-above", type=int, default=3)
    p.add_argument("--floors-below", type=int, default=1)
    p.add_argument("--start-floor", type=int, default=1)
    p.add_argument("--floor-at", action="append", default=None,
                   help="초:층 (replay 시작 기준, 반복 가능). 기본 15:2")
    p.add_argument("--no-floor-change", action="store_true", help="층 전환 일정 없이 (TUM 검증 등)")
    p.add_argument("--no-app-setup", dest="app_setup", action="store_false",
                   help="외곽선 등록·정렬 찍기를 하지 않음 (앱 설정 화면으로 직접)")
    p.add_argument("--wait-markers", type=float, default=8.0, help="replay 뒤 Gemma 마커 대기 초")
    p.add_argument("--report-json")
    p.add_argument("--keep-output", action="store_true", help="replay 출력 session.h5 보관 (기본: 보고 뒤 지움)")
    p.add_argument("--keep-compression", action="store_true", help="replay 출력도 설정대로 압축 (실시간 설정 그대로 시험)")
    p.add_argument("--terminal", default="TAB-HQ-001")
    p.add_argument("--service-number", default="FIRE-CMD-101")
    p.add_argument("--pin", default="123456")
    p.add_argument("--device-id", default="EDGE-CAM-01")
    a = p.parse_args()
    if bool(a.session) == bool(a.live_seconds):
        p.error("session.h5 경로와 --live-seconds 중 하나만 쓰세요")
    if a.no_floor_change or not a.app_setup:
        a.floor_at = []
    else:
        a.floor_at = sorted((float(s.split(":")[0]), int(s.split(":")[1])) for s in (a.floor_at or ["15:2"]))
    if any(f == 0 for _, f in a.floor_at) or a.start_floor == 0:
        p.error("0층은 없습니다 (지하 -1, 지상 1)")
    sys.exit(asyncio.run(Driver(a).run()))


if __name__ == "__main__":
    main()
