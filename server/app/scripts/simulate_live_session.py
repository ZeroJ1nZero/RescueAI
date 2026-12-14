"""
실시간 공간지도 모의 실행 — 카메라·PC 없이 서버 흐름 전체를 확인 (안드로이드 개발용 모의 데이터로도 사용)

한 번 실행하면 다음을 차례로 합니다. 시험 데이터이며 실측이 아닙니다.
  [앱]     로그인 → 건물 외곽선 등록 (30 m × 20 m 사각형, 지상 5층/지하 1층)
  [송신]   실시간 세션 시작 → 진입 후 1초 동안 자세 전송
  [앱]     외곽선 위 진입 지점·방향(동쪽)·1층 찍기 (anchor=current)
  [송신]   복도 8 m 직진 → 스냅샷(사진 + 3 m 앞 벽 깊이) 전송 → Gemma 분석 → 마커
           위치 추정 끊김 1.5초 → 새 submap으로 재개 (앱이 다시 찍음)
           계단 3 m 오름 → FLOOR_CHANGE_SUSPECTED → [앱] 2층으로 전환 → 2층에서 5 m 이동
  [확인]   WebSocket 이벤트 + GET /live 결과 검사 (실패 항목이 있으면 종료 코드 1)

사용 (server/ 폴더, 서버 실행 중):
  python app/scripts/simulate_live_session.py --server http://127.0.0.1:8000 \\
      --image ../../handoff/android_gemma_20261213/snapshots/<사람이 보이는 사진>.jpg
  옵션: --mission 1 (생략 시 EDGE-CAM-01로 새 작전 생성) / --lat 37.5665 --lon 126.9780 / --no-wait-marker / --speed 4 (빨리 감기)
"""
import argparse
import asyncio
import base64
import io
import json
import math
import sys
import time
import zlib
from typing import Any, Dict, List, Optional

import numpy as np
import requests
from PIL import Image, ImageDraw

AXIS_MAP_FROM_OPTICAL = np.array([[0., 0., 1., 0.], [-1., 0., 0., 0.], [0., -1., 0., 0.], [0., 0., 0., 1.]])
R = 6378137.0


def T_of(x: float, y: float, z: float, yaw: float) -> np.ndarray:
    c, s = math.cos(yaw), math.sin(yaw)
    Rz = np.array([[c, -s, 0, 0], [s, c, 0, 0], [0, 0, 1, 0], [0, 0, 0, 1.]])
    T = Rz @ AXIS_MAP_FROM_OPTICAL
    T[:3, 3] = [x, y, z]
    return T


def offset(lat: float, lon: float, east: float, north: float):
    return lat + math.degrees(north / R), lon + math.degrees(east / (R * math.cos(math.radians(lat))))


class Sim:
    def __init__(self, a):
        self.a = a
        self.base = a.server.rstrip("/")
        self.http = requests.Session()
        self.events: List[Dict[str, Any]] = []
        self.checks: List[tuple] = []
        self.t_us = 0
        self.t0_ms = int(time.time() * 1000)
        self.submap = 0

    # ------------------------------------------------------------ 공통
    def check(self, name: str, ok: bool, detail: str = ""):
        self.checks.append((name, bool(ok), detail))
        print(f"  [{'OK' if ok else '실패'}] {name}" + (f" — {detail}" if detail else ""))

    def app(self, method: str, path: str, **kw):
        r = self.http.request(method, self.base + "/api/v1" + path,
                              headers={"Authorization": f"Bearer {self.token}"}, timeout=10, **kw)
        if r.status_code >= 400:
            raise RuntimeError(f"{method} {path} → HTTP {r.status_code}: {r.text[:300]}")
        return r.json()

    def edge(self, path: str, body: Dict[str, Any]):
        r = self.http.post(f"{self.base}/api/v1/missions/{self.mission_id}/live{path}", json=body, timeout=10,
                           headers={"X-Device-Id": self.a.device_id, "X-Device-Key": self.a.device_key})
        if r.status_code >= 400:
            raise RuntimeError(f"POST live{path} → HTTP {r.status_code}: {r.text[:300]}")
        return r.json()

    async def sleep(self, s: float):
        await asyncio.sleep(s / self.a.speed)

    def wait_event(self, kind: str, since: int, pred=lambda e: True) -> Optional[Dict[str, Any]]:
        return next((e for e in self.events[since:] if e.get("type") == kind and pred(e)), None)

    async def until(self, kind: str, since: int, timeout_s: float, pred=lambda e: True):
        end = time.monotonic() + timeout_s
        while time.monotonic() < end:
            e = self.wait_event(kind, since, pred)
            if e:
                return e
            await asyncio.sleep(0.05)
        return None

    # ------------------------------------------------------------ 송신 측 흉내
    async def walk(self, path: List[tuple], hz: float = 10.0, status: str = "tracked", reason: Optional[str] = None):
        """path: [(x, y, z, yaw)] 를 hz로 보냄 (0.5초 묶음)"""
        batch = []
        for (x, y, z, yaw) in path:
            self.t_us += int(1e6 / hz)
            p = {"time_us": self.t_us, "timestamp": self.t0_ms + self.t_us // 1000, "status": status, "reason": reason}
            if status == "tracked":
                p.update(submap_id=self.submap, position=[x, y, z], yaw_rad=yaw)
            batch.append(p)
            if len(batch) >= int(hz / 2):
                self.edge(f"/sessions/{self.sid}/poses", {"poses": batch})
                batch = []
                await self.sleep(0.5)
        if batch:
            self.edge(f"/sessions/{self.sid}/poses", {"poses": batch})
        self.pose = path[-1] if path else None

    def frame(self, x, y, z, yaw, wall_m=3.0, stride=4):
        if self.a.image:
            img = Image.open(self.a.image).convert("RGB").resize((640, 480))
        else:
            img = Image.new("RGB", (640, 480), (60, 60, 60))
            d = ImageDraw.Draw(img)
            d.rectangle([260, 120, 380, 470], fill=(200, 90, 40))
        buf = io.BytesIO()
        img.save(buf, "JPEG", quality=85)
        h, w = math.ceil(480 / stride), math.ceil(640 / stride)
        v, u = np.indices((h, w), dtype=float)
        u, v = u * stride, v * stride
        fx = fy = 500.0
        pts = np.stack([(u - 320) / fx * wall_m, (v - 240) / fy * wall_m, np.full_like(u, wall_m)], -1).astype("<f2")
        body = {"frame_index": self.t_us // 33333, "time_us": self.t_us, "timestamp": self.t0_ms + self.t_us // 1000,
                "jpeg": base64.b64encode(buf.getvalue()).decode(),
                "pose": {"submap_id": self.submap, "T_map_from_depth": T_of(x, y, z, yaw).tolist()},
                "points": {"shape": [h, w, 3], "dtype": "float16", "encoding": "zlib+base64",
                           "data": base64.b64encode(zlib.compress(pts.tobytes())).decode()},
                "points_stride": stride}
        return self.edge(f"/sessions/{self.sid}/frames", body)

    # ------------------------------------------------------------ 시나리오
    async def listen(self):
        import websockets
        url = self.base.replace("http", "ws", 1) + f"/ws/missions/{self.mission_id}/dashboard?token={self.token}"
        async with websockets.connect(url, max_size=None) as ws:
            self.ws_ready.set()
            async for msg in ws:
                try:
                    e = json.loads(msg)
                    if isinstance(e, dict):
                        e["_received"] = time.monotonic()
                        self.events.append(e)
                except ValueError:
                    pass

    async def run(self) -> int:
        a = self.a
        r = self.http.post(self.base + "/api/v1/auth/login", headers={"X-Terminal-Id": a.terminal},
                           json={"service_number": a.service_number, "pin": a.pin}, timeout=10)
        r.raise_for_status()
        self.token = r.json()["access_token"]
        if a.mission:
            self.mission_id = a.mission
        else:
            m = self.app("POST", "/missions", json={"title": "실시간 공간지도 모의 실행", "building_id": 1,
                                                    "device_id": a.device_id})
            self.mission_id = m["mission_id"]
        print(f"작전 #{self.mission_id}")
        self.ws_ready = asyncio.Event()
        listener = asyncio.create_task(self.listen())
        await asyncio.wait_for(self.ws_ready.wait(), 10)

        print("1) 건물 외곽선 등록")
        corners = [offset(a.lat, a.lon, e, n) for e, n in ((-2, -5), (28, -5), (28, 15), (-2, 15))]
        b = self.app("PUT", f"/missions/{self.mission_id}/live/building", json={
            "source": "manual", "name": "모의 건물 (30 m × 20 m)", "outline": [list(c) for c in corners],
            "floors_above": 5, "floors_below": 1})
        self.check("층 목록 B1~5F", b["floors"] == [-1, 1, 2, 3, 4, 5], str(b["floors"]))

        print("2) 세션 시작 + 진입 1초")
        n = len(self.events)
        s = self.edge("/sessions", {"session_key": f"sim-{int(time.time())}", "pose_backend": "simulated",
                                    "info": {"simulated": True}})
        self.sid = s["session"]["live_session_id"]
        await self.walk([(0.0, 0.0, 0.0, 0.0)] * 2, status="initializing", reason="odometry_needs_second_frame")
        await self.walk([(0.1 * i, 0.0, 0.0, 0.0) for i in range(10)])
        e = await self.until("TRACKING_STATE", n, 3, lambda e: e["state"] == "tracked")
        self.check("TRACKING_STATE tracked + needs_alignment", bool(e and e["needs_alignment"]))
        self.check("LIVE_POSE 방송 (정렬 전 geo=null)",
                   bool((p := self.wait_event("LIVE_POSE", n)) and p["points"][0]["geo"] is None))

        print("3) 외곽선 위 진입 지점·방향(동쪽)·1층 찍기")
        n = len(self.events)
        entry = offset(a.lat, a.lon, 0.9, 0.0)  # 대원이 지금 진입점에서 0.9 m 들어와 있음
        self.app("POST", f"/missions/{self.mission_id}/live/sessions/{self.sid}/alignment",
                 json={"latitude": entry[0], "longitude": entry[1], "heading_deg": 90, "floor": 1})
        self.check("ALIGNMENT_UPDATED", bool(await self.until("ALIGNMENT_UPDATED", n, 3)))

        print("4) 복도 8 m 직진 (동쪽) + 스냅샷")
        n = len(self.events)
        t_walk = time.monotonic()
        await self.walk([(1.0 + 0.1 * i, 0.0, 0.0, 0.0) for i in range(71)])
        p = await self.until("LIVE_POSE", n, 3, lambda e: e["points"][-1]["x"] >= 7.95)
        last = p["points"][-1] if p else None
        if last and last["geo"]:
            want = offset(a.lat, a.lon, 8.0, 0.0)
            err = math.hypot((last["geo"]["lat"] - want[0]) * 111320,
                             (last["geo"]["lon"] - want[1]) * 111320 * math.cos(math.radians(a.lat)))
            self.check("경로가 외곽선 위 제자리 (동쪽 8 m)", err < 0.2, f"오차 {err:.2f} m, 방위 {last['geo']['heading_deg']}°")
        else:
            self.check("경로가 외곽선 위 제자리 (동쪽 8 m)", False, "geo 없음")
        self.check("경로 방송 지연", p is not None and time.monotonic() - t_walk < 10 / a.speed + 2)
        frame_sent = time.monotonic()
        fr = self.frame(8.0, 0.0, 0.0, 0.0)
        gemma = fr["queued_for_analysis"]
        print(f"   스냅샷 저장 log_id={fr['log_id']} (Gemma 분석 {'대기' if gemma else '안 함: GEMMA_API_URL 없음'})")

        print("5) 위치 추정 끊김 1.5초 → 새 submap 재개")
        n = len(self.events)
        await self.walk([(0, 0, 0, 0)] * 15, status="lost", reason="odometry_tracking_failed")
        lost = await self.until("TRACKING_STATE", n, 3, lambda e: e["state"] == "lost")
        self.check("TRACKING_STATE lost 알림", bool(lost))
        self.submap = 1
        n = len(self.events)
        await self.walk([(0.1 * i, 0.0, 0.0, 0.0) for i in range(5)])
        e = await self.until("TRACKING_STATE", n, 3, lambda e: e["state"] == "tracked")
        self.check("재개 시 submap 1 + 다시 찍기 요청", bool(e and e["submap_id"] == 1 and e["needs_alignment"]))
        here = offset(a.lat, a.lon, 9.0, 0.0)
        self.app("POST", f"/missions/{self.mission_id}/live/sessions/{self.sid}/alignment",
                 json={"latitude": here[0], "longitude": here[1], "heading_deg": 90, "floor": 1})

        print("6) 계단 3 m 오름 → 층 전환 의심 알림 → 2층으로 전환")
        n = len(self.events)
        await self.walk([(0.4 + 0.1 * i, 0.0, 0.15 * i, 0.0) for i in range(21)])
        fh = await self.until("FLOOR_CHANGE_SUSPECTED", n, 3)
        self.check("FLOOR_CHANGE_SUSPECTED (up, 제안 2층)", bool(fh and fh["direction"] == "up" and fh["suggested_floor"] == 2),
                   f"dz={fh['dz_m']} m" if fh else "")
        self.app("POST", f"/missions/{self.mission_id}/live/sessions/{self.sid}/floor",
                 json={"floor": 2, "note": "무전: 2층 도착"})
        self.check("FLOOR_CHANGED 1F→2F", bool(await self.until("FLOOR_CHANGED", n, 3, lambda e: e["floor"] == 2)))
        await self.walk([(2.4, 0.1 * i, 3.0, math.pi / 2) for i in range(50)])

        if gemma and not a.no_wait_marker:
            print("7) Gemma 마커 기다리기 (최대 30초)")
            mk = await self.until("AI_MARKER_ALERT", 0, max(0.0, 30 - (time.monotonic() - frame_sent)))
            if mk:
                lag = mk["_received"] - frame_sent
                self.check("Gemma 마커 10초 안", lag <= 10, f"{lag:.1f}초, {mk['title']}")
                self.check("마커 층=1 + 위치 + 위경도", mk.get("floor") == 1 and mk.get("map_position") is not None
                           and mk.get("geo") is not None, json.dumps(mk.get("map_position"), ensure_ascii=False))
                self.check("마커 스냅샷 URL", bool(mk.get("snapshot_url")), mk.get("snapshot_url") or "")
            else:
                st = self.app("GET", f"/missions/{self.mission_id}/live?session_id={self.sid}")["analyzer"]
                self.check("Gemma 마커 수신", False, f"경보 수준 결과 없음 또는 분석 실패 (analyzer={st})")

        print("8) GET /live 검사")
        st = self.app("GET", f"/missions/{self.mission_id}/live?session_id={self.sid}")
        floors = sorted({p["floor"] for p in st["trajectory"]})
        self.check("층 레이어 1F·2F 모두 조회", floors == [1, 2], str(floors))
        f1 = self.app("GET", f"/missions/{self.mission_id}/live?session_id={self.sid}&floor=1")
        self.check("1층 레이어만 조회", all(p["floor"] == 1 for p in f1["trajectory"]) and len(f1["trajectory"]) > 0)
        self.check("정렬 전 점도 찍은 층(1F)으로", st["trajectory"][0]["floor"] == 1, f"첫 점 층 {st['trajectory'][0]['floor']}")
        no_geo = [p for p in st["trajectory"] if p["geo"] is None]
        self.check("정렬된 submap 점은 모두 위경도 있음", not no_geo, f"없음 {len(no_geo)}개")
        sess = st["sessions"][0]
        self.check("세션 상태 (2층, submap 1, 정렬 2개)", sess["current_floor"] == 2 and sess["current_submap_id"] == 1
                   and len(sess["alignments"]) == 2)

        self.edge(f"/sessions/{self.sid}/end", {})
        await asyncio.sleep(0.3)
        listener.cancel()
        failed = [c for c in self.checks if not c[1]]
        print(f"\n결과: {len(self.checks) - len(failed)}/{len(self.checks)} 통과 (작전 #{self.mission_id}, 실시간 세션 #{self.sid})")
        return 1 if failed else 0


def main():
    p = argparse.ArgumentParser(description="실시간 공간지도 모의 실행 (시험 데이터)")
    p.add_argument("--server", default="http://127.0.0.1:8000")
    p.add_argument("--mission", type=int, help="ACTIVE 작전 ID (생략 시 새로 만듦)")
    p.add_argument("--image", help="스냅샷으로 보낼 사진 (Gemma 확인용, 사람이 보이는 사진 권장)")
    p.add_argument("--lat", type=float, default=37.5665)
    p.add_argument("--lon", type=float, default=126.9780)
    p.add_argument("--speed", type=float, default=1.0, help="재생 속도 배수")
    p.add_argument("--no-wait-marker", action="store_true")
    p.add_argument("--terminal", default="TAB-HQ-001")
    p.add_argument("--service-number", default="FIRE-CMD-101")
    p.add_argument("--pin", default="123456")
    p.add_argument("--device-id", default="EDGE-CAM-01")
    p.add_argument("--device-key", default="rescue-edge-secret-key-01")
    a = p.parse_args()
    if a.speed <= 0:
        p.error("--speed must be positive")
    sys.exit(asyncio.run(Sim(a).run()))


if __name__ == "__main__":
    main()
