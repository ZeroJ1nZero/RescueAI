"""Analysis workers: calibrated surfaces, inference and optional real odometry.

Open3D is RGB-D odometry, not loop-closing SLAM. No absent estimator is replaced
with identity poses. Synthetic poses are accepted only for synthetic sources.
"""
import platform
import time
import numpy as np

from ..object_projection import rigid_matrix, transform_point
from .geometry import AXIS_MAP_FROM_OPTICAL, Preprocessor, SpatialEstimator, Synchronizer
from .inference import Detector, Tracker


def fill_splat_holes(depth):
    """Odometry input only: close one-pixel holes left by forward-projecting depth into color.

    Gemini 2 depth (640x400, fx~306) lands on color (640x480, fx~517) as a dot grid with
    ~35 % coverage; Open3D RGB-D odometry then has no usable depth gradients and fails every
    frame (singular 6x6 system). Each empty pixel takes the nearest surface (smallest depth)
    among its valid 3x3 neighbours; measured pixels are never changed, wider gaps stay empty.
    The stored aligned depth and object positions keep the unfilled measurement.
    """
    import cv2
    depth = np.asarray(depth, np.float32)
    holes = ~(depth > 0)
    if not holes.any():
        return depth
    nearest = cv2.erode(np.where(holes, np.inf, depth).astype(np.float32), np.ones((3, 3), np.uint8))
    return np.where(holes & np.isfinite(nearest), nearest, depth).astype(np.float32)


def _scale_motion(T, ratio):
    """Rigid motion scaled along its screw axis approximation: rotation angle and translation times ratio."""
    R, t = T[:3, :3], T[:3, 3]
    angle = np.arccos(np.clip((np.trace(R) - 1) / 2, -1., 1.))
    out = np.eye(4)
    if angle > 1e-9:
        axis = np.array([R[2, 1]-R[1, 2], R[0, 2]-R[2, 0], R[1, 0]-R[0, 1]]) / (2*np.sin(angle))
        a = angle * ratio
        k = np.array([[0, -axis[2], axis[1]], [axis[2], 0, -axis[0]], [-axis[1], axis[0], 0]])
        out[:3, :3] = np.eye(3) + np.sin(a)*k + (1-np.cos(a))*(k @ k)
    out[:3, 3] = t * ratio
    return out


class PoseEstimator:
    def __init__(self, config, calibration, metadata):
        self.config, self.calibration = config, calibration
        self.synthetic_input = bool(metadata.get("synthetic", False))
        self.backend = config.get("backend", "disabled")
        self.feature = dict(status="disabled", backend=self.backend, reason="configured_disabled",
                            loop_closure=False, gravity_aligned=False, synthetic=self.backend == "synthetic")
        self.previous = None
        self.T_map_from_color = None
        self.origin = None
        self.submap = -1
        self.last_time = None
        # Live mapping: up to N consecutive odometry failures keep the current anchor
        # (zero motion assumed for those frames) instead of starting a new submap.
        # 0 = original behavior (every failure ends the submap).
        self.bridge_failures = int(config.get("bridge_failures", 0))
        self.failures = 0
        if self.bridge_failures < 0:
            raise ValueError("pose.bridge_failures must be nonnegative")
        # legacy: o3d.pipelines.odometry (original). tensor: o3d.t multi-scale hybrid odometry,
        # ~50x faster on CPU at 640x480 (measured 14 ms vs 740 ms) for live mapping.
        self.method = config.get("open3d_method", "legacy")
        if self.method not in ("legacy", "tensor"):
            raise ValueError("pose.open3d_method must be legacy or tensor")
        # Odometry-only downscale (poses stay metric; K is rescaled). 0.5 halves pixel motion
        # so a 4-level pyramid follows ~20 cm/frame at 3 m (measured; 640 px follows ~10 cm).
        # Open3D's CPU build has the tensor image filters only on x86 (IPP); on aarch64 every call raises
        self.portable = bool(config.get("tensor_portable", platform.machine().lower() in ("aarch64", "arm64")))
        self.scale = float(config.get("odometry_scale", 1.0))
        if not 0 < self.scale <= 1:
            raise ValueError("pose.odometry_scale must be in (0, 1]")
        # Constant-velocity initial guess (last frame-to-frame motion, scaled by time step).
        self.use_prior = bool(config.get("motion_prior", False))
        self.velocity = None
        if self.backend not in {"synthetic", "open3d", "static", "disabled"}:
            raise ValueError(f"unsupported pose backend: {self.backend}")
        if self.backend == "synthetic" and not self.synthetic_input:
            raise ValueError("synthetic pose backend requires synthetic input")
        try:
            self.T_color_from_depth = rigid_matrix(calibration["T_color_from_depth"])
        except (ValueError, KeyError, TypeError) as exc:
            self.T_color_from_depth = None
            self.feature["reason"] = f"calibration_invalid: {exc}"
            return
        if self.backend == "synthetic":
            if not self.synthetic_input:
                raise ValueError("synthetic pose backend requires synthetic input")
            self.feature.update(status="success", reason=None)
        elif self.backend == "static":
            # Device standing still (radar demo): always tracked at the submap origin, even when smoke
            # blinds the depth camera. Not a pose estimate: never use it for a device that moves.
            self.feature.update(status="success", reason=None, assumption="device_stationary")
        elif self.backend == "open3d":
            try:
                import open3d as o3d
                self.o3d = o3d
            except ImportError as exc:
                self.feature["reason"] = f"backend_unavailable: {exc}"
            else:
                self.feature.update(status="success", reason=None, version=o3d.__version__, license="MIT")

    def reset(self):
        self.previous = None
        self.T_map_from_color = None
        self.origin = None
        self.last_time = None
        self.failures = 0
        self.velocity = None

    def _prior(self, timestamp):
        """Initial T_current_from_previous: last motion scaled to this time step, else identity."""
        if not self.use_prior or self.velocity is None:
            return np.eye(4)
        motion, dt = self.velocity
        now_dt = timestamp - self.previous_time if getattr(self, "previous_time", None) is not None else dt
        ratio = float(np.clip(now_dt / dt, 0., 3.)) if dt > 0 else 1.
        return _scale_motion(motion, ratio)

    def _fail(self, depth_index, timestamp, reason):
        self.velocity = None
        if self.T_map_from_color is not None and self.failures < self.bridge_failures:
            self.failures += 1
            return self._record(depth_index, timestamp, "lost", reason=reason+"_bridged")
        self.T_map_from_color = None
        self.failures = 0
        return self._record(depth_index, timestamp, "lost", reason=reason)

    def _record(self, depth_index, time_us, status, matrix=None, reason=None):
        if status in ("initializing", "lost") and self.previous is not None:
            self.previous_time = int(time_us)
        return dict(depth_index=int(depth_index), time_us=int(time_us), status=status,
                    submap_id=self.submap if matrix is not None else None,
                    T_map_from_depth=None if matrix is None else rigid_matrix(matrix).tolist(),
                    synthetic=self.backend == "synthetic", backend=self.backend, reason=reason)

    def estimate(self, capture, processed, depth_index, sync_valid):
        timestamp = int(capture.depth.time_us) if capture.depth is not None else 0
        if self.feature["status"] != "success":
            return self._record(depth_index, timestamp, "disabled", reason="pose_disabled")
        if self.backend == "static":
            self.submap = max(self.submap, 0)  # one submap for the whole session (the device never moves)
            return self._record(depth_index, timestamp, "tracked", AXIS_MAP_FROM_OPTICAL)
        if not sync_valid:
            self.reset()
            return self._record(depth_index, timestamp, "invalid_sync", reason="invalid_sync")
        if self.last_time is not None and (timestamp < self.last_time or timestamp-self.last_time > int(self.config.get("max_gap_us", 2_000_000))):
            self.reset()
        self.last_time = timestamp
        if self.backend == "synthetic":
            try:
                if capture.synthetic_pose is None:
                    raise ValueError("synthetic_pose_missing")
                pose = rigid_matrix(capture.synthetic_pose)
            except ValueError as exc:
                self.reset()
                return self._record(depth_index, timestamp, "lost", reason=str(exc))
            if self.origin is None:
                self.origin = np.linalg.inv(pose)
                self.submap += 1
            return self._record(depth_index, timestamp, "tracked", AXIS_MAP_FROM_OPTICAL @ self.origin @ pose)
        if processed is None or not np.any(processed["aligned_depth_color_m"] > 0):
            self.reset()
            return self._record(depth_index, timestamp, "lost", reason="depth_unavailable")
        try:
            return self._estimate_open3d(processed, depth_index, timestamp)
        except (RuntimeError, ValueError) as exc:
            self.reset()
            return self._record(depth_index, timestamp, "lost", reason=f"odometry_failed: {exc}")

    def _estimate_open3d(self, processed, depth_index, timestamp):
        o3d = self.o3d
        rgb = np.asarray(processed["color"], np.uint8)
        depth = fill_splat_holes(np.asarray(processed["aligned_depth_color_m"], np.float32))
        camera = self.calibration["color"]
        K = np.asarray(camera["K"], float)
        distortion = np.asarray(camera.get("distortion", []), float)
        if np.any(distortion):
            import cv2
            height, width = depth.shape
            if getattr(self, "_undistort", (None,))[0] != (width, height):
                self._undistort = ((width, height), cv2.initUndistortRectifyMap(K, distortion, None, K, (width, height), cv2.CV_32FC1))
            maps = self._undistort[1]
            rgb = cv2.remap(rgb, *maps, interpolation=cv2.INTER_LINEAR)
            depth = cv2.remap(depth, *maps, interpolation=cv2.INTER_NEAREST)
        if self.scale < 1:
            import cv2
            height, width = depth.shape
            size = (max(1, round(width * self.scale)), max(1, round(height * self.scale)))
            rgb = cv2.resize(rgb, size, interpolation=cv2.INTER_AREA)
            depth = cv2.resize(depth, size, interpolation=cv2.INTER_NEAREST)  # never blend depth edges
            sx, sy = size[0] / width, size[1] / height
            K = np.array([[K[0, 0]*sx, 0., (K[0, 2]+.5)*sx-.5], [0., K[1, 1]*sy, (K[1, 2]+.5)*sy-.5], [0., 0., 1.]])
        if self.method == "tensor":
            return self._odometry_tensor(rgb, depth, K, depth_index, timestamp)
        current = o3d.geometry.RGBDImage.create_from_color_and_depth(
            o3d.geometry.Image(np.ascontiguousarray(rgb)), o3d.geometry.Image(np.ascontiguousarray(depth)),
            depth_scale=1., depth_trunc=float(self.config.get("max_depth_m", 10.)), convert_rgb_to_intensity=True)
        if self.previous is None:
            self.previous = current
            return self._record(depth_index, timestamp, "initializing", reason="odometry_needs_second_frame")
        intrinsic = o3d.camera.PinholeCameraIntrinsic(rgb.shape[1], rgb.shape[0], K[0, 0], K[1, 1], K[0, 2], K[1, 2])
        option = o3d.pipelines.odometry.OdometryOption()
        option.depth_min = float(self.config.get("min_depth_m", .1))
        option.depth_max = float(self.config.get("max_depth_m", 10.))
        init = self._prior(timestamp)
        success, T_current_from_previous, information = o3d.pipelines.odometry.compute_rgbd_odometry(
            self.previous, current, intrinsic, init,
            o3d.pipelines.odometry.RGBDOdometryJacobianFromHybridTerm(), option)
        self.previous = current
        if not success or not np.isfinite(information).all():
            return self._fail(depth_index, timestamp, "odometry_tracking_failed")
        return self._integrate(T_current_from_previous, depth_index, timestamp)

    def _odometry_tensor(self, rgb, depth, K, depth_index, timestamp):
        o3d = self.o3d
        if self.portable:
            return self._odometry_portable(rgb, depth, K, depth_index, timestamp)
        tod = o3d.t.pipelines.odometry
        current = o3d.t.geometry.RGBDImage(o3d.t.geometry.Image(np.ascontiguousarray(rgb)),
                                           o3d.t.geometry.Image(np.ascontiguousarray(depth)))
        previous, self.previous = self.previous, current
        if previous is None:
            return self._record(depth_index, timestamp, "initializing", reason="odometry_needs_second_frame")
        criteria = [tod.OdometryConvergenceCriteria(int(i)) for i in self.config.get("tensor_iterations", (10, 10, 5, 3))]
        try:
            # source=previous, target=current → T_current_from_previous (same convention as legacy)
            result = tod.rgbd_odometry_multi_scale(
                previous, current, o3d.core.Tensor(np.asarray(K, float)), o3d.core.Tensor(self._prior(timestamp)),
                1.0, float(self.config.get("max_depth_m", 10.)), criteria, tod.Method.Hybrid)
        except RuntimeError:
            return self._fail(depth_index, timestamp, "odometry_tracking_failed")
        T = result.transformation.numpy()
        if not np.isfinite(T).all() or result.fitness < float(self.config.get("min_fitness", .3)):
            return self._fail(depth_index, timestamp, "odometry_tracking_failed")
        return self._integrate(T, depth_index, timestamp)

    def _odometry_portable(self, rgb, depth, K, depth_index, timestamp):
        from .portable_odometry import odometry, prepare
        max_depth = float(self.config.get("max_depth_m", 10.))
        current = prepare(self.o3d, rgb, depth, max_depth)
        previous, self.previous = self.previous, current
        if previous is None:
            return self._record(depth_index, timestamp, "initializing", reason="odometry_needs_second_frame")
        try:
            T, fitness = odometry(self.o3d, previous, current, K, self._prior(timestamp),
                                  self.config.get("tensor_iterations", (10, 10, 5, 3)))
        except RuntimeError:
            return self._fail(depth_index, timestamp, "odometry_tracking_failed")
        if not np.isfinite(T).all() or fitness < float(self.config.get("min_fitness", .3)):
            return self._fail(depth_index, timestamp, "odometry_tracking_failed")
        return self._integrate(T, depth_index, timestamp)

    def _integrate(self, T_current_from_previous, depth_index, timestamp):
        try:
            motion = rigid_matrix(T_current_from_previous)
        except ValueError:
            return self._fail(depth_index, timestamp, "odometry_tracking_failed")
        max_translation = float(self.config.get("max_step_translation_m", 1.))
        if np.linalg.norm(motion[:3, 3]) > max_translation:
            return self._fail(depth_index, timestamp, "odometry_motion_gate")
        self.failures = 0
        previous_time = getattr(self, "previous_time", None)
        if previous_time is not None and timestamp > previous_time:
            self.velocity = (motion, timestamp - previous_time)
        self.previous_time = timestamp
        if self.T_map_from_color is None:
            # Anchor only after a real successful estimate. The first valid depth
            # pose defines map origin; there is no valid identity on startup.
            self.T_map_from_color = AXIS_MAP_FROM_OPTICAL @ np.linalg.inv(self.T_color_from_depth)
            self.submap += 1
        else:
            # Open3D output maps previous/source points to current/target points.
            self.T_map_from_color = self.T_map_from_color @ np.linalg.inv(motion)
        return self._record(depth_index, timestamp, "tracked", self.T_map_from_color @ self.T_color_from_depth)


class AnalysisPipeline:
    def __init__(self, config, calibration, metadata):
        self.config, self.metadata = config, metadata
        self.sync = Synchronizer(config.get("sync", {}).get("tolerance_us", 20000))
        try:
            self.preprocessor = Preprocessor(calibration, config.get("depth", {}))
            preprocessing_feature = self.preprocessor.feature
        except (ValueError, KeyError, TypeError) as exc:
            # Raw data remain valuable when an unsupported lens/profile is met.
            # Disable only geometry, and expose why to the next system.
            self.preprocessor = None
            preprocessing_feature = dict(status="disabled", backend="calibrated_brown_conrady", reason=f"calibration_invalid: {exc}")
        self.detector = Detector(config.get("detector", {}), metadata.get("synthetic", False))
        self.tracker = Tracker(config.get("detector", {}).get("dynamic_classes"),
                               max_gap_frames=config.get("detector", {}).get("tracker_max_gap_frames", 2))
        self.observation_count = 0
        self.pose_estimator = PoseEstimator(config.get("pose", {}), calibration, metadata)
        self.spatial = SpatialEstimator()
        self.features = {"detector": self.detector.feature, "pose": self.pose_estimator.feature,
                         "preprocessor": preprocessing_feature,
                         "tracking": dict(status="success", backend="adjacent_iou_depth", reason="long_term_reidentification_disabled")}
        self.stride = int(config.get("depth", {}).get("sample_stride", 8))
        if self.stride < 1:
            raise ValueError("depth.sample_stride must be positive")
        # Set by the live uplink: export depth-frame points registered to color pixels
        # on this stride so the server can place Gemma boxes in meters.
        self.registered_points_stride = None

    def process(self, capture, color_index, depth_index, sync_pair=None):
        started = time.perf_counter()
        pair = self.sync.pair(capture, color_index, depth_index) if sync_pair is None else sync_pair
        if pair["reason"] == "timestamp_reset":
            self.pose_estimator.reset()
            self.tracker.reset()
        events = list(self.sync.events) if sync_pair is None else []
        processed = None
        spatial_reason = pair["reason"]
        if pair["valid"] and self.preprocessor is None:
            spatial_reason = "calibration_unsupported"
        elif pair["valid"]:
            try:
                processed = self.preprocessor.process(capture)
            except ValueError as exc:
                spatial_reason = "preprocessing_failed"
                events.append(dict(code=spatial_reason, detail=str(exc), time_us=int(capture.depth.time_us)))
        detect_started = time.perf_counter()
        detections = []
        inference_executed = (capture.color is not None and self.detector.feature["status"] == "success"
                              and color_index % self.detector.interval == 0)
        if capture.color is not None:
            try:
                detections = self.detector.detect(capture.color.data, color_index)
            except Exception as exc:
                self.detector.feature.update(status="failed", reason=f"inference_failed: {exc}")
                events.append(dict(code="inference_failed", detail=str(exc), time_us=int(capture.color.time_us)))
        inference_latency_ms = (time.perf_counter()-detect_started)*1000
        pose = self.pose_estimator.estimate(capture, processed, depth_index, pair["valid"] and processed is not None)
        observations = []
        for detection in detections:
            location = self.spatial.estimate(detection["bbox"], processed) if processed is not None else dict(
                point_camera_m=None, valid_depth_ratio=0., depth_variance_m2=None, reason=spatial_reason)
            point = location["point_camera_m"]
            identity, motion_status = self.tracker.assign(detection, point, pose["submap_id"])
            position = None
            reason = location["reason"]
            if point is not None:
                if pose["T_map_from_depth"] is not None:
                    position = transform_point(point, pose["T_map_from_depth"])
                    reason = None
                else:
                    reason = pose["reason"] or "pose_invalid"
            observation_id = f"observation-{self.observation_count:08d}"
            self.observation_count += 1
            observations.append(dict(id=observation_id, object_id=identity,
                color_index=int(color_index), depth_index=int(depth_index), time_us=int(capture.color.time_us),
                **{"class": detection["class"]}, bbox=detection["bbox"], detection_confidence=float(detection["confidence"]),
                point_camera_m=point, position_m=position, submap_id=pose["submap_id"] if position is not None else None,
                position_status="map_valid" if position is not None else "camera_valid" if point is not None else "invalid",
                failure_reason=reason, position_semantics="observed_surface_representative", motion_status=motion_status,
                valid_depth_ratio=location["valid_depth_ratio"], depth_variance_m2=location["depth_variance_m2"],
                synthetic=bool(self.metadata.get("synthetic", False))))
        points, colors = np.empty((0, 3), np.float32), np.empty((0, 3), np.uint8)
        if processed is not None:
            valid = processed["valid"].copy()
            uv = processed["color_uv"]
            for detection, observation in zip(detections, observations):
                if observation["motion_status"] == "dynamic":
                    x0, y0, x1, y1 = detection["bbox"]
                    valid &= ~((uv[..., 0] >= x0) & (uv[..., 0] < x1) & (uv[..., 1] >= y0) & (uv[..., 1] < y1))
            sampled = valid[::self.stride, ::self.stride]
            points = processed["points_depth"][::self.stride, ::self.stride][sampled].astype(np.float32)
            colors = processed["point_colors"][::self.stride, ::self.stride][sampled]
        registered = None
        if processed is not None and self.registered_points_stride:
            k = int(self.registered_points_stride)
            registered = processed["aligned_points_depth"][::k, ::k].astype(np.float16)
        return dict(pair=pair, detections=detections, pose=pose, observations=observations,
                    points=points, point_colors=colors, registered_points=registered, features=self.features, events=events,
                    inference_latency_ms=inference_latency_ms,
                    inference_executed=inference_executed,
                    analysis_latency_ms=(time.perf_counter()-started)*1000,
                    valid_depth_ratio=processed["valid_depth_ratio"] if processed is not None else 0.,
                    tracking_success=pose["status"] == "tracked")
