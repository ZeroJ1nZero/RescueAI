"""AI 판단(ai_assessments) → 앱 마커 메시지 (REST·WebSocket 공용 형식)"""
from app.models.ai_assessment import AIAssessment, POIType
from app.schemas.telemetry import DetectedObjectItem


def objects_of(a: AIAssessment) -> list:
    """assessment_json의 detected_objects 중 형식이 맞는 항목만 반환 (옛 기록의 잘못된 항목 때문에 조회가 실패하지 않도록)"""
    out = []
    for o in (a.assessment_json or {}).get("detected_objects") or []:
        try:
            out.append(DetectedObjectItem.model_validate(o))
        except Exception:
            continue
    return out


def marker_message(a: AIAssessment) -> dict:
    """ai_assessments 행 → 실시간 파이프라인과 같은 형식의 AI_MARKER_ALERT 메시지"""
    title_prefix = "🔥 화재 위험" if a.poi_type == POIType.FIRE_HOTSPOT else (
        "🚨 구조 대상자 발견" if a.human_detected else "⚠️ 현장 위험 주의"
    )
    aj = a.assessment_json or {}
    return {
        "type": "AI_MARKER_ALERT",
        "mission_id": a.mission_id,
        "assessment_id": a.assessment_id,
        "timestamp": a.timestamp,
        "frame_id": aj.get("frame_id"),
        "hazard_level": a.hazard_level.value,
        "poi_type": a.poi_type.value if a.poi_type else POIType.OBSTACLE_HAZARD.value,
        "title": f"[{a.hazard_level.value}] {title_prefix}",
        "summary": a.situation_summary,
        "action_recommendation": a.action_recommendation,
        "coord": {"x": a.coord_x or 0.0, "y": a.coord_y or 0.0, "z": a.coord_z or 0.0},
        "detected_objects": [o.model_dump(by_alias=True) for o in objects_of(a)],
        "snapshot_url": f"/static/{a.snapshot_path}" if a.snapshot_path else None,
    }
