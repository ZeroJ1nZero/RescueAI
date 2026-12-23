"""IWR6843LEVM 레이더 + Orbbec Gemini 2 RGB 실시간 확인 화면.

왼쪽: 카메라 영상 위에 레이더 점을 투영 (색 = 거리)
오른쪽: 위에서 내려다본 레이더 점 (Bird's-eye view)

키: q / ESC 종료, s 스크린샷 저장, c 레이더 점 잔상(누적) 켜기/끄기, p 사람 인식 켜기/끄기

초록 박스 "person": 카메라 영상에서 YOLOv8n(COCO 공개 모델, models/yolov8n.onnx)이 찾은 사람.

보라색 원·"RADAR DETECT" 글자: 서버로 보내는 감지 로직(fire_vision spatial/radar.py MotionDetector)이
사람 후보로 판정한 순간 (Jetson에서 앱 지도에 레이더 마커가 뜨는 것과 같은 기준).
"""

from __future__ import annotations

import argparse
import math
import struct
import sys
import threading
import time
from collections import deque
from dataclasses import dataclass, field
from pathlib import Path

import importlib.util

import cv2
import numpy as np
import serial

HERE = Path(__file__).resolve().parent
MAGIC = b"\x02\x01\x04\x03\x06\x05\x08\x07"
HEADER_LEN = 40  # SDK 3.x: magic(8) + 8 x uint32
TLV_DETECTED_POINTS = 1
TLV_SIDE_INFO = 7
DETECTOR_PY = HERE.parents[2] / "RescueAI_Server" / "edge" / "fire_vision" / "fire_vision" / "spatial" / "radar.py"
DETECT_COLOR = (247, 85, 168)  # BGR, 앱의 레이더 마커 보라색 (#A855F7)


def load_detector():
    """서버 송신과 같은 감지 로직. 파일이 없으면 None (점 표시만)."""
    if not DETECTOR_PY.is_file():
        print(f"감지 로직 없음 (점만 표시): {DETECTOR_PY}")
        return None
    spec = importlib.util.spec_from_file_location("fv_radar", DETECTOR_PY)
    mod = importlib.util.module_from_spec(spec)
    sys.modules["fv_radar"] = mod
    spec.loader.exec_module(mod)
    return mod


# ---------------------------------------------------------------- radar ----

@dataclass
class RadarFrame:
    frame_no: int
    t: float
    xyz: np.ndarray          # (N, 3) metres, radar frame: x right, y forward, z up
    doppler: np.ndarray      # (N,) m/s
    snr_db: np.ndarray       # (N,)


@dataclass
class RadarState:
    latest: RadarFrame | None = None
    frames: int = 0
    bad_packets: int = 0
    error: str | None = None
    history: deque = field(default_factory=lambda: deque(maxlen=10))
    lock: threading.Lock = field(default_factory=threading.Lock)
    detector: object = None
    det_module: object = None
    last_det: dict | None = None
    detections: int = 0


def send_config(cli: serial.Serial, cfg_path: Path, show_static: bool = False) -> None:
    """Send the cfg line by line and stop on the first command the board rejects."""
    cli.reset_input_buffer()
    for raw in cfg_path.read_text(encoding="utf-8").splitlines():
        line = raw.strip()
        if not line or line.startswith("%"):
            continue
        if show_static and line.startswith("clutterRemoval"):
            line = "clutterRemoval -1 0"
        cli.write((line + "\n").encode())
        reply = b""
        deadline = time.time() + 3.0
        while time.time() < deadline:
            reply += cli.read(cli.in_waiting or 1)
            if b"Done" in reply or b"Error" in reply or b"not recognized" in reply:
                break
        text = reply.decode(errors="replace")
        if "Done" not in text and line != "sensorStop":
            raise RuntimeError(f"레이더가 설정 명령을 거부했습니다: {line!r}\n응답: {text.strip()}")
        print(f"  [cfg] {line}")
        if line.startswith("sensorStart"):
            break


def parse_packet(pkt: bytes) -> RadarFrame | None:
    (_ver, total_len, _platform, frame_no, _cycles,
     num_obj, num_tlv, _subframe) = struct.unpack_from("<8I", pkt, 8)
    xyz = np.zeros((0, 3), np.float32)
    doppler = np.zeros(0, np.float32)
    snr = np.zeros(0, np.float32)
    off = HEADER_LEN
    for _ in range(num_tlv):
        if off + 8 > len(pkt):
            return None
        tlv_type, tlv_len = struct.unpack_from("<2I", pkt, off)
        off += 8
        body = pkt[off:off + tlv_len]
        if tlv_type == TLV_DETECTED_POINTS and num_obj:
            arr = np.frombuffer(body, dtype=np.float32, count=num_obj * 4).reshape(-1, 4)
            xyz, doppler = arr[:, :3].copy(), arr[:, 3].copy()
        elif tlv_type == TLV_SIDE_INFO and num_obj:
            side = np.frombuffer(body, dtype=np.int16, count=num_obj * 2).reshape(-1, 2)
            snr = side[:, 0].astype(np.float32) * 0.1
        off += tlv_len
    if len(snr) != len(xyz):
        snr = np.zeros(len(xyz), np.float32)
    return RadarFrame(frame_no, time.time(), xyz, doppler, snr)


def radar_reader(data: serial.Serial, state: RadarState, stop: threading.Event) -> None:
    buf = bytearray()
    while not stop.is_set():
        try:
            chunk = data.read(data.in_waiting or 1)
        except serial.SerialException as exc:
            state.error = f"데이터 포트 오류: {exc}"
            return
        if not chunk:
            continue
        buf += chunk
        while True:
            start = buf.find(MAGIC)
            if start < 0:
                del buf[:-7]
                break
            if start:
                del buf[:start]
            if len(buf) < HEADER_LEN:
                break
            total_len = struct.unpack_from("<I", buf, 12)[0]
            if total_len < HEADER_LEN or total_len > 1 << 16:
                state.bad_packets += 1
                del buf[:8]
                continue
            if len(buf) < total_len:
                break
            pkt = bytes(buf[:total_len])
            del buf[:total_len]
            try:
                frame = parse_packet(pkt)
            except (struct.error, ValueError):
                frame = None
            if frame is None:
                state.bad_packets += 1
                continue
            det = None
            if state.detector is not None:
                det = state.detector.feed(state.det_module.RadarFrame(
                    frame.frame_no, frame.t, frame.xyz, frame.doppler, frame.snr_db))
            with state.lock:
                state.latest = frame
                state.history.append(frame)
                state.frames += 1
                if det is not None:
                    state.last_det = det
                    state.detections += 1


# ---------------------------------------------------------------- drawing --

def range_color(r: float, max_r: float) -> tuple[int, int, int]:
    """Near = red, far = blue (BGR)."""
    v = int(np.clip(r / max_r, 0, 1) * 255)
    c = cv2.applyColorMap(np.uint8([[255 - v]]), cv2.COLORMAP_JET)[0, 0]
    return int(c[0]), int(c[1]), int(c[2])


def project(xyz: np.ndarray, w: int, h: int, args) -> tuple[np.ndarray, np.ndarray]:
    """Radar (x right, y fwd, z up) -> pixel (u, v). Returns pixels and a visibility mask."""
    if len(xyz) == 0:
        return np.zeros((0, 2), int), np.zeros(0, bool)
    # radar position relative to camera (m): offset_x right, offset_y forward, offset_z up
    p = xyz + np.array([args.offset_x, args.offset_y, args.offset_z], np.float32)
    xc, yc, zc = p[:, 0], -p[:, 2], p[:, 1]          # camera: X right, Y down, Z forward
    fx = (w / 2) / math.tan(math.radians(args.hfov) / 2)
    fy = (h / 2) / math.tan(math.radians(args.vfov) / 2)
    with np.errstate(divide="ignore", invalid="ignore"):
        u = fx * xc / zc + w / 2
        v = fy * yc / zc + h / 2
    vis = (zc > 0.1) & (u >= 0) & (u < w) & (v >= 0) & (v < h)
    return np.stack([u, v], 1).astype(int), vis


def draw_camera_overlay(img: np.ndarray, frames: list[RadarFrame], args) -> int:
    h, w = img.shape[:2]
    shown = 0
    for age, fr in enumerate(reversed(frames)):
        uv, vis = project(fr.xyz, w, h, args)
        rng = np.linalg.norm(fr.xyz, axis=1) if len(fr.xyz) else np.zeros(0)
        for i in np.flatnonzero(vis):
            color = range_color(rng[i], args.max_range)
            radius = max(4, int(14 - rng[i] * 1.5))
            if age == 0:
                cv2.circle(img, tuple(uv[i]), radius, color, -1, cv2.LINE_AA)
                cv2.circle(img, tuple(uv[i]), radius, (255, 255, 255), 1, cv2.LINE_AA)
                if args.labels:
                    cv2.putText(img, f"{rng[i]:.1f}m", (uv[i][0] + radius + 2, uv[i][1] + 4),
                                cv2.FONT_HERSHEY_SIMPLEX, 0.45, (255, 255, 255), 1, cv2.LINE_AA)
                shown += 1
            else:
                cv2.circle(img, tuple(uv[i]), max(2, radius // 2), color, -1, cv2.LINE_AA)
    return shown


def draw_bev(size: tuple[int, int], frames: list[RadarFrame], args) -> np.ndarray:
    ph, pw = size
    bev = np.full((ph, pw, 3), 25, np.uint8)
    scale = (ph - 40) / args.max_range
    ox, oy = pw // 2, ph - 20                         # radar position on the panel

    def to_px(x: float, y: float) -> tuple[int, int]:
        return int(ox + x * scale), int(oy - y * scale)

    for r in range(1, int(args.max_range) + 1):       # range rings
        cv2.circle(bev, (ox, oy), int(r * scale), (70, 70, 70), 1, cv2.LINE_AA)
        cv2.putText(bev, f"{r}m", (ox + 4, oy - int(r * scale) + 14),
                    cv2.FONT_HERSHEY_SIMPLEX, 0.4, (140, 140, 140), 1, cv2.LINE_AA)
    half = math.radians(args.hfov) / 2                # camera field of view wedge
    for s in (-1, 1):
        end = to_px(s * math.sin(half) * args.max_range, math.cos(half) * args.max_range)
        cv2.line(bev, (ox, oy), end, (0, 120, 160), 1, cv2.LINE_AA)
    cv2.circle(bev, (ox, oy), 5, (255, 255, 255), -1)

    for age, fr in enumerate(reversed(frames)):
        for (x, y, z), d in zip(fr.xyz, fr.doppler):
            r = math.sqrt(x * x + y * y + z * z)
            p = to_px(x, y)
            if age == 0:
                cv2.circle(bev, p, 5, range_color(r, args.max_range), -1, cv2.LINE_AA)
                if abs(d) > 0.05:                     # moving point: white ring
                    cv2.circle(bev, p, 7, (255, 255, 255), 1, cv2.LINE_AA)
            else:
                cv2.circle(bev, p, 2, range_color(r, args.max_range), -1)
    cv2.putText(bev, "Top view (radar)", (10, 22), cv2.FONT_HERSHEY_SIMPLEX, 0.6,
                (220, 220, 220), 1, cv2.LINE_AA)
    return bev


# ---------------------------------------------------------------- main -----

class OrbbecCamera:
    """Gemini 2 RGB through the Orbbec SDK. On Windows the plain UVC/DirectShow path
    returns all-zero frames for this camera, so the SDK is the default."""

    def __init__(self, width: int, height: int, fps: int = 30):
        from pyorbbecsdk import Config, OBFormat, OBSensorType, Pipeline
        self._fmt = OBFormat
        self.pipe = Pipeline()
        profiles = self.pipe.get_stream_profile_list(OBSensorType.COLOR_SENSOR)
        try:
            prof = profiles.get_video_stream_profile(width, height, OBFormat.RGB, fps)
        except Exception:
            prof = profiles.get_default_video_stream_profile()
        cfg = Config()
        cfg.enable_stream(prof)
        self.pipe.start(cfg)
        self.size = (prof.get_width(), prof.get_height())

    def read(self) -> tuple[bool, np.ndarray | None]:
        frames = self.pipe.wait_for_frames(200)
        color = frames.get_color_frame() if frames is not None else None
        if color is None:
            return False, None
        w, h = color.get_width(), color.get_height()
        data = np.asanyarray(color.get_data())
        fmt = color.get_format()
        if fmt == self._fmt.RGB:
            return True, cv2.cvtColor(data.reshape(h, w, 3), cv2.COLOR_RGB2BGR)
        if fmt == self._fmt.BGR:
            return True, data.reshape(h, w, 3).copy()
        if fmt == self._fmt.MJPG:
            img = cv2.imdecode(data, cv2.IMREAD_COLOR)
            return img is not None, img
        return False, None

    def release(self) -> None:
        self.pipe.stop()


PERSON_COLOR = (80, 220, 60)  # BGR, green


class PersonDetector:
    """YOLOv8 ONNX (COCO) through OpenCV DNN; keeps only class 0 = person."""

    def __init__(self, model: Path, conf: float = 0.4, nms: float = 0.45, size: int = 640):
        if not model.is_file():
            raise FileNotFoundError(f"사람 인식 모델 없음: {model}")
        self.net = cv2.dnn.readNetFromONNX(str(model))
        self.conf, self.nms, self.size = conf, nms, size

    def detect(self, img: np.ndarray) -> list[tuple[int, int, int, int, float]]:
        h, w = img.shape[:2]
        r = self.size / max(h, w)                       # letterbox: keep aspect ratio
        nw, nh = int(round(w * r)), int(round(h * r))
        canvas = np.full((self.size, self.size, 3), 114, np.uint8)
        canvas[:nh, :nw] = cv2.resize(img, (nw, nh))
        self.net.setInput(cv2.dnn.blobFromImage(canvas, 1 / 255.0, (self.size, self.size), swapRB=True))
        out = self.net.forward()[0]                     # (84, N): cx cy w h + 80 class scores
        scores = out[4]                                 # person score
        keep = scores >= self.conf
        if not keep.any():
            return []
        cx, cy, bw, bh = out[:4, keep] / r
        sc = scores[keep]
        boxes = np.stack([cx - bw / 2, cy - bh / 2, bw, bh], 1)
        idx = cv2.dnn.NMSBoxes(boxes.tolist(), sc.tolist(), self.conf, self.nms)
        result = []
        for i in np.array(idx).reshape(-1):
            x, y, bw_, bh_ = boxes[i]
            x0, y0 = max(int(x), 0), max(int(y), 0)
            x1, y1 = min(int(x + bw_), w - 1), min(int(y + bh_), h - 1)
            result.append((x0, y0, x1, y1, float(sc[i])))
        return result


def draw_persons(img: np.ndarray, persons) -> None:
    for x0, y0, x1, y1, score in persons:
        cv2.rectangle(img, (x0, y0), (x1, y1), PERSON_COLOR, 3, cv2.LINE_AA)
        label = f"person {score:.2f}"
        (tw, th), _ = cv2.getTextSize(label, cv2.FONT_HERSHEY_SIMPLEX, 0.7, 2)
        ty = max(y0, th + 40)                           # stay below the status bar
        cv2.rectangle(img, (x0, ty - th - 10), (x0 + tw + 10, ty), PERSON_COLOR, -1)
        cv2.putText(img, label, (x0 + 5, ty - 6), cv2.FONT_HERSHEY_SIMPLEX, 0.7, (0, 0, 0), 2,
                    cv2.LINE_AA)


def open_camera(args):
    if args.cam < 0:
        try:
            cam = OrbbecCamera(args.width, args.height)
            print(f"Orbbec SDK 카메라 사용: {cam.size[0]}x{cam.size[1]}")
            return cam
        except Exception as exc:  # SDK missing or camera not found
            raise RuntimeError(f"Orbbec 카메라를 열 수 없습니다: {exc}\n"
                               "USB 연결을 확인하거나 --cam 0 (노트북 카메라)로 실행해 보세요.")
    cap = cv2.VideoCapture(args.cam, cv2.CAP_DSHOW)
    if not cap.isOpened():
        raise RuntimeError(f"카메라 {args.cam}번을 열 수 없습니다.")
    cap.set(cv2.CAP_PROP_FRAME_WIDTH, args.width)
    cap.set(cv2.CAP_PROP_FRAME_HEIGHT, args.height)
    cap.set(cv2.CAP_PROP_BUFFERSIZE, 1)
    return cap


def main() -> int:
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--cli-port", default="COM9", help="레이더 설정 포트 (Enhanced COM Port)")
    ap.add_argument("--data-port", default="COM10", help="레이더 데이터 포트 (Standard COM Port)")
    ap.add_argument("--cfg", type=Path, default=HERE / "configs" / "iwr6843_3d.cfg")
    ap.add_argument("--cam", type=int, default=-1,
                    help="-1 = Gemini 2 (Orbbec SDK, 기본값), 0 이상 = OpenCV 카메라 번호 (0 = 노트북 카메라)")
    ap.add_argument("--width", type=int, default=1280)
    ap.add_argument("--height", type=int, default=720)
    ap.add_argument("--hfov", type=float, default=86.0, help="카메라 수평 화각(도), Gemini 2 RGB 기준")
    ap.add_argument("--vfov", type=float, default=55.0, help="카메라 수직 화각(도)")
    ap.add_argument("--offset-x", type=float, default=0.0, help="카메라 기준 레이더 위치: 오른쪽 + (m)")
    ap.add_argument("--offset-y", type=float, default=0.0, help="카메라 기준 레이더 위치: 앞쪽 + (m)")
    ap.add_argument("--offset-z", type=float, default=-0.05, help="카메라 기준 레이더 위치: 위쪽 + (m)")
    ap.add_argument("--max-range", type=float, default=8.0, help="표시 최대 거리(m)")
    ap.add_argument("--no-labels", dest="labels", action="store_false", help="점 옆 거리 글자 숨기기")
    ap.add_argument("--show-static", action="store_true",
                    help="정지한 물체(벽·가구)도 표시. 기본은 움직이는 물체만 표시")
    ap.add_argument("--no-radar", action="store_true", help="카메라만 확인")
    ap.add_argument("--model", type=Path, default=HERE / "models" / "yolov8n.onnx",
                    help="사람 인식 모델 (YOLOv8 ONNX, COCO)")
    ap.add_argument("--person-conf", type=float, default=0.4, help="사람 인식 최소 신뢰도 (0~1)")
    ap.add_argument("--no-person", action="store_true", help="사람 인식 끄기")
    ap.add_argument("--duration", type=float, default=0, help="N초 뒤 스크린샷 저장 후 종료 (테스트용)")
    args = ap.parse_args()

    stop = threading.Event()
    state = RadarState()
    cli = data = None
    if not args.no_radar:
        print(f"레이더 설정 전송: {args.cfg.name} -> {args.cli_port}")
        cli = serial.Serial(args.cli_port, 115200, timeout=0.2)
        data = serial.Serial(args.data_port, 921600, timeout=0.2)
        data.reset_input_buffer()
        send_config(cli, args.cfg, args.show_static)
        mod = load_detector()
        if mod is not None:
            state.det_module = mod
            state.detector = mod.MotionDetector(mod.radar_settings({}))
        threading.Thread(target=radar_reader, args=(data, state, stop), daemon=True).start()

    person_det = None
    if not args.no_person:
        try:
            person_det = PersonDetector(args.model, args.person_conf)
            print(f"사람 인식 모델: {args.model.name}")
        except Exception as exc:
            print(f"사람 인식 꺼짐: {exc}")
    person_on = person_det is not None
    print("카메라 여는 중...")
    try:
        cap = open_camera(args)
    except Exception:
        stop.set()
        if cli is not None:
            cli.write(b"sensorStop\n")
            cli.close()
        if data is not None:
            data.close()
        raise
    shots = HERE / "screenshots"
    trails = False
    win = "RescueAI Radar + Camera"
    cv2.namedWindow(win, cv2.WINDOW_NORMAL)
    t0 = last = time.time()
    fps = 0.0
    try:
        while True:
            ok, img = cap.read()
            if not ok or img is None:
                img = np.zeros((args.height, args.width, 3), np.uint8)
                cv2.putText(img, "NO CAMERA FRAME", (40, 60), cv2.FONT_HERSHEY_SIMPLEX, 1.2,
                            (0, 0, 255), 2)
            persons = person_det.detect(img) if (person_on and ok and img is not None) else []
            now = time.time()
            fps = 0.9 * fps + 0.1 / max(now - last, 1e-3)
            last = now

            with state.lock:
                hist = [f for f in state.history if now - f.t < 1.0]
                n_frames, latest = state.frames, state.latest
            frames = hist if trails else hist[-1:]
            if latest is not None and now - latest.t > 0.5:
                frames = []                           # stale radar data: draw nothing
            draw_persons(img, persons)
            shown = draw_camera_overlay(img, frames, args)
            with state.lock:
                det, n_det = state.last_det, state.detections
            det_live = det is not None and now - det["t"] < 1.0
            if det_live:
                p = np.array([det["position_radar"]], np.float32)
                uv, vis = project(p, img.shape[1], img.shape[0], args)
                if vis[0]:
                    cv2.circle(img, tuple(uv[0]), 40, DETECT_COLOR, 4, cv2.LINE_AA)
                    cv2.circle(img, tuple(uv[0]), 60, DETECT_COLOR, 2, cv2.LINE_AA)
                text = (f"RADAR DETECT  {det['range_m']:.1f} m  az {det['azimuth_deg']:+.0f} deg"
                        f"  ({det['num_points']} pts)")
                cv2.rectangle(img, (0, img.shape[0] - 50), (img.shape[1], img.shape[0]), DETECT_COLOR, -1)
                cv2.putText(img, text, (14, img.shape[0] - 16), cv2.FONT_HERSHEY_SIMPLEX, 0.9,
                            (255, 255, 255), 2, cv2.LINE_AA)

            n_pts = len(frames[-1].xyz) if frames else 0
            status = (f"cam {fps:4.1f} fps | radar frame {latest.frame_no if latest else '-'}"
                      f" ({n_frames}) | points {n_pts} (in view {shown})"
                      f" | detections {n_det} | trails {'on' if trails else 'off'}")
            person_txt = f"persons {len(persons)}" if person_on else "persons off"
            status = f"{status} | {person_txt}"
            if args.no_radar:
                status = f"cam {fps:4.1f} fps | radar off | {person_txt}"
            elif state.error:
                status = state.error
            elif n_frames == 0 and now - t0 > 3:
                status = "NO RADAR DATA - check ports / cfg"  # cv2.putText cannot draw Korean
            cv2.rectangle(img, (0, 0), (img.shape[1], 30), (0, 0, 0), -1)
            cv2.putText(img, status, (10, 21), cv2.FONT_HERSHEY_SIMPLEX, 0.6, (0, 255, 0), 1,
                        cv2.LINE_AA)

            bev = draw_bev((img.shape[0], int(img.shape[0] * 0.75)), frames, args)
            if det_live:
                scale = (bev.shape[0] - 40) / args.max_range
                x, y = det["position_radar"][0], det["position_radar"][1]
                c = (int(bev.shape[1] // 2 + x * scale), int(bev.shape[0] - 20 - y * scale))
                cv2.circle(bev, c, 18, DETECT_COLOR, 3, cv2.LINE_AA)
                cv2.circle(bev, c, 28, DETECT_COLOR, 1, cv2.LINE_AA)
            view = np.hstack([img, bev])
            cv2.imshow(win, view)

            key = cv2.waitKey(1) & 0xFF
            if key in (ord("q"), 27):
                break
            if key == ord("c"):
                trails = not trails
            if key == ord("p") and person_det is not None:
                person_on = not person_on
            if key == ord("s") or (args.duration and now - t0 > args.duration):
                shots.mkdir(exist_ok=True)
                path = shots / time.strftime("view_%Y%m%d_%H%M%S.png")
                cv2.imwrite(str(path), view)
                print(f"스크린샷 저장: {path}")
                if args.duration:
                    print(f"레이더 프레임 {n_frames}개 수신, 불량 패킷 {state.bad_packets}개")
                    break
            if cv2.getWindowProperty(win, cv2.WND_PROP_VISIBLE) < 1:
                break
    finally:
        stop.set()
        cap.release()
        cv2.destroyAllWindows()
        if cli is not None:
            try:
                cli.write(b"sensorStop\n")
                time.sleep(0.2)
            finally:
                cli.close()
        if data is not None:
            data.close()
    return 0


if __name__ == "__main__":
    sys.exit(main())
