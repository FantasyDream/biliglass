#!/usr/bin/env python3
"""BiliGlass dual-theme UI capture helpers.

Configuration is read from BILIGLASS_* environment variables so the library can
be reused by repository scripts without hard-coded temporary or date paths.
"""

import fnmatch
import json
import os
import re
import shlex
import shutil
import struct
import subprocess
import sys
import time
import xml.etree.ElementTree as ET
import zlib

_REPO_ROOT = os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))


def _env(name, default):
    value = os.environ.get(name)
    return default if value in (None, "") else value


_DEFAULT_ADB = os.path.expanduser("~/.local/share/biliglass-tools/sdk/platform-tools/adb")
ADB = _env(
    "BILIGLASS_ADB",
    _DEFAULT_ADB if os.path.exists(_DEFAULT_ADB) else (shutil.which("adb") or "adb"),
)
SERIAL = _env("BILIGLASS_SERIAL", "emulator-5554")
PKG = _env("BILIGLASS_PKG", "dev.biliglass.debug")
OUT_DIR = _env(
    "BILIGLASS_SHOT_DIR",
    os.path.join(
        _REPO_ROOT,
        "docs",
        "screenshots",
        f"biliglass-all-{time.strftime('%Y%m%d')}",
    ),
)
INDEX = os.path.join(OUT_DIR, "index.jsonl")
ERROR_LOG = _env("BILIGLASS_ERROR_LOG", os.path.join(OUT_DIR, "errors.log"))
LEGACY_INDEX = _env(
    "BILIGLASS_LEGACY_INDEX",
    os.path.join(
        _REPO_ROOT,
        "docs",
        "screenshots",
        "biliglass-all-20261226",
        "index.jsonl",
    ),
)
FORCE = os.environ.get("BILIGLASS_FORCE") == "1"
SELF_MID = int(_env("BILIGLASS_SELF_MID", "0"))
SELF_NAME = _env("BILIGLASS_SELF_NAME", "")
STATE_FILTER = os.environ.get("BILIGLASS_STATE_FILTER", "")
STATE_FILTERS = tuple(part.strip() for part in STATE_FILTER.split(",") if part.strip())


def _load_legacy_descriptions():
    result = {}
    try:
        with open(LEGACY_INDEX, encoding="utf-8") as f:
            for line in f:
                try:
                    rec = json.loads(line)
                    stem = rec.get("file", "").removesuffix(".png")
                    if stem and rec.get("desc"):
                        result[stem] = rec["desc"]
                except Exception:
                    pass
    except FileNotFoundError:
        pass
    return result


LEGACY_DESC = _load_legacy_descriptions()


def derive_state_theme(filename, theme=None):
    stem = filename[:-4] if filename.endswith(".png") else filename
    if theme and stem.endswith(f"-{theme}"):
        return stem[: -(len(theme) + 1)], theme
    for known in ("light", "dark", "black"):
        suffix = f"-{known}"
        if stem.endswith(suffix):
            return stem[: -len(suffix)], known
    return stem, theme


def should_capture_state(name):
    state = name[:-4] if name.endswith(".png") else name
    if not STATE_FILTERS:
        return True
    return any(fnmatch.fnmatchcase(state, pattern) for pattern in STATE_FILTERS)


def adb(*args, binary=False, check=True, timeout=45):
    r = subprocess.run(
        [ADB, "-s", SERIAL, *args],
        stdout=subprocess.PIPE,
        stderr=subprocess.PIPE,
        timeout=timeout,
    )
    if check and r.returncode != 0:
        raise RuntimeError(
            f'adb {" ".join(args)} failed ({r.returncode}): '
            f'{r.stderr.decode("utf-8", "ignore")[:500]}'
        )
    return r.stdout if binary else r.stdout.decode("utf-8", "ignore")


def sleep(s=1.0):
    time.sleep(s)


def resumed():
    out = adb("shell", "dumpsys", "activity", "activities")
    m = re.search(r"topResumedActivity=ActivityRecord\{\S+ u\d+ ([^ ]+)", out)
    if not m:
        m = re.search(r"mResumedActivity: ActivityRecord\{\S+ u\d+ ([^ }]+)", out)
    return m.group(1) if m else ""


def ensure_app(wait=3.0):
    r = resumed()
    if not r.startswith(PKG + "/"):
        adb("shell", "am", "start", "-n", f"{PKG}/dev.biliglass.MainActivity")
        sleep(wait)
    return resumed()


def restart_app(wait=6.0):
    adb("shell", "am", "force-stop", PKG)
    adb("shell", "am", "start", "-W", "-n", f"{PKG}/dev.biliglass.MainActivity")
    sleep(wait)
    return ensure_app()


def dump_xml(retries=4):
    for i in range(retries):
        try:
            adb("shell", "uiautomator", "dump", "/sdcard/window.xml", timeout=25)
            xml = adb("exec-out", "cat", "/sdcard/window.xml")
            return ET.fromstring(xml)
        except Exception as exc:
            print(f"XML dump retry {i + 1}: {exc}", file=sys.stderr)
            time.sleep(0.8)
    return None


def parse_nodes(root=None):
    root = root if root is not None else dump_xml()
    if root is None:
        return []
    nodes = []
    for idx, n in enumerate(root.iter("node")):
        b = n.attrib.get("bounds", "")
        m = re.match(r"\[(\d+),(\d+)\]\[(\d+),(\d+)\]", b)
        if not m:
            continue
        x1, y1, x2, y2 = map(int, m.groups())
        nodes.append(
            {
                "idx": idx,
                "text": n.attrib.get("text", ""),
                "desc": n.attrib.get("content-desc", ""),
                "rid": n.attrib.get("resource-id", ""),
                "cls": n.attrib.get("class", ""),
                "clickable": n.attrib.get("clickable") == "true",
                "selected": n.attrib.get("selected") == "true",
                "checked": n.attrib.get("checked") == "true",
                "bounds": (x1, y1, x2, y2),
                "center": ((x1 + x2) // 2, (y1 + y2) // 2),
            }
        )
    return nodes


def ui_texts(nodes=None):
    nodes = nodes if nodes is not None else parse_nodes()
    out = []
    for n in nodes:
        for key in ("text", "desc"):
            v = n[key].strip()
            if v and v not in out:
                out.append(v)
    return out


def dump_ui(include_empty=False):
    for n in parse_nodes():
        if not include_empty and not (n["text"] or n["desc"] or n["rid"]):
            continue
        flags = []
        if n["clickable"]:
            flags.append("click")
        if n["selected"]:
            flags.append("sel")
        if n["checked"]:
            flags.append("chk")
        print(
            f"{n['idx']:4} {n['bounds']} {'/'.join(flags):12} "
            f"text={n['text']!r} desc={n['desc']!r} rid={n['rid']!r}"
        )


def find_node(
    target,
    role="any",
    exact=False,
    clickable_only=False,
    prefer_clickable=False,
    xmin=0,
    xmax=1080,
    ymin=0,
    ymax=2400,
    index=0,
):
    nodes = parse_nodes()
    matches = []
    for n in nodes:
        vals = [n["text"], n["desc"], n["rid"]] if role == "any" else [n[role]]
        for val in vals:
            if not val:
                continue
            ok = (val == target) if exact else (target in val)
            if not ok:
                continue
            if clickable_only and not n["clickable"]:
                break
            x, y = n["center"]
            if not (xmin <= x <= xmax and ymin <= y <= ymax):
                break
            matches.append(n)
            break
    if not matches:
        return None
    if prefer_clickable:
        cm = [n for n in matches if n["clickable"]]
        if cm:
            matches = cm
    if index:
        return matches[index] if index < len(matches) else None
    return min(
        matches,
        key=lambda n: (n["bounds"][2] - n["bounds"][0])
        * (n["bounds"][3] - n["bounds"][1]),
    )


def wait_text(target, timeout=8.0, role="any", exact=False, **kw):
    t0 = time.time()
    while time.time() - t0 < timeout:
        n = find_node(target, role=role, exact=exact, **kw)
        if n:
            return n
        time.sleep(0.5)
    return None


def tap_node(n, note="", wait=1.0):
    if not n:
        raise RuntimeError("tap_node: no node")
    x, y = n["center"]
    adb("shell", "input", "tap", str(x), str(y))
    if note:
        print(f"tapped {note!r} at {x},{y}")
    sleep(wait)
    return n


def tap(
    target,
    role="any",
    exact=False,
    clickable_only=False,
    prefer_clickable=False,
    wait=1.2,
    note="",
    xmin=0,
    xmax=1080,
    ymin=0,
    ymax=2400,
    index=0,
):
    n = find_node(
        target,
        role=role,
        exact=exact,
        clickable_only=clickable_only,
        prefer_clickable=prefer_clickable,
        xmin=xmin,
        xmax=xmax,
        ymin=ymin,
        ymax=ymax,
        index=index,
    )
    if not n:
        raise RuntimeError(f"node not found: {role}={target!r}")
    tap_node(n, note or f"{role}={target}", wait)
    return n


def tap_text(target, exact=False, **kw):
    return tap(target, role="text", exact=exact, **kw)


def tap_desc(target, exact=False, **kw):
    return tap(target, role="desc", exact=exact, **kw)


def tap_rid(target, exact=True, **kw):
    return tap(target, role="rid", exact=exact, **kw)


def tap_xy(x, y, wait=1.0):
    adb("shell", "input", "tap", str(x), str(y))
    sleep(wait)


def back(n=1, wait=0.9):
    for _ in range(n):
        adb("shell", "input", "keyevent", "4")
        sleep(wait)


def home_key(wait=1.0):
    adb("shell", "input", "keyevent", "3")
    sleep(wait)


def swipe(x1, y1, x2, y2, duration=400, wait=1.2):
    adb("shell", "input", "swipe", str(x1), str(y1), str(x2), str(y2), str(duration))
    sleep(wait)


def scroll_up(fraction=0.75, wait=1.2):
    swipe(540, 1850, 540, int(1850 - 1400 * fraction), 450, wait)


def scroll_down(fraction=0.75, wait=1.2):
    swipe(540, 650, 540, int(650 + 1400 * fraction), 450, wait)


def scroll_to_top(times=3):
    for _ in range(times):
        swipe(540, 650, 540, 1900, 300, wait=0.4)


def deeplink(url, wait=3.5, ensure=True):
    if ensure:
        ensure_app()
    r = adb(
        "shell",
        "am",
        "start",
        "-W",
        "-a",
        "android.intent.action.VIEW",
        "-d",
        shlex.quote(url),
        "-p",
        PKG,
    )
    sleep(wait)
    return r


def return_home(wait=2.0):
    deeplink("bilibili://root", wait=wait)


def bottom_tab(label, wait=2.2):
    ensure_app(2.0)
    for _ in range(8):
        n = find_node(label, role="desc", exact=True, ymin=1950) or find_node(
            label, role="text", exact=True, ymin=1950
        )
        if n:
            tap_node(n, f"bottom:{label}", wait=wait)
            return n
        back(1, 0.6)
    raise RuntimeError(f"bottom tab not found: {label}")


def open_from_mine(menu, wait=3.2):
    bottom_tab("我的", wait=1.8)
    tap_text(menu, exact=True, wait=wait)


def set_night(dark, settle=0.55):
    adb("shell", "cmd", "uimode", "night", "yes" if dark else "no")
    sleep(settle)


def init_capture(reset=True):
    os.makedirs(OUT_DIR, exist_ok=True)
    if reset:
        with open(INDEX, "w", encoding="utf-8"):
            pass
    with open(ERROR_LOG, "a", encoding="utf-8"):
        pass


def log_error(label, exc):
    msg = (
        f"{time.strftime('%Y-%m-%d %H:%M:%S')} [{label}] "
        f"{type(exc).__name__}: {exc}\n"
    )
    with open(ERROR_LOG, "a", encoding="utf-8") as f:
        f.write(msg)
    print("ERR", msg.strip())


def safe(label, fn):
    try:
        return fn()
    except Exception as exc:
        log_error(label, exc)
        return None


_PNG_SIGNATURE = b"\x89PNG\r\n\x1a\n"


def _decode_png_bytes(data):
    if not data.startswith(_PNG_SIGNATURE):
        raise ValueError("not a PNG file")
    pos = len(_PNG_SIGNATURE)
    width = height = bit_depth = color_type = interlace = None
    idat = bytearray()
    while pos + 8 <= len(data):
        length, chunk_type = struct.unpack(">I4s", data[pos : pos + 8])
        pos += 8
        chunk_data = data[pos : pos + length]
        if len(chunk_data) != length:
            raise ValueError("truncated PNG chunk")
        pos += length
        pos += 4
        if chunk_type == b"IHDR":
            (
                width,
                height,
                bit_depth,
                color_type,
                _compression,
                _filter_method,
                interlace,
            ) = struct.unpack(">IIBBBBB", chunk_data[:13])
        elif chunk_type == b"IDAT":
            idat.extend(chunk_data)
        elif chunk_type == b"IEND":
            break
    if width is None or height is None:
        raise ValueError("PNG missing IHDR")
    if bit_depth != 8:
        raise ValueError(f"unsupported PNG bit depth: {bit_depth}")
    if color_type == 2:
        bpp = 3
    elif color_type == 6:
        bpp = 4
    else:
        raise ValueError(f"unsupported PNG color type: {color_type}")
    if interlace != 0:
        raise ValueError("interlaced PNG is not supported")
    raw = zlib.decompress(bytes(idat))
    stride = width * bpp
    expected = height * (stride + 1)
    if len(raw) < expected:
        raise ValueError("truncated PNG image data")
    rows = []
    prev = bytearray(stride)
    offset = 0
    for _ in range(height):
        filter_type = raw[offset]
        offset += 1
        row = bytearray(raw[offset : offset + stride])
        offset += stride
        if filter_type == 0:
            pass
        elif filter_type == 1:
            for i in range(bpp, stride):
                row[i] = (row[i] + row[i - bpp]) & 0xFF
        elif filter_type == 2:
            for i in range(stride):
                row[i] = (row[i] + prev[i]) & 0xFF
        elif filter_type == 3:
            for i in range(stride):
                left = row[i - bpp] if i >= bpp else 0
                row[i] = (row[i] + ((left + prev[i]) >> 1)) & 0xFF
        elif filter_type == 4:
            for i in range(stride):
                a = row[i - bpp] if i >= bpp else 0
                b = prev[i]
                c = prev[i - bpp] if i >= bpp else 0
                p = a + b - c
                pa = p - a
                pb = p - b
                pc = p - c
                if pa < 0:
                    pa = -pa
                if pb < 0:
                    pb = -pb
                if pc < 0:
                    pc = -pc
                if pa <= pb and pa <= pc:
                    predictor = a
                elif pb <= pc:
                    predictor = b
                else:
                    predictor = c
                row[i] = (row[i] + predictor) & 0xFF
        else:
            raise ValueError(f"unsupported PNG filter type: {filter_type}")
        rows.append(row)
        prev = row
    return width, height, color_type, rows


def _encode_png_bytes(width, height, color_type, rows):
    raw = bytearray()
    for row in rows:
        raw.append(0)
        raw.extend(row)
    compressed = zlib.compress(bytes(raw), 6)

    def chunk(chunk_type, payload):
        crc = zlib.crc32(chunk_type + payload) & 0xFFFFFFFF
        return (
            struct.pack(">I", len(payload))
            + chunk_type
            + payload
            + struct.pack(">I", crc)
        )

    ihdr = struct.pack(">IIBBBBB", width, height, 8, color_type, 0, 0, 0)
    return (
        _PNG_SIGNATURE
        + chunk(b"IHDR", ihdr)
        + chunk(b"IDAT", compressed)
        + chunk(b"IEND", b"")
    )


def _redact_png_bytes(data, box=None):
    if box is None:
        box = (0.14, 0.25, 0.86, 0.56)
    width, height, color_type, rows = _decode_png_bytes(data)
    x0f, y0f, x1f, y1f = box
    x0 = max(0, min(width, int(round(x0f * width))))
    x1 = max(0, min(width, int(round(x1f * width))))
    y0 = max(0, min(height, int(round(y0f * height))))
    y1 = max(0, min(height, int(round(y1f * height))))
    if x1 < x0:
        x0, x1 = x1, x0
    if y1 < y0:
        y0, y1 = y1, y0
    bpp = 3 if color_type == 2 else 4
    count = (x1 - x0) * bpp
    if bpp == 4:
        fill = bytes((0, 0, 0, 255)) * (x1 - x0)
    else:
        fill = bytes(count)
    start = x0 * bpp
    end = start + count
    for y in range(y0, y1):
        rows[y][start:end] = fill
    return _encode_png_bytes(width, height, color_type, rows)


def redact_png_file(src_path, dst_path, box=None):
    with open(src_path, "rb") as f:
        data = f.read()
    redacted = _redact_png_bytes(data, box=box)
    with open(dst_path, "wb") as f:
        f.write(redacted)
    return dst_path


def _append_index(filename, desc, theme, data_len, texts, activity):
    state, derived_theme = derive_state_theme(filename, theme)
    rec = {
        "file": filename,
        "state": state,
        "theme": derived_theme,
        "desc": desc,
        "captured_at": time.strftime("%Y-%m-%d %H:%M:%S"),
        "activity": activity,
        "bytes": data_len,
        "texts": (texts or [])[:80],
    }
    os.makedirs(OUT_DIR, exist_ok=True)
    with open(INDEX, "a", encoding="utf-8") as f:
        f.write(json.dumps(rec, ensure_ascii=False) + "\n")


def _shot_file(filename, desc, theme, verify=True, texts=None):
    state, derived_theme = derive_state_theme(filename, theme)
    if not should_capture_state(state):
        print(f"skip filtered {state}")
        return None
    path = os.path.join(OUT_DIR, filename)
    if os.path.exists(path) and not FORCE:
        print(f"skip existing {path}")
        return path
    if verify:
        activity = resumed()
        if not activity.startswith(PKG + "/"):
            raise RuntimeError(
                f"refusing screenshot {filename}: resumed activity is {activity}"
            )
    else:
        activity = resumed()
    data = adb("exec-out", "screencap", "-p", binary=True)
    os.makedirs(OUT_DIR, exist_ok=True)
    with open(path, "wb") as f:
        f.write(data)
    _append_index(filename, desc, derived_theme, len(data), texts, activity)
    print(f"shot {path} ({len(data)} bytes)")
    return path


def capture_state(
    name,
    desc=None,
    wait=0.0,
    require=None,
    timeout=8.0,
    skip_existing=None,
):
    """Capture matching light and dark screenshots with the same live UI state."""
    if name.endswith(".png"):
        name = name[:-4]
    if not should_capture_state(name):
        print(f"skip filtered {name}")
        return None
    if desc is None:
        desc = LEGACY_DESC.get(name, name)
    light_name = f"{name}-light.png"
    dark_name = f"{name}-dark.png"
    should_skip = (not FORCE) if skip_existing is None else skip_existing
    if (
        should_skip
        and os.path.exists(os.path.join(OUT_DIR, light_name))
        and os.path.exists(os.path.join(OUT_DIR, dark_name))
    ):
        print(f"skip existing {name}")
        return None
    if wait:
        sleep(wait)
    if require and not wait_text(require, timeout=timeout):
        raise RuntimeError(f"required text missing: {require!r}")
    texts = ui_texts()
    set_night(False, 0.45)
    light_path = _shot_file(light_name, desc or name, "light", texts=texts)
    set_night(True, 0.65)
    dark_path = _shot_file(dark_name, desc or name, "dark", texts=texts)
    set_night(False, 0.45)
    return light_path, dark_path


def _capture_redacted_file(
    filename,
    desc,
    theme,
    box=None,
    verify=True,
    texts=None,
):
    state, derived_theme = derive_state_theme(filename, theme)
    if not should_capture_state(state):
        print(f"skip filtered {state}")
        return None
    path = os.path.join(OUT_DIR, filename)
    if os.path.exists(path) and not FORCE:
        print(f"skip existing {path}")
        return path
    if verify:
        activity = resumed()
        if not activity.startswith(PKG + "/"):
            raise RuntimeError(
                f"refusing screenshot {filename}: resumed activity is {activity}"
            )
    else:
        activity = resumed()
    raw = adb("exec-out", "screencap", "-p", binary=True)
    redacted = _redact_png_bytes(raw, box=box)
    os.makedirs(OUT_DIR, exist_ok=True)
    with open(path, "wb") as f:
        f.write(redacted)
    _append_index(
        filename, desc, derived_theme, len(redacted), texts, activity
    )
    print(f"shot {path} ({len(redacted)} bytes, redacted)")
    return path


def capture_redacted_pair(name, desc, box=None, wait=0.0):
    """Capture light/dark screenshots with a redacted region never persisted raw."""
    if name.endswith(".png"):
        name = name[:-4]
    if not should_capture_state(name):
        print(f"skip filtered {name}")
        return None
    if desc is None:
        desc = LEGACY_DESC.get(name, name)
    light_name = f"{name}-light.png"
    dark_name = f"{name}-dark.png"
    if (
        not FORCE
        and os.path.exists(os.path.join(OUT_DIR, light_name))
        and os.path.exists(os.path.join(OUT_DIR, dark_name))
    ):
        print(f"skip existing {name}")
        return None
    if wait:
        sleep(wait)
    texts = ui_texts()
    set_night(False, 0.45)
    light_path = _capture_redacted_file(
        light_name, desc or name, "light", box=box, texts=texts
    )
    set_night(True, 0.65)
    dark_path = _capture_redacted_file(
        dark_name, desc or name, "dark", box=box, texts=texts
    )
    set_night(False, 0.45)
    return light_path, dark_path


def gallery(theme="light", large=False, wait=1.5):
    adb(
        "shell",
        "am",
        "start",
        "-n",
        f"{PKG}/dev.biliglass.gallery.GalleryActivity",
        "--es",
        "theme",
        theme,
        "--ez",
        "largeFont",
        "true" if large else "false",
    )
    sleep(wait)


def capture_gallery(name, desc, large=False, include_black=False, wait=1.5):
    results = []
    gallery("light", large=large, wait=wait)
    texts = ui_texts()
    results.append(_shot_file(f"{name}-light.png", desc, "light", texts=texts))
    gallery("dark", large=large, wait=wait)
    results.append(_shot_file(f"{name}-dark.png", desc, "dark", texts=texts))
    if include_black:
        gallery("black", large=large, wait=wait)
        results.append(_shot_file(f"{name}-black.png", desc, "black", texts=texts))
    gallery("light", large=large, wait=wait)
    return results
