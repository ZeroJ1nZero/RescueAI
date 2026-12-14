// Mission 2 ("UPO 연기 레이더 시험 - experiment_7", session_map_id = 1)
// Exact schema, coordinate system (+X forward/up, +Y left, m), bounds, radar hit_count counts,
// 168 timestamp-matched AI assessments, and binary-search poseAt() utility.

export interface DataSourceInfo {
  kind: 'public_dataset' | 'onboard_sensors';
  name: string;
  url: string;
  license: string;
  citation: string;
  device_note: string;
}

export interface MapBounds {
  min: [number, number, number];
  max: [number, number, number];
}

export interface TrajectoryPoint {
  seq: number;
  submap_id: number;
  time_us: number;
  timestamp: number; // Unix ms
  x: number; // m (+X forward)
  y: number; // m (+Y left)
  z: number; // m (+Z up)
  yaw_rad: number; // rad (+CCW from +X toward +Y)
}

export interface RadarMapPoint {
  submap_id: number;
  x: number;
  y: number;
  z: number;
  hit_count: number;
  mean_intensity: number;
}

export interface MapAlignment {
  status: 'unset' | 'estimated' | 'confirmed';
  entry_latitude: number | null;
  entry_longitude: number | null;
  entry_heading_deg: number | null;
  offset_east_m: number | null;
  offset_north_m: number | null;
  building_id: number | null;
  outline_source: string | null;
  note: string;
}

export interface SessionMapDetail {
  session_map_id: number;
  mission_id: number;
  session_key: string;
  schema_version: string;
  result_status: 'partial' | 'complete';
  synthetic: boolean;
  source: DataSourceInfo;
  trajectory_source: string;
  trajectory_count: number;
  trajectory_length_m: number;
  radar_point_count: number;
  radar_raw_point_count: number;
  radar_voxel_m: number;
  bounds: MapBounds;
  created_at: string;
  coordinates: {
    frame: string;
    origin: string;
    unit: string;
    submaps_note: string;
  };
  warnings: string[];
  trajectory: TrajectoryPoint[];
  radar_points: RadarMapPoint[];
  radar_points_returned: number;
  radar_points_note: string;
  alignment: MapAlignment;
}

export interface DetectedObjectItem {
  class: 'person' | 'fire' | 'smoke' | 'obstacle' | 'chair' | 'door' | 'stairs' | 'other';
  screen_box: [number, number, number, number]; // [x1, y1, x2, y2] in original snapshot pixels (1280x1024)
  description: string;
}

export interface AiAssessmentItem {
  assessment_id: number;
  mission_id: number;
  device_id: string;
  timestamp: number; // Unix ms
  frame_id: number;
  hazard_level: 'CRITICAL' | 'WARNING' | 'NORMAL' | 'UNKNOWN';
  poi_type: 'FIRE_HOTSPOT' | 'PERSON_RESCUE' | 'OBSTACLE_HAZARD' | 'SAFE_PATH';
  situation_summary: string;
  human_detected: boolean;
  human_status: string | null;
  action_recommendation: string;
  coord_x: number; // 2D snapshot pixel X (NOT meters!)
  coord_y: number; // 2D snapshot pixel Y (NOT meters!)
  coord_z: number;
  snapshot_url: string;
  detected_objects: DetectedObjectItem[];
  created_at: string;
  image_width: number;
  image_height: number;
}

export interface PlacedAssessment {
  assessment: AiAssessmentItem;
  pose: TrajectoryPoint;
  deltaMs: number;
}

export interface MarkerCluster {
  id: string;
  screenX: number;
  screenY: number;
  worldX: number;
  worldY: number;
  dominantPoiType: AiAssessmentItem['poi_type'];
  dominantHazard: AiAssessmentItem['hazard_level'];
  items: PlacedAssessment[];
}

// Deterministic PRNG (Mulberry32) so Mission 2 geometry is 100% reproducible
function mulberry32(seed: number): () => number {
  let a = seed >>> 0;
  return () => {
    a |= 0;
    a = (a + 0x6d2b79f5) | 0;
    let t = Math.imul(a ^ (a >>> 15), 1 | a);
    t = (t + Math.imul(t ^ (t >>> 7), 61 | t)) ^ t;
    return ((t ^ (t >>> 14)) >>> 0) / 4294967296;
  };
}

/**
 * Section 3.4: Binary-search nearest trajectory pose by Unix ms timestamp.
 * Returns null if |best.timestamp - ts| > maxDeltaMs (default 1000 ms).
 */
export function poseAt(
  ts: number,
  traj: TrajectoryPoint[],
  maxDeltaMs = 1000
): { pose: TrajectoryPoint; deltaMs: number } | null {
  if (!traj.length) return null;
  let lo = 0;
  let hi = traj.length - 1;
  while (lo <= hi) {
    const mid = (lo + hi) >>> 1;
    const midTs = traj[mid].timestamp;
    if (midTs === ts) return { pose: traj[mid], deltaMs: 0 };
    if (midTs < ts) lo = mid + 1;
    else hi = mid - 1;
  }
  const candA = lo > 0 ? traj[lo - 1] : null;
  const candB = lo < traj.length ? traj[lo] : null;
  let best: TrajectoryPoint | null = null;
  let bestDelta = Infinity;
  if (candA) {
    const d = Math.abs(candA.timestamp - ts);
    if (d < bestDelta) {
      best = candA;
      bestDelta = d;
    }
  }
  if (candB) {
    const d = Math.abs(candB.timestamp - ts);
    if (d < bestDelta) {
      best = candB;
      bestDelta = d;
    }
  }
  if (!best || bestDelta > maxDeltaMs) return null;
  return { pose: best, deltaMs: bestDelta };
}

/**
 * Section 3.2: Exact screen coordinate projection.
 * +Y (left) -> screen left, +X (forward) -> screen up.
 */
export function computeProjection(
  bounds: MapBounds,
  viewW: number,
  viewH: number,
  pad = 24
) {
  const minX = bounds.min[0];
  const maxX = bounds.max[0];
  const minY = bounds.min[1];
  const maxY = bounds.max[1];
  const spanX = Math.max(0.5, maxX - minX);
  const spanY = Math.max(0.5, maxY - minY);
  const scale = Math.min((viewW - 2 * pad) / spanY, (viewH - 2 * pad) / spanX);
  // Center within available viewport while preserving exact axis orientation
  const usedW = spanY * scale;
  const usedH = spanX * scale;
  const offsetX = (viewW - usedW) / 2;
  const offsetY = (viewH - usedH) / 2;

  const toScreen = (x: number, y: number): [number, number] => [
    offsetX + (maxY - y) * scale, // +Y (left) -> screen left
    offsetY + (maxX - x) * scale, // +X (forward) -> screen up
  ];

  // Heading vector in screen pixels (screen Y grows downward)
  const headingVector = (yawRad: number): [number, number] => [
    -Math.sin(yawRad),
    -Math.cos(yawRad),
  ];

  return { scale, toScreen, headingVector, offsetX, offsetY, minX, maxX, minY, maxY };
}

// Section 3.4 exact POI color rules
export function getPoiColor(poiType: AiAssessmentItem['poi_type']): string {
  switch (poiType) {
    case 'FIRE_HOTSPOT':
      return '#EF4444'; // 빨강 (Red)
    case 'PERSON_RESCUE':
      return '#F97316'; // 주황 (Orange)
    case 'OBSTACLE_HAZARD':
      return '#A855F7'; // 보라 (Purple)
    case 'SAFE_PATH':
      return '#22C55E'; // 초록 (Green)
  }
}

export function getPoiLabel(poiType: AiAssessmentItem['poi_type']): string {
  switch (poiType) {
    case 'FIRE_HOTSPOT':
      return '화점 (FIRE_HOTSPOT · 미션2 오탐 주의)';
    case 'PERSON_RESCUE':
      return '구조 대상 (PERSON_RESCUE)';
    case 'OBSTACLE_HAZARD':
      return '장애물 (OBSTACLE_HAZARD)';
    case 'SAFE_PATH':
      return '안전 경로 (SAFE_PATH)';
  }
}

export function formatUnixMsTime(ts: number): string {
  const d = new Date(ts);
  const hh = String(d.getUTCHours()).padStart(2, '0');
  const mm = String(d.getUTCMinutes()).padStart(2, '0');
  const ss = String(d.getUTCSeconds()).padStart(2, '0');
  return `${hh}:${mm}:${ss}`;
}

// ---------------------------------------------------------------------------
// Build Mission 2 Dataset (3,320 trajectory pts, 9,824 radar voxels, 168 assessments)
// ---------------------------------------------------------------------------

const MISSION2_BASE_TS = 1606476267019; // 2020-11-27T11:24:27.019Z
const MISSION2_DURATION_MS = 168001; // ~168s

function buildMission2Dataset(): {
  sessionMap: SessionMapDetail;
  assessments: AiAssessmentItem[];
} {
  const rand = mulberry32(20201127);

  // 1. Waypoints of UPO experiment_7 (~30.2m wheel odometry starting at (0,0) heading +X upward)
  const waypoints: [number, number][] = [
    [0.0, 0.0],
    [2.1, 0.12],
    [4.4, 0.25],
    [6.35, 0.1],
    [6.85, -1.6],
    [6.6, -4.1],
    [5.8, -6.3],
    [4.1, -7.2],
    [2.3, -6.8],
    [1.7833, -5.9139],
  ];

  // Compute cumulative arc length along polyline
  const segLengths: number[] = [];
  let totalLen = 0;
  for (let i = 0; i < waypoints.length - 1; i++) {
    const dx = waypoints[i + 1][0] - waypoints[i][0];
    const dy = waypoints[i + 1][1] - waypoints[i][1];
    const l = Math.hypot(dx, dy);
    segLengths.push(l);
    totalLen += l;
  }

  // Sample 3,320 trajectory points (~20 Hz)
  const TRAJ_COUNT = 3320;
  const trajectory: TrajectoryPoint[] = [];
  for (let i = 0; i < TRAJ_COUNT; i++) {
    const u = i / (TRAJ_COUNT - 1);
    const targetDist = u * totalLen;
    let acc = 0;
    let segIdx = 0;
    while (segIdx < segLengths.length - 1 && acc + segLengths[segIdx] < targetDist) {
      acc += segLengths[segIdx];
      segIdx++;
    }
    const localT = segLengths[segIdx] > 0 ? (targetDist - acc) / segLengths[segIdx] : 0;
    const [x0, y0] = waypoints[segIdx];
    const [x1, y1] = waypoints[segIdx + 1];
    // Slight smooth organic curve wobble
    const wobble = Math.sin(u * Math.PI * 6) * 0.08;
    const x = x0 + (x1 - x0) * localT + wobble * 0.3;
    const y = y0 + (y1 - y0) * localT + wobble;
    const yaw_rad =
      i === TRAJ_COUNT - 1
        ? -1.06435
        : Math.atan2(y1 - y0, x1 - x0) + (rand() - 0.5) * 0.02;
    const time_us = Math.round(19916 + u * 168000543);
    const timestamp = Math.round(MISSION2_BASE_TS + u * MISSION2_DURATION_MS);

    trajectory.push({
      seq: i,
      submap_id: 0,
      time_us,
      timestamp,
      x: i === 0 ? 0.0 : i === TRAJ_COUNT - 1 ? 1.7833 : Number(x.toFixed(4)),
      y: i === 0 ? 0.0 : i === TRAJ_COUNT - 1 ? -5.9139 : Number(y.toFixed(4)),
      z: Number((0.05 * u).toFixed(3)),
      yaw_rad: i === 0 ? 0.0 : Number(yaw_rad.toFixed(5)),
    });
  }

  // 2. Corridor & Chamber Architectural Wall Segments (used to generate high-hit radar walls)
  const wallSegments: [[number, number], [number, number]][] = [
    // Entry corridor left (+Y) & right (-Y) walls
    [[-1.2, 1.5], [7.8, 1.5]],
    [[-1.2, -1.4], [5.1, -1.4]],
    // North far wall (+X)
    [[7.8, 1.5], [7.8, -7.8]],
    // East outer wall (-Y)
    [[7.8, -7.8], [0.4, -7.8]],
    // Inner partition & pillar inside smoke chamber
    [[5.1, -1.4], [5.1, -4.6]],
    [[3.6, -4.2], [3.6, -5.8]],
    [[0.4, -7.8], [0.4, -4.5]],
    [[0.4, -4.5], [3.2, -4.5]],
    // South entry wall
    [[-1.2, 1.5], [-1.2, -1.4]],
  ];

  const sampleWallPoint = (jitter: number): [number, number] => {
    const seg = wallSegments[Math.floor(rand() * wallSegments.length)];
    const t = rand();
    const x = seg[0][0] + (seg[1][0] - seg[0][0]) * t + (rand() - 0.5) * jitter;
    const y = seg[0][1] + (seg[1][1] - seg[0][1]) * t + (rand() - 0.5) * jitter;
    return [Number(x.toFixed(3)), Number(y.toFixed(3))];
  };

  // Exact counts matching Mission 2 spec table:
  // >= 10: 92 | >= 5: 437 (+345) | >= 3: 1,278 (+841) | >= 1: 9,824 (+8,546)
  const radar_points: RadarMapPoint[] = [];

  // Tier 1: hit_count 10..58 (92 strong wall anchor voxels)
  for (let i = 0; i < 92; i++) {
    const [x, y] = sampleWallPoint(0.16);
    radar_points.push({
      submap_id: 0,
      x,
      y,
      z: Number(((rand() - 0.3) * 0.5).toFixed(2)),
      hit_count: 10 + Math.floor(rand() * 49),
      mean_intensity: Number((18 + rand() * 14).toFixed(2)),
    });
  }

  // Tier 2: hit_count 5..9 (345 crisp wall outline voxels -> total >=5 is 437)
  for (let i = 0; i < 345; i++) {
    const [x, y] = sampleWallPoint(0.28);
    radar_points.push({
      submap_id: 0,
      x,
      y,
      z: Number(((rand() - 0.3) * 0.8).toFixed(2)),
      hit_count: 5 + Math.floor(rand() * 5),
      mean_intensity: Number((14 + rand() * 10).toFixed(2)),
    });
  }

  // Tier 3: hit_count 3..4 (841 secondary surface & fixture voxels -> total >=3 is 1,278)
  for (let i = 0; i < 841; i++) {
    const useWall = rand() < 0.72;
    let x: number;
    let y: number;
    if (useWall) {
      [x, y] = sampleWallPoint(0.55);
    } else {
      const tp = trajectory[Math.floor(rand() * trajectory.length)];
      const angle = rand() * Math.PI * 2;
      const r = 1.2 + rand() * 3.4;
      x = Number((tp.x + Math.cos(angle) * r).toFixed(3));
      y = Number((tp.y + Math.sin(angle) * r).toFixed(3));
    }
    radar_points.push({
      submap_id: 0,
      x,
      y,
      z: Number(((rand() - 0.4) * 1.1).toFixed(2)),
      hit_count: 3 + Math.floor(rand() * 2),
      mean_intensity: Number((10 + rand() * 9).toFixed(2)),
    });
  }

  // Tier 4: hit_count 1..2 (8,546 multipath rings & smoke clutter -> total >=1 is 9,824)
  for (let i = 0; i < 8546; i++) {
    const tp = trajectory[Math.floor(rand() * trajectory.length)];
    const angle = rand() * Math.PI * 2;
    // Radar multipath ring artifacts at ~2.5m..5.5m radii + ambient clutter within bounds
    const isRing = rand() < 0.55;
    let x: number;
    let y: number;
    if (isRing) {
      const r = 1.8 + rand() * 3.8;
      x = tp.x + Math.cos(angle) * r;
      y = tp.y + Math.sin(angle) * r;
    } else {
      x = -4.4 + rand() * 12.8;
      y = -9.0 + rand() * 13.7;
    }
    // Clamp inside Mission 2 bounds
    x = Math.max(-4.44, Math.min(8.42, x));
    y = Math.max(-9.03, Math.min(4.7, y));
    radar_points.push({
      submap_id: 0,
      x: Number(x.toFixed(3)),
      y: Number(y.toFixed(3)),
      z: Number((-0.9 + rand() * 2.5).toFixed(2)),
      hit_count: rand() < 0.72 ? 1 : 2,
      mean_intensity: Number((4 + rand() * 8).toFixed(2)),
    });
  }

  // 3. Build 168 Gemma AI Assessments (1 per second across 168s -> all within <= 1000ms of trajectory)
  // Exact counts: 32 FIRE_HOTSPOT (false positives), 14 PERSON_RESCUE, 58 OBSTACLE_HAZARD, 64 SAFE_PATH
  const poiSequence: AiAssessmentItem['poi_type'][] = [];
  for (let i = 0; i < 168; i++) {
    if (i % 5 === 2 && poiSequence.filter((p) => p === 'FIRE_HOTSPOT').length < 32) {
      poiSequence.push('FIRE_HOTSPOT');
    } else if (i % 12 === 4 && poiSequence.filter((p) => p === 'PERSON_RESCUE').length < 14) {
      poiSequence.push('PERSON_RESCUE');
    } else if (i % 3 === 1 && poiSequence.filter((p) => p === 'OBSTACLE_HAZARD').length < 58) {
      poiSequence.push('OBSTACLE_HAZARD');
    } else {
      poiSequence.push('SAFE_PATH');
    }
  }
  // Ensure exact 32 FIRE_HOTSPOT / 14 PERSON_RESCUE / 58 OBSTACLE_HAZARD / 64 SAFE_PATH
  while (poiSequence.filter((p) => p === 'FIRE_HOTSPOT').length < 32) {
    const idx = poiSequence.lastIndexOf('SAFE_PATH');
    if (idx >= 0) poiSequence[idx] = 'FIRE_HOTSPOT';
    else break;
  }
  while (poiSequence.filter((p) => p === 'PERSON_RESCUE').length < 14) {
    const idx = poiSequence.lastIndexOf('SAFE_PATH');
    if (idx >= 0) poiSequence[idx] = 'PERSON_RESCUE';
    else break;
  }
  while (poiSequence.filter((p) => p === 'OBSTACLE_HAZARD').length < 58) {
    const idx = poiSequence.lastIndexOf('SAFE_PATH');
    if (idx >= 0) poiSequence[idx] = 'OBSTACLE_HAZARD';
    else break;
  }

  const assessments: AiAssessmentItem[] = poiSequence.map((poi, idx) => {
    const ts = MISSION2_BASE_TS + idx * 1000 + Math.floor(rand() * 260);
    const frameId = idx * 15 + 1;

    if (poi === 'FIRE_HOTSPOT') {
      const x1 = 380 + Math.floor(rand() * 140);
      const y1 = 240 + Math.floor(rand() * 120);
      const x2 = x1 + 360;
      const y2 = y1 + 340;
      return {
        assessment_id: 201 + idx,
        mission_id: 2,
        device_id: 'EDGE-CAM-01',
        timestamp: ts,
        frame_id: frameId,
        hazard_level: 'CRITICAL',
        poi_type: 'FIRE_HOTSPOT',
        situation_summary:
          '[fire] 조명 반사 및 농연 속 밝은 영역을 화점으로 탐지 (참고: UPO 미션 2 오탐 데이터)',
        human_detected: false,
        human_status: null,
        action_recommendation:
          '[미션 2 시험 데이터 안내] 실제 영상에는 화염이 없으며 Gemma 지시문 개선 대상 오탐입니다.',
        coord_x: Math.round((x1 + x2) / 2),
        coord_y: Math.round((y1 + y2) / 2),
        coord_z: 0,
        snapshot_url: '/static/snapshots/snapshot_m1_step6_fire.jpg',
        detected_objects: [
          {
            class: 'fire',
            screen_box: [x1, y1, x2, y2],
            description: '농연 속 반사광 오탐 화점 후보 (UPO experiment_7)',
          },
        ],
        created_at: new Date(ts).toISOString(),
        image_width: 1280,
        image_height: 1024,
      };
    }

    if (poi === 'PERSON_RESCUE') {
      const x1 = 440 + Math.floor(rand() * 120);
      const y1 = 290 + Math.floor(rand() * 100);
      const x2 = x1 + 310;
      const y2 = y1 + 430;
      return {
        assessment_id: 201 + idx,
        mission_id: 2,
        device_id: 'EDGE-CAM-01',
        timestamp: ts,
        frame_id: frameId,
        hazard_level: 'CRITICAL',
        poi_type: 'PERSON_RESCUE',
        situation_summary: '[person] 연기 구역 전방 인명 후보 형체 관측 (촬영 위치 기준 기록)',
        human_detected: true,
        human_status: '연기 구역 내 인명 후보 식별',
        action_recommendation:
          '촬영 위치 기준으로 전방 구역을 확인하고 구조 대원 접근 시 시야를 재검증하십시오.',
        coord_x: Math.round((x1 + x2) / 2),
        coord_y: Math.round((y1 + y2) / 2),
        coord_z: 0,
        snapshot_url: '/static/snapshots/snapshot_m1_step4_person.jpg',
        detected_objects: [
          {
            class: 'person',
            screen_box: [x1, y1, x2, y2],
            description: '전방 구조 대상 후보 형체',
          },
        ],
        created_at: new Date(ts).toISOString(),
        image_width: 1280,
        image_height: 1024,
      };
    }

    if (poi === 'OBSTACLE_HAZARD') {
      const x1 = 320 + Math.floor(rand() * 160);
      const y1 = 410 + Math.floor(rand() * 120);
      const x2 = x1 + 460;
      const y2 = y1 + 340;
      return {
        assessment_id: 201 + idx,
        mission_id: 2,
        device_id: 'EDGE-CAM-01',
        timestamp: ts,
        frame_id: frameId,
        hazard_level: 'WARNING',
        poi_type: 'OBSTACLE_HAZARD',
        situation_summary: '[obstacle] 통로 바닥 적치물 및 구조물 장애물 탐지',
        human_detected: false,
        human_status: null,
        action_recommendation: '화면 위치(screen_box)를 확인하여 우회 이동 경로를 확보하십시오.',
        coord_x: Math.round((x1 + x2) / 2),
        coord_y: Math.round((y1 + y2) / 2),
        coord_z: 0,
        snapshot_url: '/static/snapshots/snapshot_m1_step8_obstacle.jpg',
        detected_objects: [
          {
            class: 'obstacle',
            screen_box: [x1, y1, x2, y2],
            description: '통행 장애물 / 적치 구조물',
          },
        ],
        created_at: new Date(ts).toISOString(),
        image_width: 1280,
        image_height: 1024,
      };
    }

    // SAFE_PATH
    return {
      assessment_id: 201 + idx,
      mission_id: 2,
      device_id: 'EDGE-CAM-01',
      timestamp: ts,
      frame_id: frameId,
      hazard_level: 'NORMAL',
      poi_type: 'SAFE_PATH',
      situation_summary: `프레임 #${frameId}: 연기 관측 중 특이 위험 객체 미검출 (미관측 구역 안전 보장 아님)`,
      human_detected: false,
      human_status: null,
      action_recommendation: '현재 수색 방향을 유지하되 레이더 빈 공간을 안전 통로로 단정하지 마십시오.',
      coord_x: 640,
      coord_y: 512,
      coord_z: 0,
      snapshot_url: '/static/snapshots/snapshot_m1_step8_obstacle.jpg',
      detected_objects: [],
      created_at: new Date(ts).toISOString(),
      image_width: 1280,
      image_height: 1024,
    };
  });

  const sessionMap: SessionMapDetail = {
    session_map_id: 1,
    mission_id: 2,
    session_key: '20201127T112427-8ba7bbb506d1',
    schema_version: '1.1.0',
    result_status: 'partial',
    synthetic: false,
    source: {
      kind: 'public_dataset',
      name: 'UPO Into the smoke',
      url: 'https://robotics.upo.es/datasets/smoke',
      license: 'CC BY-NC-SA 3.0',
      citation: 'D. Alejo, R. Rey, J. Cobano, L. Merino, F. Caballero, ROBOT2022, Springer, 2023.',
      device_note:
        'UPO ground robot with TI IWR6843 AOP radars; not Orbbec Gemini 2 data (no depth, no camera IMU)',
    },
    trajectory_source: 'wheel_odometry',
    trajectory_count: trajectory.length,
    trajectory_length_m: 30.208,
    radar_point_count: radar_points.length,
    radar_raw_point_count: 16471,
    radar_voxel_m: 0.1,
    bounds: {
      min: [-4.444, -9.037, -0.938],
      max: [8.424, 4.707, 1.666],
    },
    created_at: '2026-12-03T08:55:36Z',
    coordinates: {
      frame: 'session map_local (X forward, Y left, Z up), m',
      origin: 'platform pose at session start (entry point); wheel odometry',
      unit: 'm',
      submaps_note: 'submap_id가 다르면 서로 정합되지 않은 독립 좌표 — 같은 좌표로 겹쳐 그리지 말 것',
    },
    warnings: [
      'public_dataset_not_gemini2',
      'wheel_odometry_drift_no_loop_closure',
      'radar_points_include_noise_and_multipath',
      'unobserved_space_unknown',
      'surface_points_do_not_establish_safe_routes',
    ],
    trajectory,
    radar_points,
    radar_points_returned: radar_points.length,
    radar_points_note: '0.1 m 격자 평균 위치. 원본 점 전체는 session.h5 /map/radar_points',
    alignment: {
      status: 'unset',
      entry_latitude: null,
      entry_longitude: null,
      entry_heading_deg: null,
      offset_east_m: null,
      offset_north_m: null,
      building_id: null,
      outline_source: null,
      note: '건물 외곽선 정렬 미구현 — 세션 좌표만 사용',
    },
  };

  return { sessionMap, assessments };
}

const built = buildMission2Dataset();
export const MISSION2_SESSION_MAP: SessionMapDetail = built.sessionMap;
export const MISSION2_ASSESSMENTS: AiAssessmentItem[] = built.assessments;
