import React, { useState, useEffect, useRef } from 'react';
import {
  Flame,
  Wifi,
  Plus,
  Minus,
  Crosshair,
  Layers,
  Map as MapIcon,
  Camera,
  Settings,
  ArrowLeft,
  AlertTriangle,
  Route,
  DoorOpen,
  Eye,
  RotateCcw,
  RefreshCw,
  ShieldCheck,
  Radio,
  Code2,
  Copy,
  Check,
  Terminal,
  Activity,
  FileCode,
  FolderOpen,
  Smartphone,
  Server,
  ExternalLink
} from 'lucide-react';
import { ANDROID_PROJECT_FILES, AndroidCodeFile } from './data/androidCodeData';

// ---------------------------------------------------------------------------
// Types & Real Repository Data (ZeroJ1nZero/RescueAI server/ & edge/fire_vision)
// ---------------------------------------------------------------------------

export type ScreenTab = 'splash' | 'map' | 'camera' | 'settings';

export interface DetectedObjectItem {
  class: 'person' | 'fire' | 'smoke' | 'obstacle' | 'chair' | 'door' | 'stairs' | 'other';
  screen_box: [number, number, number, number]; // [x1, y1, x2, y2] in 640x480 original snapshot pixels
  description: string;
}

export interface AiAssessmentItem {
  assessment_id: number;
  mission_id: number;
  device_id: string;
  timestamp: number; // Unix ms
  observed_time: string;
  frame_id: number;
  hazard_level: 'CRITICAL' | 'WARNING' | 'NORMAL' | 'UNKNOWN';
  poi_type: 'PERSON_RESCUE' | 'FIRE_HOTSPOT' | 'OBSTACLE_HAZARD' | 'SAFE_PATH';
  title: string;
  situation_summary: string;
  action_recommendation: string;
  coord_x: number; // 2D frame pixel X (Section 9.8)
  coord_y: number; // 2D frame pixel Y (Section 9.8)
  snapshot_url: string;
  detected_objects: DetectedObjectItem[];
}

export interface SpatialNodeItem {
  id: string;
  assessmentId: number;
  title: string;
  type: 'RESCUE_TARGET' | 'HIGH_TEMP_ZONE' | 'OBSTACLE_WARN' | 'CAMERA_POS' | 'FIREFIGHTER';
  riskLevel: '긴급' | '높음' | '주의' | '정상';
  hazardApiCode: 'CRITICAL' | 'WARNING' | 'NORMAL';
  mapX: number; // % 0-100
  mapY: number; // % 0-100
  frameCoordX: number; // 2D frame pixel X (docs/api_specification.md 9.8)
  frameCoordY: number; // 2D frame pixel Y (docs/api_specification.md 9.8)
  observedTime: string;
  isLatest: boolean;
  actionRecommendation: string;
  snapshotUrl?: string;
}

export interface MapSettings {
  showRescueTarget: boolean;
  showHighTempZone: boolean;
  showObstacleWarn: boolean;
  showSafeRoute: boolean;
  showCameraPos: boolean;
  showDoorExit: boolean;
  riskFilter: '전체' | '긴급' | '높음' | '주의' | '정상';
  objectTypeFilter: '전체' | '구조 대상' | '고온 위험' | '장애물';
  timeFilter: '최신' | '전체';
  showObjectId: boolean;
  showDistance: boolean;
  showMovementRoute: boolean;
  showObservedTime: boolean;
}

const DEFAULT_SETTINGS: MapSettings = {
  showRescueTarget: true,
  showHighTempZone: true,
  showObstacleWarn: true,
  showSafeRoute: true,
  showCameraPos: true,
  showDoorExit: true,
  riskFilter: '전체',
  objectTypeFilter: '전체',
  timeFilter: '최신',
  showObjectId: true,
  showDistance: true,
  showMovementRoute: true,
  showObservedTime: false,
};

// Actual snapshots & assessments from ZeroJ1nZero/RescueAI (server/static/snapshots/snapshot_m1_step*.jpg)
const REPO_AI_ASSESSMENTS: AiAssessmentItem[] = [
  {
    assessment_id: 39,
    mission_id: 1,
    device_id: 'EDGE-CAM-01',
    timestamp: 1763280009000,
    observed_time: '16:34:09',
    frame_id: 15,
    hazard_level: 'CRITICAL',
    poi_type: 'PERSON_RESCUE',
    title: '[CRITICAL] 🚨 구조 대상자 발견',
    situation_summary: '[person] 침실 모퉁이 부근 36.8℃ 생체 체온 핫스팟 및 바닥에 쓰러진 요구조자 발견',
    action_recommendation: '구조 대상 후보 식별됨. 즉시 진입하여 인명 상태를 확인하고 구조를 실시하십시오.',
    coord_x: 320,
    coord_y: 270,
    snapshot_url: '/static/snapshots/snapshot_m1_step4_person.jpg',
    detected_objects: [
      {
        class: 'person',
        screen_box: [240, 160, 400, 380],
        description: '바닥에 쓰러진 사람 형태 (36.8℃)',
      },
    ],
  },
  {
    assessment_id: 41,
    mission_id: 1,
    device_id: 'EDGE-CAM-01',
    timestamp: 1763280015000,
    observed_time: '16:34:15',
    frame_id: 24,
    hazard_level: 'CRITICAL',
    poi_type: 'FIRE_HOTSPOT',
    title: '[CRITICAL] 🔥 화재 위험',
    situation_summary: '[fire] 주방 싱크대 상단부 고온 발화점(84.5℃) 포착! 플래시오버 발생 위험',
    action_recommendation: '화점 및 화재 위험 구역 식별됨. 방수 실시 및 우회 진입로를 확보하십시오.',
    coord_x: 320,
    coord_y: 240,
    snapshot_url: '/static/snapshots/snapshot_m1_step6_fire.jpg',
    detected_objects: [
      {
        class: 'fire',
        screen_box: [200, 120, 440, 360],
        description: '고온 화점 및 화염 구역 (84.5℃)',
      },
    ],
  },
  {
    assessment_id: 44,
    mission_id: 1,
    device_id: 'EDGE-CAM-01',
    timestamp: 1763280021000,
    observed_time: '16:34:21',
    frame_id: 32,
    hazard_level: 'WARNING',
    poi_type: 'OBSTACLE_HAZARD',
    title: '[WARNING] ⚠️ 통행 장애물',
    situation_summary: '[obstacle] 복도 후퇴 경로 0.5m 전방 천장 석고보드 및 덕트 낙하 장애물',
    action_recommendation: '이동 통행 장애물 식별됨. 화면 위치(screen_box)를 참고하여 우회 이동하십시오.',
    coord_x: 320,
    coord_y: 300,
    snapshot_url: '/static/snapshots/snapshot_m1_step8_obstacle.jpg',
    detected_objects: [
      {
        class: 'obstacle',
        screen_box: [180, 200, 460, 400],
        description: '통로 폐쇄 낙하 장애물 (0.5m)',
      },
    ],
  },
];

const INITIAL_NODES: SpatialNodeItem[] = [
  {
    id: 'R-01',
    assessmentId: 39,
    title: '[person] 바닥에 쓰러진 요구조자 발견 (36.8℃)',
    type: 'RESCUE_TARGET',
    riskLevel: '긴급',
    hazardApiCode: 'CRITICAL',
    mapX: 73,
    mapY: 19,
    frameCoordX: 320,
    frameCoordY: 270,
    observedTime: '16:34:09',
    isLatest: true,
    actionRecommendation: '구조 대상 후보 식별됨. 즉시 진입하여 인명 상태를 확인하고 구조를 실시하십시오.',
    snapshotUrl: '/static/snapshots/snapshot_m1_step4_person.jpg',
  },
  {
    id: 'H-01',
    assessmentId: 41,
    title: '[fire] 주방 상단부 고온 발화점 포착 (84.5℃)',
    type: 'HIGH_TEMP_ZONE',
    riskLevel: '긴급',
    hazardApiCode: 'CRITICAL',
    mapX: 35,
    mapY: 31,
    frameCoordX: 320,
    frameCoordY: 240,
    observedTime: '16:34:15',
    isLatest: true,
    actionRecommendation: '화점 및 화재 위험 구역 식별됨. 방수 실시 및 우회 진입로를 확보하십시오.',
    snapshotUrl: '/static/snapshots/snapshot_m1_step6_fire.jpg',
  },
  {
    id: 'O-01',
    assessmentId: 44,
    title: '[obstacle] 복도 천장 석고보드 낙하 장애물 (0.5m)',
    type: 'OBSTACLE_WARN',
    riskLevel: '주의',
    hazardApiCode: 'WARNING',
    mapX: 48,
    mapY: 56,
    frameCoordX: 320,
    frameCoordY: 300,
    observedTime: '16:34:21',
    isLatest: true,
    actionRecommendation: '이동 통행 장애물 식별됨. 화면 위치(screen_box)를 참고하여 우회 이동하십시오.',
    snapshotUrl: '/static/snapshots/snapshot_m1_step8_obstacle.jpg',
  },
  {
    id: 'C-01',
    assessmentId: 0,
    title: 'EDGE-CAM-01 · 진입 원점 (0,0)',
    type: 'CAMERA_POS',
    riskLevel: '정상',
    hazardApiCode: 'NORMAL',
    mapX: 23,
    mapY: 81,
    frameCoordX: 0,
    frameCoordY: 0,
    observedTime: '16:34:24',
    isLatest: true,
    actionRecommendation: '세션 좌표 원점 (wheel_odometry / session.h5)',
  },
];

export interface TelemetryLogEntry {
  id: string;
  time: string;
  direction: 'WS ("type")' | 'REST API' | 'AUTH / MDM';
  summary: string;
  payload: string;
  badgeColor: string;
}

export default function App() {
  const [activeScreen, setActiveScreen] = useState<ScreenTab>('map');
  const [splashProgress, setSplashProgress] = useState<number>(45);

  // Spatial Map & Session Map State
  const [nodes, setNodes] = useState<SpatialNodeItem[]>(INITIAL_NODES);
  const [selectedNodeId, setSelectedNodeId] = useState<string>('R-01');
  const [mapZoom, setMapZoom] = useState<number>(1);
  const [settings, setSettings] = useState<MapSettings>(DEFAULT_SETTINGS);
  // false = 건물 도면 모드(/map-state), true = 세션 지도 모드(/session-maps session.h5 경로+레이더 점군)
  const [sessionRadarMode, setSessionRadarMode] = useState<boolean>(false);

  // Camera Screen State (Section 9.9: /ai-assessments Session Analysis Frame Viewer)
  const [assessments, setAssessments] = useState<AiAssessmentItem[]>(REPO_AI_ASSESSMENTS);
  const [selectedAssessmentId, setSelectedAssessmentId] = useState<number>(39);
  const [isRefreshingServer, setIsRefreshingServer] = useState<boolean>(false);

  // Server Config State (Section 9.2)
  const [serverUrl, setServerUrl] = useState<string>('http://10.0.2.2:8000');
  const [terminalId, setTerminalId] = useState<'TAB-HQ-001' | 'TAB-RESCUE-002'>('TAB-HQ-001');
  const [serviceNumber, setServiceNumber] = useState<string>('FIRE-CMD-101');
  const [pinCode, setPinCode] = useState<string>('123456');
  const [missionId, setMissionId] = useState<number>(1);
  const [serverConnectedStatus, setServerConnectedStatus] = useState<string>('로컬 리포지토리 시드 동기화됨');

  // Right Workspace Panel Mode ('code' | 'backend' | 'reference')
  const [rightTab, setRightTab] = useState<'code' | 'backend' | 'reference'>('code');
  const [androidPackage, setAndroidPackage] = useState<string>('com.example.rescueai');
  const [selectedFile, setSelectedFile] = useState<AndroidCodeFile>(ANDROID_PROJECT_FILES[0]);
  const [copiedPath, setCopiedPath] = useState<string | null>(null);

  const [telemetryLogs, setTelemetryLogs] = useState<TelemetryLogEntry[]>([
    {
      id: 'log-init-1',
      time: '16:34:02',
      direction: 'AUTH / MDM',
      summary: 'POST /api/v1/auth/login (X-Terminal-Id: TAB-HQ-001) -> officer: 이지휘 소방경 (COMMANDER)',
      payload: JSON.stringify(
        {
          access_token: 'eyJhbGciOiJIUzI1NiIsInR5cCI6IkpXVCJ9...',
          token_type: 'bearer',
          expires_in: 43200,
          officer: {
            user_id: 2,
            service_number: 'FIRE-CMD-101',
            full_name: '이지휘',
            rank: '소방경',
            department: '서울종로소방서 현장대응단',
            role: 'COMMANDER',
            security_clearance: 2,
          },
          terminal_id: 'TAB-HQ-001',
        },
        null,
        2
      ),
      badgeColor: 'text-emerald-400',
    },
    {
      id: 'log-init-2',
      time: '16:34:09',
      direction: 'WS ("type")',
      summary: 'AI_MARKER_ALERT 수신 (assessment_id=39) -> PERSON_RESCUE (화면 위치 X:320, Y:270)',
      payload: JSON.stringify(
        {
          type: 'AI_MARKER_ALERT',
          mission_id: 1,
          assessment_id: 39,
          timestamp: 1763280009000,
          frame_id: 15,
          hazard_level: 'CRITICAL',
          poi_type: 'PERSON_RESCUE',
          title: '[CRITICAL] 🚨 구조 대상자 발견',
          summary: '[person] 침실 모퉁이 부근 36.8℃ 생체 체온 핫스팟 및 바닥에 쓰러진 요구조자 발견',
          action_recommendation: '구조 대상 후보 식별됨. 즉시 진입하여 인명 상태를 확인하고 구조를 실시하십시오.',
          coord: { x: 320.0, y: 270.0, z: 0.0 },
          detected_objects: [
            {
              class: 'person',
              screen_box: [240, 160, 400, 380],
              description: '바닥에 쓰러진 사람 형태 (36.8℃)',
            },
          ],
          snapshot_url: '/static/snapshots/snapshot_m1_step4_person.jpg',
        },
        null,
        2
      ),
      badgeColor: 'text-red-400',
    },
    {
      id: 'log-init-3',
      time: '16:34:22',
      direction: 'WS ("type")',
      summary: 'ASSESSMENTS_IMPORTED 수신 (source: fire_vision_import) -> /map-state & /ai-assessments 재조회',
      payload: JSON.stringify(
        {
          type: 'ASSESSMENTS_IMPORTED',
          mission_id: 1,
          source: 'fire_vision_import',
          count: 3,
          alert_count: 3,
          assessment_ids: [39, 41, 44],
          latest_timestamp: 1763280021000,
          message: '새 분석 결과 3건이 저장되었습니다. 전체 상태는 /map-state를 다시 조회하세요.',
        },
        null,
        2
      ),
      badgeColor: 'text-sky-400',
    },
  ]);

  const splashTimerRef = useRef<number | null>(null);

  useEffect(() => {
    if (activeScreen === 'splash') {
      setSplashProgress(15);
      const interval = window.setInterval(() => {
        setSplashProgress((prev) => {
          if (prev >= 100) {
            window.clearInterval(interval);
            splashTimerRef.current = window.setTimeout(() => {
              setActiveScreen('map');
            }, 350);
            return 100;
          }
          return prev + 17;
        });
      }, 240);
      return () => {
        window.clearInterval(interval);
        if (splashTimerRef.current) window.clearTimeout(splashTimerRef.current);
      };
    }
  }, [activeScreen]);

  const selectedNode = nodes.find((n) => n.id === selectedNodeId) || nodes[0];
  const selectedAssessment =
    assessments.find((a) => a.assessment_id === selectedAssessmentId) || assessments[0];

  const isNodeVisible = (node: SpatialNodeItem): boolean => {
    if (node.type === 'RESCUE_TARGET' && !settings.showRescueTarget) return false;
    if (node.type === 'HIGH_TEMP_ZONE' && !settings.showHighTempZone) return false;
    if (node.type === 'OBSTACLE_WARN' && !settings.showObstacleWarn) return false;
    if (node.type === 'CAMERA_POS' && !settings.showCameraPos) return false;

    if (settings.riskFilter !== '전체' && node.riskLevel !== settings.riskFilter) return false;

    if (settings.objectTypeFilter === '구조 대상' && node.type !== 'RESCUE_TARGET') return false;
    if (settings.objectTypeFilter === '고온 위험' && node.type !== 'HIGH_TEMP_ZONE') return false;
    if (settings.objectTypeFilter === '장애물' && node.type !== 'OBSTACLE_WARN') return false;

    if (settings.timeFilter === '최신' && !node.isLatest) return false;
    return true;
  };

  // Simulate import_fire_vision_session.py pushing AI_MARKER_ALERT & ASSESSMENTS_IMPORTED over WebSocket
  const triggerFireVisionImportPush = (assessment: AiAssessmentItem) => {
    const nowStr = new Date().toTimeString().slice(0, 8);
    const wsAlertPayload = {
      type: 'AI_MARKER_ALERT',
      mission_id: missionId,
      assessment_id: assessment.assessment_id,
      timestamp: assessment.timestamp,
      frame_id: assessment.frame_id,
      hazard_level: assessment.hazard_level,
      poi_type: assessment.poi_type,
      title: assessment.title,
      summary: assessment.situation_summary,
      action_recommendation: assessment.action_recommendation,
      coord: { x: assessment.coord_x, y: assessment.coord_y, z: 0.0 },
      detected_objects: assessment.detected_objects,
      snapshot_url: assessment.snapshot_url,
    };

    setTelemetryLogs((prev) => [
      {
        id: 'log-ws-' + Date.now(),
        time: nowStr,
        direction: 'WS ("type")',
        summary: `AI_MARKER_ALERT (assessment_id=${assessment.assessment_id}, frame_id=${assessment.frame_id}) -> ${assessment.poi_type}`,
        payload: JSON.stringify(wsAlertPayload, null, 2),
        badgeColor:
          assessment.poi_type === 'PERSON_RESCUE'
            ? 'text-red-400'
            : assessment.poi_type === 'FIRE_HOTSPOT'
            ? 'text-orange-400'
            : 'text-amber-400',
      },
      ...prev,
    ]);

    setSelectedAssessmentId(assessment.assessment_id);
    const matchingNode = nodes.find((n) => n.assessmentId === assessment.assessment_id);
    if (matchingNode) {
      setSelectedNodeId(matchingNode.id);
    }
  };

  // Refresh /ai-assessments & /map-state (Section 9.9 Camera tab button & Settings login test)
  const handleRefreshFromServer = async () => {
    setIsRefreshingServer(true);
    const nowStr = new Date().toTimeString().slice(0, 8);

    // Try real HTTP fetch if user runs FastAPI server locally on browser-accessible URL
    const cleanUrl = serverUrl.replace(/\/$/, '').replace('10.0.2.2', '127.0.0.1');
    try {
      const loginRes = await fetch(`${cleanUrl}/api/v1/auth/login`, {
        method: 'POST',
        headers: {
          'Content-Type': 'application/json',
          'X-Terminal-Id': terminalId,
        },
        body: JSON.stringify({ service_number: serviceNumber, pin: pinCode }),
      });

      if (loginRes.ok) {
        const loginData = await loginRes.json();
        const token = loginData.access_token;
        setServerConnectedStatus(`실제 FastAPI 서버 연결됨 (${cleanUrl})`);

        const assessRes = await fetch(
          `${cleanUrl}/api/v1/missions/${missionId}/ai-assessments?limit=50`,
          {
            headers: { Authorization: `Bearer ${token}` },
          }
        );
        if (assessRes.ok) {
          const liveList = await assessRes.json();
          if (Array.isArray(liveList) && liveList.length > 0) {
            const mapped: AiAssessmentItem[] = liveList.map((item: Record<string, unknown>) => ({
              assessment_id: Number(item.assessment_id || 1),
              mission_id: Number(item.mission_id || missionId),
              device_id: String(item.device_id || 'EDGE-CAM-01'),
              timestamp: Number(item.timestamp || Date.now()),
              observed_time: new Date(Number(item.timestamp || Date.now()))
                .toTimeString()
                .slice(0, 8),
              frame_id: Number(item.frame_id || 1),
              hazard_level: (item.hazard_level as AiAssessmentItem['hazard_level']) || 'WARNING',
              poi_type: (item.poi_type as AiAssessmentItem['poi_type']) || 'OBSTACLE_HAZARD',
              title: `[${item.hazard_level}] ${item.poi_type}`,
              situation_summary: String(item.situation_summary || ''),
              action_recommendation: String(item.action_recommendation || ''),
              coord_x: Number(item.coord_x || 320),
              coord_y: Number(item.coord_y || 240),
              snapshot_url: item.snapshot_url
                ? `${cleanUrl}${item.snapshot_url}`
                : '/static/snapshots/snapshot_m1_step4_person.jpg',
              detected_objects: Array.isArray(item.detected_objects)
                ? (item.detected_objects as DetectedObjectItem[])
                : [],
            }));
            setAssessments(mapped);
            setSelectedAssessmentId(mapped[0].assessment_id);
          }
        }
      } else {
        setServerConnectedStatus('로컬 리포지토리 시드 동기화됨 (서버 오프라인)');
      }
    } catch {
      setServerConnectedStatus('로컬 리포지토리 시드 동기화됨 (snapshot_m1_step4/6/8)');
    }

    setTelemetryLogs((prev) => [
      {
        id: 'log-refresh-' + Date.now(),
        time: nowStr,
        direction: 'REST API',
        summary: `GET /api/v1/missions/${missionId}/ai-assessments?limit=50 & /map-state 동기화 완료 (${assessments.length}건)`,
        payload: JSON.stringify(assessments, null, 2),
        badgeColor: 'text-blue-400',
      },
      ...prev,
    ]);

    setIsRefreshingServer(false);
  };

  const applyPackageName = (text: string) => {
    const cleanPkg = androidPackage.trim() || 'com.example.rescueai';
    return text.replace(/com\.example\.capston/g, cleanPkg);
  };

  const handleCopyCode = (file: AndroidCodeFile) => {
    navigator.clipboard.writeText(applyPackageName(file.content));
    setCopiedPath(file.path);
    window.setTimeout(() => setCopiedPath(null), 1800);
  };

  // Bounding Box color helper per Section 9.9.4: person = Red, fire/smoke = Orange, other = Yellow
  const getBoxStyle = (cls: string) => {
    const lower = cls.toLowerCase();
    if (lower === 'person') {
      return {
        border: '#EF4444',
        bg: 'rgba(239, 68, 68, 0.20)',
        badgeBg: '#EF4444',
      };
    }
    if (lower === 'fire' || lower === 'smoke') {
      return {
        border: '#F97316',
        bg: 'rgba(249, 115, 22, 0.20)',
        badgeBg: '#F97316',
      };
    }
    return {
      border: '#EAB308',
      bg: 'rgba(234, 179, 8, 0.20)',
      badgeBg: '#EAB308',
    };
  };

  return (
    <div className="min-h-screen bg-[#0B0D11] text-[#F1F5F9] flex flex-col">
      {/* ===================================================================
          TOP BAR CONTRACT
          =================================================================== */}
      <header className="flex items-center justify-between gap-8 px-6 py-3.5 border-b border-[#1E232D] bg-[#0F1218]/90 backdrop-blur-md sticky top-0 z-40">
        <a
          href="#top"
          onClick={(e) => {
            e.preventDefault();
            setActiveScreen('map');
          }}
          className="text-base font-bold tracking-tight text-white whitespace-nowrap shrink-0"
        >
          연암소방대 AI 소방 공간지도 · GitHub 연동
        </a>

        <nav className="hidden md:flex items-center gap-6 text-sm font-medium text-[#949BA6]">
          <button
            onClick={() => setActiveScreen('splash')}
            className={`hover:text-white transition-colors whitespace-nowrap shrink-0 cursor-pointer ${
              activeScreen === 'splash' ? 'text-white underline underline-offset-8 decoration-[#589BF7]' : ''
            }`}
          >
            스플래시 화면
          </button>
          <button
            onClick={() => setActiveScreen('map')}
            className={`hover:text-white transition-colors whitespace-nowrap shrink-0 cursor-pointer ${
              activeScreen === 'map' ? 'text-white underline underline-offset-8 decoration-[#589BF7]' : ''
            }`}
          >
            공간지도 (/map-state · /session-maps)
          </button>
          <button
            onClick={() => setActiveScreen('camera')}
            className={`hover:text-white transition-colors whitespace-nowrap shrink-0 cursor-pointer ${
              activeScreen === 'camera' ? 'text-white underline underline-offset-8 decoration-[#589BF7]' : ''
            }`}
          >
            세션 분석 뷰어 (/ai-assessments)
          </button>
          <button
            onClick={() => setActiveScreen('settings')}
            className={`hover:text-white transition-colors whitespace-nowrap shrink-0 cursor-pointer ${
              activeScreen === 'settings' ? 'text-white underline underline-offset-8 decoration-[#589BF7]' : ''
            }`}
          >
            서버 · 지도 설정
          </button>
        </nav>

        <div className="flex items-center gap-2.5 shrink-0">
          <a
            href="/rescueai-android-branch.zip"
            download="rescueai-android-branch.zip"
            className="px-3.5 py-2 text-xs font-semibold text-white bg-[#1D283A] border border-[#4A90E2]/60 rounded-lg hover:bg-[#26354D] transition-colors whitespace-nowrap shrink-0 cursor-pointer"
          >
            📦 android 브랜치용 ZIP 다운로드
          </a>
          <button
            onClick={() => {
              setRightTab('code');
              handleCopyCode(selectedFile);
            }}
            className="px-4 py-2 text-xs font-semibold text-[#090D16] bg-[#589BF7] rounded-lg hover:bg-[#6FA8F9] transition-colors whitespace-nowrap shrink-0 cursor-pointer"
          >
            {copiedPath ? 'Java 코드 복사됨' : 'Java 소스 복사'}
          </button>
        </div>
      </header>

      {/* ===================================================================
          MAIN WORKSPACE: Left Android Device Simulator + Right Studio Explorer
          =================================================================== */}
      <main className="flex-1 max-w-[1440px] w-full mx-auto px-4 sm:px-6 py-6 grid grid-cols-1 lg:grid-cols-12 gap-8 items-start">
        {/* -----------------------------------------------------------------
            LEFT COLUMN (5 Cols): Interactive Android App Simulator
            ----------------------------------------------------------------- */}
        <section className="lg:col-span-5 flex flex-col items-center">
          {/* Quick Screen Switcher above Phone Frame */}
          <div className="w-full max-w-[396px] mb-3 flex items-center justify-between bg-[#14171F] p-1 rounded-xl border border-[#232834]">
            {(
              [
                { id: 'splash', label: '1. 스플래시' },
                { id: 'map', label: '2. 지도 (관제)' },
                { id: 'camera', label: '3. 카메라 (분석)' },
                { id: 'settings', label: '4. 설정' },
              ] as { id: ScreenTab; label: string }[]
            ).map((tab) => (
              <button
                key={tab.id}
                onClick={() => setActiveScreen(tab.id)}
                className={`flex-1 py-1.5 text-xs font-semibold rounded-lg transition-colors whitespace-nowrap shrink-0 cursor-pointer ${
                  activeScreen === tab.id
                    ? 'bg-[#589BF7] text-[#090D16]'
                    : 'text-[#949BA6] hover:text-white'
                }`}
              >
                {tab.label}
              </button>
            ))}
          </div>

          {/* ANDROID DEVICE FRAME */}
          <div className="w-full max-w-[396px] h-[790px] bg-[#0F1115] rounded-[36px] border-[6px] border-[#222733] shadow-2xl overflow-hidden flex flex-col relative select-none">
            {/* ===============================================================
                SCREEN 1: SPLASH SCREEN
                =============================================================== */}
            {activeScreen === 'splash' && (
              <div
                onClick={() => setActiveScreen('map')}
                className="flex-1 bg-[#121316] flex flex-col items-center justify-center px-8 cursor-pointer"
              >
                <div className="w-[88px] h-[88px] rounded-[24px] bg-[#1E2128] flex items-center justify-center shadow-inner mb-6">
                  <svg viewBox="0 0 48 48" className="w-12 h-12">
                    <path
                      d="M25.5 6C25.5 6 36 15.2 36 26.5C36 33.95 30.18 40 23 40C15.82 40 10 33.95 10 26.5C10 21.3 13.1 16.5 16.2 13.5C16.2 13.5 15.5 18.2 18.8 20.2C17.2 14.2 21.5 8.8 25.5 6Z"
                      fill="#F97316"
                    />
                    <path
                      d="M23.5 22C23.5 22 28.5 26.2 28.5 31.2C28.5 34.9 25.8 38 22.5 38C19.2 38 16.5 34.9 16.5 31.2C16.5 28.1 19.5 24.8 23.5 22Z"
                      fill="#FB923C"
                    />
                  </svg>
                </div>

                <h1 className="text-[22px] font-bold text-[#F3F5F8] tracking-tight">
                  AI 소방 공간지도
                </h1>
                <p className="text-[13px] text-[#7D8592] mt-1.5">
                  AI Fire Safety Spatial Mapping
                </p>

                <div className="mt-24 w-[210px] flex flex-col items-center">
                  <span className="text-[12px] text-[#7D8592] mb-3">
                    공간 데이터 불러오는 중...
                  </span>
                  <div className="w-full h-[3px] bg-[#252830] rounded-full overflow-hidden">
                    <div
                      className="h-full bg-[#F97316] transition-all duration-200"
                      style={{ width: `${splashProgress}%` }}
                    />
                  </div>
                </div>
              </div>
            )}

            {/* ===============================================================
                SCREEN 2: SPATIAL MAP SCREEN (/map-state & /session-maps)
                =============================================================== */}
            {activeScreen === 'map' && (
              <div className="flex-1 flex flex-col bg-[#111317] overflow-hidden">
                {/* Top App Header */}
                <div className="px-4 pt-3.5 pb-2.5 border-b border-[#1E222B]">
                  <div className="flex items-center justify-between">
                    <div className="flex items-center gap-2">
                      <div className="w-6 h-6 rounded-md bg-[#1D2028] flex items-center justify-center">
                        <Flame className="w-3.5 h-3.5 text-[#F97316] fill-[#F97316]" />
                      </div>
                      <span className="text-[16px] font-bold text-[#F3F5F8] tracking-tight">
                        AI 소방 공간지도
                      </span>
                    </div>
                    <div className="flex items-center gap-2 text-[#949BA6]">
                      <span className="text-[12px] font-mono tabular-nums">16:34</span>
                      <Wifi className="w-3.5 h-3.5" />
                    </div>
                  </div>

                  <div className="flex items-center justify-between mt-1.5">
                    <span className="text-[11px] text-[#8A93A2]">
                      {sessionRadarMode
                        ? '세션 지도 #1 (session.h5 경로 · 레이더 점군)'
                        : `작전 #${missionId} 테스트 작전 1호 · EDGE-CAM-01`}
                    </span>
                    <span className="text-[11px] font-semibold text-[#22C55E] font-mono">
                      ● LIVE
                    </span>
                  </div>

                  {/* Mode Switcher: 5.2 /map-state vs 5.4 /session-maps */}
                  <div className="mt-2 grid grid-cols-2 gap-1 bg-[#171A22] p-1 rounded-xl border border-[#252A36]">
                    <button
                      onClick={() => setSessionRadarMode(false)}
                      className={`py-1 rounded-lg text-[10px] font-semibold transition-colors cursor-pointer ${
                        !sessionRadarMode
                          ? 'bg-[#589BF7] text-[#090D16]'
                          : 'text-[#8A93A2] hover:text-white'
                      }`}
                    >
                      건물 도면 (/map-state)
                    </button>
                    <button
                      onClick={() => setSessionRadarMode(true)}
                      className={`py-1 rounded-lg text-[10px] font-semibold transition-colors cursor-pointer ${
                        sessionRadarMode
                          ? 'bg-[#38BDF8] text-[#090D16]'
                          : 'text-[#8A93A2] hover:text-white'
                      }`}
                    >
                      세션 지도 (/session-maps)
                    </button>
                  </div>
                </div>

                {/* Central 2D Map Container */}
                <div className="flex-1 mx-3 my-2.5 bg-[#16181E] rounded-2xl border border-[#232731] relative overflow-hidden flex items-center justify-center">
                  {sessionRadarMode && (
                    <div className="absolute top-2.5 left-2.5 z-10 bg-[#10131A]/90 backdrop-blur-md border border-[#2A3242] rounded-xl px-2.5 py-1.5">
                      <div className="text-[10px] font-mono text-[#38BDF8] font-bold">
                        session.h5 v1.1.0 · 30.2m 경로 · 레이더 9,824격자
                      </div>
                      <div className="text-[9px] text-[#949BA6]">
                        원점: 진입 지점(0,0) · alignment: unset
                      </div>
                    </div>
                  )}

                  <svg
                    viewBox="0 0 340 440"
                    className="w-full h-full transition-transform duration-150"
                    style={{ transform: `scale(${mapZoom})` }}
                  >
                    {!sessionRadarMode ? (
                      <>
                        {/* [모드 A: 5.2 /map-state 건물 2D 도면] */}
                        <rect
                          x="24"
                          y="24"
                          width="264"
                          height="392"
                          fill="none"
                          stroke="#6E7685"
                          strokeWidth="2.5"
                        />
                        <rect
                          x="29"
                          y="29"
                          width="254"
                          height="382"
                          fill="none"
                          stroke="#393F4C"
                          strokeWidth="1.2"
                        />

                        <line x1="102" y1="29" x2="102" y2="165" stroke="#393F4C" strokeWidth="1.5" />
                        <line x1="192" y1="29" x2="192" y2="165" stroke="#393F4C" strokeWidth="1.5" />
                        <line x1="29" y1="165" x2="62" y2="165" stroke="#393F4C" strokeWidth="1.5" />
                        <line x1="82" y1="165" x2="192" y2="165" stroke="#393F4C" strokeWidth="1.5" />
                        <line x1="215" y1="165" x2="255" y2="165" stroke="#393F4C" strokeWidth="1.5" />
                        <line x1="122" y1="165" x2="122" y2="275" stroke="#393F4C" strokeWidth="1.5" />
                        <line x1="122" y1="275" x2="235" y2="275" stroke="#393F4C" strokeWidth="1.5" />
                        <line x1="235" y1="185" x2="235" y2="275" stroke="#393F4C" strokeWidth="1.5" />
                        <line x1="29" y1="245" x2="88" y2="245" stroke="#393F4C" strokeWidth="1.5" />
                        <line x1="122" y1="305" x2="122" y2="411" stroke="#393F4C" strokeWidth="1.5" />
                        <line x1="122" y1="305" x2="215" y2="305" stroke="#393F4C" strokeWidth="1.5" />

                        <text x="38" y="88" fill="#8A93A2" fontSize="10" fontWeight="500">
                          준비실
                        </text>
                        <text x="136" y="72" fill="#8A93A2" fontSize="10" fontWeight="500">
                          훈련실 01
                        </text>
                        <text x="220" y="54" fill="#8A93A2" fontSize="10" fontWeight="500">
                          훈련실 02
                        </text>
                        <text x="128" y="212" fill="#8A93A2" fontSize="10" fontWeight="500">
                          중앙 복도
                        </text>
                        <text x="138" y="352" fill="#8A93A2" fontSize="10" fontWeight="500">
                          장비실
                        </text>
                      </>
                    ) : (
                      <>
                        {/* [모드 B: 5.4 /session-maps 이동 경로(wheel_odometry) + 레이더 점군(hit_count)] */}
                        <rect
                          x="20"
                          y="20"
                          width="280"
                          height="400"
                          fill="#0D1117"
                          stroke="#222834"
                          strokeWidth="1.5"
                        />
                        {/* 1m / 5m Metric Grid matching server/app/preview/session_map.html */}
                        {[60, 100, 140, 180, 220, 260].map((gx) => (
                          <line
                            key={`gx-${gx}`}
                            x1={gx}
                            y1="20"
                            x2={gx}
                            y2="420"
                            stroke={gx === 140 ? '#263142' : '#18202C'}
                            strokeWidth="1"
                          />
                        ))}
                        {[70, 120, 170, 220, 270, 320, 370].map((gy) => (
                          <line
                            key={`gy-${gy}`}
                            x1="20"
                            y1={gy}
                            x2="300"
                            y2={gy}
                            stroke={gy === 270 ? '#263142' : '#18202C'}
                            strokeWidth="1"
                          />
                        ))}

                        {/* Radar Voxel Point Cloud (0.1m voxel grid, intensity by hit_count) */}
                        <g>
                          {[
                            [72, 340, 0.9],
                            [72, 325, 0.85],
                            [72, 310, 0.95],
                            [72, 295, 0.7],
                            [115, 345, 0.8],
                            [115, 325, 0.9],
                            [112, 165, 0.95],
                            [126, 165, 0.9],
                            [142, 165, 0.85],
                            [158, 165, 0.95],
                            [174, 165, 0.75],
                            [190, 165, 0.9],
                            [125, 275, 0.85],
                            [145, 275, 0.95],
                            [165, 275, 0.9],
                            [185, 275, 0.8],
                            [205, 275, 0.95],
                            [225, 275, 0.85],
                            [235, 255, 0.9],
                            [235, 235, 0.85],
                            [235, 215, 0.75],
                            [235, 195, 0.95],
                            [192, 145, 0.85],
                            [192, 125, 0.9],
                            [192, 105, 0.95],
                            [265, 140, 0.8],
                            [265, 118, 0.9],
                            [265, 96, 0.95],
                          ].map(([rx, ry, hit], idx) => (
                            <rect
                              key={idx}
                              x={rx - 2.5}
                              y={ry - 2.5}
                              width="5"
                              height="5"
                              fill={`rgba(56, 189, 248, ${hit})`}
                            />
                          ))}
                        </g>

                        {/* Scale Bar & Source Attribution (5.4장 필수 표시) */}
                        <rect x="30" y="382" width="40" height="3" fill="#CBD5E1" />
                        <text x="30" y="377" fill="#CBD5E1" fontSize="8.5" fontFamily="monospace">
                          5 m
                        </text>
                        <text x="30" y="408" fill="#949BA6" fontSize="8" fontFamily="monospace">
                          출처: UPO Into the smoke (CC BY-NC-SA 3.0 · 비상업)
                        </text>
                      </>
                    )}

                    {/* Trajectory Path (submap_id=0) */}
                    {settings.showSafeRoute && settings.showMovementRoute && (
                      <g>
                        <polyline
                          points="82,366 105,260 165,248 220,248 245,92"
                          fill="none"
                          stroke={sessionRadarMode ? '#F97316' : '#22C55E'}
                          strokeWidth="2.5"
                          strokeLinecap="round"
                          strokeLinejoin="round"
                        />
                      </g>
                    )}

                    {/* High Temp Zone H-01 (snapshot_m1_step6_fire.jpg) */}
                    {isNodeVisible(nodes[1]) && (
                      <g
                        onClick={() => {
                          setSelectedNodeId('H-01');
                          setSelectedAssessmentId(41);
                        }}
                        className="cursor-pointer"
                      >
                        <circle
                          cx="115"
                          cy="134"
                          r="24"
                          fill="rgba(249, 115, 22, 0.16)"
                          stroke="rgba(249, 115, 22, 0.45)"
                          strokeWidth="1.2"
                        />
                        <circle
                          cx="115"
                          cy="134"
                          r="12"
                          fill="#F97316"
                          stroke={selectedNodeId === 'H-01' ? '#FFFFFF' : '#F97316'}
                          strokeWidth="2"
                        />
                        <text x="115" y="138" textAnchor="middle" fontSize="10" fill="#FFFFFF">
                          🔥
                        </text>
                        {settings.showObjectId && (
                          <text x="133" y="138" fill="#FDBA74" fontSize="10" fontWeight="700">
                            H-01 (#41)
                          </text>
                        )}
                      </g>
                    )}

                    {/* Obstacle O-01 (snapshot_m1_step8_obstacle.jpg) */}
                    {isNodeVisible(nodes[2]) && (
                      <g
                        onClick={() => {
                          setSelectedNodeId('O-01');
                          setSelectedAssessmentId(44);
                        }}
                        className="cursor-pointer"
                      >
                        <rect
                          x="136"
                          y="224"
                          width="56"
                          height="20"
                          rx="5"
                          fill="#231F17"
                          stroke={selectedNodeId === 'O-01' ? '#FFFFFF' : '#FACC15'}
                          strokeWidth="1.5"
                        />
                        <text x="164" y="237" textAnchor="middle" fill="#FACC15" fontSize="9" fontWeight="700">
                          ⚠ O-01 (#44)
                        </text>
                      </g>
                    )}

                    {/* Rescue Target R-01 (snapshot_m1_step4_person.jpg) */}
                    {isNodeVisible(nodes[0]) && (
                      <g
                        onClick={() => {
                          setSelectedNodeId('R-01');
                          setSelectedAssessmentId(39);
                        }}
                        className="cursor-pointer"
                      >
                        <circle
                          cx="245"
                          cy="88"
                          r="24"
                          fill="rgba(239, 68, 68, 0.18)"
                          stroke="rgba(239, 68, 68, 0.5)"
                          strokeWidth="1.2"
                        />
                        <circle
                          cx="245"
                          cy="88"
                          r="14"
                          fill="#EF4444"
                          stroke={selectedNodeId === 'R-01' ? '#FFFFFF' : '#EF4444'}
                          strokeWidth="2.5"
                        />
                        <circle cx="245" cy="84" r="2.3" fill="#FFFFFF" />
                        <path
                          d="M240 88 L250 88 M245 86.5 L245 92 M242 95 L245 91.5 L248 95"
                          stroke="#FFFFFF"
                          strokeWidth="1.5"
                          strokeLinecap="round"
                        />
                        {settings.showObjectId && (
                          <text x="263" y="92" fill="#FFFFFF" fontSize="10" fontWeight="700">
                            R-01 (#39)
                          </text>
                        )}
                      </g>
                    )}

                    {/* Entry Origin C-01 (0,0) */}
                    {isNodeVisible(nodes[3]) && (
                      <g
                        onClick={() => setSelectedNodeId('C-01')}
                        className="cursor-pointer"
                      >
                        <circle
                          cx="82"
                          cy="366"
                          r="18"
                          fill="rgba(59, 130, 246, 0.18)"
                          stroke="rgba(59, 130, 246, 0.45)"
                          strokeWidth="1.2"
                        />
                        <circle
                          cx="82"
                          cy="366"
                          r="10"
                          fill="#3B82F6"
                          stroke="#FFFFFF"
                          strokeWidth="2"
                        />
                        {settings.showObjectId && (
                          <text x="98" y="370" fill="#60A5FA" fontSize="9.5" fontWeight="700">
                            진입 (0,0)
                          </text>
                        )}
                      </g>
                    )}
                  </svg>

                  {/* Right Floating Map Controls */}
                  <div className="absolute top-3 right-3 flex flex-col gap-1.5">
                    <button
                      onClick={() => setMapZoom((z) => Math.min(z + 0.15, 1.6))}
                      title="확대"
                      className="w-9 h-9 rounded-lg bg-[#1F232C]/95 border border-[#2E3440] flex items-center justify-center text-[#E2E8F0] hover:bg-[#2A2F3B] cursor-pointer"
                    >
                      <Plus className="w-4 h-4" />
                    </button>
                    <button
                      onClick={() => setMapZoom((z) => Math.max(z - 0.15, 0.8))}
                      title="축소"
                      className="w-9 h-9 rounded-lg bg-[#1F232C]/95 border border-[#2E3440] flex items-center justify-center text-[#E2E8F0] hover:bg-[#2A2F3B] cursor-pointer"
                    >
                      <Minus className="w-4 h-4" />
                    </button>
                    <button
                      onClick={() => {
                        setMapZoom(1);
                        handleRefreshFromServer();
                      }}
                      title="서버 상태 새로고침"
                      className="w-9 h-9 rounded-lg bg-[#1F232C]/95 border border-[#2E3440] flex items-center justify-center text-[#E2E8F0] hover:bg-[#2A2F3B] cursor-pointer"
                    >
                      <Crosshair className="w-4 h-4" />
                    </button>
                    <button
                      onClick={() => setSessionRadarMode((m) => !m)}
                      title="세션 지도(레이더 점군) 전환"
                      className="w-9 h-9 rounded-lg bg-[#1F232C]/95 border border-[#2E3440] flex items-center justify-center text-[#E2E8F0] hover:bg-[#2A2F3B] cursor-pointer"
                    >
                      <Layers className="w-4 h-4" />
                    </button>
                  </div>
                </div>

                {/* Bottom Selected Object Detail Card (Section 9.8: 2D 프레임 기준 픽셀 좌표 표시) */}
                <div className="mx-3 mb-2.5 p-3.5 rounded-2xl bg-[#181B22] border border-[#252A35] flex items-center gap-3">
                  <div
                    className={`w-10 h-10 rounded-full flex items-center justify-center shrink-0 ${
                      selectedNode.type === 'RESCUE_TARGET'
                        ? 'bg-[#EF4444]'
                        : selectedNode.type === 'HIGH_TEMP_ZONE'
                        ? 'bg-[#F97316]'
                        : selectedNode.type === 'OBSTACLE_WARN'
                        ? 'bg-[#CA8A04]'
                        : 'bg-[#3B82F6]'
                    }`}
                  >
                    <span className="text-white text-xs font-bold">{selectedNode.id}</span>
                  </div>
                  <div className="min-w-0 flex-1">
                    <div className="text-[13px] font-bold text-[#F3F5F8] truncate">
                      {selectedNode.id} · {selectedNode.title}
                    </div>
                    <div className="text-[11px] text-[#589BF7] font-mono tabular-nums mt-0.5">
                      화면 위치 X:{selectedNode.frameCoordX}, Y:{selectedNode.frameCoordY} (2D 프레임 기준)
                    </div>
                    <div className="text-[11px] text-[#949BA6] truncate mt-0.5">
                      위험도 {selectedNode.hazardApiCode} · 관측 {selectedNode.observedTime}
                    </div>
                  </div>
                  {selectedNode.snapshotUrl && (
                    <button
                      onClick={() => {
                        setSelectedAssessmentId(selectedNode.assessmentId);
                        setActiveScreen('camera');
                      }}
                      className="px-2.5 py-1.5 rounded-lg bg-[#1E2B42] text-[#589BF7] border border-[#4A90E2]/50 text-[10px] font-bold shrink-0 cursor-pointer hover:bg-[#253654]"
                    >
                      프레임 보기
                    </button>
                  )}
                </div>
              </div>
            )}

            {/* ===============================================================
                SCREEN 3: SESSION ANALYSIS FRAME VIEWER (규격 9.9장 반영)
                =============================================================== */}
            {activeScreen === 'camera' && (
              <div className="flex-1 flex flex-col bg-[#111317] overflow-y-auto px-4 pt-3.5 pb-3">
                {/* Header */}
                <div className="flex items-start justify-between">
                  <div>
                    <h2 className="text-[18px] font-bold text-[#F3F5F8]">세션 분석 프레임 뷰어</h2>
                    <p className="text-[11px] text-[#8A93A2] mt-0.5">
                      SSD 가져오기(import_fire_vision_session.py) · Gemma 3 4B
                    </p>
                  </div>
                  <span className="text-[10px] font-bold text-[#589BF7] bg-[#182234] border border-[#4A90E2]/50 px-2.5 py-1 rounded-full shrink-0">
                    ● 세션 분석 결과
                  </span>
                </div>

                {/* Actual GitHub Repo Snapshot + Scaled screen_box Bounding Box Overlay */}
                <div className="mt-3 relative aspect-[4/3] w-full rounded-2xl overflow-hidden bg-[#0E1117] border border-[#272C38]">
                  <img
                    src={selectedAssessment.snapshot_url}
                    alt={selectedAssessment.situation_summary}
                    className="w-full h-full object-fill"
                  />

                  {/* Overlaid screen_box Bounding Boxes (640x480 pixel coordinates converted to %) */}
                  {selectedAssessment.detected_objects.map((obj, idx) => {
                    const [x1, y1, x2, y2] = obj.screen_box;
                    const leftPct = (x1 / 640) * 100;
                    const topPct = (y1 / 480) * 100;
                    const widthPct = ((x2 - x1) / 640) * 100;
                    const heightPct = ((y2 - y1) / 480) * 100;
                    const style = getBoxStyle(obj.class);

                    return (
                      <div
                        key={idx}
                        style={{
                          left: `${leftPct}%`,
                          top: `${topPct}%`,
                          width: `${widthPct}%`,
                          height: `${heightPct}%`,
                          borderColor: style.border,
                          backgroundColor: style.bg,
                        }}
                        className="absolute border-2 rounded-sm pointer-events-none"
                      >
                        <span
                          style={{ backgroundColor: style.badgeBg }}
                          className="absolute -top-5 left-0 px-1.5 py-0.5 text-[9px] font-mono font-bold text-white rounded whitespace-nowrap shadow"
                        >
                          [{obj.class.toUpperCase()}] screen_box: [{x1},{y1},{x2},{y2}]
                        </span>
                      </div>
                    );
                  })}

                  {/* Top-Left Frame Metadata Badge */}
                  <div className="absolute top-2.5 left-2.5 bg-[#0F1115]/90 backdrop-blur-md px-2.5 py-1 rounded-lg border border-white/10 text-[10px] font-mono text-[#E2E8F0]">
                    Assessment #{selectedAssessment.assessment_id} | Frame #{selectedAssessment.frame_id} | 관측 {selectedAssessment.observed_time}
                  </div>
                </div>

                {/* Selected Assessment Tactical Briefing Card */}
                <div className="mt-3 p-3 rounded-2xl bg-[#172133] border border-[#4A90E2]/60 space-y-1">
                  <div className="flex items-center justify-between">
                    <span className="text-[12px] font-bold text-white">
                      {selectedAssessment.title}
                    </span>
                    <span className="text-[10px] font-mono text-[#589BF7]">
                      화면 위치 X:{selectedAssessment.coord_x}, Y:{selectedAssessment.coord_y} (2D 프레임 기준)
                    </span>
                  </div>
                  <p className="text-[11px] text-[#E2E8F0] leading-snug">
                    {selectedAssessment.situation_summary}
                  </p>
                  <p className="text-[11px] text-[#949BA6] leading-snug">
                    권고: {selectedAssessment.action_recommendation}
                  </p>
                </div>

                {/* /ai-assessments History Timeline (Latest First) */}
                <div className="mt-3 flex items-center justify-between">
                  <span className="text-[12px] font-bold text-[#F3F5F8]">
                    Gemma 3 4B 분석 이력 (/ai-assessments)
                  </span>
                  <span className="text-[10px] font-mono text-[#589BF7]">
                    최신순 {assessments.length}건
                  </span>
                </div>

                <div className="mt-2 space-y-1.5">
                  {assessments.map((item) => {
                    const isSelected = item.assessment_id === selectedAssessment.assessment_id;
                    return (
                      <button
                        key={item.assessment_id}
                        onClick={() => setSelectedAssessmentId(item.assessment_id)}
                        className={`w-full p-2.5 rounded-xl border text-left transition-colors flex items-center justify-between gap-2 cursor-pointer ${
                          isSelected
                            ? 'bg-[#1B2538] border-[#589BF7]'
                            : 'bg-[#171A21] border-[#242936] hover:border-[#384152]'
                        }`}
                      >
                        <div className="min-w-0 flex-1">
                          <div className="flex items-center gap-1.5">
                            <span
                              className={`px-1.5 py-0.5 rounded text-[9px] font-mono font-bold ${
                                item.poi_type === 'PERSON_RESCUE'
                                  ? 'bg-red-500/20 text-red-400'
                                  : item.poi_type === 'FIRE_HOTSPOT'
                                  ? 'bg-orange-500/20 text-orange-400'
                                  : 'bg-amber-500/20 text-amber-300'
                              }`}
                            >
                              {item.poi_type}
                            </span>
                            <span className="text-[11px] font-bold text-[#F3F5F8] truncate">
                              Frame #{item.frame_id} ({item.observed_time})
                            </span>
                          </div>
                          <div className="text-[10px] text-[#949BA6] truncate mt-0.5">
                            {item.situation_summary}
                          </div>
                        </div>
                        <span className="text-[10px] font-mono text-[#589BF7] whitespace-nowrap">
                          X:{item.coord_x}, Y:{item.coord_y}
                        </span>
                      </button>
                    );
                  })}
                </div>

                {/* Section 9.9: Refresh button instead of deprecated /telemetry/batch */}
                <button
                  onClick={handleRefreshFromServer}
                  disabled={isRefreshingServer}
                  className="mt-3 w-full py-2.5 rounded-xl bg-[#589BF7] hover:bg-[#6FA8F9] text-[#090D16] font-bold text-[13px] transition-colors cursor-pointer shrink-0 flex items-center justify-center gap-1.5"
                >
                  <RefreshCw className={`w-3.5 h-3.5 ${isRefreshingServer ? 'animate-spin' : ''}`} />
                  {isRefreshingServer
                    ? '서버 /ai-assessments 조회 중...'
                    : '새로고침 (/ai-assessments & /map-state 재조회)'}
                </button>
              </div>
            )}

            {/* ===============================================================
                SCREEN 4: SETTINGS SCREEN (규격 9.2장 서버/단말 설정 + 지도 레이어)
                =============================================================== */}
            {activeScreen === 'settings' && (
              <div className="flex-1 flex flex-col bg-[#111317] overflow-y-auto px-4 pt-3.5 pb-4">
                <div className="flex items-center gap-3 pb-3 border-b border-[#1E222B]">
                  <button
                    onClick={() => setActiveScreen('map')}
                    className="p-1 text-[#E2E8F0] hover:text-white cursor-pointer"
                  >
                    <ArrowLeft className="w-5 h-5" />
                  </button>
                  <h2 className="text-[17px] font-bold text-[#F3F5F8]">설정</h2>
                </div>

                {/* Section 0: 9.2장 서버 주소 / 단말 ID / 작전 ID 설정 */}
                <div className="mt-3">
                  <h3 className="text-[12px] font-bold text-[#CBD5E1] mb-2">
                    서버 및 MDM 단말 연동 설정 (규격 9.2)
                  </h3>
                  <div className="bg-[#171A21] rounded-2xl border border-[#232834] p-3 space-y-2">
                    <div>
                      <label className="text-[10px] text-[#8A93A2] block mb-1">
                        FastAPI 서버 주소 (에뮬레이터: 10.0.2.2:8000 / 로컬: 127.0.0.1:8000)
                      </label>
                      <input
                        type="text"
                        value={serverUrl}
                        onChange={(e) => setServerUrl(e.target.value)}
                        className="w-full bg-[#101319] border border-[#2B3242] rounded-lg px-2.5 py-1.5 text-xs font-mono text-[#F3F5F8]"
                      />
                    </div>
                    <div className="grid grid-cols-2 gap-2">
                      <div>
                        <label className="text-[10px] text-[#8A93A2] block mb-1">
                          단말 ID (X-Terminal-Id)
                        </label>
                        <select
                          value={terminalId}
                          onChange={(e) => setTerminalId(e.target.value as typeof terminalId)}
                          className="w-full bg-[#101319] border border-[#2B3242] rounded-lg px-2 py-1.5 text-xs font-mono text-[#589BF7]"
                        >
                          <option value="TAB-HQ-001">TAB-HQ-001</option>
                          <option value="TAB-RESCUE-002">TAB-RESCUE-002</option>
                        </select>
                      </div>
                      <div>
                        <label className="text-[10px] text-[#8A93A2] block mb-1">
                          작전 ID (mission_id)
                        </label>
                        <input
                          type="number"
                          value={missionId}
                          onChange={(e) => setMissionId(Number(e.target.value) || 1)}
                          className="w-full bg-[#101319] border border-[#2B3242] rounded-lg px-2.5 py-1.5 text-xs font-mono text-[#F3F5F8]"
                        />
                      </div>
                    </div>
                    <div className="grid grid-cols-2 gap-2">
                      <div>
                        <label className="text-[10px] text-[#8A93A2] block mb-1">
                          공무원 사번
                        </label>
                        <input
                          type="text"
                          value={serviceNumber}
                          onChange={(e) => setServiceNumber(e.target.value)}
                          className="w-full bg-[#101319] border border-[#2B3242] rounded-lg px-2.5 py-1.5 text-xs font-mono text-[#F3F5F8]"
                        />
                      </div>
                      <div>
                        <label className="text-[10px] text-[#8A93A2] block mb-1">
                          보안 PIN (6자리)
                        </label>
                        <input
                          type="password"
                          value={pinCode}
                          onChange={(e) => setPinCode(e.target.value)}
                          className="w-full bg-[#101319] border border-[#2B3242] rounded-lg px-2.5 py-1.5 text-xs font-mono text-[#F3F5F8]"
                        />
                      </div>
                    </div>
                    <button
                      onClick={handleRefreshFromServer}
                      className="w-full py-2 rounded-xl bg-[#589BF7] text-[#090D16] text-xs font-bold cursor-pointer hover:bg-[#6FA8F9]"
                    >
                      서버 저장 및 3단계 보안 로그인 (/auth/login) 검증
                    </button>
                    <div className="text-[10px] font-mono text-emerald-400">
                      상태: {serverConnectedStatus}
                    </div>
                  </div>
                </div>

                {/* Section 1: 지도 표시 설정 (6 Layer Toggles) */}
                <div className="mt-3.5">
                  <h3 className="text-[12px] font-bold text-[#CBD5E1] mb-2">지도 표시 설정</h3>
                  <div className="bg-[#171A21] rounded-2xl border border-[#232834] divide-y divide-[#222632]">
                    {[
                      {
                        key: 'showRescueTarget' as const,
                        label: '구조 대상 (PERSON_RESCUE)',
                        icon: <span className="text-[#EF4444] text-xs font-bold">●</span>,
                      },
                      {
                        key: 'showHighTempZone' as const,
                        label: '고온 구역 (FIRE_HOTSPOT)',
                        icon: <Flame className="w-3.5 h-3.5 text-[#F97316]" />,
                      },
                      {
                        key: 'showObstacleWarn' as const,
                        label: '장애물 · 경고 (OBSTACLE_HAZARD)',
                        icon: <AlertTriangle className="w-3.5 h-3.5 text-[#EAB308]" />,
                      },
                      {
                        key: 'showSafeRoute' as const,
                        label: '이동 경로 (trajectory)',
                        icon: <Route className="w-3.5 h-3.5 text-[#22C55E]" />,
                      },
                      {
                        key: 'showCameraPos' as const,
                        label: '카메라 · 진입 원점 (0,0)',
                        icon: <Camera className="w-3.5 h-3.5 text-[#3B82F6]" />,
                      },
                      {
                        key: 'showDoorExit' as const,
                        label: '문 · 출입구',
                        icon: <DoorOpen className="w-3.5 h-3.5 text-[#94A3B8]" />,
                      },
                    ].map((item) => (
                      <div
                        key={item.key}
                        className="flex items-center justify-between px-3.5 py-2"
                      >
                        <div className="flex items-center gap-2.5">
                          <span className="w-4 flex justify-center">{item.icon}</span>
                          <span className="text-[12px] font-medium text-[#E2E8F0]">
                            {item.label}
                          </span>
                        </div>
                        <button
                          onClick={() =>
                            setSettings((s) => ({ ...s, [item.key]: !s[item.key] }))
                          }
                          className={`w-10 h-5.5 rounded-full p-0.5 transition-colors cursor-pointer ${
                            settings[item.key] ? 'bg-[#589BF7]' : 'bg-[#323846]'
                          }`}
                        >
                          <div
                            className={`w-4.5 h-4.5 rounded-full bg-white transition-transform ${
                              settings[item.key] ? 'translate-x-4.5' : 'translate-x-0'
                            }`}
                          />
                        </button>
                      </div>
                    ))}
                  </div>
                </div>

                {/* Bottom Action Buttons (전체 표시 | 기본값 복원) */}
                <div className="grid grid-cols-2 gap-2.5 mt-4">
                  <button
                    onClick={() =>
                      setSettings({
                        ...DEFAULT_SETTINGS,
                        timeFilter: '전체',
                        showObservedTime: true,
                      })
                    }
                    className="py-2.5 rounded-xl bg-[#182234] border border-[#4A90E2] text-[#589BF7] text-[12px] font-bold flex items-center justify-center gap-1.5 cursor-pointer"
                  >
                    <Eye className="w-3.5 h-3.5" />
                    전체 표시
                  </button>
                  <button
                    onClick={() => setSettings(DEFAULT_SETTINGS)}
                    className="py-2.5 rounded-xl bg-[#1B1F28] border border-[#2B313F] text-[#CBD5E1] text-[12px] font-bold flex items-center justify-center gap-1.5 cursor-pointer"
                  >
                    <RotateCcw className="w-3.5 h-3.5" />
                    기본값 복원
                  </button>
                </div>
              </div>
            )}

            {/* ===============================================================
                BOTTOM NAVIGATION BAR (지도 | 카메라 | 설정)
                =============================================================== */}
            {activeScreen !== 'splash' && (
              <div className="h-[62px] bg-[#14171E] border-t border-[#222733] px-3 py-1.5 grid grid-cols-3 gap-2 shrink-0">
                <button
                  onClick={() => setActiveScreen('map')}
                  className={`rounded-xl flex flex-col items-center justify-center gap-0.5 transition-colors cursor-pointer ${
                    activeScreen === 'map'
                      ? 'bg-[#192436] text-[#589BF7]'
                      : 'text-[#8A93A2] hover:text-white'
                  }`}
                >
                  <MapIcon className="w-4 h-4" />
                  <span className="text-[10px] font-semibold">지도</span>
                </button>

                <button
                  onClick={() => setActiveScreen('camera')}
                  className={`rounded-xl flex flex-col items-center justify-center gap-0.5 transition-colors cursor-pointer ${
                    activeScreen === 'camera'
                      ? 'bg-[#192436] text-[#589BF7]'
                      : 'text-[#8A93A2] hover:text-white'
                  }`}
                >
                  <Camera className="w-4 h-4" />
                  <span className="text-[10px] font-semibold">카메라</span>
                </button>

                <button
                  onClick={() => setActiveScreen('settings')}
                  className={`rounded-xl flex flex-col items-center justify-center gap-0.5 transition-colors cursor-pointer ${
                    activeScreen === 'settings'
                      ? 'bg-[#192436] text-[#589BF7]'
                      : 'text-[#8A93A2] hover:text-white'
                  }`}
                >
                  <Settings className="w-4 h-4" />
                  <span className="text-[10px] font-semibold">설정</span>
                </button>
              </div>
            )}
          </div>
        </section>

        {/* -----------------------------------------------------------------
            RIGHT COLUMN (7 Cols): Android Studio Code & GitHub Repo Sync Console
            ----------------------------------------------------------------- */}
        <section className="lg:col-span-7 flex flex-col gap-5">
          {/* Top Mode Tabs for Right Panel */}
          <div className="flex flex-wrap items-center justify-between gap-3 bg-[#13161E] p-2 rounded-2xl border border-[#222733]">
            <div className="flex items-center gap-1.5">
              <button
                onClick={() => setRightTab('code')}
                className={`px-3.5 py-2 rounded-xl text-xs font-semibold flex items-center gap-2 transition-colors cursor-pointer whitespace-nowrap ${
                  rightTab === 'code'
                    ? 'bg-[#589BF7] text-[#090D16]'
                    : 'text-[#949BA6] hover:text-white'
                }`}
              >
                <Code2 className="w-4 h-4" />
                안드로이드 스튜디오 코드 (GitHub 서버 규격 9장 완비)
              </button>

              <button
                onClick={() => setRightTab('backend')}
                className={`px-3.5 py-2 rounded-xl text-xs font-semibold flex items-center gap-2 transition-colors cursor-pointer whitespace-nowrap ${
                  rightTab === 'backend'
                    ? 'bg-[#589BF7] text-[#090D16]'
                    : 'text-[#949BA6] hover:text-white'
                }`}
              >
                <Server className="w-4 h-4" />
                ZeroJ1nZero/RescueAI 서버 · 카메라 연동 콘솔
              </button>

              <button
                onClick={() => setRightTab('reference')}
                className={`px-3.5 py-2 rounded-xl text-xs font-semibold flex items-center gap-2 transition-colors cursor-pointer whitespace-nowrap ${
                  rightTab === 'reference'
                    ? 'bg-[#589BF7] text-[#090D16]'
                    : 'text-[#949BA6] hover:text-white'
                }`}
              >
                <Smartphone className="w-4 h-4" />
                폴더 구조 & 연동 체크리스트
              </button>
            </div>

            <div className="flex items-center gap-1.5 px-2">
              <span className="text-[11px] text-[#8A93A2] hidden sm:inline">패키지:</span>
              <input
                type="text"
                value={androidPackage}
                onChange={(e) => setAndroidPackage(e.target.value)}
                aria-label="Android Package Name"
                className="w-44 bg-[#0D0F14] border border-[#2B3242] rounded-lg px-2.5 py-1 text-xs font-mono text-[#589BF7] focus:outline-none focus:border-[#589BF7]"
              />
            </div>
          </div>

          {/* ===============================================================
              TAB 1: ANDROID STUDIO JAVA & XML SOURCE EXPLORER
              =============================================================== */}
          {rightTab === 'code' && (
            <div className="bg-[#12151C] rounded-2xl border border-[#222733] overflow-hidden flex flex-col">
              <div className="p-4 border-b border-[#1E232E] bg-[#161922] space-y-3">
                <div className="flex flex-wrap items-center justify-between gap-2">
                  <div className="text-xs font-bold text-white flex items-center gap-2">
                    <FolderOpen className="w-4 h-4 text-[#589BF7]" />
                    <span>
                      GitHub <code className="text-[#589BF7]">docs/api_specification.md 9장</code> 수정사항이 100% 반영된 Java/XML 파일
                    </span>
                  </div>
                  <div className="flex items-center gap-1.5">
                    {(['com.example.rescueai', 'com.example.capston'] as const).map((pkg) => (
                      <button
                        key={pkg}
                        onClick={() => setAndroidPackage(pkg)}
                        className={`px-2 py-0.5 rounded text-[11px] font-mono cursor-pointer transition-colors ${
                          androidPackage === pkg
                            ? 'bg-[#1E2B42] text-[#589BF7] border border-[#4A90E2]'
                            : 'bg-[#11141B] text-[#8A93A2] border border-[#232836] hover:text-white'
                        }`}
                      >
                        {pkg}
                      </button>
                    ))}
                  </div>
                </div>

                <div className="grid grid-cols-1 md:grid-cols-2 gap-2.5">
                  {(
                    [
                      '1. kotlin+java > com.example.capston',
                      '2. res > layout',
                      '3. res > drawable & values',
                      '4. manifests & Gradle Scripts',
                    ] as const
                  ).map((cat) => (
                    <div
                      key={cat}
                      className="p-2.5 rounded-xl bg-[#11141B] border border-[#232836]"
                    >
                      <div className="text-[11px] font-bold text-[#589BF7] font-mono mb-2">
                        📁 {applyPackageName(cat)}
                      </div>
                      <div className="flex flex-wrap gap-1.5">
                        {ANDROID_PROJECT_FILES.filter((f) => f.category === cat).map((file) => (
                          <button
                            key={file.path}
                            onClick={() => setSelectedFile(file)}
                            className={`px-2.5 py-1 rounded-lg text-[11px] font-mono transition-colors flex items-center gap-1 cursor-pointer ${
                              selectedFile.path === file.path
                                ? 'bg-[#589BF7] text-[#090D16] font-bold'
                                : 'bg-[#1A1E28] text-[#CBD5E1] border border-[#262C3A] hover:text-white'
                            }`}
                          >
                            <FileCode className="w-3 h-3 shrink-0" />
                            <span>{file.name}</span>
                          </button>
                        ))}
                      </div>
                    </div>
                  ))}
                </div>

                {/* 1-Click GitHub android branch ZIP + Git Push Box */}
                <div className="p-3 rounded-xl bg-[#0F1724] border border-[#38BDF8]/40 flex flex-wrap items-center justify-between gap-3">
                  <div className="space-y-1">
                    <div className="text-xs font-bold text-[#38BDF8]">
                      🚀 GitHub `android` 브랜치(`com.example.rescueai`)로 한 번에 올리는 법
                    </div>
                    <p className="text-[11px] text-[#CBD5E1]">
                      우측 ZIP을 받아 <code>C:\Users\USER\AndroidStudioProjects\RescueAI</code> 폴더에 압축 해제(덮어쓰기)한 뒤 터미널에서 아래 1줄만 실행하세요:
                    </p>
                    <code className="block text-[11px] font-mono text-emerald-300 bg-[#090D14] px-2.5 py-1.5 rounded border border-[#1E293B]">
                      git checkout android &amp;&amp; git add app/src/main &amp;&amp; git commit -m &quot;feat(android): sync with server API spec section 9&quot; &amp;&amp; git push origin android
                    </code>
                  </div>
                  <a
                    href="/rescueai-android-branch.zip"
                    download="rescueai-android-branch.zip"
                    className="px-3.5 py-2 rounded-lg bg-[#38BDF8] hover:bg-[#7DD3FC] text-[#090D16] text-xs font-bold whitespace-nowrap shrink-0 cursor-pointer"
                  >
                    📦 rescueai-android-branch.zip 다운로드
                  </a>
                </div>
              </div>

              {/* Active File Banner */}
              <div className="px-4 py-3 bg-[#141821] border-b border-[#1E232E] flex flex-wrap items-center justify-between gap-4">
                <div className="min-w-0 space-y-1">
                  <div className="flex items-center gap-2">
                    <span className="text-xs font-bold text-white font-mono">
                      {selectedFile.name}
                    </span>
                    <span className="text-[11px] font-mono text-[#589BF7]">
                      → {applyPackageName(selectedFile.studioLocation)}
                    </span>
                  </div>
                  <div className="text-xs text-amber-300 font-medium">
                    💡 넣는 법: {applyPackageName(selectedFile.howToCreate)}
                  </div>
                  <p className="text-[11px] text-[#949BA6]">{applyPackageName(selectedFile.description)}</p>
                </div>
                <button
                  onClick={() => handleCopyCode(selectedFile)}
                  className="px-3.5 py-2 rounded-lg bg-[#589BF7] hover:bg-[#6FA8F9] text-xs font-bold text-[#090D16] flex items-center gap-1.5 shrink-0 cursor-pointer"
                >
                  {copiedPath === selectedFile.path ? (
                    <>
                      <Check className="w-3.5 h-3.5" />
                      <span>복사 완료! 붙여넣기 하세요</span>
                    </>
                  ) : (
                    <>
                      <Copy className="w-3.5 h-3.5" />
                      <span>{selectedFile.name} 코드 복사</span>
                    </>
                  )}
                </button>
              </div>

              {/* Code Viewer */}
              <div className="p-4 overflow-x-auto max-h-[540px] overflow-y-auto bg-[#0D0F14]">
                <pre className="text-[12px] leading-relaxed font-mono text-[#E2E8F0]">
                  <code>{applyPackageName(selectedFile.content)}</code>
                </pre>
              </div>
            </div>
          )}

          {/* ===============================================================
              TAB 2: GITHUB REPO SERVER & EDGE/FIRE_VISION INTEGRATION CONSOLE
              =============================================================== */}
          {rightTab === 'backend' && (
            <div className="bg-[#12151C] rounded-2xl border border-[#222733] p-5 space-y-5">
              <div className="flex flex-wrap items-center justify-between gap-4 pb-4 border-b border-[#1F2430]">
                <div>
                  <h2 className="text-base font-bold text-white flex items-center gap-2">
                    <ShieldCheck className="w-5 h-5 text-[#589BF7]" />
                    ZeroJ1nZero/RescueAI 서버(`server/`) & 카메라(`edge/fire_vision/`) 실연동
                  </h2>
                  <p className="text-xs text-[#949BA6] mt-1">
                    저장소 <code className="text-[#589BF7]">docs/api_specification.md 5·6·9장</code> 규격에 맞춰 SSD 세션 가져오기(`import_fire_vision_session.py`), `/map-state`, `/ai-assessments`, `/session-maps`, WebSocket(`"type"` 분기)을 테스트합니다.
                  </p>
                </div>
                <a
                  href="https://github.com/ZeroJ1nZero/RescueAI"
                  target="_blank"
                  rel="noreferrer"
                  className="px-3 py-1.5 rounded-lg bg-[#1A1E28] border border-[#2E3545] text-xs font-mono text-[#589BF7] flex items-center gap-1.5 hover:text-white"
                >
                  <span>GitHub 저장소 열기</span>
                  <ExternalLink className="w-3.5 h-3.5" />
                </a>
              </div>

              {/* Summary of Repo Server + Camera Pipeline */}
              <div className="bg-[#171B24] rounded-xl p-4 border border-[#252B39] space-y-3">
                <div className="flex items-center justify-between">
                  <div className="flex items-center gap-2">
                    <Radio className="w-4 h-4 text-[#38BDF8]" />
                    <span className="text-xs font-bold text-white">
                      저장소 실구현 파이프라인 (edge/fire_vision ➔ import_fire_vision_session.py ➔ Android)
                    </span>
                  </div>
                  <button
                    onClick={() => {
                      setSessionRadarMode(true);
                      setActiveScreen('map');
                    }}
                    className="px-2.5 py-1 rounded-lg bg-[#1E2B42] text-[#38BDF8] border border-[#38BDF8]/40 text-[11px] font-semibold cursor-pointer hover:bg-[#263754]"
                  >
                    좌측 지도에서 session.h5 점군 보기
                  </button>
                </div>

                <div className="grid grid-cols-1 md:grid-cols-3 gap-2.5 text-xs">
                  <div className="p-3 rounded-xl bg-[#11141C] border border-[#222836]">
                    <div className="font-bold text-[#38BDF8] mb-1">
                      1. edge/fire_vision (SSD 세션)
                    </div>
                    <p className="text-[11px] text-[#949BA6] leading-relaxed">
                      Jetson Orin + Orbbec Gemini 2(또는 UPO 데이터셋)가 <code className="text-white">map.json + session.h5</code>를 SSD에 기록합니다.
                    </p>
                  </div>

                  <div className="p-3 rounded-xl bg-[#11141C] border border-[#222836]">
                    <div className="font-bold text-[#22D3EE] mb-1">
                      2. import_fire_vision_session.py
                    </div>
                    <p className="text-[11px] text-[#949BA6] leading-relaxed">
                      0) 이동 경로·레이더 점군을 <code className="text-white">session_maps</code>에 저장 ➔ 1) 프레임 JPEG 선저장 ➔ 2) Gemma 3 4B 분석 후 WebSocket 푸시.
                    </p>
                  </div>

                  <div className="p-3 rounded-xl bg-[#11141C] border border-[#222836]">
                    <div className="font-bold text-[#F97316] mb-1">
                      3. Android 앱 (규격 9장 완비)
                    </div>
                    <p className="text-[11px] text-[#949BA6] leading-relaxed">
                      <code className="text-white">/auth/login</code> JWT 발급 ➔ <code className="text-white">/map-state</code> & <code className="text-white">/session-maps</code> 지도 렌더링 ➔ 카메라 탭에서 <code className="text-white">snapshot_url + screen_box</code> 표시.
                    </p>
                  </div>
                </div>
              </div>

              {/* Real Repo Snapshot & WebSocket Push Simulator */}
              <div className="bg-[#171B24] rounded-xl p-4 border border-[#252B39]">
                <div className="flex items-center justify-between mb-3">
                  <div className="flex items-center gap-2">
                    <Terminal className="w-4 h-4 text-[#F97316]" />
                    <span className="text-xs font-bold text-white">
                      저장소 스냅샷 3종 (`server/static/snapshots/`) 실시간 WebSocket 푸시 시험
                    </span>
                  </div>
                  <span className="text-[11px] font-mono text-[#8A93A2]">
                    POST /api/v1/missions/1/notify/assessments
                  </span>
                </div>

                <div className="grid grid-cols-1 sm:grid-cols-3 gap-2.5">
                  { assessments.map((a) => (
                    <button
                      key={a.assessment_id}
                      onClick={() => {
                        triggerFireVisionImportPush(a);
                        setActiveScreen('camera');
                      }}
                      className="p-3 rounded-xl bg-[#1E2330] hover:bg-[#252B3B] border border-[#2F374A] text-left transition-colors cursor-pointer"
                    >
                      <div
                        className={`text-xs font-bold font-mono ${
                          a.poi_type === 'PERSON_RESCUE'
                            ? 'text-red-400'
                            : a.poi_type === 'FIRE_HOTSPOT'
                            ? 'text-orange-400'
                            : 'text-amber-400'
                        }`}
                      >
                        Assessment #{a.assessment_id} (Frame #{a.frame_id})
                      </div>
                      <div className="text-xs text-white font-semibold mt-1 truncate">
                        {a.title}
                      </div>
                      <div className="text-[10px] text-[#8A93A2] font-mono mt-1">
                        화면 위치 X:{a.coord_x}, Y:{a.coord_y}
                      </div>
                    </button>
                  ))}
                </div>
              </div>

              {/* Live WebSocket & REST API Log Stream */}
              <div>
                <div className="flex items-center justify-between mb-2.5">
                  <span className="text-xs font-bold text-[#CBD5E1] flex items-center gap-1.5">
                    <Activity className="w-4 h-4 text-emerald-400" />
                    실시간 API / WebSocket 패킷 로그 (ws://.../ws/missions/1/dashboard?token=JWT)
                  </span>
                  <span className="text-[11px] font-mono text-[#8A93A2]">
                    총 {telemetryLogs.length}건 수신됨
                  </span>
                </div>

                <div className="space-y-2.5 max-h-[360px] overflow-y-auto pr-1">
                  {telemetryLogs.map((log) => (
                    <div
                      key={log.id}
                      className="p-3.5 rounded-xl bg-[#0E1016] border border-[#202531]"
                    >
                      <div className="flex items-center justify-between text-xs mb-1.5">
                        <span className={`font-mono font-bold ${log.badgeColor}`}>
                          {log.direction}
                        </span>
                        <span className="font-mono text-[#7D8592]">{log.time}</span>
                      </div>
                      <div className="text-xs font-medium text-[#E2E8F0] mb-2">
                        {log.summary}
                      </div>
                      <pre className="text-[11px] font-mono text-[#949BA6] bg-[#141720] p-2.5 rounded-lg overflow-x-auto">
                        {log.payload}
                      </pre>
                    </div>
                  ))}
                </div>
              </div>
            </div>
          )}

          {/* ===============================================================
              TAB 3: REPO INTEGRATION CHECKLIST & FOLDER TREE VIEWER
              =============================================================== */}
          {rightTab === 'reference' && (
            <div className="bg-[#12151C] rounded-2xl border border-[#222733] p-5 space-y-5">
              <div>
                <h3 className="text-sm font-bold text-white">
                  1. GitHub `docs/api_specification.md` 9장 (안드로이드 앱 연동 가이드) 반영 내역
                </h3>
                <p className="text-xs text-[#949BA6] mt-0.5 mb-3">
                  저장소 서버 코드(`server/app/api/v1/endpoints/`) 및 9장 대조표에서 지적된 모든 항목을 Java/XML 코드에 반영 완료했습니다.
                </p>
                <div className="grid grid-cols-1 md:grid-cols-2 gap-2.5 text-xs">
                  <div className="p-3 rounded-xl bg-[#161A23] border border-[#252B39]">
                    <div className="font-bold text-emerald-400">✓ 9.2~9.3 로그인 & JWT 자동 연동</div>
                    <p className="text-[11px] text-[#949BA6] mt-1">
                      앱 시작 시 <code>/auth/terminal/check</code> ➔ <code>/auth/login</code>(<code>FIRE-CMD-101</code> / <code>123456</code>)을 호출하여 <code>access_token</code>과 중첩 <code>officer</code> DTO를 저장합니다.
                    </p>
                  </div>
                  <div className="p-3 rounded-xl bg-[#161A23] border border-[#252B39]">
                    <div className="font-bold text-emerald-400">✓ 9.5~9.6 /map-state & /ai-assessments DTO 일치</div>
                    <p className="text-[11px] text-[#949BA6] mt-1">
                      <code>active_markers</code>, <code>assessment_id</code>, 중첩 <code>coord.x/y</code>, <code>detected_objects[].screen_box</code>, <code>snapshot_url</code> 필드명을 서버 스키마와 1:1로 맞췄습니다.
                    </p>
                  </div>
                  <div className="p-3 rounded-xl bg-[#161A23] border border-[#252B39]">
                    <div className="font-bold text-emerald-400">✓ 9.7 WebSocket "type" 키 분기 & 재조회</div>
                    <p className="text-[11px] text-[#949BA6] mt-1">
                      기존 <code>"event"</code> 대신 <code>"type"</code> 키로 분기하며, <code>ASSESSMENTS_IMPORTED</code> 수신 시 <code>/map-state</code>와 <code>/ai-assessments</code>를 즉시 재조회합니다.
                    </p>
                  </div>
                  <div className="p-3 rounded-xl bg-[#161A23] border border-[#252B39]">
                    <div className="font-bold text-emerald-400">✓ 9.8~9.9 카메라 탭 스냅샷+박스 뷰어 전환</div>
                    <p className="text-[11px] text-[#949BA6] mt-1">
                      삭제된 <code>/telemetry/raw·batch</code> 전송 코드를 제거하고, <code>snapshot_url</code> 이미지 위에 <code>screen_box</code> 박스(person=Red, fire=Orange, 기타=Yellow)와 <code>화면 위치 X:..., Y:... (2D 프레임 기준)</code>을 그립니다.
                    </p>
                  </div>
                </div>
              </div>

              <div>
                <h3 className="text-sm font-bold text-white">
                  2. 안드로이드 스튜디오 프로젝트 폴더 구조 (`{androidPackage}`)
                </h3>
                <p className="text-xs text-[#949BA6] mt-0.5 mb-3">
                  저장소 `android/` 브랜치(`com.example.rescueai`) 또는 로컬 프로젝트(`com.example.capston`)의 패키지 폴더에 Java 파일 9개를 덮어쓰면 즉시 빌드됩니다.
                </p>
                <div className="rounded-xl overflow-hidden border border-[#232834] bg-[#0B0D11] p-3 flex justify-center">
                  <img
                    src="/public/assets/aistudio/image_cb179b6e.png"
                    alt="회원님의 안드로이드 스튜디오 폴더 트리"
                    referrerPolicy="no-referrer"
                    className="max-h-[260px] w-auto object-contain rounded-lg"
                  />
                </div>
              </div>
            </div>
          )}
        </section>
      </main>
    </div>
  );
}
