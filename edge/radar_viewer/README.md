# radar_viewer: 레이더 + 카메라 실시간 확인 화면

TI **IWR6843LEVM** 레이더의 점(point cloud)을 **Orbbec Gemini 2** RGB 영상 위에 겹쳐 실시간으로 보여줍니다.
확인 용도의 도구이며, 데이터를 저장하거나 서버로 보내지는 않습니다.

- 왼쪽: 카메라 영상 + 레이더 점 (색: 가까우면 빨강, 멀면 파랑 / 점 옆 숫자: 거리)
- 오른쪽: 위에서 내려다본 레이더 점 (노란 선: 카메라 화각, 흰 테두리: 움직이는 점)

## 준비 (최초 1회)

1. **CP210x 드라이버** 설치: https://www.silabs.com/developers/usb-to-uart-bridge-vcp-drivers
2. 장치 관리자에서 COM 번호를 확인합니다. `Enhanced COM Port`가 설정용, `Standard COM Port`가 데이터용입니다.
3. 가상환경을 만듭니다.
   ```powershell
   py -3.14 -m venv .venv
   .\.venv\Scripts\python.exe -m pip install -r requirements.txt
   ```

레이더에는 mmWave SDK 3.5 Out-of-Box Demo 펌웨어가 이미 올라가 있어야 합니다 (출고 상태 그대로).

## 실행

```powershell
.\.venv\Scripts\python.exe live_view.py                    # 기본: COM9 / COM10, Gemini 2
.\.venv\Scripts\python.exe live_view.py --show-static      # 벽·가구 같은 정지 물체도 표시
.\.venv\Scripts\python.exe live_view.py --cli-port COM5 --data-port COM6   # 포트 번호가 다를 때
.\.venv\Scripts\python.exe live_view.py --cam 0            # Gemini 2 대신 노트북 카메라
```

| 키 | 동작 |
| :-- | :-- |
| `q` / `ESC` | 종료 (레이더도 정지) |
| `s` | 스크린샷 저장 (`screenshots/`) |
| `c` | 최근 1초 잔상 켜기/끄기 |
| `p` | 사람 인식 박스 켜기/끄기 |

## 사람 인식 (카메라)

카메라 영상에서 사람을 찾아 **초록 박스와 `person 0.87`(신뢰도)** 로 표시합니다. 상단 상태줄의 `persons N`이 지금 화면 속 사람 수입니다.

- 모델: `models/yolov8n.onnx`. Ultralytics YOLOv8n(COCO 80종 학습) 공개 모델을 ONNX로 내보낸 것이며, 그중 사람(class 0)만 표시합니다. 라이선스는 AGPL-3.0입니다.
- OpenCV DNN으로 CPU에서 돌립니다. 노트북 기준 한 프레임에 약 60 ms, 화면은 약 19 fps입니다.
- 연기 속, 아주 어두운 곳, 몸이 대부분 가려진 경우에는 놓칠 수 있습니다. 이럴 때를 대비해 레이더(보라색)를 함께 봅니다.

```powershell
.\.venv\Scripts\python.exe live_view.py --person-conf 0.6   # 확실한 것만 표시
.\.venv\Scripts\python.exe live_view.py --no-person         # 사람 인식 끄기
```

## 레이더와 카메라 위치 맞추기

카메라 화면 위의 점 위치는 레이더가 카메라 **바로 아래 5 cm**에 같은 방향으로 놓여 있다고 가정해서 계산합니다.
실제로 놓은 위치가 다르면 옵션으로 맞춥니다 (단위 m, 카메라 기준 레이더 위치).

```powershell
.\.venv\Scripts\python.exe live_view.py --offset-x 0.10 --offset-z -0.03   # 레이더가 오른쪽 10 cm, 아래 3 cm
```

사람이 화면 속에서 움직일 때 점이 몸 위에 오면 맞게 설정된 것입니다. 레이더와 카메라가 같은 방향을 보도록 단단히 고정하세요.

## 참고

- 기본 설정(`configs/iwr6843_3d.cfg`)은 **움직이는 물체만** 표시합니다 (`clutterRemoval` 켜짐). 아무것도 움직이지 않으면 점이 0개인 것이 정상입니다.
- 최대 거리는 약 9 m, 레이더는 초당 10프레임입니다.
- Windows에서 OpenCV로 Gemini 2 RGB를 직접 열면 검은 화면만 나옵니다. 그래서 Orbbec SDK(`pyorbbecsdk2`)로 영상을 받습니다.
- 화면이 "NO RADAR DATA"이면 COM 포트 번호, USB 연결, 다른 프로그램(mmWave Demo Visualizer 등)이 포트를 쓰고 있지 않은지 확인하세요.
