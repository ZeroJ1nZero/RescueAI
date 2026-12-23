"""
레이더 시연 모의 실행 — 레이더·보드 없이 "연기 속 손 흔들기 → 앱 지도 레이더 마커" 흐름을 서버에서 확인

docs/intent/레이더_실시간_마커_시연.md 시연 장면을 Jetson 송신 측과 같은 API로 흉내 냅니다. 시험 데이터이며 실측이 아닙니다.
  [앱]     로그인 → (건물이 없으면) 30 m × 20 m 외곽선 등록
  [송신]   실시간 세션 시작 → 고정 자세(pose.backend=static과 같음) 10 Hz
  [앱]     (정렬이 없으면) 진입 지점·방향(동쪽)·1층 찍기
  [송신]   손 흔들기 3회: 장치 앞 1.5 m에서 0.25초마다 레이더 감지 2초 → 3초 쉼
  [확인]   감지 → AI_MARKER_ALERT(source=radar) 도착 시간, 흔들기마다 마커 1개(같은 흔들기는 한 마커로 갱신),
           GET /live·/map-state에 레이더 마커(층·위경도·source) — 실패 항목이 있으면 종료 코드 1

사용 (server/ 폴더, 서버 실행 중, 앱을 켜 두면 지도에 마커가 뜨는 것을 함께 볼 수 있음):
  python app/scripts/simulate_radar_demo.py --server http://127.0.0.1:8000 --mission 1
  옵션: --waves 3 / --keep-session (끝에 세션을 닫지 않음) / --lat 37.5665 --lon 126.9780
"""
import argparse
import asyncio
import json
import math
import sys
import time
from typing import Any, Dict, List, Optional

import requests

R = 6378137.0


def offset(lat: float, lon: float, east: float, north: float):
    return lat + math.degrees(north / R), lon + math.degrees(east / (R * math.cos(math.radians(lat))))


class Demo:
    def __init__(self, a):
        self.a = a
        self.base = a.server.rstrip("/")
        self.http = requests.Session()
        self.events: List[Dict[str, Any]] = []
        self.checks: List[tuple] = []
        self.t0_ms = int(time.time() * 1000)
        self.t0 = time.monotonic()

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

    def now(self):
        t_us = int((time.monotonic() - self.t0) * 1e6)
        return t_us, self.t0_ms + t_us // 1000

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

    async def poses(self, stop: asyncio.Event):
        """고정 장치: 0.2초마다 자세 2개 (10 Hz), submap 0 원점"""
        while not stop.is_set():
            batch = []
            for _ in range(2):
                t_us, ts = self.now()
                batch.append({"time_us": t_us, "timestamp": ts, "status": "tracked", "reason": None,
                              "submap_id": 0, "position": [0.0, 0.0, 0.0], "yaw_rad": 0.0})
                await asyncio.sleep(0.1)
            await asyncio.to_thread(self.edge, f"/sessions/{self.sid}/poses", {"poses": batch})

    async def until(self, pred, since: int, timeout_s: float) -> Optional[Dict[str, Any]]:
        end = time.monotonic() + timeout_s
        while time.monotonic() < end:
            e = next((e for e in self.events[since:] if pred(e)), None)
            if e:
                return e
            await asyncio.sleep(0.01)
        return None

    async def run(self) -> int:
        a = self.a
        r = self.http.post(self.base + "/api/v1/auth/login", headers={"X-Terminal-Id": a.terminal},
                           json={"service_number": a.service_number, "pin": a.pin}, timeout=10)
        r.raise_for_status()
        self.token = r.json()["access_token"]
        self.mission_id = a.mission
        print(f"작전 #{self.mission_id}")
        self.ws_ready = asyncio.Event()
        listener = asyncio.create_task(self.listen())
        await asyncio.wait_for(self.ws_ready.wait(), 10)

        live = self.app("GET", f"/missions/{self.mission_id}/live?floor=1&max_points=1")
        if not (live.get("building") and len(live["building"].get("outline") or []) >= 3):
            print("1) 건물 외곽선 등록 (없어서 모의 외곽선)")
            corners = [offset(a.lat, a.lon, e, n) for e, n in ((-2, -5), (28, -5), (28, 15), (-2, 15))]
            self.app("PUT", f"/missions/{self.mission_id}/live/building", json={
                "source": "manual", "name": "레이더 시연 모의 건물", "outline": [list(c) for c in corners],
                "floors_above": 3, "floors_below": 0})
        else:
            print("1) 기존 건물 외곽선 사용")

        print("2) 세션 시작 + 고정 자세")
        s = self.edge("/sessions", {"session_key": f"radar-demo-{int(time.time())}", "pose_backend": "static",
                                    "info": {"simulated": True, "scenario": "radar demo"}})
        self.sid = s["session"]["live_session_id"]
        stop = asyncio.Event()
        poser = asyncio.create_task(self.poses(stop))
        await asyncio.sleep(0.6)

        print("3) 진입 지점·방향(동쪽)·1층 찍기")
        b = self.app("GET", f"/missions/{self.mission_id}/live?session_id={self.sid}&max_points=1")["building"]
        lat0 = sum(p[0] for p in b["outline"]) / len(b["outline"])
        lon0 = sum(p[1] for p in b["outline"]) / len(b["outline"])
        self.app("POST", f"/missions/{self.mission_id}/live/sessions/{self.sid}/alignment",
                 json={"latitude": lat0, "longitude": lon0, "heading_deg": 90, "floor": 1})

        print(f"4) 손 흔들기 {a.waves}회 (장치 앞 1.5 m, 2초씩, 3초 쉼)")
        latencies, markers = [], set()
        for w in range(a.waves):
            n = len(self.events)
            right = (w - 1) * 0.6  # 흔들 때마다 옆으로 0.6 m (지도에서 마커가 구분되게)
            first_sent = None
            for k in range(8):
                t_us, ts = self.now()
                det = {"time_us": t_us, "timestamp": ts, "position_frame": "session", "submap_id": 0, "pose_age_ms": 50,
                       "position": [1.5, -right + 0.05 * math.sin(k), 0.1], "position_radar": [right, 1.5, 0.15],
                       "range_m": round(math.hypot(1.5, right), 3), "azimuth_deg": round(math.degrees(math.atan2(right, 1.5)), 1),
                       "elevation_deg": 5.0, "num_points": 5, "num_frames": 3, "doppler_mps": 0.6, "snr_db": 14.0,
                       "points": [[right, 1.5, 0.15, 0.6, 14.0]]}
                sent = time.monotonic()
                await asyncio.to_thread(self.edge, f"/sessions/{self.sid}/radar", {"detections": [det]})
                if first_sent is None:
                    first_sent = sent
                await asyncio.sleep(0.25)
            e = await self.until(lambda e: e.get("type") == "AI_MARKER_ALERT" and e.get("source") == "radar"
                                 and not e.get("updated"), n, 3)
            if e:
                latencies.append(e["_received"] - first_sent)
                markers.add(e["assessment_id"])
            same = {x["assessment_id"] for x in self.events[n:] if x.get("type") == "AI_MARKER_ALERT"
                    and x.get("source") == "radar"}
            self.check(f"흔들기 {w + 1}: 레이더 마커 방송", bool(e),
                       f"감지→방송 {latencies[-1] * 1000:.0f} ms"
                       if e else "3초 안에 없음")
            self.check(f"흔들기 {w + 1}: 한 흔들기 = 마커 1개", len(same) == 1, str(sorted(same)))
            await asyncio.sleep(3.2)

        self.check("감지→방송 2초 안", bool(latencies) and max(latencies) < 2.0,
                   f"최대 {max(latencies) * 1000:.0f} ms" if latencies else "-")

        print("5) 앱이 받는 조회 결과")
        live = self.app("GET", f"/missions/{self.mission_id}/live?session_id={self.sid}&floor=1&max_points=1&include_hidden=true")
        radar = [m for m in live["markers"] if m.get("source") == "radar"]
        self.check(f"/live 레이더 마커 {a.waves}개", len(radar) == a.waves, str(len(radar)))
        if radar:
            m = radar[-1]
            self.check("레이더 마커 층·위경도·제목", m["floor"] == 1 and m["geo"] is not None and "레이더" in m["title"],
                       f"{m['title']} / geo {m['geo']} / hits {m['radar']['hits']}")
        ms = self.app("GET", f"/missions/{self.mission_id}/map-state?include_hidden=true")
        ids = {m["assessment_id"] for m in ms["active_markers"] if m.get("source") == "radar"}
        self.check("/map-state 레이더 마커(source=radar)", markers <= ids, f"{len(markers & ids)}/{len(markers)}")

        stop.set()
        await poser
        if not a.keep_session:
            self.edge(f"/sessions/{self.sid}/end", {})
        listener.cancel()
        failed = [c for c in self.checks if not c[1]]
        print(f"\n결과: {len(self.checks) - len(failed)}/{len(self.checks)} 통과")
        return 1 if failed else 0


def main():
    p = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    p.add_argument("--server", default="http://127.0.0.1:8000")
    p.add_argument("--mission", type=int, default=1)
    p.add_argument("--waves", type=int, default=3)
    p.add_argument("--keep-session", action="store_true", help="끝에 세션을 닫지 않음 (앱 화면에 남겨 두기)")
    p.add_argument("--lat", type=float, default=37.5665)
    p.add_argument("--lon", type=float, default=126.9780)
    p.add_argument("--device-id", default="EDGE-CAM-01")
    p.add_argument("--device-key", default="rescue-edge-secret-key-01")
    p.add_argument("--service-number", default="FIRE-CMD-101")
    p.add_argument("--pin", default="123456")
    p.add_argument("--terminal", default="TAB-HQ-001")
    a = p.parse_args()
    if hasattr(sys.stdout, "reconfigure"):
        sys.stdout.reconfigure(errors="replace")  # Windows 콘솔(cp949)에서 기호 때문에 멈추지 않게
    sys.exit(asyncio.run(Demo(a).run()))


if __name__ == "__main__":
    main()
