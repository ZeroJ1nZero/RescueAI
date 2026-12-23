"""Live camera view for the app: posts the newest color frame as JPEG to the server at ``live.camera_hz``.

Off unless ``live.camera_hz`` > 0. View only: frames are not spooled, retried or stored, and a slow or failing
link just skips frames. It never blocks or fails recording, poses or radar.
"""
import base64
import logging
import threading
import time
import urllib.request

from .live import encode_jpeg, make_transport

log = logging.getLogger(__name__)


class CameraStream:
    def __init__(self, live):
        self.period = 1.0 / float(live["camera_hz"])
        self.quality = int(live.get("camera_jpeg_quality", 70))
        transport = make_transport(live)
        self.url = f"{live['server_url'].rstrip('/')}/api/v1/missions/{int(live['mission_id'])}/live/camera"
        self.headers = {**transport.headers, "Content-Type": "image/jpeg"}
        self.lock = threading.Lock()
        self.wake = threading.Event()
        self.stop_event = threading.Event()
        self.color = None
        self.index = -1
        self.sent = self.errors = 0
        self.last_error = None
        self.thread = None

    def start(self):
        self.thread = threading.Thread(target=self._run, name="camera-stream", daemon=True)
        self.thread.start()
        return self

    def stop(self):
        self.stop_event.set()
        self.wake.set()
        if self.thread is not None:
            self.thread.join(3)

    def offer(self, color, index):
        with self.lock:
            if index == self.index:
                return
            self.color, self.index = color, index
        self.wake.set()

    def _run(self):
        while not self.stop_event.is_set():
            self.wake.wait(0.5)
            self.wake.clear()
            with self.lock:
                color, self.color = self.color, None
            if color is None:
                continue
            started = time.monotonic()
            try:
                req = urllib.request.Request(self.url, data=base64.b64decode(encode_jpeg(color, self.quality)),
                                             headers=self.headers, method="PUT")
                with urllib.request.urlopen(req, timeout=2) as res:
                    res.read()
                self.sent += 1
                self.last_error = None
            except Exception as exc:
                self.errors += 1
                if self.last_error is None:
                    log.warning("camera stream: %s (frames skipped until it recovers)", exc)
                self.last_error = str(exc)
                self.stop_event.wait(1)
            self.stop_event.wait(max(0.0, self.period - (time.monotonic() - started)))
