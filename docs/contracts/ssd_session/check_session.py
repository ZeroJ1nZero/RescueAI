"""
SSD 세션 폴더 규격 검사기 (fire-vision-normalized-v1)

임베디드 → 서버로 넘기는 세션 폴더가 README.md의 규격을 지키는지 검사합니다.
표준 라이브러리만 사용하므로 서버·임베디드 어느 가상환경에서도, 다른 파트 코드 없이 실행됩니다.

  python check_session.py <세션 폴더>            # 규격 검사
  python check_session.py <세션 폴더> --no-hash  # sha256 재계산 생략 (큰 세션을 빠르게)

종료 코드: 0 = 통과, 1 = 규격 위반, 2 = 사용법 오류
"""

import argparse
import ast
import hashlib
import json
import struct
import sys
from pathlib import Path

FORMAT = "fire-vision-normalized-v1"
STREAMS = ("rgb", "depth", "accel", "gyro")


def sha256_file(path: Path) -> str:
    h = hashlib.sha256()
    with open(path, "rb") as f:
        for chunk in iter(lambda: f.read(1 << 20), b""):
            h.update(chunk)
    return h.hexdigest()


def read_npy_header(path: Path) -> dict:
    """.npy 헤더(dtype·shape·order)만 읽는다. numpy 없이 동작."""
    with open(path, "rb") as f:
        if f.read(6) != b"\x93NUMPY":
            raise ValueError("npy 파일이 아닙니다")
        major = f.read(2)[0]
        size = struct.unpack("<H" if major == 1 else "<I", f.read(2 if major == 1 else 4))[0]
        header = ast.literal_eval(f.read(size).decode("latin1"))
    return header


def check(root: Path, verify_hash: bool) -> list:
    errors = []
    err = errors.append

    mpath = root / "manifest.json"
    if not mpath.is_file():
        return [f"manifest.json이 없습니다: {root}"]
    try:
        manifest = json.loads(mpath.read_text(encoding="utf-8"))
    except (UnicodeDecodeError, json.JSONDecodeError) as e:
        return [f"manifest.json을 읽을 수 없습니다: {e}"]

    if manifest.get("format") != FORMAT:
        err(f"format이 {FORMAT!r}가 아닙니다: {manifest.get('format')!r}")
    if manifest.get("extraction", {}).get("complete") is not True:
        err("extraction.complete가 true가 아닙니다 (추출이 끝나지 않은 세션)")

    streams = manifest.get("streams")
    if not isinstance(streams, dict):
        return errors + ["streams 객체가 없습니다"]
    for key in STREAMS:
        if not isinstance(streams.get(key), list):
            err(f"streams.{key}가 배열이 아닙니다 (비어 있어도 [] 로 있어야 함)")
    rgb = streams.get("rgb") or []
    if not rgb:
        err("streams.rgb가 비어 있습니다 (RGB 프레임 최소 1개 필요)")

    for key in STREAMS:
        rows = streams.get(key) if isinstance(streams.get(key), list) else []
        prev = None
        for i, row in enumerate(rows):
            where = f"streams.{key}[{i}]"
            t = row.get("timestamp_ns") if isinstance(row, dict) else None
            if type(t) is not int or t < 0:
                err(f"{where}.timestamp_ns가 0 이상의 정수가 아닙니다: {t!r}")
                continue
            if prev is not None and t < prev:
                err(f"{where}.timestamp_ns가 앞 항목보다 작습니다 (시간순 정렬 필요)")
            prev = t
            if key in ("accel", "gyro"):
                v = row.get("value")
                if not (isinstance(v, list) and len(v) == 3 and all(isinstance(x, (int, float)) for x in v)):
                    err(f"{where}.value가 숫자 3개 배열이 아닙니다: {v!r}")
                continue
            # rgb / depth: 파일 항목
            rel = row.get("path")
            if not isinstance(rel, str) or not rel:
                err(f"{where}.path가 없습니다")
                continue
            p = (root / rel).resolve()
            if not p.is_relative_to(root):
                err(f"{where}.path가 세션 폴더 밖을 가리킵니다: {rel}")
                continue
            if not p.is_file():
                err(f"{where}.path 파일이 없습니다: {rel}")
                continue
            if verify_hash and "sha256" in row and sha256_file(p) != row["sha256"]:
                err(f"{where}.sha256이 파일과 다릅니다: {rel}")
            if key == "rgb":
                try:
                    h = read_npy_header(p)
                except (ValueError, SyntaxError, OSError) as e:
                    err(f"{where} npy 헤더를 읽을 수 없습니다 ({rel}): {e}")
                    continue
                shape = tuple(h.get("shape", ()))
                if h.get("descr") != "|u1":
                    err(f"{where} dtype이 uint8이 아닙니다: {h.get('descr')} ({rel})")
                if len(shape) != 3 or shape[2] != 3:
                    err(f"{where} shape이 (H, W, 3)이 아닙니다: {shape} ({rel})")
                elif ("width" in row and row["width"] != shape[1]) or ("height" in row and row["height"] != shape[0]):
                    err(f"{where} width/height가 배열 크기와 다릅니다: {row.get('width')}x{row.get('height')} vs {shape[1]}x{shape[0]}")
                if row.get("normalized_encoding", "rgb8") != "rgb8":
                    err(f"{where}.normalized_encoding이 rgb8이 아닙니다: {row.get('normalized_encoding')}")
    return errors


def main() -> int:
    ap = argparse.ArgumentParser(description=f"SSD 세션 폴더 규격({FORMAT}) 검사")
    ap.add_argument("session", help="세션 폴더 (manifest.json이 있는 폴더)")
    ap.add_argument("--no-hash", action="store_true", help="sha256 재계산 생략")
    args = ap.parse_args()

    root = Path(args.session).resolve()
    if not root.is_dir():
        print(f"[오류] 폴더가 아닙니다: {root}")
        return 2
    errors = check(root, verify_hash=not args.no_hash)
    if errors:
        print(f"[실패] 규격 위반 {len(errors)}건 — {root}")
        for e in errors[:50]:
            print(f"  - {e}")
        if len(errors) > 50:
            print(f"  ... 외 {len(errors) - 50}건")
        return 1
    m = json.loads((root / "manifest.json").read_text(encoding="utf-8"))["streams"]
    print(f"[통과] {root}")
    print("  " + ", ".join(f"{k} {len(m[k])}개" for k in STREAMS))
    return 0


if __name__ == "__main__":
    sys.exit(main())
