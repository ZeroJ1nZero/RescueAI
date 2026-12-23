"""Open3D multi-scale hybrid RGB-D odometry without Intel IPP (Jetson / aarch64).

o3d.t.pipelines.odometry.rgbd_odometry_multi_scale needs Image.FilterSobel, FilterGaussian,
Resize and RGBToGray, which the CPU build implements only with IPP (x86). This repeats the same
pyramid with OpenCV and still calls Open3D's own solver step for every iteration.
"""
import cv2
import numpy as np

DEPTH_OUTLIER_TRUNC = .07  # Open3D OdometryLossParams defaults
DEPTH_HUBER_DELTA = .05
INTENSITY_HUBER_DELTA = .1


def _image(o3d, array):
    return o3d.t.geometry.Image(o3d.core.Tensor(np.ascontiguousarray(array)))


def _array(image):
    a = image.as_tensor().numpy()
    return a[..., 0] if a.ndim == 3 and a.shape[2] == 1 else a


def _sobel(array):
    return (cv2.Sobel(array, cv2.CV_32F, 1, 0, ksize=3, borderType=cv2.BORDER_REPLICATE),
            cv2.Sobel(array, cv2.CV_32F, 0, 1, ksize=3, borderType=cv2.BORDER_REPLICATE))


def _half(gray):
    h, w = gray.shape[0] // 2 * 2, gray.shape[1] // 2 * 2
    return cv2.GaussianBlur(gray, (5, 5), 1., borderType=cv2.BORDER_REPLICATE)[:h:2, :w:2]


def _half_depth(depth, max_diff):
    """Open3D PyrDownDepth: 5x5 weighted mean of neighbours within max_diff of the centre; NaN stays NaN."""
    h, w = depth.shape[0] // 2, depth.shape[1] // 2
    padded = np.pad(depth, 2, constant_values=np.nan)
    centre = depth[:h * 2:2, :w * 2:2]
    total, weight = np.zeros((h, w), np.float32), np.zeros((h, w), np.float32)
    kernel = (.0625, .25, .375, .25, .0625)
    with np.errstate(invalid="ignore", divide="ignore"):
        for dy, wy in enumerate(kernel):
            for dx, wx in enumerate(kernel):
                v = padded[dy:dy + h * 2:2, dx:dx + w * 2:2]
                near = np.abs(v - centre) < max_diff
                total += np.where(near, v * np.float32(wy * wx), 0)
                weight += near * np.float32(wy * wx)
        return np.where(weight > 0, total / weight, np.nan).astype(np.float32)


def prepare(o3d, rgb, depth, max_depth):
    """Clipped depth (NaN = invalid) and 0..1 intensity for one frame."""
    gray = cv2.cvtColor(rgb, cv2.COLOR_RGB2GRAY).astype(np.float32) / 255.
    return _image(o3d, depth).clip_transform(1., 0., float(max_depth), float("nan")), gray


def odometry(o3d, source, target, K, init, iterations, rel_fitness=1e-6, rel_rmse=1e-6):
    """Return (T_target_from_source, fitness). source/target come from prepare(). Raises RuntimeError on failure."""
    step = o3d.t.pipelines.odometry.compute_odometry_result_hybrid
    (sd, sg), (td, tg) = source, target
    K, levels, count = np.array(K, float), [], len(iterations)
    for i in range(count):
        k = o3d.core.Tensor(K.copy())
        images = [sd, td, _image(o3d, sg), _image(o3d, tg)]
        images += [_image(o3d, g) for g in (*_sobel(_array(td)), *_sobel(tg))]
        images.append(sd.create_vertex_map(k, float("nan")))
        levels.append(([m.as_tensor() for m in images], k))
        if i + 1 < count:
            sd, td = (_image(o3d, _half_depth(_array(d), DEPTH_OUTLIER_TRUNC * 2)) for d in (sd, td))
            sg, tg = _half(sg), _half(tg)
            K = K / 2.
            K[2, 2] = 1.
    T, fitness, rmse = np.array(init, float), 0., 0.
    for (images, k), limit in zip(reversed(levels), iterations):
        fitness = rmse = 0.
        for _ in range(int(limit)):
            r = step(*images, k, o3d.core.Tensor(T), DEPTH_OUTLIER_TRUNC, DEPTH_HUBER_DELTA, INTENSITY_HUBER_DELTA)
            T = r.transformation.numpy() @ T
            done = abs(fitness - r.fitness) < rel_fitness and abs(rmse - r.inlier_rmse) < rel_rmse
            fitness, rmse = r.fitness, r.inlier_rmse
            if done:
                break
    return T, fitness
