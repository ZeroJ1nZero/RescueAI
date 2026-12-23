"""Optional screen preview: publishes the newest color frame and radar state for a separate viewer process.

Enabled only when RESCUEAI_PREVIEW_DIR is set (use a RAM disk such as /dev/shm). Best effort: a slow or failing
preview drops frames and never blocks or fails the recording. Times are CLOCK_MONOTONIC, shared between processes.
"""
from collections import deque
import json
import logging
import os
from pathlib import Path
import threading
import time

import numpy as np

log = logging.getLogger(__name__)


class PreviewPublisher:
    def __init__(self, directory, calibration=None, status=None):
        self.dir = Path(directory)
        self.status = status
        self.k = None
        try:
            self.k = np.asarray(calibration["color"]["K"], float).reshape(3, 3).tolist()
        except (KeyError, TypeError, ValueError):
            pass
        self.lock = threading.Lock()
        self.wake = threading.Event()
        self.stop_event = threading.Event()
        self.color = None
        self.index = -1
        self.seq = 0
        self.radar = deque(maxlen=10)
        self.detection = None
        self.thread = None

    def start(self):
        self.thread = threading.Thread(target=self._run, name="preview", daemon=True)
        self.thread.start()
        return self

    def stop(self):
        self.stop_event.set()
        self.wake.set()
        if self.thread is not None:
            self.thread.join(2)

    def offer_color(self, data, index):
        with self.lock:
            if index == self.index:
                return
            self.color, self.index = data, index
        self.wake.set()

    def offer_radar(self, frame, detection):
        with self.lock:
            self.radar.append((frame.t, frame.frame_no, frame.xyz, frame.doppler))
            if detection is not None:
                self.detection = {k: detection[k] for k in
                                  ("t", "position_radar", "range_m", "azimuth_deg", "num_points")}
        self.wake.set()

    def _publish(self, name, write):
        tmp = self.dir / (name + ".tmp")
        with tmp.open("wb") as f:
            write(f)
        os.replace(tmp, self.dir / name)

    def _run(self):
        warned = False
        while not self.stop_event.is_set():
            self.wake.wait(0.5)
            self.wake.clear()
            try:
                self.dir.mkdir(parents=True, exist_ok=True)
                with self.lock:
                    color, self.color = self.color, None
                    radar, det = list(self.radar), self.detection
                if color is not None:
                    self.seq += 1
                    self._publish("color.npy", lambda f: np.save(f, np.asarray(color)))
                state = {"t": time.monotonic(), "seq": self.seq, "K": self.k, "detection": det,
                         "radar": [{"t": t, "frame_no": int(n), "xyz": np.round(x, 3).tolist(),
                                    "doppler": np.round(d, 3).tolist()} for t, n, x, d in radar],
                         "status": self.status() if self.status is not None else {}}
                self._publish("state.json", lambda f: f.write(json.dumps(state).encode()))
            except Exception as exc:
                if not warned:
                    log.warning("preview disabled for this frame: %s", exc)
                    warned = True
            self.stop_event.wait(0.05)
        try:
            (self.dir / "state.json").unlink()
        except OSError:
            pass
