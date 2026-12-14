"""
연암소방대 - 임베디드(Fire Vision) SSD 세션 가져오기 서비스

임베디드 공간 수집 서비스의 결과 폴더(session.h5 + map.json)를 읽어
Save-First 원칙으로 서버 DB에 등록하고, 서버의 Gemma 3 4B로 프레임을 분석합니다.
규격: docs/contracts/ssd_session/README.md (HDF5 데이터 규격 v1.0.0, map.json 1.0.0)

  세션 폴더/
    map.json     준비 신호 + 검증 정보 (schema_version, session_id, status, hdf5{path,size_bytes,sha256})
    session.h5   /raw/color/data uint8 [N,H,W,3] RGB, /raw/color/time_us int64 [N] (세션 시작 기준 us),
                 /raw/imu/{accel,gyro}/{data,time_us}

map.json은 준비 신호·검증으로만 씁니다.
  - status가 failed이면 거부, hdf5.sha256이 실제 session.h5와 다르면 거부
  - session_id로 세션을 식별 → 같은 세션을 다시 넣어도 이미 저장된 프레임은 다시 저장하지 않음
  - 경로·레이더 점군은 session_map_importer가 따로 저장 (임베디드 탐지 objects는 사용하지 않음)

[1단계: Save-First 저장]  Gemma와 무관하게 먼저 끝냄
  - RGB 프레임을 interval 간격으로 골라 JPEG로 저장(static/snapshots/)
  - 프레임 메타(시각, 프레임 번호, 가장 가까운 IMU 원시값)를 raw_telemetry_logs에 커밋 (is_processed=False)

[2단계: 분석]  미처리 원시 로그만 대상
  - JPEG를 Gemma 3 4B(Ollama /api/generate 호환)에 보내 detected_objects(class, screen_box, description)를 받음
  - 위험도는 기존 규칙 엔진(ai_assessor)으로 판정 → 실시간 API와 같은 기준
  - Gemma가 연결되지 않았거나 응답이 잘못되면 가짜 결과를 만들지 않고 원시 로그를 미처리로 남김
    (나중에 다시 실행하면 분석만 이어서 수행)

※ 시각: HDF5 시간은 세션 시작 기준 상대값(us)입니다. 절대 시각(DB timestamp, Unix ms)은
  session_id 앞부분(UTC 시작 시각 YYYYMMDDTHHMMSS)에 상대값을 더해 만들고, 읽을 수 없으면 session.h5 수정 시각을 씁니다.
  어떤 기준을 썼는지는 raw_payload.timestamp_basis에 남깁니다.
※ ai_assessments/detection_events의 좌표는 기존과 같이 screen_box 중심 픽셀값입니다(실제 공간 좌표 아님).
"""

import base64
import bisect
import hashlib
import io
import json
import os
from dataclasses import dataclass, field
from datetime import datetime, timezone
from pathlib import Path
from typing import Any, Dict, List, Optional, Tuple

import h5py
import numpy as np
import requests
from PIL import Image
from sqlalchemy import func
from sqlalchemy.orm import Session

from app.models.ai_assessment import AIAssessment
from app.models.detection import DetectionEvent, EventType
from app.models.mission import Mission
from app.models.raw_telemetry import RawTelemetryLog
from app.schemas.telemetry import DetectedObjectItem, RawTelemetryIngest
from app.services.ai_assessor import ai_assessor

SOURCE_FORMAT = "rescueai-spatial-h5"  # + map.json schema_version
MAP_SCHEMA_VERSIONS = ("1.0.0", "1.1.0")  # 1.1.0 = 1.0.0 + 플랫폼 경로·레이더 점군 (추가만)
SNAPSHOT_DIR = Path("static/snapshots")
GEMMA_MAX_SIDE = 896          # Gemma 3 비전 입력 해상도
OBJECT_CLASSES = ("person", "fire", "smoke", "obstacle", "door", "stairs", "fire_extinguisher", "other")
IMU_STREAMS = ("accel", "gyro")


# ----------------------------------------------------------------------------
# 세션 폴더 읽기
# ----------------------------------------------------------------------------
@dataclass
class FireVisionSession:
    root: Path
    session_key: str               # = map.json session_id
    manifest: Dict[str, Any]       # map.json 내용
    h5_path: Path
    color_time_us: List[int]       # /raw/color/time_us (프레임 순번 = 리스트 위치)
    frame_shape: Tuple[int, int]   # (H, W)
    base_ms: int                   # time_us 0에 해당하는 Unix ms
    timestamp_basis: str

    @property
    def frame_count(self) -> int:
        return len(self.color_time_us)


def _sha256_file(path: Path) -> str:
    h = hashlib.sha256()
    with open(path, "rb") as f:
        for chunk in iter(lambda: f.read(1 << 20), b""):
            h.update(chunk)
    return h.hexdigest()


def _session_base_ms(session_id: str, h5_path: Path) -> Tuple[int, str]:
    """세션 시작 Unix ms와 그 근거. session_id = 'YYYYMMDDTHHMMSS-<hex>' (UTC) 이면 그것을 사용."""
    try:
        start = datetime.strptime(session_id[:15], "%Y%m%dT%H%M%S").replace(tzinfo=timezone.utc)
        return int(start.timestamp() * 1000), "session_id_utc_start"
    except ValueError:
        return int(h5_path.stat().st_mtime * 1000), "session_h5_mtime"


def _reject_json_constant(name: str):
    raise ValueError(f"map.json에 {name} 값이 있습니다 (규격 위반)")


def load_session(session_dir: str, verify_hash: bool = True) -> FireVisionSession:
    root = Path(session_dir).resolve()
    map_path = root / "map.json"
    if not map_path.is_file():
        if any(root.glob("*.partial")):
            raise ValueError(f"완료되지 않은 세션입니다(.partial만 있음): {root}")
        raise ValueError(f"map.json이 없습니다: {root} (임베디드 공간 수집 결과 폴더를 지정하세요)")
    manifest = json.loads(map_path.read_text(encoding="utf-8"), parse_constant=_reject_json_constant)
    if not isinstance(manifest, dict):
        raise ValueError("map.json 최상위가 객체가 아닙니다")
    if manifest.get("schema_version") not in MAP_SCHEMA_VERSIONS:
        raise ValueError(f"지원하지 않는 map.json 버전입니다: {manifest.get('schema_version')} (지원: {', '.join(MAP_SCHEMA_VERSIONS)})")
    session_id = manifest.get("session_id")
    if not isinstance(session_id, str) or not session_id:
        raise ValueError("map.json에 session_id가 없습니다")
    status = manifest.get("status")
    if status == "failed":
        raise ValueError("실패한 세션입니다 (map.json status=failed)")
    if status not in ("complete", "partial"):
        raise ValueError(f"알 수 없는 status입니다: {status!r}")

    h5_info = manifest.get("hdf5") or {}
    rel = h5_info.get("path")
    if not isinstance(rel, str) or not rel:
        raise ValueError("map.json에 hdf5.path가 없습니다")
    h5_path = (root / rel).resolve()
    if not h5_path.is_relative_to(root):
        raise ValueError(f"세션 폴더 밖을 가리키는 경로입니다: {rel}")
    if not h5_path.is_file():
        raise ValueError(f"HDF5 파일이 없습니다: {rel}")
    if h5_info.get("size_bytes") is not None and h5_path.stat().st_size != h5_info["size_bytes"]:
        raise ValueError(f"HDF5 크기가 map.json과 다릅니다 (파일 손상·복사 중단 의심): {rel}")
    if verify_hash and _sha256_file(h5_path) != h5_info.get("sha256"):
        raise ValueError(f"HDF5 sha256이 map.json과 다릅니다 (파일 손상 의심): {rel}")

    with h5py.File(h5_path, "r") as f:
        if "/raw/color/data" not in f or "/raw/color/time_us" not in f:
            raise ValueError("HDF5에 /raw/color/data 또는 /raw/color/time_us가 없습니다")
        data = f["/raw/color/data"]
        if data.dtype != np.uint8 or data.ndim != 4 or data.shape[3] != 3:
            raise ValueError(f"/raw/color/data가 uint8 [N,H,W,3]이 아닙니다: dtype={data.dtype}, shape={data.shape}")
        order = f["/raw/color"].attrs.get("channel_order", "RGB")
        if isinstance(order, bytes):
            order = order.decode()
        if order != "RGB":
            raise ValueError(f"/raw/color channel_order가 RGB가 아닙니다: {order}")
        times = f["/raw/color/time_us"][:]
        if times.shape != (data.shape[0],):
            raise ValueError(f"/raw/color/time_us 길이({times.shape})가 프레임 수({data.shape[0]})와 다릅니다")
        if data.shape[0] == 0:
            raise ValueError("RGB 프레임이 없습니다 (/raw/color/data 비어 있음)")
        if np.any(np.diff(times) < 0):
            raise ValueError("/raw/color/time_us가 시간순이 아닙니다")
        shape = (int(data.shape[1]), int(data.shape[2]))

    base_ms, basis = _session_base_ms(session_id, h5_path)
    return FireVisionSession(root=root, session_key=session_id, manifest=manifest, h5_path=h5_path,
                             color_time_us=[int(t) for t in times], frame_shape=shape,
                             base_ms=base_ms, timestamp_basis=basis)


def _source_summary(manifest: Dict[str, Any]) -> Dict[str, Any]:
    src = manifest.get("source") or {}
    return {"kind": src.get("kind", "onboard_sensors"), "name": src.get("name"), "license": src.get("license"),
            "url": src.get("url"), "device_note": src.get("device_note")}


def sample_frames(stamps_us: List[int], interval_s: float, max_frames: Optional[int]) -> List[int]:
    """첫 프레임 기준 0, interval, 2*interval ... 목표 시각에 가장 가까운 프레임 순번을 선택 (stamps는 시간순).
    (단순히 '직전 선택 + interval 이상'으로 고르면 시각 흔들림 때문에 간격이 한 프레임씩 밀림)"""
    interval_us = int(interval_s * 1e6)
    picked: List[int] = []
    seen = set()
    target = stamps_us[0]
    while target <= stamps_us[-1] + interval_us // 2:
        i = bisect.bisect_left(stamps_us, target)
        cands = [j for j in (i - 1, i) if 0 <= j < len(stamps_us)]
        j = min(cands, key=lambda k: abs(stamps_us[k] - target))
        if j not in seen and abs(stamps_us[j] - target) <= interval_us // 2:
            seen.add(j)
            picked.append(j)
            if max_frames and len(picked) >= max_frames:
                break
        target += interval_us
    return picked


def _nearest_value(data: np.ndarray, stamps: List[int], t: int) -> Optional[Dict[str, Any]]:
    if not stamps:
        return None
    i = bisect.bisect_left(stamps, t)
    cands = [j for j in (i - 1, i) if 0 <= j < len(stamps)]
    j = min(cands, key=lambda k: abs(stamps[k] - t))
    return {"value": [float(v) for v in data[j]], "time_us": stamps[j], "dt_ms": round((stamps[j] - t) / 1e3, 3)}


# ----------------------------------------------------------------------------
# 1단계: Save-First
# ----------------------------------------------------------------------------
@dataclass
class SaveResult:
    sampled: int = 0
    saved: int = 0
    skipped_existing: int = 0
    errors: List[str] = field(default_factory=list)


def _session_key_expr():
    return func.json_unquote(func.json_extract(RawTelemetryLog.raw_payload, "$.session_key"))


def _session_logs_query(db: Session, mission_id: int, session_key: str):
    return db.query(RawTelemetryLog).filter(RawTelemetryLog.mission_id == mission_id,
                                            _session_key_expr() == session_key)


def other_mission_of(db: Session, mission_id: int, session_key: str) -> Optional[int]:
    """같은 세션을 이미 다른 작전으로 가져왔으면 그 작전 ID"""
    row = db.query(RawTelemetryLog.mission_id).filter(
        RawTelemetryLog.mission_id != mission_id, _session_key_expr() == session_key).first()
    return row[0] if row else None


def save_first(db: Session, mission: Mission, session: FireVisionSession,
               interval_s: float = 1.0, max_frames: Optional[int] = None) -> SaveResult:
    result = SaveResult()
    picked = sample_frames(session.color_time_us, interval_s, max_frames)
    result.sampled = len(picked)

    existing = {
        (log.raw_payload or {}).get("frame_index")
        for log in _session_logs_query(db, mission.mission_id, session.session_key).all()
    }
    name_tag = hashlib.sha256(session.session_key.encode("utf-8")).hexdigest()[:8]
    height, width = session.frame_shape

    SNAPSHOT_DIR.mkdir(parents=True, exist_ok=True)
    with h5py.File(session.h5_path, "r") as f:
        frames = f["/raw/color/data"]
        frame_ids = f["/raw/color/frame_id"][:] if "/raw/color/frame_id" in f else None
        imu = {}
        for k in IMU_STREAMS:
            d, t = f"/raw/imu/{k}/data", f"/raw/imu/{k}/time_us"
            imu[k] = (f[d][:], [int(x) for x in f[t][:]]) if d in f and t in f else (np.empty((0, 3)), [])

        for idx in picked:
            if idx in existing:
                result.skipped_existing += 1
                continue
            t_us = session.color_time_us[idx]
            ts_ms = session.base_ms + t_us // 1000
            try:
                arr = frames[idx]
                filename = f"snapshot_m{mission.mission_id}_{ts_ms}_{name_tag}_{idx}.jpg"
                Image.fromarray(arr, "RGB").save(SNAPSHOT_DIR / filename, "JPEG", quality=90)
            except Exception as e:
                result.errors.append(f"frame {idx}: {e}")
                continue

            payload = {
                "source_format": SOURCE_FORMAT,
                "schema_version": session.manifest.get("schema_version"),
                "session_key": session.session_key,
                "session_dir": str(session.root),
                "result_revision": session.manifest.get("result_revision"),
                "session_status": session.manifest.get("status"),
                "synthetic": session.manifest.get("synthetic"),
                # 공개 데이터셋이면 출처·라이선스·장비 차이(예: Gemini 2 데이터 아님)를 원본 기록에 함께 남김
                "data_source": _source_summary(session.manifest),
                "hdf5_sha256": (session.manifest.get("hdf5") or {}).get("sha256"),
                "frame_index": idx,
                "frame_id": idx,
                "camera_frame_id": int(frame_ids[idx]) if frame_ids is not None else None,
                "time_us": t_us,
                "timestamp": ts_ms,
                "timestamp_basis": session.timestamp_basis,
                "width": width,
                "height": height,
                "imu_raw": {k: _nearest_value(imu[k][0], imu[k][1], t_us) for k in IMU_STREAMS},
            }
            db.add(RawTelemetryLog(
                mission_id=mission.mission_id,
                device_id=mission.device_id,
                timestamp=ts_ms,
                raw_payload=payload,
                snapshot_path=f"snapshots/{filename}",
                is_processed=False,
            ))
            db.commit()  # Save-First: 프레임마다 즉시 확정
            result.saved += 1
    return result


# ----------------------------------------------------------------------------
# 2단계: Gemma 분석
# ----------------------------------------------------------------------------
class GemmaUnavailable(Exception):
    pass


def _build_prompt(width: int, height: int) -> str:
    return f"""너는 소방 현장 영상을 분석하는 보조 AI다. 이 이미지는 {width}x{height} 픽셀이다.
이미지에 실제로 보이는 물체 중 소방 활동에 중요한 것만 찾아라.

규칙:
- class는 다음 중 하나: {", ".join(OBJECT_CLASSES)}
- screen_box는 그 물체를 감싸는 이 이미지의 픽셀 좌표 [x1, y1, x2, y2] 정수 (0<=x1<x2<={width}, 0<=y1<y2<={height})
- description은 한국어 한 문장. 보이는 것만 쓰고 온도·거리·인원 상태를 추측하지 마라.
- 확실히 보이지 않는 물체는 넣지 마라. 사람·불·연기가 보이지 않으면 절대 그 class를 쓰지 마라.
- 해당 물체가 하나도 없으면 detected_objects는 빈 배열 []로 둔다. 빈 배열도 정상적인 답이다.

출력 형식 (오직 JSON만):
- detected_objects: 물체 목록. 각 항목은 class, screen_box, description 키를 가진 객체
- scene_summary: 장면 전체를 한국어 한 문장으로 요약한 문자열"""


def call_gemma(image_path: Path, endpoint: str, model: str, timeout_s: float = 120.0,
               keep_alive: Optional[str] = None) -> Tuple[Dict[str, Any], Tuple[int, int], Tuple[int, int]]:
    """Gemma 호출. (응답 JSON, 원본 크기, 전송 크기) 반환. keep_alive: Ollama 모델 상주 시간 (예: "30m")"""
    img = Image.open(image_path).convert("RGB")
    orig = img.size
    scale = min(1.0, GEMMA_MAX_SIDE / max(orig))
    if scale < 1.0:
        img = img.resize((round(orig[0] * scale), round(orig[1] * scale)))
    sent = img.size
    buf = io.BytesIO()
    img.save(buf, "JPEG", quality=90)
    body = {
        "model": model,
        "prompt": _build_prompt(*sent),
        "images": [base64.b64encode(buf.getvalue()).decode("ascii")],
        "stream": False,
        "format": "json",
        "options": {"temperature": 0},
    }
    if keep_alive:
        body["keep_alive"] = keep_alive
    try:
        res = requests.post(endpoint, json=body, timeout=timeout_s)
    except requests.RequestException as e:
        raise GemmaUnavailable(f"Gemma 엔드포인트 연결 실패: {e}") from e
    if res.status_code != 200:
        raise GemmaUnavailable(f"Gemma 엔드포인트 HTTP {res.status_code}: {res.text[:200]}")
    text = res.json().get("response", "")
    return json.loads(text), orig, sent


def parse_objects(resp: Dict[str, Any], orig: Tuple[int, int], sent: Tuple[int, int]) -> List[DetectedObjectItem]:
    """Gemma 응답 검증 → 원본 해상도 기준 DetectedObjectItem 목록 (잘못된 항목은 버림)"""
    objs = resp.get("detected_objects")
    if not isinstance(objs, list):
        raise ValueError("응답에 detected_objects 배열이 없습니다")
    sx, sy = orig[0] / sent[0], orig[1] / sent[1]
    out: List[DetectedObjectItem] = []
    for o in objs:
        if not isinstance(o, dict):
            continue
        cls = str(o.get("class", "")).strip().lower()
        box = o.get("screen_box")
        desc = o.get("description")
        if cls not in OBJECT_CLASSES or not isinstance(desc, str) or not desc.strip():
            continue
        if not (isinstance(box, list) and len(box) == 4 and all(isinstance(v, (int, float)) for v in box)):
            continue
        x1, y1, x2, y2 = box
        x1, x2 = sorted((max(0, min(sent[0], x1)), max(0, min(sent[0], x2))))
        y1, y2 = sorted((max(0, min(sent[1], y1)), max(0, min(sent[1], y2))))
        if x2 - x1 < 2 or y2 - y1 < 2:
            continue
        out.append(DetectedObjectItem(**{
            "class": cls,
            "screen_box": [round(x1 * sx), round(y1 * sy), round(x2 * sx), round(y2 * sy)],
            "description": desc.strip(),
        }))
    return out


_EVENT_TYPE = {"person": EventType.PERSON, "fire": EventType.FIRE, "smoke": EventType.FIRE}


@dataclass
class AnalyzeResult:
    pending: int = 0
    analyzed: int = 0
    failed: int = 0
    hazard_counts: Dict[str, int] = field(default_factory=dict)
    errors: List[str] = field(default_factory=list)
    gemma_unavailable: Optional[str] = None


class ServerNotifier:
    """분석 결과가 저장될 때마다 서버(/notify/assessments)에 알려 관제 앱으로 실시간 푸시되게 함.
    서버가 꺼져 있거나 거부하면 경고를 한 번 남기고 알림만 멈춤 (분석·저장은 계속)."""

    def __init__(self, server_url: str, mission_id: int, headers: Dict[str, str], timeout_s: float = 3.0):
        self.url = f"{server_url.rstrip('/')}/api/v1/missions/{mission_id}/notify/assessments"
        self.headers = headers
        self.timeout_s = timeout_s
        self.sent = 0
        self.alerts = 0
        self.clients: Optional[int] = None
        self.disabled_reason: Optional[str] = None

    def __call__(self, assessment_ids: List[int]) -> None:
        if self.disabled_reason or not assessment_ids:
            return
        try:
            res = requests.post(self.url, json={"assessment_ids": assessment_ids, "source": "fire_vision_import"},
                                headers=self.headers, timeout=self.timeout_s)
        except requests.RequestException as e:
            self.disabled_reason = f"서버 연결 실패 ({type(e).__name__}) — 서버가 꺼져 있으면 앱은 /map-state 새로고침으로 확인"
            return
        if res.status_code != 200:
            self.disabled_reason = f"서버 알림 거부 HTTP {res.status_code}: {res.text[:150]}"
            return
        try:
            body = res.json()
            self.sent += int(body.get("broadcast_assessments", 0))
            self.alerts += int(body.get("alerts_sent", 0))
            self.clients = body.get("connected_clients")
        except Exception as e:  # 알림 응답 문제로 이미 저장된 분석 결과가 실패 처리되지 않도록
            self.disabled_reason = f"서버 알림 응답 해석 실패 ({e})"


def analyze_pending(db: Session, mission: Mission, session_key: str,
                    endpoint: Optional[str], model: str, notify=None) -> AnalyzeResult:
    result = AnalyzeResult()
    pending = _session_logs_query(db, mission.mission_id, session_key).filter(
        RawTelemetryLog.is_processed.is_(False)
    ).order_by(RawTelemetryLog.timestamp.asc()).all()
    result.pending = len(pending)
    if not pending:
        return result
    if not endpoint:
        result.gemma_unavailable = "GEMMA_API_URL이 설정되지 않았습니다"
        return result

    for log in pending:
        payload = log.raw_payload or {}
        image_path = Path("static") / (log.snapshot_path or "")
        try:
            resp, orig, sent = call_gemma(image_path, endpoint, model)
            objects = parse_objects(resp, orig, sent)
        except GemmaUnavailable as e:
            result.gemma_unavailable = str(e)
            break  # 엔드포인트 문제는 이후 프레임도 실패하므로 중단 (원시 로그는 미처리로 남음)
        except Exception as e:
            result.failed += 1
            result.errors.append(f"log {log.log_id}: Gemma 응답 처리 실패 ({e})")
            continue

        packet = RawTelemetryIngest(timestamp=log.timestamp, frame_id=payload.get("frame_id"),
                                    detected_objects=objects)
        decision = ai_assessor.assess_situation(packet=packet, image_path=log.snapshot_path)

        if objects:
            b = objects[0].screen_box
            cx, cy = round((b[0] + b[2]) / 2.0, 2), round((b[1] + b[3]) / 2.0, 2)
        else:
            cx = cy = 0.0
        try:
            for obj in objects:
                b = obj.screen_box
                db.add(DetectionEvent(
                    mission_id=log.mission_id, device_id=log.device_id, timestamp=log.timestamp,
                    event_type=_EVENT_TYPE.get(obj.class_label, EventType.HAZARD), confidence=None,
                    coord_x=round((b[0] + b[2]) / 2.0, 2), coord_y=round((b[1] + b[3]) / 2.0, 2), coord_z=0.0,
                    max_temperature=None, snapshot_path=log.snapshot_path,
                ))
            assessment = AIAssessment(
                mission_id=log.mission_id, device_id=log.device_id, raw_log_id=log.log_id,
                timestamp=log.timestamp,
                hazard_level=decision.hazard_level,
                situation_summary=resp.get("scene_summary") if isinstance(resp.get("scene_summary"), str) and resp.get("scene_summary").strip() else decision.situation_summary,
                human_detected=decision.human_detected, human_status=decision.human_status,
                action_recommendation=decision.action_recommendation, poi_type=decision.poi_type,
                coord_x=cx, coord_y=cy, coord_z=0.0,
                assessment_json={
                    "analyzer": "gemma_server", "model": model,
                    "frame_id": payload.get("frame_id"), "session_key": session_key,
                    "detected_objects": [o.model_dump(by_alias=True) for o in objects],
                    "rule_decision": decision.model_dump(mode="json"),
                    "gemma_response": resp,
                    "coord_meaning": "screen_box 중심 픽셀 (실제 공간 좌표 아님)",
                },
                snapshot_path=log.snapshot_path,
            )
            db.add(assessment)
            log.is_processed = True
            log.processed_at = datetime.utcnow()
            db.commit()
            if notify:
                notify([assessment.assessment_id])  # 저장이 확정된 뒤에만 알림
        except Exception as e:
            db.rollback()  # 이 프레임의 분석 결과만 취소, 원시 로그는 그대로
            result.failed += 1
            result.errors.append(f"log {log.log_id}: DB 저장 실패 ({e})")
            continue
        result.analyzed += 1
        lvl = decision.hazard_level.value
        result.hazard_counts[lvl] = result.hazard_counts.get(lvl, 0) + 1
    return result


def default_endpoint() -> Optional[str]:
    return os.getenv("GEMMA_API_URL") or os.getenv("GEMMA_ENDPOINT_URL")


def default_model() -> str:
    return os.getenv("GEMMA_MODEL_NAME", "gemma3:4b")
