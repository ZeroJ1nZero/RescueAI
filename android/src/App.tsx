import React, { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import {
  AlertTriangle,
  Aperture,
  BookOpen,
  Camera,
  Check,
  CheckCircle2,
  ChevronLeft,
  ChevronRight,
  Code2,
  Copy,
  Crosshair,
  Download,
  FileCode2,
  Flame,
  FolderOpen,
  GitBranch,
  Info,
  Layers,
  Map as MapIcon,
  Pause,
  Play,
  Radio,
  RefreshCw,
  Server,
  Settings,
  SlidersHorizontal,
  Video,
  VideoOff,
  ZoomIn,
  ZoomOut,
} from 'lucide-react';
import { ANDROID_PROJECT_FILES, AndroidCodeFile } from './data/androidCodeData';
import {
  AiAssessmentItem,
  MISSION2_ASSESSMENTS,
  MISSION2_SESSION_MAP,
  MarkerCluster,
  PlacedAssessment,
  SessionMapDetail,
  computeProjection,
  formatUnixMsTime,
  getPoiColor,
  getPoiLabel,
  poseAt,
} from './data/mission2SampleData';

type PhoneScreen = 'splash' | 'map' | 'camera' | 'settings';
type RightTab = 'code' | 'backend' | 'checklist';
type PackageName = 'com.example.rescueai' | 'com.example.capston';

interface PoiFilterState {
  FIRE_HOTSPOT: boolean;
  PERSON_RESCUE: boolean;
  OBSTACLE_HAZARD: boolean;
  SAFE_PATH: boolean;
}

const HAZARD_RANK: Record<AiAssessmentItem['hazard_level'], number> = {
  CRITICAL: 3,
  WARNING: 2,
  NORMAL: 1,
  UNKNOWN: 0,
};

const POI_SHORT_LABEL: Record<AiAssessmentItem['poi_type'], string> = {
  FIRE_HOTSPOT: '화점 (오탐 주의)',
  PERSON_RESCUE: '구조 대상',
  OBSTACLE_HAZARD: '장애물',
  SAFE_PATH: '안전 경로',
};

const POI_BADGE_CODE: Record<AiAssessmentItem['poi_type'], string> = {
  FIRE_HOTSPOT: '화점',
  PERSON_RESCUE: '구조',
  OBSTACLE_HAZARD: '장애',
  SAFE_PATH: '안전',
};

const WARNING_KR: Record<string, string> = {
  public_dataset_not_gemini2:
    'Gemini 2 실제 데이터가 아닌 스페인 UPO 대학 공개 데이터셋(바퀴 주행거리 + 레이더 + RGB)입니다.',
  wheel_odometry_drift_no_loop_closure:
    '바퀴 주행거리 기반 경로로 누적 오차가 존재하며 루프 클로저 보정이 없습니다.',
  radar_points_include_noise_and_multipath:
    '레이더 점에는 연기 잡음 및 다중 반사가 섞여 있습니다. hit_count >= 3~5 필터를 권장합니다.',
  unobserved_space_unknown: '관측되지 않은 빈 공간은 "알 수 없음"이며 안전 구역이 아닙니다.',
  surface_points_do_not_establish_safe_routes:
    '레이더 점이 없다고 해서 안전한 이동 통로를 보장하지 않습니다.',
};

function transformPackageContent(content: string, pkg: PackageName): string {
  if (pkg === 'com.example.capston') return content;
  return content.replace(/com\.example\.capston/g, pkg);
}

function transformPackagePath(path: string, pkg: PackageName): string {
  if (pkg === 'com.example.capston') return path;
  return path.replace(/com\.example\.capston/g, pkg);
}

function pickNiceScaleMeters(pxPerMeter: number): number {
  const candidates = [0.5, 1, 2, 5, 10];
  for (const m of candidates) {
    const px = m * pxPerMeter;
    if (px >= 42 && px <= 115) return m;
  }
  return pxPerMeter > 80 ? 0.5 : 5;
}

export default function App() {
  // Phone & panel navigation (starts on splash and auto-transitions straight to map)
  const [phoneScreen, setPhoneScreen] = useState<PhoneScreen>('splash');
  const [splashProgress, setSplashProgress] = useState<number>(0);
  const [rightTab, setRightTab] = useState<RightTab>('code');

  // Active Mission 2 data (defaults to offline FakeRepository Mission 2 package)
  const [useOfflinePackage, setUseOfflinePackage] = useState<boolean>(true);
  const [sessionMap, setSessionMap] = useState<SessionMapDetail>(MISSION2_SESSION_MAP);
  const [assessments, setAssessments] = useState<AiAssessmentItem[]>(MISSION2_ASSESSMENTS);

  // Map controls (compact defaults matching original clean design)
  const [minHits, setMinHits] = useState<number>(5);
  const [showRadar, setShowRadar] = useState<boolean>(true);
  const [showTrajectory, setShowTrajectory] = useState<boolean>(true);
  const [showLayerPopover, setShowLayerPopover] = useState<boolean>(false);
  const [poiFilters, setPoiFilters] = useState<PoiFilterState>({
    FIRE_HOTSPOT: true,
    PERSON_RESCUE: true,
    OBSTACLE_HAZARD: true,
    SAFE_PATH: true,
  });

  // Time playback (0 .. 168s)
  const trajStartTs = sessionMap.trajectory[0]?.timestamp ?? 0;
  const trajEndTs =
    sessionMap.trajectory[sessionMap.trajectory.length - 1]?.timestamp ?? trajStartTs + 168000;
  const totalDurationSec = Math.max(1, Math.round((trajEndTs - trajStartTs) / 1000));
  const [playbackSec, setPlaybackSec] = useState<number>(totalDurationSec);
  const [isPlaying, setIsPlaying] = useState<boolean>(false);

  // Pan & Zoom state for HTML5 Canvas
  const [zoom, setZoom] = useState<number>(1);
  const [pan, setPan] = useState<{ x: number; y: number }>({ x: 0, y: 0 });
  const dragRef = useRef<{
    active: boolean;
    startX: number;
    startY: number;
    origPanX: number;
    origPanY: number;
    moved: boolean;
  }>({ active: false, startX: 0, startY: 0, origPanX: 0, origPanY: 0, moved: false });

  const canvasRef = useRef<HTMLCanvasElement | null>(null);
  const canvasWrapRef = useRef<HTMLDivElement | null>(null);
  const [canvasSize, setCanvasSize] = useState<{ w: number; h: number }>({ w: 332, h: 310 });

  // Cluster selection & snapshot viewer selection
  const clustersRef = useRef<MarkerCluster[]>([]);
  const [selectedClusterId, setSelectedClusterId] = useState<string | null>(null);
  const [clusterItemIdx, setClusterItemIdx] = useState<number>(0);
  const [viewerAssessmentId, setViewerAssessmentId] = useState<number>(
    MISSION2_ASSESSMENTS.find((a) => a.poi_type === 'PERSON_RESCUE')?.assessment_id ??
      MISSION2_ASSESSMENTS[0].assessment_id
  );
  const [cameraPoiTab, setCameraPoiTab] = useState<'ALL' | AiAssessmentItem['poi_type']>('ALL');
  const [cameraTabMode, setCameraTabMode] = useState<'live' | 'snapshot'>('live');
  const [geminiStreamMode, setGeminiStreamMode] = useState<'RGB' | 'DEPTH' | 'AI_OVERLAY'>('AI_OVERLAY');
  const [capturePoiPreset, setCapturePoiPreset] = useState<AiAssessmentItem['poi_type']>('PERSON_RESCUE');
  const [shutterFlash, setShutterFlash] = useState<boolean>(false);
  const [liveCaptureCount, setLiveCaptureCount] = useState<number>(0);
  const [lastCaptureToast, setLastCaptureToast] = useState<string | null>(null);
  const [webcamActive, setWebcamActive] = useState<boolean>(false);
  const [webcamError, setWebcamError] = useState<string | null>(null);
  const videoRef = useRef<HTMLVideoElement | null>(null);
  const webcamStreamRef = useRef<MediaStream | null>(null);
  const [showAttributionModal, setShowAttributionModal] = useState<boolean>(false);

  // Code Explorer state
  const [selectedPackage, setSelectedPackage] = useState<PackageName>('com.example.rescueai');
  const [selectedFilePath, setSelectedFilePath] = useState<string>(
    'app/kotlin+java/com.example.capston/SpatialMapCanvasView.java'
  );
  const [copiedId, setCopiedId] = useState<string | null>(null);

  // Live FastAPI Server connection state (Section 4)
  const [serverBaseUrl, setServerBaseUrl] = useState<string>('http://192.168.0.10:8000');
  const [terminalId, setTerminalId] = useState<string>('TAB-HQ-001');
  const [missionId, setMissionId] = useState<number>(2);
  const [sessionMapId, setSessionMapId] = useState<number>(1);
  const [jwtToken, setJwtToken] = useState<string>('');
  const [apiStatus, setApiStatus] = useState<string>('오프라인 패키지 (assets/api)');
  const [apiBusy, setApiBusy] = useState<boolean>(false);
  const [wsLogs, setWsLogs] = useState<string[]>([
    '[FAKE-REPO] assets/api/mission2_session-map_1.json 로드 완료 (경로 3,320점, 레이더 9,824점)',
    '[FAKE-REPO] assets/api/mission2_ai-assessments.json 로드 완료 (168건, 최대 Δt ≤ 958ms)',
    '[CHECK] alignment.status = "unset" → 도면 미오버레이, 1m 격자 평면 모드',
  ]);

  useEffect(() => {
    setPlaybackSec(totalDurationSec);
    setIsPlaying(false);
  }, [totalDurationSec]);

  // Auto-transition from splash screen straight into the spatial map (~1.0s)
  useEffect(() => {
    if (phoneScreen !== 'splash') return;
    setSplashProgress(0);
    const durationMs = 1000;
    const start = performance.now();
    let rafId = 0;

    const tick = (now: number) => {
      const elapsed = now - start;
      const ratio = Math.min(1, elapsed / durationMs);
      const eased = 1 - Math.pow(1 - ratio, 2);
      setSplashProgress(Math.round(eased * 100));
      if (ratio < 1) {
        rafId = requestAnimationFrame(tick);
      }
    };
    rafId = requestAnimationFrame(tick);

    const timer = window.setTimeout(() => {
      setPhoneScreen('map');
    }, durationMs);

    return () => {
      cancelAnimationFrame(rafId);
      window.clearTimeout(timer);
    };
  }, [phoneScreen]);

  useEffect(() => {
    if (!isPlaying) return;
    const id = window.setInterval(() => {
      setPlaybackSec((prev) => {
        if (prev >= totalDurationSec) {
          setIsPlaying(false);
          return totalDurationSec;
        }
        return Math.min(totalDurationSec, +(prev + 1.5).toFixed(1));
      });
    }, 100);
    return () => window.clearInterval(id);
  }, [isPlaying, totalDurationSec]);

  useEffect(() => {
    const el = canvasWrapRef.current;
    if (!el) return;
    const ro = new ResizeObserver((entries) => {
      for (const entry of entries) {
        const w = Math.max(240, Math.floor(entry.contentRect.width));
        const h = Math.max(220, Math.floor(entry.contentRect.height));
        setCanvasSize({ w, h });
      }
    });
    ro.observe(el);
    return () => ro.disconnect();
  }, [phoneScreen]);

  // Match all 168 assessments strictly via poseAt(ts, trajectory, 1000)
  const placedAssessments: PlacedAssessment[] = useMemo(() => {
    const out: PlacedAssessment[] = [];
    for (const a of assessments) {
      const m = poseAt(a.timestamp, sessionMap.trajectory, 1000);
      if (m) {
        out.push({ assessment: a, pose: m.pose, deltaMs: m.deltaMs });
      }
    }
    return out;
  }, [assessments, sessionMap.trajectory]);

  const radarStats = useMemo(() => {
    let ge1 = 0;
    let ge3 = 0;
    let ge5 = 0;
    let ge10 = 0;
    let current = 0;
    for (const pt of sessionMap.radar_points) {
      if (pt.hit_count >= 1) ge1++;
      if (pt.hit_count >= 3) ge3++;
      if (pt.hit_count >= 5) ge5++;
      if (pt.hit_count >= 10) ge10++;
      if (pt.hit_count >= minHits) current++;
    }
    return { ge1, ge3, ge5, ge10, current };
  }, [sessionMap.radar_points, minHits]);

  const cutoffTs = trajStartTs + Math.round(playbackSec * 1000);

  const visiblePlaced = useMemo(
    () =>
      placedAssessments.filter(
        (p) => p.assessment.timestamp <= cutoffTs && poiFilters[p.assessment.poi_type]
      ),
    [placedAssessments, cutoffTs, poiFilters]
  );

  const baseProj = useMemo(
    () => computeProjection(sessionMap.bounds, canvasSize.w, canvasSize.h, 20),
    [sessionMap.bounds, canvasSize.w, canvasSize.h]
  );

  const worldToCanvas = useCallback(
    (x: number, y: number): [number, number] => {
      const [bx, by] = baseProj.toScreen(x, y);
      const cx = canvasSize.w / 2;
      const cy = canvasSize.h / 2;
      return [(bx - cx) * zoom + cx + pan.x, (by - cy) * zoom + cy + pan.y];
    },
    [baseProj, canvasSize.w, canvasSize.h, zoom, pan.x, pan.y]
  );

  // Screen-distance clustering (Section 3.4)
  const clusters: MarkerCluster[] = useMemo(() => {
    const radiusPx = 18;
    const r2 = radiusPx * radiusPx;
    const out: MarkerCluster[] = [];

    for (const item of visiblePlaced) {
      const [sx, sy] = worldToCanvas(item.pose.x, item.pose.y);
      let target: MarkerCluster | null = null;
      for (const c of out) {
        const dx = c.screenX - sx;
        const dy = c.screenY - sy;
        if (dx * dx + dy * dy <= r2) {
          target = c;
          break;
        }
      }
      if (!target) {
        out.push({
          id: `cl-${item.assessment.assessment_id}`,
          screenX: sx,
          screenY: sy,
          worldX: item.pose.x,
          worldY: item.pose.y,
          dominantPoiType: item.assessment.poi_type,
          dominantHazard: item.assessment.hazard_level,
          items: [item],
        });
      } else {
        target.items.push(item);
        const n = target.items.length;
        target.screenX = (target.screenX * (n - 1) + sx) / n;
        target.screenY = (target.screenY * (n - 1) + sy) / n;
        if (
          HAZARD_RANK[item.assessment.hazard_level] > HAZARD_RANK[target.dominantHazard] ||
          (item.assessment.poi_type === 'PERSON_RESCUE' &&
            target.dominantPoiType !== 'PERSON_RESCUE')
        ) {
          target.dominantHazard = item.assessment.hazard_level;
          target.dominantPoiType = item.assessment.poi_type;
        }
      }
    }
    return out;
  }, [visiblePlaced, worldToCanvas]);

  useEffect(() => {
    clustersRef.current = clusters;
  }, [clusters]);

  const selectedCluster: MarkerCluster | null = useMemo(() => {
    if (!clusters.length) return null;
    if (selectedClusterId) {
      const found = clusters.find((c) => c.id === selectedClusterId);
      if (found) return found;
    }
    return (
      clusters.find((c) => c.dominantPoiType === 'PERSON_RESCUE') ?? clusters[clusters.length - 1]
    );
  }, [clusters, selectedClusterId]);

  const activeClusterItem: PlacedAssessment | null = useMemo(() => {
    if (!selectedCluster || !selectedCluster.items.length) return null;
    const safeIdx = Math.min(clusterItemIdx, selectedCluster.items.length - 1);
    return selectedCluster.items[safeIdx];
  }, [selectedCluster, clusterItemIdx]);

  // Draw Mission 2 Spatial Map on HTML5 Canvas matching original obsidian palette (#0F1115 / #161920 / #589BF7)
  useEffect(() => {
    if (phoneScreen !== 'map') return;
    const canvas = canvasRef.current;
    if (!canvas) return;
    const ctx = canvas.getContext('2d');
    if (!ctx) return;

    const dpr = Math.min(window.devicePixelRatio || 1, 2);
    canvas.width = Math.round(canvasSize.w * dpr);
    canvas.height = Math.round(canvasSize.h * dpr);
    ctx.setTransform(dpr, 0, 0, dpr, 0, 0);

    const w = canvasSize.w;
    const h = canvasSize.h;
    const pxPerMeter = baseProj.scale * zoom;

    // 1. Background (#0F1115) + 1m Grid (No floorplan overlay while alignment == unset)
    ctx.fillStyle = '#0F1115';
    ctx.fillRect(0, 0, w, h);

    const minGridX = Math.floor(sessionMap.bounds.min[0]) - 6;
    const maxGridX = Math.ceil(sessionMap.bounds.max[0]) + 6;
    const minGridY = Math.floor(sessionMap.bounds.min[1]) - 6;
    const maxGridY = Math.ceil(sessionMap.bounds.max[1]) + 6;

    for (let gx = minGridX; gx <= maxGridX; gx++) {
      const [, sy] = worldToCanvas(gx, 0);
      if (sy < -2 || sy > h + 2) continue;
      ctx.beginPath();
      ctx.moveTo(0, sy);
      ctx.lineTo(w, sy);
      if (gx === 0) {
        ctx.strokeStyle = 'rgba(88, 155, 247, 0.28)';
        ctx.lineWidth = 1.2;
      } else if (gx % 5 === 0) {
        ctx.strokeStyle = 'rgba(148, 155, 166, 0.16)';
        ctx.lineWidth = 1;
      } else {
        ctx.strokeStyle = 'rgba(148, 155, 166, 0.065)';
        ctx.lineWidth = 0.75;
      }
      ctx.stroke();
    }

    for (let gy = minGridY; gy <= maxGridY; gy++) {
      const [sx] = worldToCanvas(0, gy);
      if (sx < -2 || sx > w + 2) continue;
      ctx.beginPath();
      ctx.moveTo(sx, 0);
      ctx.lineTo(sx, h);
      if (gy === 0) {
        ctx.strokeStyle = 'rgba(88, 155, 247, 0.28)';
        ctx.lineWidth = 1.2;
      } else if (gy % 5 === 0) {
        ctx.strokeStyle = 'rgba(148, 155, 166, 0.16)';
        ctx.lineWidth = 1;
      } else {
        ctx.strokeStyle = 'rgba(148, 155, 166, 0.065)';
        ctx.lineWidth = 0.75;
      }
      ctx.stroke();
    }

    // 2. Radar Points (filtered by hit_count >= minHits)
    if (showRadar) {
      const dotR = Math.max(1.15, Math.min(2.5, pxPerMeter * 0.07));
      for (const pt of sessionMap.radar_points) {
        if (pt.hit_count < minHits) continue;
        const [sx, sy] = worldToCanvas(pt.x, pt.y);
        if (sx < -4 || sx > w + 4 || sy < -4 || sy > h + 4) continue;
        const strength = Math.min(1, Math.log2(pt.hit_count + 1) / 4.2);
        const alpha = 0.24 + strength * 0.72;
        if (pt.hit_count >= 10) {
          ctx.fillStyle = `rgba(147, 197, 253, ${alpha.toFixed(2)})`;
        } else if (pt.hit_count >= 5) {
          ctx.fillStyle = `rgba(88, 155, 247, ${alpha.toFixed(2)})`;
        } else {
          ctx.fillStyle = `rgba(148, 155, 166, ${(alpha * 0.68).toFixed(2)})`;
        }
        ctx.fillRect(sx - dotR, sy - dotR, dotR * 2, dotR * 2);
      }
    }

    // 3. Trajectory (break whenever submap_id changes) + Start + Heading Arrow
    const traj = sessionMap.trajectory;
    let lastVisiblePose = traj[0] ?? null;

    if (showTrajectory && traj.length > 0) {
      ctx.lineWidth = 2.1;
      ctx.lineCap = 'round';
      ctx.lineJoin = 'round';
      ctx.strokeStyle = '#589BF7';

      let drawing = false;
      let prevSubmap = traj[0].submap_id;

      ctx.beginPath();
      for (let i = 0; i < traj.length; i++) {
        const pt = traj[i];
        if (pt.timestamp > cutoffTs) break;
        lastVisiblePose = pt;
        const [sx, sy] = worldToCanvas(pt.x, pt.y);

        if (!drawing || pt.submap_id !== prevSubmap) {
          if (drawing) {
            ctx.stroke();
            ctx.beginPath();
          }
          ctx.moveTo(sx, sy);
          drawing = true;
        } else {
          ctx.lineTo(sx, sy);
        }
        prevSubmap = pt.submap_id;
      }
      if (drawing) ctx.stroke();

      // Start (0, 0)
      const [startX, startY] = worldToCanvas(traj[0].x, traj[0].y);
      ctx.beginPath();
      ctx.arc(startX, startY, 5, 0, Math.PI * 2);
      ctx.fillStyle = '#22C55E';
      ctx.fill();
      ctx.strokeStyle = '#0F1115';
      ctx.lineWidth = 1.5;
      ctx.stroke();

      ctx.font = '600 9px "JetBrains Mono", monospace';
      ctx.fillStyle = '#86EFAC';
      ctx.fillText('진입 (0,0)', startX + 7, startY + 3);

      // End/Current pose with headingVector = (-sin(yaw), -cos(yaw))
      if (lastVisiblePose) {
        const [endX, endY] = worldToCanvas(lastVisiblePose.x, lastVisiblePose.y);
        const [hx, hy] = baseProj.headingVector(lastVisiblePose.yaw_rad);
        const arrowLen = 15;
        const tipX = endX + hx * arrowLen;
        const tipY = endY + hy * arrowLen;

        ctx.beginPath();
        ctx.arc(endX, endY, 7, 0, Math.PI * 2);
        ctx.fillStyle = 'rgba(250, 204, 21, 0.22)';
        ctx.fill();

        ctx.beginPath();
        ctx.moveTo(endX, endY);
        ctx.lineTo(tipX, tipY);
        ctx.strokeStyle = '#FACC15';
        ctx.lineWidth = 2.3;
        ctx.stroke();

        const angle = Math.atan2(hy, hx);
        const headLen = 6;
        ctx.beginPath();
        ctx.moveTo(tipX, tipY);
        ctx.lineTo(
          tipX - headLen * Math.cos(angle - Math.PI / 6),
          tipY - headLen * Math.sin(angle - Math.PI / 6)
        );
        ctx.lineTo(
          tipX - headLen * Math.cos(angle + Math.PI / 6),
          tipY - headLen * Math.sin(angle + Math.PI / 6)
        );
        ctx.closePath();
        ctx.fillStyle = '#FACC15';
        ctx.fill();

        ctx.beginPath();
        ctx.arc(endX, endY, 3.8, 0, Math.PI * 2);
        ctx.fillStyle = '#FEF08A';
        ctx.fill();
      }
    }

    // 4. Clustered AI Markers (3.4 semantic colors: Red / Orange / Purple / Green)
    for (const c of clusters) {
      const isSelected = selectedCluster?.id === c.id;
      const color = getPoiColor(c.dominantPoiType);
      const baseR =
        c.dominantHazard === 'CRITICAL' ? 7.2 : c.dominantHazard === 'WARNING' ? 6.0 : 4.8;
      const r = c.items.length > 1 ? Math.min(12, baseR + 2.5) : baseR;

      if (isSelected) {
        ctx.beginPath();
        ctx.arc(c.screenX, c.screenY, r + 4.5, 0, Math.PI * 2);
        ctx.strokeStyle = '#F3F5F8';
        ctx.lineWidth = 1.6;
        ctx.stroke();
      }

      ctx.beginPath();
      ctx.arc(c.screenX, c.screenY, r, 0, Math.PI * 2);
      ctx.fillStyle = color;
      ctx.fill();

      ctx.strokeStyle = c.dominantHazard === 'CRITICAL' ? '#F3F5F8' : '#0F1115';
      ctx.lineWidth = c.dominantHazard === 'CRITICAL' ? 2 : 1.3;
      ctx.stroke();

      if (c.items.length > 1) {
        ctx.font = '700 9px "Plus Jakarta Sans", sans-serif';
        ctx.fillStyle = '#FFFFFF';
        ctx.textAlign = 'center';
        ctx.textBaseline = 'middle';
        ctx.fillText(String(c.items.length), c.screenX, c.screenY + 0.5);
        ctx.textAlign = 'left';
        ctx.textBaseline = 'alphabetic';
      }
    }

    // Scale Bar (bottom-left)
    const scaleMeters = pickNiceScaleMeters(pxPerMeter);
    const scalePx = scaleMeters * pxPerMeter;
    const sbX = 12;
    const sbY = h - 13;

    ctx.fillStyle = 'rgba(22, 25, 32, 0.86)';
    ctx.fillRect(sbX - 5, sbY - 19, Math.max(66, scalePx + 14), 24);
    ctx.strokeStyle = '#262B36';
    ctx.lineWidth = 1;
    ctx.strokeRect(sbX - 5, sbY - 19, Math.max(66, scalePx + 14), 24);

    ctx.beginPath();
    ctx.moveTo(sbX, sbY - 4);
    ctx.lineTo(sbX, sbY);
    ctx.lineTo(sbX + scalePx, sbY);
    ctx.lineTo(sbX + scalePx, sbY - 4);
    ctx.strokeStyle = '#F3F5F8';
    ctx.lineWidth = 1.5;
    ctx.stroke();

    ctx.font = '600 9.5px "JetBrains Mono", monospace';
    ctx.fillStyle = '#F3F5F8';
    ctx.fillText(`${scaleMeters} m (1m 격자)`, sbX + 2, sbY - 7);

    // Axis Compass (top-left)
    ctx.fillStyle = 'rgba(22, 25, 32, 0.86)';
    ctx.fillRect(10, 10, 88, 32);
    ctx.strokeStyle = '#262B36';
    ctx.strokeRect(10, 10, 88, 32);
    ctx.font = '600 9px "JetBrains Mono", monospace';
    ctx.fillStyle = '#589BF7';
    ctx.fillText('↑ +X 전진 (m)', 15, 23);
    ctx.fillStyle = '#949BA6';
    ctx.fillText('← +Y 좌측 (m)', 15, 35);
  }, [
    phoneScreen,
    canvasSize,
    baseProj,
    zoom,
    pan,
    sessionMap,
    minHits,
    showRadar,
    showTrajectory,
    cutoffTs,
    clusters,
    selectedCluster,
    worldToCanvas,
  ]);

  const handleCanvasPointerDown = (e: React.PointerEvent<HTMLCanvasElement>) => {
    e.currentTarget.setPointerCapture(e.pointerId);
    dragRef.current = {
      active: true,
      startX: e.clientX,
      startY: e.clientY,
      origPanX: pan.x,
      origPanY: pan.y,
      moved: false,
    };
  };

  const handleCanvasPointerMove = (e: React.PointerEvent<HTMLCanvasElement>) => {
    if (!dragRef.current.active) return;
    const dx = e.clientX - dragRef.current.startX;
    const dy = e.clientY - dragRef.current.startY;
    if (Math.abs(dx) > 4 || Math.abs(dy) > 4) {
      dragRef.current.moved = true;
    }
    setPan({ x: dragRef.current.origPanX + dx, y: dragRef.current.origPanY + dy });
  };

  const handleCanvasPointerUp = (e: React.PointerEvent<HTMLCanvasElement>) => {
    const wasTap = dragRef.current.active && !dragRef.current.moved;
    dragRef.current.active = false;
    if (!wasTap || !canvasRef.current) return;

    const rect = canvasRef.current.getBoundingClientRect();
    const tx = e.clientX - rect.left;
    const ty = e.clientY - rect.top;

    let best: MarkerCluster | null = null;
    let bestDist = 24;
    for (const c of clustersRef.current) {
      const d = Math.hypot(c.screenX - tx, c.screenY - ty);
      if (d < bestDist) {
        bestDist = d;
        best = c;
      }
    }
    if (best) {
      setSelectedClusterId(best.id);
      setClusterItemIdx(0);
    }
  };

  const handleCanvasWheel = (e: React.WheelEvent<HTMLCanvasElement>) => {
    e.preventDefault();
    const factor = e.deltaY < 0 ? 1.15 : 0.87;
    setZoom((z) => Math.max(0.65, Math.min(5, +(z * factor).toFixed(2))));
  };

  const openSnapshotViewer = (assessmentId: number) => {
    setViewerAssessmentId(assessmentId);
    setCameraTabMode('snapshot');
    setPhoneScreen('camera');
  };

  // Stop webcam cleanly when leaving live camera mode or unmounting
  const stopWebcam = useCallback(() => {
    if (webcamStreamRef.current) {
      webcamStreamRef.current.getTracks().forEach((t) => t.stop());
      webcamStreamRef.current = null;
    }
    if (videoRef.current) {
      videoRef.current.srcObject = null;
    }
    setWebcamActive(false);
  }, []);

  const toggleWebcam = async () => {
    if (webcamActive) {
      stopWebcam();
      return;
    }
    setWebcamError(null);
    try {
      if (!navigator.mediaDevices || !navigator.mediaDevices.getUserMedia) {
        throw new Error('이 브라우저 환경에서는 기기 카메라 API를 사용할 수 없습니다.');
      }
      const stream = await navigator.mediaDevices.getUserMedia({
        video: { facingMode: 'environment', width: { ideal: 1280 }, height: { ideal: 800 } },
        audio: false,
      });
      webcamStreamRef.current = stream;
      setWebcamActive(true);
      requestAnimationFrame(() => {
        if (videoRef.current) {
          videoRef.current.srcObject = stream;
          videoRef.current.play().catch(() => {});
        }
      });
    } catch (err) {
      const msg = err instanceof Error ? err.message : '카메라 권한이 거부되었습니다.';
      setWebcamError(msg);
      setWebcamActive(false);
    }
  };

  useEffect(() => {
    if (phoneScreen !== 'camera' || cameraTabMode !== 'live') {
      stopWebcam();
    }
  }, [phoneScreen, cameraTabMode, stopWebcam]);

  useEffect(() => () => stopWebcam(), [stopWebcam]);

  // Instant Gemini 2 Shutter Capture -> creates a new AI Assessment & plots it on the map!
  const handleInstantCapture = () => {
    setShutterFlash(true);
    setTimeout(() => setShutterFlash(false), 180);

    // Grab current webcam frame if active, otherwise use matching reference snapshot
    let capturedImageUrl =
      capturePoiPreset === 'PERSON_RESCUE'
        ? '/static/snapshots/snapshot_m1_step4_person.jpg'
        : capturePoiPreset === 'FIRE_HOTSPOT'
        ? '/static/snapshots/snapshot_m1_step6_fire.jpg'
        : '/static/snapshots/snapshot_m1_step8_obstacle.jpg';

    if (webcamActive && videoRef.current && videoRef.current.videoWidth > 0) {
      const off = document.createElement('canvas');
      off.width = 1280;
      off.height = 1024;
      const octx = off.getContext('2d');
      if (octx) {
        octx.drawImage(videoRef.current, 0, 0, off.width, off.height);
        capturedImageUrl = off.toDataURL('image/jpeg', 0.85);
      }
    }

    // Match timestamp to the current playback pose on the trajectory so poseAt() lands right on the map
    const traj = sessionMap.trajectory;
    let currentPose = traj[traj.length - 1];
    for (let i = traj.length - 1; i >= 0; i--) {
      if (traj[i].timestamp <= cutoffTs) {
        currentPose = traj[i];
        break;
      }
    }
    const nextNum = liveCaptureCount + 1;
    const newId = 9000 + nextNum;
    const captureTs = currentPose ? currentPose.timestamp : Date.now();

    const presetMeta: Record<
      AiAssessmentItem['poi_type'],
      {
        hazard: AiAssessmentItem['hazard_level'];
        objClass: AiAssessmentItem['detected_objects'][0]['class'];
        summary: string;
        action: string;
        desc: string;
        box: [number, number, number, number];
      }
    > = {
      PERSON_RESCUE: {
        hazard: 'CRITICAL',
        objClass: 'person',
        summary: `[Gemini 2 즉시 촬영 #${nextNum}] 전방 2.4m 지점 요구조자 실루엣 감지 (RGB-D)`,
        action: '구조대원 즉시 접근 및 호흡 상태 확인, 들것 이송 경로 확보',
        desc: '요구조자 추정 (Depth 2.4m)',
        box: [420, 290, 790, 820],
      },
      FIRE_HOTSPOT: {
        hazard: 'CRITICAL',
        objClass: 'fire',
        summary: `[Gemini 2 즉시 촬영 #${nextNum}] 전방 고온 화염/연기 집중 구역 촬영`,
        action: '주수 진압 준비 및 열화상/mmWave 재확인 후 진입',
        desc: '고온 화점 (Depth 3.1m)',
        box: [340, 240, 860, 760],
      },
      OBSTACLE_HAZARD: {
        hazard: 'WARNING',
        objClass: 'obstacle',
        summary: `[Gemini 2 즉시 촬영 #${nextNum}] 전방 낙하물·장애물 차단 감지 (RGB-D)`,
        action: '좌측 우회 통로로 진입 방향 변경 권고',
        desc: '통로 장애물 (Depth 1.9m)',
        box: [280, 410, 930, 880],
      },
      SAFE_PATH: {
        hazard: 'NORMAL',
        objClass: 'door',
        summary: `[Gemini 2 즉시 촬영 #${nextNum}] 전방 시야 확보 및 개방 통로 확인`,
        action: '현재 진입 경로 유지 가능 (후방 대원 합류 유도)',
        desc: '개방 출입구 (Depth 3.6m)',
        box: [460, 210, 810, 860],
      },
    };

    const meta = presetMeta[capturePoiPreset];
    const newAssessment: AiAssessmentItem = {
      assessment_id: newId,
      mission_id: sessionMap.mission_id,
      device_id: 'GEMINI2-EDGE-01',
      timestamp: captureTs,
      frame_id: 900 + nextNum,
      hazard_level: meta.hazard,
      poi_type: capturePoiPreset,
      situation_summary: meta.summary,
      human_detected: capturePoiPreset === 'PERSON_RESCUE',
      human_status: capturePoiPreset === 'PERSON_RESCUE' ? '움직임 미약 · 확인 필요' : null,
      action_recommendation: meta.action,
      coord_x: Math.round((meta.box[0] + meta.box[2]) / 2),
      coord_y: Math.round((meta.box[1] + meta.box[3]) / 2),
      coord_z: 0,
      snapshot_url: capturedImageUrl,
      detected_objects: [
        {
          class: meta.objClass,
          screen_box: meta.box,
          description: meta.desc,
        },
      ],
      created_at: new Date().toISOString(),
      image_width: 1280,
      image_height: 1024,
    };

    setAssessments((prev) => [newAssessment, ...prev]);
    setLiveCaptureCount(nextNum);
    setViewerAssessmentId(newId);
    setLastCaptureToast(`촬영 #${nextNum} 완료 — Gemma 분석 및 공간지도 마커 등록됨`);
    setWsLogs((prev) => [
      `[GEMINI2-CAPTURE] #${newId} (${capturePoiPreset}, ${geminiStreamMode}) 촬영 → 촬영 위치 (${currentPose?.x.toFixed(2) ?? '0.00'}m, ${currentPose?.y.toFixed(2) ?? '0.00'}m)`,
      ...prev.slice(0, 29),
    ]);
    setTimeout(() => setLastCaptureToast(null), 2600);
  };

  const viewerAssessment = useMemo(
    () => assessments.find((a) => a.assessment_id === viewerAssessmentId) ?? assessments[0],
    [assessments, viewerAssessmentId]
  );

  const viewerMatchedPose = useMemo(() => {
    if (!viewerAssessment) return null;
    return poseAt(viewerAssessment.timestamp, sessionMap.trajectory, 1000);
  }, [viewerAssessment, sessionMap.trajectory]);

  const filteredCameraList = useMemo(() => {
    if (cameraPoiTab === 'ALL') return assessments;
    return assessments.filter((a) => a.poi_type === cameraPoiTab);
  }, [assessments, cameraPoiTab]);

  const activeCodeFile: AndroidCodeFile = useMemo(
    () =>
      ANDROID_PROJECT_FILES.find((f) => f.path === selectedFilePath) ?? ANDROID_PROJECT_FILES[0],
    [selectedFilePath]
  );

  const groupedCodeFiles = useMemo(() => {
    const map = new Map<AndroidCodeFile['category'], AndroidCodeFile[]>();
    for (const f of ANDROID_PROJECT_FILES) {
      const list = map.get(f.category) ?? [];
      list.push(f);
      map.set(f.category, list);
    }
    return Array.from(map.entries());
  }, []);

  const copyText = async (text: string, id: string) => {
    try {
      await navigator.clipboard.writeText(text);
      setCopiedId(id);
      setTimeout(() => setCopiedId((prev) => (prev === id ? null : prev)), 1800);
    } catch {
      // ignore
    }
  };

  const handleConnectLiveServer = async () => {
    setApiBusy(true);
    const cleanBase = serverBaseUrl.replace(/\/+$/, '');
    const pushLog = (line: string) => setWsLogs((prev) => [line, ...prev].slice(0, 30));

    try {
      setApiStatus('POST /api/v1/auth/login 요청 중...');
      const loginRes = await fetch(`${cleanBase}/api/v1/auth/login`, {
        method: 'POST',
        headers: {
          'Content-Type': 'application/json',
          'X-Terminal-Id': terminalId,
        },
        body: JSON.stringify({
          service_number: 'FIRE-CMD-101',
          pin: '123456',
        }),
      });
      if (!loginRes.ok) throw new Error(`Login HTTP ${loginRes.status}`);
      const loginJson = await loginRes.json();
      const token = loginJson.access_token || loginJson.token || '';
      setJwtToken(token);
      pushLog(`[AUTH] 200 OK — FIRE-CMD-101 JWT 발급 (X-Terminal-Id: ${terminalId})`);

      const authHeaders: Record<string, string> = {
        Authorization: `Bearer ${token}`,
        'X-Terminal-Id': terminalId,
      };

      // Auto-discover latest session_map_id (e.g., imported from embedded fire_vision session.h5)
      let resolvedMapId = sessionMapId;
      try {
        const listRes = await fetch(`${cleanBase}/api/v1/missions/${missionId}/session-maps`, {
          headers: authHeaders,
        });
        if (listRes.ok) {
          const listPayload = await listRes.json();
          const items = Array.isArray(listPayload)
            ? listPayload
            : listPayload.items ?? listPayload.session_maps ?? [];
          if (items.length > 0) {
            const latest = items[items.length - 1];
            const idCandidate = Number(latest?.session_map_id ?? latest?.id);
            if (Number.isFinite(idCandidate) && idCandidate > 0) {
              resolvedMapId = idCandidate;
              setSessionMapId(resolvedMapId);
            }
          }
        }
      } catch {
        // Fallback to user-entered sessionMapId
      }

      setApiStatus(`GET /api/v1/missions/${missionId}/session-maps/${resolvedMapId} 로드 중...`);
      const [mapRes, aiRes] = await Promise.all([
        fetch(
          `${cleanBase}/api/v1/missions/${missionId}/session-maps/${resolvedMapId}?max_points=20000&min_hits=1`,
          { headers: authHeaders }
        ),
        fetch(`${cleanBase}/api/v1/missions/${missionId}/ai-assessments?limit=500`, {
          headers: authHeaders,
        }),
      ]);

      if (!mapRes.ok || !aiRes.ok) {
        throw new Error(`API HTTP map=${mapRes.status}, ai=${aiRes.status}`);
      }

      const liveMap: SessionMapDetail = await mapRes.json();
      const liveAiPayload = await aiRes.json();
      const liveAiList: AiAssessmentItem[] = Array.isArray(liveAiPayload)
        ? liveAiPayload
        : liveAiPayload.items ?? [];

      setSessionMap(liveMap);
      setAssessments(liveAiList);
      setUseOfflinePackage(false);
      setApiStatus(`실서버 연동 (경로 ${liveMap.trajectory.length}점 · AI ${liveAiList.length}건)`);
      pushLog(
        `[LIVE] session-maps/${resolvedMapId} & ai-assessments 로드 완료 (alignment=${liveMap.alignment?.status ?? 'unset'})`
      );
    } catch (err) {
      const msg = err instanceof Error ? err.message : String(err);
      setApiStatus(`연결 실패 (${msg}) — 오프라인 유지`);
      pushLog(`[WARN] 실서버 호출 실패 (${msg}). 로컬 FakeRepository로 계속 동작합니다.`);
    } finally {
      setApiBusy(false);
    }
  };

  const handleResetToOfflineMission2 = () => {
    setSessionMap(MISSION2_SESSION_MAP);
    setAssessments(MISSION2_ASSESSMENTS);
    setUseOfflinePackage(true);
    setMinHits(5);
    setZoom(1);
    setPan({ x: 0, y: 0 });
    setApiStatus('오프라인 패키지 (assets/api)');
    setWsLogs((prev) => [
      '[FAKE-REPO] 미션 2 오프라인 패키지 복원 (경로 3,320점, 레이더 9,824점, AI 168건)',
      ...prev.slice(0, 29),
    ]);
  };

  const handleResetAllFilters = () => {
    setShowRadar(true);
    setShowTrajectory(true);
    setPoiFilters({
      FIRE_HOTSPOT: true,
      PERSON_RESCUE: true,
      OBSTACLE_HAZARD: true,
      SAFE_PATH: true,
    });
    setMinHits(5);
  };

  const resolveSnapshotUrl = (url: string) => {
    if (!useOfflinePackage && serverBaseUrl && url.startsWith('/')) {
      return `${serverBaseUrl.replace(/\/+$/, '')}${url}`;
    }
    return url;
  };

  const poiCounts = useMemo(() => {
    const counts = { FIRE_HOTSPOT: 0, PERSON_RESCUE: 0, OBSTACLE_HAZARD: 0, SAFE_PATH: 0 };
    for (const a of assessments) counts[a.poi_type]++;
    return counts;
  }, [assessments]);

  const maxMatchedDeltaMs = useMemo(
    () => placedAssessments.reduce((acc, p) => Math.max(acc, p.deltaMs), 0),
    [placedAssessments]
  );

  return (
    <div className="min-h-screen bg-[#0D0F14] text-[#F3F5F8] flex flex-col">
      {/* Top Workspace Header — Preserving Original Obsidian & Flame Identity */}
      <header className="border-b border-[#262B36] bg-[#13161C]/95 backdrop-blur sticky top-0 z-30">
        <div className="max-w-[1580px] mx-auto px-4 py-3 flex flex-wrap items-center justify-between gap-3">
          <div className="flex items-center gap-3">
            <div className="w-9 h-9 rounded-xl bg-[#161920] border border-[#262B36] flex items-center justify-center">
              <Flame className="w-5 h-5 text-[#F97316]" />
            </div>
            <div>
              <div className="flex items-center gap-2 flex-wrap">
                <h1 className="text-sm sm:text-base font-bold tracking-tight text-[#F3F5F8]">
                  AI 소방 공간지도 (RescueAI Android)
                </h1>
                <span className="text-[11px] font-mono px-2 py-0.5 rounded-md bg-[#1A2639] text-[#589BF7] border border-[#4A90E2]/35">
                  Mission 2 · API v4.1
                </span>
              </div>
              <p className="text-xs text-[#949BA6]">
                기존 다크 테마 UI 유지 · UPO 세션 지도(+X 전진 위 / +Y 좌측) · 레이더 hit_count · AI 마커 168건
              </p>
            </div>
          </div>

          <div className="flex items-center gap-2 flex-wrap">
            <a
              href="/docs/embedded_python_integration_guide.md"
              download="embedded_python_integration_guide.md"
              className="inline-flex items-center gap-1.5 text-xs font-medium px-3 py-1.5 rounded-lg bg-[#161920] hover:bg-[#1C2029] text-[#F3F5F8] border border-[#262B36] transition"
            >
              <BookOpen className="w-3.5 h-3.5 text-[#589BF7]" />
              임베디드·Python 가이드
            </a>
            <a
              href="/rescueai-android-branch.zip?v=2"
              download="rescueai-android-branch.zip"
              className="inline-flex items-center gap-1.5 text-xs font-semibold px-3 py-1.5 rounded-lg bg-[#589BF7] hover:bg-[#4A90E2] text-[#0F1115] transition"
            >
              <Download className="w-3.5 h-3.5" />
              Android ZIP 다운로드
            </a>
          </div>
        </div>
      </header>

      {/* Main Split Layout */}
      <main className="flex-1 max-w-[1580px] w-full mx-auto px-4 py-4 grid grid-cols-1 xl:grid-cols-[400px_1fr] gap-5 items-start">
        {/* ================================================================
            LEFT COLUMN: Original RescueAI Android Phone Frame & UI Design
           ================================================================ */}
        <section className="flex flex-col items-center gap-3">
          {/* Quick Screen Switcher matching original card surface */}
          <div className="w-full max-w-[388px] grid grid-cols-4 gap-1 p-1 rounded-xl bg-[#161920] border border-[#262B36]">
            {(
              [
                ['splash', '스플래시'],
                ['map', '공간지도'],
                ['camera', '카메라'],
                ['settings', '설정'],
              ] as const
            ).map(([key, label]) => (
              <button
                key={key}
                onClick={() => setPhoneScreen(key)}
                className={`text-xs font-semibold py-1.5 rounded-lg transition cursor-pointer ${
                  phoneScreen === key
                    ? 'bg-[#1A2639] text-[#589BF7]'
                    : 'text-[#949BA6] hover:text-[#F3F5F8]'
                }`}
              >
                {label}
              </button>
            ))}
          </div>

          {/* Android Device Frame */}
          <div className="w-full max-w-[388px] rounded-[34px] bg-[#0F1115] border-[5px] border-[#262B36] shadow-2xl overflow-hidden flex flex-col">
            {/* Phone Status Bar */}
            <div className="px-5 py-2 bg-[#0F1115] flex items-center justify-between text-[11px] font-mono text-[#949BA6]">
              <span>11:24</span>
              <span className="text-[#636B78] text-[10px]">
                {useOfflinePackage ? 'OFFLINE · assets' : `LIVE · M${missionId}`}
              </span>
              <span>{terminalId}</span>
            </div>

            {/* Phone Screen Content Area */}
            <div className="min-h-[650px] max-h-[700px] flex flex-col bg-[#0F1115] relative overflow-hidden">
              {/* ---------------- SCREEN 1: ORIGINAL SPLASH SCREEN (AUTO-TRANSITION) ---------------- */}
              {phoneScreen === 'splash' && (
                <div className="flex-1 flex flex-col items-center justify-center p-8 text-center bg-[#0F1115]">
                  <div className="w-[84px] h-[84px] rounded-[14px] bg-[#161920] border border-[#262B36] flex items-center justify-center">
                    <Flame className="w-11 h-11 text-[#F97316]" />
                  </div>

                  <h2 className="mt-6 text-[22px] font-bold tracking-tight text-[#F3F5F8]">
                    AI 소방 공간지도
                  </h2>
                  <p className="mt-1.5 text-[13px] text-[#949BA6]">
                    Mission 2 · Session Spatial Mapping
                  </p>

                  <p className="mt-16 text-xs text-[#949BA6]">
                    세션 경로 및 레이더 점군 불러오는 중...
                  </p>
                  <div className="mt-3 w-[200px] h-1 rounded-full bg-[#1C2029] overflow-hidden">
                    <div
                      className="h-full bg-[#F97316] rounded-full transition-[width] duration-75"
                      style={{ width: `${splashProgress}%` }}
                    />
                  </div>

                  <p className="mt-12 text-[10px] text-[#636B78]">
                    출처: {sessionMap.source.name} ({sessionMap.source.license} · 비상업)
                  </p>
                </div>
              )}

              {/* ---------------- SCREEN 2: ORIGINAL MAP SCREEN + MISSION 2 ENGINE ---------------- */}
              {phoneScreen === 'map' && (
                <div className="flex-1 flex flex-col p-3 gap-2 overflow-hidden bg-[#0F1115]">
                  {/* Original Header matching fragment_map.xml */}
                  <div className="flex items-center justify-between gap-2 pb-0.5">
                    <div className="min-w-0">
                      <h2 className="text-[16px] font-bold text-[#F3F5F8] leading-tight">
                        AI 소방 공간지도
                      </h2>
                      <p className="text-[11px] text-[#949BA6] truncate mt-0.5">
                        미션 #{sessionMap.mission_id} UPO 연기 레이더 시험 · alignment:{' '}
                        {sessionMap.alignment.status}
                      </p>
                    </div>
                    <div className="flex items-center gap-1.5 shrink-0">
                      <span className="text-[11px] font-bold text-[#22C55E]">
                        ● {useOfflinePackage ? 'OFFLINE' : 'LIVE'}
                      </span>
                      <button
                        onClick={() => setShowAttributionModal(true)}
                        title="출처 및 데이터 한계"
                        className="w-6 h-6 rounded-lg bg-[#161920] border border-[#262B36] flex items-center justify-center text-[#949BA6] hover:text-[#F3F5F8] cursor-pointer"
                      >
                        <Info className="w-3.5 h-3.5" />
                      </button>
                    </div>
                  </div>

                  {/* Compact Radar hit_count Filter Card (matching bg_card_surface) */}
                  <div className="rounded-[12px] bg-[#161920] border border-[#262B36] px-3 py-2 space-y-1">
                    <div className="flex items-center justify-between text-[11px]">
                      <span className="font-bold text-[#589BF7]">
                        레이더 hit_count ≥ {minHits}
                      </span>
                      <span className="font-mono text-[10.5px] text-[#949BA6]">
                        표시 {radarStats.current.toLocaleString()} / {radarStats.ge1.toLocaleString()}점
                      </span>
                    </div>
                    <div className="flex items-center gap-1.5">
                      <input
                        type="range"
                        min={1}
                        max={15}
                        value={minHits}
                        onChange={(e) => setMinHits(Number(e.target.value))}
                        className="flex-1 accent-[#589BF7] h-1.5 cursor-pointer"
                      />
                      {[1, 3, 5, 10].map((v) => (
                        <button
                          key={v}
                          onClick={() => setMinHits(v)}
                          className={`px-1.5 py-0.5 rounded text-[10px] font-mono border cursor-pointer transition ${
                            minHits === v
                              ? 'bg-[#1A2639] border-[#4A90E2] text-[#589BF7]'
                              : 'bg-[#0F1115] border-[#262B36] text-[#949BA6] hover:text-[#F3F5F8]'
                          }`}
                        >
                          ≥{v}
                        </button>
                      ))}
                    </div>
                  </div>

                  {/* Central Spatial Map Canvas inside original bg_card_surface */}
                  <div
                    ref={canvasWrapRef}
                    className="relative flex-1 min-h-[250px] rounded-[14px] bg-[#161920] border border-[#262B36] p-1 select-none overflow-hidden"
                  >
                    <canvas
                      ref={canvasRef}
                      onPointerDown={handleCanvasPointerDown}
                      onPointerMove={handleCanvasPointerMove}
                      onPointerUp={handleCanvasPointerUp}
                      onPointerCancel={handleCanvasPointerUp}
                      onWheel={handleCanvasWheel}
                      className="w-full h-full block rounded-[10px] touch-none cursor-grab active:cursor-grabbing"
                    />

                    {/* Original 4 Floating Right-Side Map Buttons (zoom in, zoom out, reset, layers) */}
                    <div className="absolute top-2.5 right-2.5 flex flex-col gap-1.5">
                      <button
                        onClick={() => setZoom((z) => Math.min(5, +(z * 1.25).toFixed(2)))}
                        className="w-8 h-8 rounded-[10px] bg-[#161920]/95 hover:bg-[#1C2029] border border-[#262B36] flex items-center justify-center text-[#F3F5F8] cursor-pointer"
                        title="확대"
                      >
                        <ZoomIn className="w-3.5 h-3.5" />
                      </button>
                      <button
                        onClick={() => setZoom((z) => Math.max(0.65, +(z * 0.8).toFixed(2)))}
                        className="w-8 h-8 rounded-[10px] bg-[#161920]/95 hover:bg-[#1C2029] border border-[#262B36] flex items-center justify-center text-[#F3F5F8] cursor-pointer"
                        title="축소"
                      >
                        <ZoomOut className="w-3.5 h-3.5" />
                      </button>
                      <button
                        onClick={() => {
                          setZoom(1);
                          setPan({ x: 0, y: 0 });
                        }}
                        className="w-8 h-8 rounded-[10px] bg-[#161920]/95 hover:bg-[#1C2029] border border-[#262B36] flex items-center justify-center text-[#589BF7] cursor-pointer"
                        title="전체 보기 맞춤"
                      >
                        <Crosshair className="w-3.5 h-3.5" />
                      </button>
                      <button
                        onClick={() => setShowLayerPopover((v) => !v)}
                        className={`w-8 h-8 rounded-[10px] border flex items-center justify-center cursor-pointer ${
                          showLayerPopover
                            ? 'bg-[#1A2639] border-[#4A90E2] text-[#589BF7]'
                            : 'bg-[#161920]/95 hover:bg-[#1C2029] border-[#262B36] text-[#949BA6]'
                        }`}
                        title="레이어 필터"
                      >
                        <Layers className="w-3.5 h-3.5" />
                      </button>
                    </div>

                    {/* Layer Toggle Popover (keeps map screen uncluttered) */}
                    {showLayerPopover && (
                      <div className="absolute top-2.5 right-12 w-44 rounded-[12px] bg-[#161920]/95 border border-[#262B36] p-2.5 text-[11px] space-y-1.5 shadow-xl z-10">
                        <div className="font-bold text-[#F3F5F8] text-[10.5px] pb-1 border-b border-[#262B36]">
                          표시 레이어
                        </div>
                        <label className="flex items-center justify-between cursor-pointer text-[#949BA6]">
                          <span>레이더 점군</span>
                          <input
                            type="checkbox"
                            checked={showRadar}
                            onChange={(e) => setShowRadar(e.target.checked)}
                            className="accent-[#589BF7]"
                          />
                        </label>
                        <label className="flex items-center justify-between cursor-pointer text-[#949BA6]">
                          <span>이동 경로</span>
                          <input
                            type="checkbox"
                            checked={showTrajectory}
                            onChange={(e) => setShowTrajectory(e.target.checked)}
                            className="accent-[#589BF7]"
                          />
                        </label>
                        {(
                          [
                            'FIRE_HOTSPOT',
                            'PERSON_RESCUE',
                            'OBSTACLE_HAZARD',
                            'SAFE_PATH',
                          ] as const
                        ).map((poi) => (
                          <label
                            key={poi}
                            className="flex items-center justify-between cursor-pointer text-[#F3F5F8]"
                          >
                            <span className="flex items-center gap-1.5">
                              <span
                                className="w-2 h-2 rounded-full"
                                style={{ backgroundColor: getPoiColor(poi) }}
                              />
                              <span className="text-[10.5px]">{POI_SHORT_LABEL[poi]}</span>
                            </span>
                            <input
                              type="checkbox"
                              checked={poiFilters[poi]}
                              onChange={(e) =>
                                setPoiFilters((prev) => ({ ...prev, [poi]: e.target.checked }))
                              }
                              className="accent-[#589BF7]"
                            />
                          </label>
                        ))}
                      </div>
                    )}

                    {/* Subtle POI Legend bottom-right */}
                    <div className="absolute bottom-2.5 right-2.5 px-2 py-1 rounded-lg bg-[#161920]/85 border border-[#262B36] text-[9.5px] space-y-0.5 pointer-events-none">
                      <div className="flex items-center gap-1.5">
                        <span className="w-2 h-2 rounded-full bg-[#EF4444]" />
                        <span className="text-[#949BA6]">화점(오탐)</span>
                      </div>
                      <div className="flex items-center gap-1.5">
                        <span className="w-2 h-2 rounded-full bg-[#F97316]" />
                        <span className="text-[#949BA6]">구조대상</span>
                      </div>
                      <div className="flex items-center gap-1.5">
                        <span className="w-2 h-2 rounded-full bg-[#A855F7]" />
                        <span className="text-[#949BA6]">장애물</span>
                      </div>
                      <div className="flex items-center gap-1.5">
                        <span className="w-2 h-2 rounded-full bg-[#22C55E]" />
                        <span className="text-[#949BA6]">안전경로</span>
                      </div>
                    </div>
                  </div>

                  {/* Compact Playback Bar matching fragment_map.xml */}
                  <div className="rounded-[12px] bg-[#161920] border border-[#262B36] px-2.5 py-1.5 flex items-center gap-2">
                    <button
                      onClick={() => {
                        if (playbackSec >= totalDurationSec) setPlaybackSec(0);
                        setIsPlaying((p) => !p);
                      }}
                      className="px-2.5 py-1 rounded-lg bg-[#1A2639] text-[#589BF7] text-[11px] font-bold flex items-center gap-1 shrink-0 cursor-pointer"
                    >
                      {isPlaying ? <Pause className="w-3 h-3" /> : <Play className="w-3 h-3" />}
                      {isPlaying ? '정지' : '재생'}
                    </button>
                    <input
                      type="range"
                      min={0}
                      max={totalDurationSec}
                      step={0.5}
                      value={playbackSec}
                      onChange={(e) => {
                        setIsPlaying(false);
                        setPlaybackSec(Number(e.target.value));
                      }}
                      className="flex-1 accent-[#589BF7] h-1.5 cursor-pointer"
                    />
                    <span className="text-[10.5px] font-mono text-[#949BA6] shrink-0">
                      {Math.round(playbackSec)}s/{totalDurationSec}s
                    </span>
                  </div>

                  {/* Subtle 1-line UPO attribution matching fragment_map.xml */}
                  <button
                    onClick={() => setShowAttributionModal(true)}
                    className="w-full text-left text-[10px] text-[#949BA6] hover:text-[#F3F5F8] truncate px-0.5 cursor-pointer"
                  >
                    출처: {sessionMap.source.name} ({sessionMap.source.license} · 비상업) · 화점 32건 오탐 주의 [자세히]
                  </button>

                  {/* Original Bottom Tactical Card matching fragment_map.xml */}
                  {activeClusterItem && selectedCluster && (
                    <div className="rounded-[14px] bg-[#161920] border border-[#262B36] p-3 flex items-center gap-2.5">
                      <div
                        className="w-9 h-9 rounded-lg flex items-center justify-center text-white text-[11px] font-bold shrink-0"
                        style={{ backgroundColor: getPoiColor(activeClusterItem.assessment.poi_type) }}
                      >
                        {POI_BADGE_CODE[activeClusterItem.assessment.poi_type]}
                      </div>

                      <div className="min-w-0 flex-1 space-y-0.5">
                        <div className="flex items-center gap-1.5">
                          <span className="text-[12px] font-bold text-[#F3F5F8] truncate">
                            {POI_SHORT_LABEL[activeClusterItem.assessment.poi_type]}
                          </span>
                          {selectedCluster.items.length > 1 && (
                            <span className="inline-flex items-center gap-0.5 bg-[#0F1115] border border-[#262B36] rounded px-1 text-[10px] font-mono text-[#949BA6] shrink-0">
                              <button
                                onClick={() =>
                                  setClusterItemIdx((i) =>
                                    (i - 1 + selectedCluster.items.length) %
                                    selectedCluster.items.length
                                  )
                                }
                                className="hover:text-[#589BF7] cursor-pointer"
                              >
                                <ChevronLeft className="w-2.5 h-2.5" />
                              </button>
                              {Math.min(clusterItemIdx + 1, selectedCluster.items.length)}/
                              {selectedCluster.items.length}
                              <button
                                onClick={() =>
                                  setClusterItemIdx((i) => (i + 1) % selectedCluster.items.length)
                                }
                                className="hover:text-[#589BF7] cursor-pointer"
                              >
                                <ChevronRight className="w-2.5 h-2.5" />
                              </button>
                            </span>
                          )}
                        </div>
                        <div className="text-[10.5px] font-mono text-[#589BF7] truncate">
                          촬영 위치 ({activeClusterItem.pose.x.toFixed(2)}m,{' '}
                          {activeClusterItem.pose.y.toFixed(2)}m) · Δ{activeClusterItem.deltaMs}ms
                        </div>
                        <div className="text-[10px] font-mono text-[#949BA6] truncate">
                          사진 픽셀 X:{activeClusterItem.assessment.coord_x}, Y:
                          {activeClusterItem.assessment.coord_y} (m 아님)
                        </div>
                      </div>

                      <button
                        onClick={() => openSnapshotViewer(activeClusterItem.assessment.assessment_id)}
                        className="px-2.5 py-2 rounded-lg bg-[#589BF7] hover:bg-[#4A90E2] text-[#0F1115] text-[11px] font-bold shrink-0 cursor-pointer"
                      >
                        사진 보기
                      </button>
                    </div>
                  )}
                </div>
              )}

              {/* ---------------- SCREEN 3: GEMINI 2 LIVE CAMERA + MARKER SNAPSHOT VIEWER ---------------- */}
              {phoneScreen === 'camera' && (
                <div className="flex-1 flex flex-col overflow-y-auto p-3.5 space-y-2.5 bg-[#0F1115]">
                  {/* Header matching fragment_camera.xml */}
                  <div className="flex items-center justify-between gap-2">
                    <h3 className="text-[16px] font-bold text-[#F3F5F8]">
                      {cameraTabMode === 'live' ? 'Gemini 2 현장 카메라' : '마커 스냅샷 · screen_box'}
                    </h3>
                    <span className="px-2.5 py-1 rounded-[10px] bg-[#161920] border border-[#262B36] text-[10.5px] font-bold text-[#589BF7]">
                      {cameraTabMode === 'live'
                        ? webcamActive
                          ? '● 기기 카메라 LIVE'
                          : '● GEMINI 2 LIVE'
                        : '● 세션 분석 기록'}
                    </span>
                  </div>

                  {/* 2-Mode Segment Switch: Live Gemini 2 Shooting ↔ Marker Snapshot History */}
                  <div className="grid grid-cols-2 gap-1.5 p-1 rounded-[12px] bg-[#161920] border border-[#262B36]">
                    <button
                      onClick={() => setCameraTabMode('live')}
                      className={`py-1.5 rounded-[9px] text-[11px] font-bold cursor-pointer transition ${
                        cameraTabMode === 'live'
                          ? 'bg-[#1A2639] text-[#589BF7]'
                          : 'text-[#949BA6] hover:text-[#F3F5F8]'
                      }`}
                    >
                      실시간 카메라 (Gemini 2)
                    </button>
                    <button
                      onClick={() => setCameraTabMode('snapshot')}
                      className={`py-1.5 rounded-[9px] text-[11px] font-bold cursor-pointer transition ${
                        cameraTabMode === 'snapshot'
                          ? 'bg-[#1A2639] text-[#589BF7]'
                          : 'text-[#949BA6] hover:text-[#F3F5F8]'
                      }`}
                    >
                      마커 스냅샷 ({assessments.length})
                    </button>
                  </div>

                  {/* ============ SUB-MODE A: LIVE GEMINI 2 CAMERA & INSTANT CAPTURE ============ */}
                  {cameraTabMode === 'live' && (
                    <>
                      {/* Live Gemini 2 Viewfinder */}
                      <div className="rounded-[14px] bg-[#161920] border border-[#262B36] p-2">
                        <div className="relative w-full aspect-[5/4] rounded-[10px] overflow-hidden bg-[#0A0D12]">
                          {webcamActive ? (
                            <video
                              ref={videoRef}
                              autoPlay
                              playsInline
                              muted
                              className={`w-full h-full object-cover ${
                                geminiStreamMode === 'DEPTH'
                                  ? 'hue-rotate-180 contrast-150 saturate-150'
                                  : ''
                              }`}
                            />
                          ) : (
                            <img
                              src={
                                capturePoiPreset === 'PERSON_RESCUE'
                                  ? '/static/snapshots/snapshot_m1_step4_person.jpg'
                                  : capturePoiPreset === 'FIRE_HOTSPOT'
                                  ? '/static/snapshots/snapshot_m1_step6_fire.jpg'
                                  : '/static/snapshots/snapshot_m1_step8_obstacle.jpg'
                              }
                              alt="Orbbec Gemini 2 Live Feed"
                              className={`w-full h-full object-cover transition ${
                                geminiStreamMode === 'DEPTH'
                                  ? 'hue-rotate-[190deg] contrast-150 saturate-200 brightness-90'
                                  : 'opacity-90'
                              }`}
                            />
                          )}

                          {/* Shutter Flash Feedback */}
                          {shutterFlash && (
                            <div className="absolute inset-0 bg-white/80 pointer-events-none" />
                          )}

                          {/* Top HUD: Stream Info + Real Webcam Toggle */}
                          <div className="absolute top-2 left-2 right-2 flex items-center justify-between gap-1">
                            <span className="px-2 py-0.5 rounded bg-[#0F1115]/90 border border-[#262B36] text-[10px] font-mono text-[#F3F5F8] flex items-center gap-1.5">
                              <span className="w-1.5 h-1.5 rounded-full bg-[#EF4444] animate-pulse" />
                              Gemini 2 · {geminiStreamMode} · 1280×800
                            </span>
                            <button
                              onClick={toggleWebcam}
                              className="px-2 py-0.5 rounded bg-[#0F1115]/90 hover:bg-[#1C2029] border border-[#262B36] text-[10px] font-semibold text-[#589BF7] flex items-center gap-1 cursor-pointer"
                            >
                              {webcamActive ? (
                                <>
                                  <VideoOff className="w-3 h-3" />
                                  웹캠 끄기
                                </>
                              ) : (
                                <>
                                  <Video className="w-3 h-3" />
                                  실제 카메라
                                </>
                              )}
                            </button>
                          </div>

                          {/* Center RGB-D Crosshair & Live Depth Readout */}
                          <div className="absolute inset-0 flex items-center justify-center pointer-events-none">
                            <div className="relative w-14 h-14">
                              <span className="absolute left-1/2 top-0 bottom-0 w-px bg-[#589BF7]/60" />
                              <span className="absolute top-1/2 left-0 right-0 h-px bg-[#589BF7]/60" />
                              <span className="absolute left-1/2 top-1/2 -translate-x-1/2 -translate-y-1/2 w-2.5 h-2.5 rounded-full border border-[#589BF7]" />
                              <span className="absolute -bottom-5 left-1/2 -translate-x-1/2 px-1.5 py-0.5 rounded bg-[#0F1115]/85 text-[9.5px] font-mono text-[#589BF7] whitespace-nowrap">
                                Depth 2.4m
                              </span>
                            </div>
                          </div>

                          {/* Live AI Overlay Box when AI_OVERLAY is active */}
                          {geminiStreamMode === 'AI_OVERLAY' && (
                            <div
                              style={{ borderColor: getPoiColor(capturePoiPreset) }}
                              className="absolute left-[28%] top-[24%] w-[44%] h-[52%] border-2 border-dashed rounded-sm pointer-events-none"
                            >
                              <span
                                style={{ backgroundColor: getPoiColor(capturePoiPreset) }}
                                className="absolute -top-5 left-0 px-1.5 py-0.5 text-[9.5px] font-bold text-white rounded whitespace-nowrap"
                              >
                                Gemma 실시간 감지 · {POI_BADGE_CODE[capturePoiPreset]}
                              </span>
                            </div>
                          )}
                        </div>
                      </div>

                      {webcamError && (
                        <div className="text-[10.5px] text-[#FCA5A5] bg-[#EF4444]/15 border border-[#EF4444]/30 rounded-lg px-2.5 py-1.5">
                          {webcamError} (시뮬레이션 Gemini 2 피드로 계속 촬영할 수 있습니다)
                        </div>
                      )}

                      {/* Gemini 2 Mode Selector + Instant Capture Shutter Panel */}
                      <div className="rounded-[14px] bg-[#161920] border border-[#262B36] p-3 space-y-2.5">
                        {/* RGB / Depth / AI Overlay */}
                        <div className="grid grid-cols-3 gap-1.5">
                          {(
                            [
                              ['RGB', 'RGB 영상'],
                              ['DEPTH', 'Depth (m)'],
                              ['AI_OVERLAY', 'AI 오버레이'],
                            ] as const
                          ).map(([mode, label]) => (
                            <button
                              key={mode}
                              onClick={() => setGeminiStreamMode(mode)}
                              className={`py-1.5 rounded-lg text-[11px] font-bold border cursor-pointer transition ${
                                geminiStreamMode === mode
                                  ? 'bg-[#1A2639] border-[#4A90E2] text-[#589BF7]'
                                  : 'bg-[#0F1115] border-[#262B36] text-[#949BA6] hover:text-[#F3F5F8]'
                              }`}
                            >
                              {label}
                            </button>
                          ))}
                        </div>

                        {/* Quick Target Tag for Instant Capture */}
                        <div className="grid grid-cols-4 gap-1">
                          {(
                            [
                              'PERSON_RESCUE',
                              'FIRE_HOTSPOT',
                              'OBSTACLE_HAZARD',
                              'SAFE_PATH',
                            ] as const
                          ).map((poi) => (
                            <button
                              key={poi}
                              onClick={() => setCapturePoiPreset(poi)}
                              className={`py-1 rounded-md text-[10px] font-semibold border flex items-center justify-center gap-1 cursor-pointer ${
                                capturePoiPreset === poi
                                  ? 'bg-[#1C2029] border-[#589BF7] text-[#F3F5F8]'
                                  : 'bg-[#0F1115] border-[#262B36] text-[#949BA6]'
                              }`}
                            >
                              <span
                                className="w-2 h-2 rounded-full"
                                style={{ backgroundColor: getPoiColor(poi) }}
                              />
                              {POI_BADGE_CODE[poi]}
                            </button>
                          ))}
                        </div>

                        {/* Instant Shutter Button */}
                        <button
                          onClick={handleInstantCapture}
                          className="w-full py-2.5 rounded-xl bg-[#F97316] hover:bg-[#EA580C] active:scale-[0.99] text-white text-xs font-bold flex items-center justify-center gap-2 shadow cursor-pointer transition"
                        >
                          <Aperture className="w-4 h-4" />
                          지금 촬영 · Gemma AI 분석 & 지도에 등록
                        </button>

                        {lastCaptureToast && (
                          <div className="flex items-center justify-between gap-2 text-[11px] bg-[#1A2639] border border-[#4A90E2]/50 text-[#589BF7] rounded-lg px-2.5 py-1.5">
                            <span className="truncate">{lastCaptureToast}</span>
                            <button
                              onClick={() => setPhoneScreen('map')}
                              className="underline font-bold shrink-0 cursor-pointer"
                            >
                              지도 확인
                            </button>
                          </div>
                        )}
                      </div>

                      {/* Recent Captures Quick Access */}
                      <div className="rounded-[14px] bg-[#161920] border border-[#262B36] p-3 space-y-2">
                        <div className="flex items-center justify-between text-[11.5px]">
                          <span className="font-bold text-[#F3F5F8]">
                            방금 촬영 / 최근 Gemma 분석 ({assessments.length}건)
                          </span>
                          <button
                            onClick={() => setCameraTabMode('snapshot')}
                            className="text-[11px] text-[#589BF7] font-semibold cursor-pointer"
                          >
                            전체 보기 →
                          </button>
                        </div>
                        <div className="space-y-1.5">
                          {assessments.slice(0, 4).map((item) => (
                            <button
                              key={item.assessment_id}
                              onClick={() => {
                                setViewerAssessmentId(item.assessment_id);
                                setCameraTabMode('snapshot');
                              }}
                              className="w-full text-left px-2.5 py-2 rounded-[10px] bg-[#0F1115] border border-[#262B36] hover:border-[#4A90E2] text-[11px] flex items-center justify-between gap-2 cursor-pointer"
                            >
                              <div className="flex items-center gap-2 min-w-0">
                                <span
                                  className="w-2 h-2 rounded-full shrink-0"
                                  style={{ backgroundColor: getPoiColor(item.poi_type) }}
                                />
                                <span className="truncate text-[#F3F5F8]">
                                  #{item.frame_id} · {item.situation_summary}
                                </span>
                              </div>
                              <span className="font-mono text-[10px] text-[#636B78] shrink-0">
                                {formatUnixMsTime(item.timestamp)}
                              </span>
                            </button>
                          ))}
                        </div>
                      </div>
                    </>
                  )}

                  {/* ============ SUB-MODE B: MISSION 2 MARKER SNAPSHOT & screen_box VIEWER ============ */}
                  {cameraTabMode === 'snapshot' && viewerAssessment && (
                    <>
                      {/* Mission 2 FIRE_HOTSPOT False Positive Notice (only for UPO Mission 2 records) */}
                      {viewerAssessment.poi_type === 'FIRE_HOTSPOT' &&
                        viewerAssessment.device_id !== 'GEMINI2-EDGE-01' && (
                          <div className="rounded-[12px] bg-[#EF4444]/15 border border-[#EF4444]/35 p-2.5 flex items-start gap-2 text-[11px] text-[#FCA5A5]">
                            <AlertTriangle className="w-4 h-4 text-[#EF4444] shrink-0 mt-0.5" />
                            <span>
                              <strong>[미션 2 오탐 주의]</strong> UPO 시험 영상에는 실제 화염이
                              없으며, 화점 32건은 Gemma 지시문 개선 전 오탐입니다.
                            </span>
                          </div>
                        )}

                      {/* Snapshot Card matching bg_card_surface */}
                      <div className="rounded-[14px] bg-[#161920] border border-[#262B36] p-2">
                        <div className="relative w-full aspect-[5/4] rounded-[10px] overflow-hidden bg-black">
                          <img
                            src={resolveSnapshotUrl(viewerAssessment.snapshot_url)}
                            alt={viewerAssessment.situation_summary}
                            className="w-full h-full object-cover opacity-90"
                          />
                          <span className="absolute top-2 left-2 px-2 py-0.5 rounded bg-[#0F1115]/90 border border-[#262B36] text-[10px] font-mono text-[#F3F5F8]">
                            #{viewerAssessment.assessment_id} | {viewerAssessment.hazard_level} |{' '}
                            {formatUnixMsTime(viewerAssessment.timestamp)}
                          </span>

                          {viewerAssessment.detected_objects.map((obj, idx) => {
                            const [x1, y1, x2, y2] = obj.screen_box;
                            const imgW = viewerAssessment.image_width || 1280;
                            const imgH = viewerAssessment.image_height || 1024;
                            const leftPct = Math.max(0, (x1 / imgW) * 100);
                            const topPct = Math.max(0, (y1 / imgH) * 100);
                            const widthPct = Math.max(4, ((x2 - x1) / imgW) * 100);
                            const heightPct = Math.max(4, ((y2 - y1) / imgH) * 100);
                            const boxColor = getPoiColor(viewerAssessment.poi_type);

                            return (
                              <div
                                key={idx}
                                style={{
                                  left: `${leftPct}%`,
                                  top: `${topPct}%`,
                                  width: `${widthPct}%`,
                                  height: `${heightPct}%`,
                                  borderColor: boxColor,
                                }}
                                className="absolute border-2 rounded-sm"
                              >
                                <span
                                  style={{ backgroundColor: boxColor }}
                                  className="absolute -top-5 left-0 px-1.5 py-0.5 text-[9.5px] font-bold text-white rounded whitespace-nowrap"
                                >
                                  {obj.class}: {obj.description}
                                </span>
                              </div>
                            );
                          })}
                        </div>
                      </div>

                      {/* Active Mode Card matching bg_card_mode_active */}
                      <div className="rounded-[14px] bg-[#1A2639] border border-[#4A90E2] p-3.5 space-y-1.5">
                        <div className="text-[13px] font-bold text-[#F3F5F8]">
                          {getPoiLabel(viewerAssessment.poi_type)}
                        </div>
                        <p className="text-[11.5px] text-[#F3F5F8]/90 leading-relaxed">
                          {viewerAssessment.situation_summary}
                        </p>
                        <div className="text-[11px] font-mono text-[#589BF7] pt-0.5">
                          • 촬영 위치(m):{' '}
                          {viewerMatchedPose
                            ? `(${viewerMatchedPose.pose.x.toFixed(2)}m, ${viewerMatchedPose.pose.y.toFixed(2)}m) · Δ${viewerMatchedPose.deltaMs}ms`
                            : '1초 이내 경로 없음'}
                        </div>
                        <div className="text-[11px] font-mono text-[#949BA6]">
                          • 사진 픽셀 (m 아님): X:{viewerAssessment.coord_x}, Y:
                          {viewerAssessment.coord_y}
                        </div>
                        <p className="text-[11px] text-[#949BA6] pt-1 border-t border-[#4A90E2]/25">
                          권고: {viewerAssessment.action_recommendation}
                        </p>
                      </div>

                      {/* Filter Pills */}
                      <div className="flex items-center gap-1 flex-wrap">
                        {(
                          [
                            ['ALL', `전체 ${assessments.length}`],
                            ['PERSON_RESCUE', `구조 ${poiCounts.PERSON_RESCUE}`],
                            ['FIRE_HOTSPOT', `화점 ${poiCounts.FIRE_HOTSPOT}`],
                            ['OBSTACLE_HAZARD', `장애물 ${poiCounts.OBSTACLE_HAZARD}`],
                            ['SAFE_PATH', `안전 ${poiCounts.SAFE_PATH}`],
                          ] as const
                        ).map(([tabKey, label]) => (
                          <button
                            key={tabKey}
                            onClick={() => setCameraPoiTab(tabKey)}
                            className={`px-2 py-1 rounded-lg text-[10px] font-semibold cursor-pointer border ${
                              cameraPoiTab === tabKey
                                ? 'bg-[#1A2639] border-[#4A90E2] text-[#589BF7]'
                                : 'bg-[#161920] border-[#262B36] text-[#949BA6]'
                            }`}
                          >
                            {label}
                          </button>
                        ))}
                      </div>

                      {/* Assessment List */}
                      <div className="space-y-1.5">
                        {filteredCameraList.slice(0, 25).map((item) => {
                          const active = item.assessment_id === viewerAssessment.assessment_id;
                          return (
                            <button
                              key={item.assessment_id}
                              onClick={() => setViewerAssessmentId(item.assessment_id)}
                              className={`w-full text-left px-3 py-2 rounded-[12px] border text-[11px] flex items-center justify-between gap-2 cursor-pointer transition ${
                                active
                                  ? 'bg-[#1A2639] border-[#4A90E2] text-[#F3F5F8]'
                                  : 'bg-[#161920] border-[#262B36] text-[#949BA6] hover:text-[#F3F5F8]'
                              }`}
                            >
                              <div className="flex items-center gap-2 min-w-0">
                                <span
                                  className="w-2 h-2 rounded-full shrink-0"
                                  style={{ backgroundColor: getPoiColor(item.poi_type) }}
                                />
                                <span className="truncate">
                                  #{item.frame_id} · {item.situation_summary}
                                </span>
                              </div>
                              <span className="font-mono text-[10px] text-[#636B78] shrink-0">
                                {formatUnixMsTime(item.timestamp)}
                              </span>
                            </button>
                          );
                        })}
                      </div>
                    </>
                  )}
                </div>
              )}

              {/* ---------------- SCREEN 4: ORIGINAL SETTINGS SCREEN ---------------- */}
              {phoneScreen === 'settings' && (
                <div className="flex-1 overflow-y-auto p-4 space-y-3.5 text-xs bg-[#0F1115]">
                  <div className="flex items-center gap-2 pb-1">
                    <SlidersHorizontal className="w-4 h-4 text-[#589BF7]" />
                    <h3 className="text-[16px] font-bold text-[#F3F5F8]">설정 및 데이터 출처</h3>
                  </div>

                  {/* Data Source Card */}
                  <div className="space-y-1.5">
                    <div className="text-[13px] font-bold text-[#F3F5F8]">
                      데이터 소스 (FakeRepository / 실서버)
                    </div>
                    <div className="rounded-[14px] bg-[#161920] border border-[#262B36] p-3.5 space-y-2.5">
                      <label className="flex items-center justify-between cursor-pointer">
                        <span className="text-[#F3F5F8]">오프라인 패키지 모드 (assets/api)</span>
                        <input
                          type="checkbox"
                          checked={useOfflinePackage}
                          onChange={(e) => {
                            if (e.target.checked) handleResetToOfflineMission2();
                            else handleConnectLiveServer();
                          }}
                          className="accent-[#589BF7]"
                        />
                      </label>
                      <div className="text-[11px] font-mono text-[#949BA6] bg-[#0F1115] border border-[#262B36] rounded-lg px-2.5 py-1.5">
                        {serverBaseUrl} · Mission #{missionId} · {terminalId}
                      </div>
                      <button
                        onClick={handleConnectLiveServer}
                        disabled={apiBusy}
                        className="w-full py-2 rounded-lg bg-[#589BF7] hover:bg-[#4A90E2] text-[#0F1115] text-xs font-bold cursor-pointer"
                      >
                        {apiBusy ? '서버 인증 중...' : '설정 저장 및 서버 인증'}
                      </button>
                    </div>
                  </div>

                  {/* Marker & Trajectory Filters */}
                  <div className="space-y-1.5">
                    <div className="text-[13px] font-bold text-[#F3F5F8]">
                      마커 · 경로 표시 필터 (3.4장 시맨틱 컬러)
                    </div>
                    <div className="rounded-[14px] bg-[#161920] border border-[#262B36] px-3.5 py-2 divide-y divide-[#262B36]">
                      {(
                        [
                          'FIRE_HOTSPOT',
                          'PERSON_RESCUE',
                          'OBSTACLE_HAZARD',
                          'SAFE_PATH',
                        ] as const
                      ).map((poi) => (
                        <label
                          key={poi}
                          className="flex items-center justify-between py-2.5 cursor-pointer"
                        >
                          <span className="flex items-center gap-2 text-[#F3F5F8]">
                            <span
                              className="w-2.5 h-2.5 rounded-full"
                              style={{ backgroundColor: getPoiColor(poi) }}
                            />
                            {POI_SHORT_LABEL[poi]} ({poiCounts[poi]}건)
                          </span>
                          <input
                            type="checkbox"
                            checked={poiFilters[poi]}
                            onChange={(e) =>
                              setPoiFilters((prev) => ({ ...prev, [poi]: e.target.checked }))
                            }
                            className="accent-[#589BF7]"
                          />
                        </label>
                      ))}
                      <label className="flex items-center justify-between py-2.5 cursor-pointer">
                        <span className="text-[#F3F5F8]">이동 경로 (trajectory)</span>
                        <input
                          type="checkbox"
                          checked={showTrajectory}
                          onChange={(e) => setShowTrajectory(e.target.checked)}
                          className="accent-[#589BF7]"
                        />
                      </label>
                    </div>
                  </div>

                  {/* UPO Attribution Card in original bg_card_surface style */}
                  <div className="rounded-[14px] bg-[#161920] border border-[#262B36] p-3.5 space-y-1.5">
                    <div className="text-[12.5px] font-bold text-[#589BF7]">
                      공개 데이터셋 출처 및 라이선스 (비상업 시험용)
                    </div>
                    <div className="text-[11px] text-[#949BA6] leading-relaxed space-y-1">
                      <div>• 데이터: {sessionMap.source.name} (experiment_7)</div>
                      <div>• 라이선스: {sessionMap.source.license} (외부 배포·상업 이용 금지)</div>
                      <div className="font-mono text-[10px] text-[#F3F5F8]/80 bg-[#0F1115] border border-[#262B36] rounded p-2">
                        {sessionMap.source.citation}
                      </div>
                      {sessionMap.warnings.map((w) => (
                        <div key={w}>• {WARNING_KR[w] ?? w}</div>
                      ))}
                    </div>
                  </div>

                  {/* Original Bottom Action Row */}
                  <div className="grid grid-cols-2 gap-2.5 pb-2">
                    <button
                      onClick={handleResetAllFilters}
                      className="py-2.5 rounded-xl bg-[#1A2639] text-[#589BF7] font-bold cursor-pointer"
                    >
                      전체 표시
                    </button>
                    <button
                      onClick={handleResetToOfflineMission2}
                      className="py-2.5 rounded-xl bg-[#1C2029] text-[#F3F5F8] font-bold cursor-pointer"
                    >
                      기본값 복원
                    </button>
                  </div>
                </div>
              )}

              {/* UPO Attribution & Warnings Modal (Original surface card styling) */}
              {showAttributionModal && (
                <div className="absolute inset-0 bg-black/75 z-20 flex items-center justify-center p-4">
                  <div className="w-full rounded-[16px] bg-[#161920] border border-[#262B36] p-4 space-y-2.5 text-xs shadow-2xl max-h-[88%] overflow-y-auto">
                    <div className="flex items-center justify-between">
                      <h4 className="font-bold text-[#589BF7]">데이터 출처 및 주의사항</h4>
                      <button
                        onClick={() => setShowAttributionModal(false)}
                        className="text-[#949BA6] hover:text-[#F3F5F8] px-2 py-0.5 rounded bg-[#1C2029] cursor-pointer"
                      >
                        닫기
                      </button>
                    </div>
                    <div className="text-[11px] space-y-1.5 text-[#F3F5F8]">
                      <p>
                        <strong>출처:</strong> {sessionMap.source.name} ({sessionMap.source.license})
                      </p>
                      <p className="font-mono text-[10px] bg-[#0F1115] p-2 rounded-lg border border-[#262B36] text-[#949BA6]">
                        {sessionMap.source.citation}
                      </p>
                      <p className="text-[#FCA5A5] bg-[#EF4444]/15 border border-[#EF4444]/30 rounded-lg p-2">
                        미션 2 화점(FIRE_HOTSPOT) 32건은 Gemma 프롬프트 개선 전 오탐입니다. 실제
                        화재로 해석하지 마십시오.
                      </p>
                    </div>
                    <ul className="space-y-1 text-[10.5px] text-[#949BA6]">
                      {sessionMap.warnings.map((w) => (
                        <li key={w}>• {WARNING_KR[w] ?? w}</li>
                      ))}
                    </ul>
                  </div>
                </div>
              )}
            </div>

            {/* Original Bottom Navigation Bar matching activity_main.xml (#13161C + bg_tab_selected) */}
            {phoneScreen !== 'splash' && (
              <nav className="grid grid-cols-3 gap-1.5 bg-[#13161C] border-t border-[#262B36] px-3 py-2">
                {(
                  [
                    ['map', '공간지도', MapIcon],
                    ['camera', '카메라', Camera],
                    ['settings', '설정', Settings],
                  ] as const
                ).map(([tab, label, Icon]) => {
                  const active = phoneScreen === tab;
                  return (
                    <button
                      key={tab}
                      onClick={() => {
                        if (tab === 'camera') setCameraTabMode('live');
                        setPhoneScreen(tab);
                      }}
                      className={`py-2 rounded-[12px] flex flex-col items-center gap-0.5 text-[11px] font-bold cursor-pointer transition ${
                        active
                          ? 'bg-[#1A2639] text-[#589BF7]'
                          : 'text-[#949BA6] hover:text-[#F3F5F8]'
                      }`}
                    >
                      <Icon className="w-4 h-4" />
                      <span>{label}</span>
                    </button>
                  );
                })}
              </nav>
            )}
          </div>
        </section>

        {/* ================================================================
            RIGHT COLUMN: Android Code Explorer / API v4.1 / Section 5 Checklist
           ================================================================ */}
        <section className="rounded-2xl bg-[#161920] border border-[#262B36] overflow-hidden flex flex-col min-h-[750px]">
          {/* Panel Header Tabs */}
          <div className="px-4 py-2.5 bg-[#13161C] border-b border-[#262B36] flex flex-wrap items-center justify-between gap-2">
            <div className="flex items-center gap-1.5">
              {(
                [
                  ['code', 'Android Studio 코드 (Java/XML)', Code2],
                  ['backend', '서버 API v4.1 & assets 가이드', Server],
                  ['checklist', '5장 완료 기준 검증', CheckCircle2],
                ] as const
              ).map(([tab, label, Icon]) => (
                <button
                  key={tab}
                  onClick={() => setRightTab(tab)}
                  className={`inline-flex items-center gap-1.5 px-3 py-1.5 rounded-lg text-xs font-semibold transition cursor-pointer ${
                    rightTab === tab
                      ? 'bg-[#1A2639] text-[#589BF7] border border-[#4A90E2]/40'
                      : 'text-[#949BA6] hover:text-[#F3F5F8] hover:bg-[#1C2029]'
                  }`}
                >
                  <Icon className="w-3.5 h-3.5" />
                  {label}
                </button>
              ))}
            </div>

            {rightTab === 'code' && (
              <div className="flex items-center gap-1.5 text-xs">
                <span className="text-[#949BA6]">패키지:</span>
                {(['com.example.rescueai', 'com.example.capston'] as const).map((pkg) => (
                  <button
                    key={pkg}
                    onClick={() => setSelectedPackage(pkg)}
                    className={`px-2 py-1 rounded-md font-mono text-[11px] border cursor-pointer ${
                      selectedPackage === pkg
                        ? 'bg-[#1A2639] border-[#4A90E2] text-[#589BF7]'
                        : 'bg-[#0F1115] border-[#262B36] text-[#949BA6] hover:text-[#F3F5F8]'
                    }`}
                  >
                    {pkg}
                  </button>
                ))}
              </div>
            )}
          </div>

          {/* ---------------- TAB 1: ANDROID CODE EXPLORER ---------------- */}
          {rightTab === 'code' && (
            <div className="flex-1 grid grid-cols-1 lg:grid-cols-[260px_1fr] min-h-[680px]">
              <aside className="border-b lg:border-b-0 lg:border-r border-[#262B36] bg-[#13161C] p-3 overflow-y-auto max-h-[700px] space-y-4">
                <div className="rounded-xl bg-[#1A2639] border border-[#4A90E2]/40 p-2.5 space-y-2">
                  <div className="flex items-center gap-1.5 text-xs font-bold text-[#589BF7]">
                    <GitBranch className="w-3.5 h-3.5" />
                    Android Studio 바로 실행 ZIP
                  </div>
                  <p className="text-[11px] text-[#949BA6] leading-relaxed">
                    Gradle 래퍼·app/build.gradle.kts·Java/XML({ANDROID_PROJECT_FILES.length}개)·미션 2
                    assets/api 포함 (server + embedded 통합)
                  </p>
                  <a
                    href="/rescueai-android-branch.zip?v=2"
                    download="rescueai-android-branch.zip"
                    className="w-full inline-flex items-center justify-center gap-1.5 py-1.5 rounded-lg bg-[#589BF7] hover:bg-[#4A90E2] text-[#0F1115] text-[11px] font-bold transition"
                  >
                    <Download className="w-3.5 h-3.5" />
                    Android Studio ZIP 내려받기
                  </a>
                </div>

                {groupedCodeFiles.map(([category, files]) => (
                  <div key={category} className="space-y-1">
                    <div className="flex items-center gap-1.5 text-[11px] font-bold text-[#949BA6] px-1">
                      <FolderOpen className="w-3.5 h-3.5 text-[#589BF7]/80" />
                      <span className="truncate">{transformPackagePath(category, selectedPackage)}</span>
                    </div>
                    <div className="space-y-0.5 pl-1">
                      {files.map((file) => {
                        const active = file.path === activeCodeFile.path;
                        return (
                          <button
                            key={file.path}
                            onClick={() => setSelectedFilePath(file.path)}
                            className={`w-full text-left px-2.5 py-1.5 rounded-lg text-xs font-mono flex items-center gap-2 transition cursor-pointer ${
                              active
                                ? 'bg-[#1A2639] text-[#589BF7] border border-[#4A90E2]/40'
                                : 'text-[#949BA6] hover:text-[#F3F5F8] hover:bg-[#1C2029] border border-transparent'
                            }`}
                          >
                            <FileCode2 className="w-3.5 h-3.5 shrink-0 opacity-75" />
                            <span className="truncate">{file.name}</span>
                          </button>
                        );
                      })}
                    </div>
                  </div>
                ))}
              </aside>

              <div className="flex flex-col min-w-0 bg-[#0F1115]">
                <div className="px-4 py-3 bg-[#161920] border-b border-[#262B36] flex flex-wrap items-center justify-between gap-2">
                  <div className="min-w-0">
                    <div className="text-xs font-mono font-bold text-[#589BF7] truncate">
                      {transformPackagePath(activeCodeFile.path, selectedPackage)}
                    </div>
                    <p className="text-[11px] text-[#949BA6] mt-0.5">{activeCodeFile.description}</p>
                  </div>
                  <button
                    onClick={() =>
                      copyText(
                        transformPackageContent(activeCodeFile.content, selectedPackage),
                        activeCodeFile.path
                      )
                    }
                    className="inline-flex items-center gap-1.5 px-3 py-1.5 rounded-lg bg-[#1C2029] hover:bg-[#262B36] text-xs font-semibold text-[#F3F5F8] border border-[#262B36] cursor-pointer shrink-0"
                  >
                    {copiedId === activeCodeFile.path ? (
                      <>
                        <Check className="w-3.5 h-3.5 text-[#22C55E]" />
                        복사됨
                      </>
                    ) : (
                      <>
                        <Copy className="w-3.5 h-3.5" />
                        코드 복사
                      </>
                    )}
                  </button>
                </div>

                <div className="px-4 py-1.5 bg-[#13161C] border-b border-[#262B36] text-[11px] text-[#949BA6]">
                  Android Studio 위치:{' '}
                  <span className="font-mono text-[#F3F5F8]">
                    {transformPackagePath(activeCodeFile.studioLocation, selectedPackage)}
                  </span>
                </div>

                <pre className="flex-1 p-4 overflow-auto max-h-[610px] text-[12px] leading-relaxed font-mono text-[#F3F5F8]/90 bg-[#0D0F14]">
                  <code>{transformPackageContent(activeCodeFile.content, selectedPackage)}</code>
                </pre>
              </div>
            </div>
          )}

          {/* ---------------- TAB 2: BACKEND API v4.1 & ASSETS ---------------- */}
          {rightTab === 'backend' && (
            <div className="p-5 space-y-5 overflow-y-auto max-h-[700px] bg-[#0F1115]">
              <div className="rounded-[14px] bg-[#161920] border border-[#262B36] p-4 space-y-3">
                <div className="flex items-center justify-between flex-wrap gap-2">
                  <div>
                    <h3 className="text-sm font-bold text-[#F3F5F8] flex items-center gap-2">
                      <Radio className="w-4 h-4 text-[#589BF7]" />
                      FastAPI 실서버 연결 테스트 (API v4.1)
                    </h3>
                    <p className="text-xs text-[#949BA6] mt-0.5">
                      로그인 후 모든 요청에 <code className="text-[#589BF7]">Authorization: Bearer</code>{' '}
                      및 <code className="text-[#589BF7]">X-Terminal-Id</code> 헤더를 함께 전송합니다.
                    </p>
                  </div>
                  <span className="text-[11px] font-mono px-2.5 py-1 rounded-lg bg-[#0F1115] border border-[#262B36] text-[#589BF7]">
                    {apiStatus}
                  </span>
                </div>

                <div className="grid grid-cols-1 md:grid-cols-4 gap-2.5 text-xs">
                  <label className="md:col-span-2 space-y-1">
                    <span className="text-[#949BA6]">서버 주소 (Base URL)</span>
                    <input
                      value={serverBaseUrl}
                      onChange={(e) => setServerBaseUrl(e.target.value)}
                      className="w-full px-3 py-2 rounded-lg bg-[#0F1115] border border-[#262B36] text-[#F3F5F8] font-mono"
                    />
                  </label>
                  <label className="space-y-1">
                    <span className="text-[#949BA6]">X-Terminal-Id</span>
                    <input
                      value={terminalId}
                      onChange={(e) => setTerminalId(e.target.value)}
                      className="w-full px-3 py-2 rounded-lg bg-[#0F1115] border border-[#262B36] text-[#F3F5F8] font-mono"
                    />
                  </label>
                  <div className="grid grid-cols-2 gap-2">
                    <label className="space-y-1">
                      <span className="text-[#949BA6]">Mission</span>
                      <input
                        type="number"
                        value={missionId}
                        onChange={(e) => setMissionId(Number(e.target.value))}
                        className="w-full px-2.5 py-2 rounded-lg bg-[#0F1115] border border-[#262B36] text-[#F3F5F8] font-mono"
                      />
                    </label>
                    <label className="space-y-1">
                      <span className="text-[#949BA6]">Map ID</span>
                      <input
                        type="number"
                        value={sessionMapId}
                        onChange={(e) => setSessionMapId(Number(e.target.value))}
                        className="w-full px-2.5 py-2 rounded-lg bg-[#0F1115] border border-[#262B36] text-[#F3F5F8] font-mono"
                      />
                    </label>
                  </div>
                </div>

                <div className="flex flex-wrap items-center gap-2 pt-1">
                  <button
                    onClick={handleConnectLiveServer}
                    disabled={apiBusy}
                    className="inline-flex items-center gap-1.5 px-3.5 py-2 rounded-lg bg-[#589BF7] hover:bg-[#4A90E2] text-[#0F1115] text-xs font-bold cursor-pointer disabled:opacity-60"
                  >
                    <RefreshCw className={`w-3.5 h-3.5 ${apiBusy ? 'animate-spin' : ''}`} />
                    로그인 + 세션 지도 & AI 168건 불러오기
                  </button>
                  <button
                    onClick={handleResetToOfflineMission2}
                    className="inline-flex items-center gap-1.5 px-3.5 py-2 rounded-lg bg-[#1C2029] hover:bg-[#262B36] text-[#F3F5F8] text-xs font-semibold border border-[#262B36] cursor-pointer"
                  >
                    오프라인 미션 2 패키지 복원
                  </button>
                  {jwtToken && (
                    <span className="text-[11px] font-mono text-[#22C55E]">
                      JWT 확보됨 ({jwtToken.slice(0, 14)}…)
                    </span>
                  )}
                </div>
              </div>

              <div className="grid grid-cols-1 md:grid-cols-2 gap-4">
                <div className="rounded-[14px] bg-[#161920] border border-[#262B36] p-4 space-y-2.5">
                  <h4 className="text-xs font-bold text-[#F3F5F8]">
                    안드로이드 assets/ 배치 구조 (FakeRepository)
                  </h4>
                  <pre className="text-[11px] font-mono text-[#F3F5F8]/85 bg-[#0F1115] p-3 rounded-lg border border-[#262B36] overflow-x-auto leading-relaxed">
{`app/src/main/assets/
├── api/
│   ├── missions_active.json
│   ├── mission2_session-maps.json
│   ├── mission2_session-map_1.json      # 경로 3,320 + 레이더 9,824
│   ├── mission2_session-map_1_alignment.json
│   ├── mission2_ai-assessments.json     # Gemma 마커 168건
│   └── building_1.json
└── snapshots/
    └── *.jpg                            # 1280×1024 스냅샷 168장`}
                  </pre>
                </div>

                <div className="rounded-[14px] bg-[#161920] border border-[#262B36] p-4 space-y-2.5">
                  <h4 className="text-xs font-bold text-[#F3F5F8]">
                    server + embedded 실서버 연동 순서 & WebSocket
                  </h4>
                  <ol className="text-[11px] text-[#949BA6] space-y-1.5 list-decimal list-inside">
                    <li>
                      <span className="text-[#F3F5F8] font-semibold">embedded 적재:</span>{' '}
                      <code>python -m app.scripts.import_fire_vision_session --session session.h5 --mission-id 2</code>
                    </li>
                    <li>
                      <code className="text-[#589BF7]">POST /api/v1/auth/login</code> — 바디{' '}
                      <code>{`{"service_number":"FIRE-CMD-101","pin":"123456"}`}</code> + 헤더{' '}
                      <code>X-Terminal-Id: TAB-HQ-001</code>
                    </li>
                    <li>
                      <code className="text-[#589BF7]">GET /api/v1/missions/2/session-maps</code>로
                      최신 <code>session_map_id</code> 자동 조회 후 지도·AI 168건 로드
                    </li>
                    <li>
                      모든 요청에 <code>Authorization: Bearer &lt;token&gt;</code> +{' '}
                      <code>X-Terminal-Id</code> 동시 포함
                    </li>
                    <li>
                      <code className="text-[#F97316]">
                        ws://&lt;서버&gt;:8000/ws/missions/2/dashboard?token=&lt;jwt&gt;
                      </code>{' '}
                      — 이벤트 필드는 <code>&quot;type&quot;</code> (<code>AI_MARKER_ALERT</code>,{' '}
                      <code>ASSESSMENTS_IMPORTED</code>)
                    </li>
                  </ol>
                </div>
              </div>

              <div className="rounded-[14px] bg-[#161920] border border-[#262B36] p-4 space-y-2">
                <div className="text-xs font-bold text-[#F3F5F8]">통신 & FakeRepository 로그</div>
                <div className="font-mono text-[11px] bg-[#0F1115] rounded-lg border border-[#262B36] p-3 space-y-1 max-h-40 overflow-y-auto text-[#949BA6]">
                  {wsLogs.map((l, idx) => (
                    <div key={idx}>{l}</div>
                  ))}
                </div>
              </div>
            </div>
          )}

          {/* ---------------- TAB 3: SECTION 5 CHECKLIST ---------------- */}
          {rightTab === 'checklist' && (
            <div className="p-5 space-y-4 overflow-y-auto max-h-[700px] bg-[#0F1115]">
              <div className="rounded-[14px] bg-[#1A2639] border border-[#4A90E2]/45 p-4">
                <h3 className="text-sm font-bold text-[#589BF7] flex items-center gap-2">
                  <CheckCircle2 className="w-4 h-4" />
                  미션 2 공간지도 개발 패키지 · 5장 완료 기준 검증
                </h3>
                <p className="text-xs text-[#949BA6] mt-1">
                  기존 RescueAI 다크 UI 디자인을 유지하면서 6가지 완료 기준을 모두 충족합니다.
                </p>
              </div>

              <div className="space-y-2.5">
                {[
                  {
                    title: '1. 이동 경로 모양·좌표계 정합 (+X 전진 위, +Y 좌측, 도면 미오버레이)',
                    detail: `시작점 (0,0) 하단 진입 → 위(+X) 진행 · alignment="${sessionMap.alignment.status}" (1m 격자 + 축척 막대) · submap_id 변경 시 경로 단절 · 진행 화살표 (-sin(yaw), -cos(yaw))`,
                    metric: `${sessionMap.trajectory.length.toLocaleString()}점 / ${sessionMap.trajectory_length_m}m`,
                  },
                  {
                    title: '2. 레이더 hit_count 슬라이더 필터링 (≥5에서 벽 윤곽 선명)',
                    detail: `≥1: ${radarStats.ge1.toLocaleString()}점 | ≥3: ${radarStats.ge3.toLocaleString()}점 | ≥5: ${radarStats.ge5.toLocaleString()}점 | ≥10: ${radarStats.ge10.toLocaleString()}점`,
                    metric: `현재 ≥${minHits} (${radarStats.current.toLocaleString()}점)`,
                  },
                  {
                    title: '3. AI 마커 168건 시각 기반 경로 배치 (poseAt ≤ 1000ms) + 클러스터링',
                    detail:
                      'coord_x/y를 m로 절대 사용하지 않고 trajectory 이진탐색으로 촬영 위치 배치. 화면 거리 클러스터 개수 배지 및 3.4절 4색(빨강/주황/보라/초록) 적용.',
                    metric: `${placedAssessments.length}/${assessments.length}건 (최대 Δ${maxMatchedDeltaMs}ms)`,
                  },
                  {
                    title: '4. 마커 탭 → 스냅샷 사진 + 비례 축소 screen_box + 오탐 주의 표시',
                    detail:
                      '1280×1024 원본 픽셀 기준 [x1,y1,x2,y2]를 표시 사진 크기에 비례 스케일링. 미션 2 FIRE_HOTSPOT 32건 오탐 경고 배너 표시.',
                    metric: `화점 ${poiCounts.FIRE_HOTSPOT} · 구조 ${poiCounts.PERSON_RESCUE} · 장애물 ${poiCounts.OBSTACLE_HAZARD}`,
                  },
                  {
                    title: '5. 데이터 출처(UPO, CC BY-NC-SA 3.0) 및 warnings 앱 화면 표시',
                    detail:
                      '지도 하단 출처 표기, 상세 모달, 설정 탭 출처 카드에 source.name, license, citation 및 5가지 데이터 한계(warnings)를 명시.',
                    metric: `warnings ${sessionMap.warnings.length}항목 표기`,
                  },
                  {
                    title: '6. 단위 엄격 분리 — "m"는 경로/레이더만, coord_x/y는 사진 픽셀',
                    detail:
                      '마커 카드와 스냅샷 뷰어에서 "촬영 위치 (m)"와 "사진 픽셀 위치 (m 아님)"을 명확히 분리 표기.',
                    metric: '단위 혼동 0건',
                  },
                ].map((item) => (
                  <div
                    key={item.title}
                    className="rounded-[14px] bg-[#161920] border border-[#262B36] p-3.5 flex items-start justify-between gap-3"
                  >
                    <div className="space-y-1">
                      <div className="text-xs font-bold text-[#F3F5F8] flex items-center gap-2">
                        <CheckCircle2 className="w-4 h-4 text-[#22C55E] shrink-0" />
                        {item.title}
                      </div>
                      <p className="text-[11px] text-[#949BA6] leading-relaxed pl-6">
                        {item.detail}
                      </p>
                    </div>
                    <span className="text-[10.5px] font-mono px-2 py-1 rounded-lg bg-[#1A2639] border border-[#4A90E2]/35 text-[#589BF7] shrink-0">
                      {item.metric}
                    </span>
                  </div>
                ))}
              </div>
            </div>
          )}
        </section>
      </main>
    </div>
  );
}
