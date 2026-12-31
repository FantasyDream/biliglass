#!/usr/bin/env python3
"""Automated dual-theme BiliGlass UI screenshot runner."""

import argparse
import collections
import datetime
import hashlib
import json
import os
import re
import shlex
import shutil
import struct
import subprocess
import sys
import tempfile
import time
import zlib

REPO_ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
LIB_DIR = os.path.join(REPO_ROOT, "scripts", "screenshot_lib")
DEFAULT_LEGACY_INDEX = os.path.join(
    REPO_ROOT, "docs", "screenshots", "biliglass-all-20261226", "index.jsonl"
)
DEFAULT_CATALOG = os.path.join(LIB_DIR, "state_catalog.json")
DEFAULT_APK = os.path.join(
    REPO_ROOT, "app", "build", "outputs", "apk", "debug", "app-debug.apk"
)
DEFAULT_SDK_CANDIDATES = [
    os.path.expanduser("~/.local/share/biliglass-tools/sdk"),
    os.path.expanduser("~/Library/Android/sdk"),
]
DESC_OVERRIDES = {
    "29b-live-room-settings-scroll1": "直播间 · 设置面板（滚动一）",
    "29c-live-room-settings-scroll2": "直播间 · 设置面板（滚动二）",
    "29d-live-room-settings-scroll3": "直播间 · 设置面板（滚动三）",
    "97e-settings-privacy-bottom": "设置 · 隐私与过滤 · 底部（最低点赞比例等）",
}
PNG_CHANNELS = {0: 1, 2: 3, 3: 1, 4: 2, 6: 4}


def log(message):
    print(message, flush=True)


def sha256_file(path):
    digest = hashlib.sha256()
    with open(path, "rb") as handle:
        for chunk in iter(lambda: handle.read(1024 * 1024), b""):
            digest.update(chunk)
    return digest.hexdigest()


def resolve_sdk_root():
    for var in ("ANDROID_HOME", "ANDROID_SDK_ROOT"):
        value = os.environ.get(var)
        if value and os.path.isdir(value):
            return value
    for candidate in DEFAULT_SDK_CANDIDATES:
        if os.path.isdir(candidate):
            return candidate
    return None


def resolve_adb(explicit=None):
    candidates = []
    if explicit:
        candidates.append(explicit)
    if os.environ.get("BILIGLASS_ADB"):
        candidates.append(os.environ["BILIGLASS_ADB"])
    sdk_root = resolve_sdk_root()
    if sdk_root:
        candidates.append(os.path.join(sdk_root, "platform-tools", "adb"))
    found = shutil.which("adb")
    if found:
        candidates.append(found)
    for candidate in candidates:
        if candidate and os.path.isfile(candidate) and os.access(candidate, os.X_OK):
            return os.path.abspath(candidate)
    for candidate in candidates:
        if candidate:
            return candidate
    return os.path.expanduser("~/.local/share/biliglass-tools/sdk/platform-tools/adb")


def resolve_emulator(adb_path):
    candidates = []
    if adb_path:
        sdk_root = os.path.dirname(os.path.dirname(os.path.abspath(adb_path)))
        candidates.append(os.path.join(sdk_root, "emulator", "emulator"))
    sdk_root = resolve_sdk_root()
    if sdk_root:
        candidates.append(os.path.join(sdk_root, "emulator", "emulator"))
    found = shutil.which("emulator")
    if found:
        candidates.append(found)
    for candidate in candidates:
        if candidate and os.path.isfile(candidate) and os.access(candidate, os.X_OK):
            return candidate
    return None


def adb_cmd(adb, serial, *args, binary=False, timeout=90, check=False, env=None):
    command = [adb]
    if serial:
        command.extend(["-s", serial])
    command.extend(args)
    try:
        result = subprocess.run(
            command,
            stdout=subprocess.PIPE,
            stderr=subprocess.PIPE,
            timeout=timeout,
            env=env,
        )
    except subprocess.TimeoutExpired as exc:
        if check:
            raise RuntimeError(f"adb timeout: {' '.join(args)}") from exc
        return b"" if binary else ""
    if check and result.returncode != 0:
        stderr = result.stderr.decode("utf-8", "ignore")[:500]
        raise RuntimeError(
            f"adb {' '.join(args)} failed ({result.returncode}): {stderr}"
        )
    return result.stdout if binary else result.stdout.decode("utf-8", "ignore")


def list_devices(adb):
    output = adb_cmd(adb, None, "devices")
    devices = {}
    for line in output.splitlines()[1:]:
        parts = line.split()
        if len(parts) >= 2:
            devices[parts[0]] = parts[1]
    return devices


def wait_for_device(adb, serial, timeout):
    deadline = time.time() + timeout
    while time.time() < deadline:
        devices = list_devices(adb)
        if devices.get(serial) == "device":
            return True
        time.sleep(1.5)
    return False


def start_emulator(adb, serial, avd, timeout, out_dir):
    emulator = resolve_emulator(adb)
    if not emulator:
        raise RuntimeError("未找到 emulator 可执行文件，无法自动启动模拟器")
    if not avd:
        raise RuntimeError("未指定 AVD 名称")
    log_path = os.path.join(out_dir, "emulator.log")
    log(f"启动模拟器 AVD={avd}，日志: {log_path}")
    handle = open(log_path, "ab")
    process = subprocess.Popen(
        [
            emulator,
            "-avd",
            avd,
            "-no-window",
            "-no-audio",
            "-no-boot-anim",
            "-gpu",
            "swiftshader_indirect",
        ],
        stdout=handle,
        stderr=subprocess.STDOUT,
        start_new_session=True,
    )
    if not wait_for_device(adb, serial, 90):
        process.poll()
        raise RuntimeError(
            f"模拟器 {serial} 未上线，请查看 {log_path} 或手动启动后重试"
        )
    deadline = time.time() + timeout
    while time.time() < deadline:
        try:
            booted = adb_cmd(
                adb, serial, "shell", "getprop", "sys.boot_completed", timeout=15
            ).strip()
        except Exception:
            booted = ""
        if booted == "1":
            break
        time.sleep(2.0)
    else:
        raise RuntimeError(f"模拟器启动超时（{timeout}s）")
    adb_cmd(adb, serial, "shell", "input", "keyevent", "82")
    adb_cmd(adb, serial, "shell", "wm", "dismiss-keyguard")
    time.sleep(2.0)
    return process


def state_theme_for_file(filename):
    if not filename.endswith(".png"):
        raise ValueError(f"not a png: {filename}")
    stem = filename[:-4]
    for suffix, theme in (("-light", "light"), ("-dark", "dark"), ("-black", "black")):
        if stem.endswith(suffix):
            return stem[: -len(suffix)], theme
    raise ValueError(f"cannot infer theme from filename: {filename}")


def natural_key(filename):
    parts = []
    for token in re.split(r"(\d+)", filename):
        if not token:
            continue
        if token.isdigit():
            parts.append((0, int(token), ""))
        else:
            parts.append((1, 0, token.lower()))
    return parts


def load_legacy_descs(path):
    result = {}
    if not path or not os.path.exists(path):
        return result
    try:
        with open(path, encoding="utf-8") as handle:
            for line in handle:
                try:
                    record = json.loads(line)
                except Exception:
                    continue
                stem = record.get("file", "").removesuffix(".png")
                if stem and record.get("desc"):
                    result[stem] = record["desc"]
    except OSError:
        pass
    return result


def rebuild_index(out_dir, legacy_index):
    index_path = os.path.join(out_dir, "index.jsonl")
    latest = {}
    order = 0
    if os.path.exists(index_path):
        with open(index_path, encoding="utf-8") as handle:
            for line in handle:
                order += 1
                try:
                    record = json.loads(line)
                except Exception:
                    continue
                filename = record.get("file")
                if not filename:
                    continue
                stamp = (record.get("captured_at") or "", order)
                previous = latest.get(filename)
                if previous is None or stamp >= previous[0]:
                    latest[filename] = (stamp, record)
    legacy = load_legacy_descs(legacy_index)
    pngs = [name for name in os.listdir(out_dir) if name.endswith(".png")]
    pngs.sort(key=natural_key)
    output = []
    for filename in pngs:
        path = os.path.join(out_dir, filename)
        state, theme = state_theme_for_file(filename)
        record = latest.get(filename, (None, {}))[1]
        desc = record.get("desc")
        if state in DESC_OVERRIDES:
            desc = DESC_OVERRIDES[state]
        if not desc or desc == state:
            desc = legacy.get(state) or desc
        if not desc or desc == state:
            desc = state
        captured_at = record.get("captured_at") or time.strftime(
            "%Y-%m-%d %H:%M:%S", time.localtime(os.path.getmtime(path))
        )
        activity = record.get(
            "activity", "dev.biliglass.debug/dev.biliglass.MainActivity"
        )
        new_record = {
            "file": filename,
            "state": state,
            "theme": theme,
            "desc": desc,
            "captured_at": captured_at,
            "activity": activity,
            "bytes": os.path.getsize(path),
            "texts": record.get("texts", []),
        }
        output.append(new_record)
    with open(index_path, "w", encoding="utf-8") as handle:
        for record in output:
            handle.write(json.dumps(record, ensure_ascii=False) + "\n")
    return output


def validate_png(path):
    with open(path, "rb") as handle:
        data = handle.read()
    if not data:
        return None, "empty file"
    signature = b"\x89PNG\r\n\x1a\n"
    if data[:8] != signature:
        return None, "bad PNG signature"
    pos = 8
    idat = []
    width = height = bit_depth = color_type = None
    ended = False
    try:
        while pos + 8 <= len(data):
            length, kind = struct.unpack(">I4s", data[pos : pos + 8])
            pos += 8
            if pos + length + 4 > len(data):
                raise ValueError("truncated chunk")
            chunk = data[pos : pos + length]
            expected_crc = struct.unpack(">I", data[pos + length : pos + length + 4])[0]
            pos += length + 4
            actual_crc = zlib.crc32(kind + chunk) & 0xFFFFFFFF
            if actual_crc != expected_crc:
                raise ValueError(f"CRC mismatch in {kind.decode('latin1', 'ignore')}")
            if kind == b"IHDR":
                width, height, bit_depth, color_type, _, _, _ = struct.unpack(
                    ">IIBBBBB", chunk
                )
                if bit_depth != 8 or color_type not in PNG_CHANNELS:
                    raise ValueError(
                        f"unsupported PNG format depth={bit_depth} type={color_type}"
                    )
            elif kind == b"IDAT":
                idat.append(chunk)
            elif kind == b"IEND":
                ended = True
                break
        if not ended:
            raise ValueError("missing IEND")
        raw = zlib.decompress(b"".join(idat))
        expected_size = height * (
            1 + (width * PNG_CHANNELS[color_type] * bit_depth + 7) // 8
        )
        if len(raw) != expected_size:
            raise ValueError(f"decoded size {len(raw)} != expected {expected_size}")
        if pos != len(data):
            raise ValueError(f"trailing bytes: {len(data) - pos}")
    except Exception as exc:
        return None, str(exc)
    return (width, height), None


def load_catalog(path):
    if not path:
        return None
    with open(path, encoding="utf-8") as handle:
        data = json.load(handle)
    states = data.get("states")
    if not isinstance(states, dict) or not states:
        raise ValueError(f"invalid catalog: {path}")
    return {key: list(value) for key, value in states.items()}


def validate_output(out_dir, catalog_path):
    errors = []
    warnings = []
    index_path = os.path.join(out_dir, "index.jsonl")
    pngs = sorted(
        [name for name in os.listdir(out_dir) if name.endswith(".png")],
        key=natural_key,
    )
    if not pngs:
        errors.append(f"no PNG files in {out_dir}")
        return errors, warnings, {}
    if not os.path.exists(index_path):
        errors.append("index.jsonl missing")
        records = []
    else:
        records = []
        with open(index_path, encoding="utf-8") as handle:
            for line_number, line in enumerate(handle, 1):
                try:
                    records.append(json.loads(line))
                except Exception as exc:
                    errors.append(f"index.jsonl:{line_number}: {exc}")
        if len(records) != len(pngs):
            errors.append(f"index lines {len(records)} != PNG count {len(pngs)}")
        record_files = [record.get("file") for record in records]
        if len(set(record_files)) != len(record_files):
            errors.append("index.jsonl contains duplicate file entries")
        png_set = set(pngs)
        missing_records = sorted(png_set - set(record_files), key=natural_key)
        if missing_records:
            errors.append(f"PNG without index record: {missing_records[:10]}")
        stale_records = sorted(set(record_files) - png_set, key=natural_key)
        if stale_records:
            errors.append(f"index record without PNG: {stale_records[:10]}")
        for record in records:
            filename = record.get("file", "")
            if filename in png_set:
                actual = os.path.getsize(os.path.join(out_dir, filename))
                if record.get("bytes") != actual:
                    errors.append(f"{filename}: bytes field mismatch")
    dimensions = collections.Counter()
    hashes = collections.defaultdict(list)
    for filename in pngs:
        path = os.path.join(out_dir, filename)
        dims, error = validate_png(path)
        if error:
            errors.append(f"{filename}: {error}")
            continue
        dimensions[dims] += 1
        try:
            state, _ = state_theme_for_file(filename)
        except ValueError as exc:
            errors.append(str(exc))
            continue
        expected_dims = (2400, 1080) if state == "30-live-room-fullscreen" else (1080, 2400)
        # A video can follow the device orientation or switch to landscape.
        if state == "66-video-player-fullscreen" and dims == (2400, 1080):
            expected_dims = dims
        if dims != expected_dims:
            errors.append(
                f"{filename}: dimensions {dims[0]}x{dims[1]} != {expected_dims[0]}x{expected_dims[1]}"
            )
        digest = hashlib.md5()
        with open(path, "rb") as handle:
            for chunk in iter(lambda: handle.read(1024 * 1024), b""):
                digest.update(chunk)
        hashes[digest.hexdigest()].append(filename)
    duplicate_groups = [group for group in hashes.values() if len(group) > 1]
    if duplicate_groups:
        for group in duplicate_groups:
            warnings.append("identical PNGs: " + " == ".join(sorted(group)))
    states = collections.defaultdict(set)
    for filename in pngs:
        try:
            state, theme = state_theme_for_file(filename)
        except ValueError:
            continue
        states[state].add(theme)
    paired = sum(1 for themes in states.values() if themes == {"light", "dark"})
    single_theme = [
        (state, sorted(themes))
        for state, themes in states.items()
        if themes != {"light", "dark"}
    ]
    catalog = None
    if catalog_path:
        try:
            catalog = load_catalog(catalog_path)
        except Exception as exc:
            errors.append(f"cannot load catalog: {exc}")
    if catalog is not None:
        expected_files = {
            f"{state}-{theme}.png"
            for state, themes in catalog.items()
            for theme in themes
        }
        actual_files = set(pngs)
        missing = sorted(expected_files - actual_files, key=natural_key)
        extra = sorted(actual_files - expected_files, key=natural_key)
        if missing:
            missing_states = collections.defaultdict(list)
            for filename in missing:
                state, theme = state_theme_for_file(filename)
                missing_states[state].append(theme)
            errors.append(
                f"missing {len(missing)} screenshots across {len(missing_states)} states: "
                + ", ".join(
                    f"{state}[{'/'.join(sorted(themes))}]"
                    for state, themes in list(missing_states.items())[:20]
                )
            )
        if extra:
            warnings.append(
                f"{len(extra)} PNGs not in catalog: " + ", ".join(extra[:20])
            )
    stats = {
        "png": len(pngs),
        "states": len(states),
        "paired": paired,
        "single_theme": single_theme,
        "dimensions": dict(dimensions),
        "duplicate_groups": duplicate_groups,
        "catalog": catalog,
    }
    return errors, warnings, stats


class DeviceState:
    def __init__(self, adb, serial, package, out_dir):
        self.adb = adb
        self.serial = serial
        self.package = package
        self.work_dir = tempfile.mkdtemp(prefix="biliglass-shots-")
        os.chmod(self.work_dir, 0o700)
        self.prefs_path = None
        self.prefs_sha256 = None
        self.night_mode = None
        self.font_scale = None
        self.log_path = os.path.join(out_dir, "restore.log")

    def log(self, message):
        line = f"{time.strftime('%Y-%m-%d %H:%M:%S')} {message}"
        log(line)
        with open(self.log_path, "a", encoding="utf-8") as handle:
            handle.write(line + "\n")

    def backup(self):
        try:
            night_output = adb_cmd(
                self.adb,
                self.serial,
                "shell",
                "cmd",
                "uimode",
                "night",
                timeout=20,
            ).strip()
            self.night_mode = "yes" if night_output.lower().endswith("yes") else "no"
        except Exception as exc:
            self.log(f"读取夜间模式失败: {exc}")
        try:
            scale = adb_cmd(
                self.adb,
                self.serial,
                "shell",
                "settings",
                "get",
                "system",
                "font_scale",
                timeout=20,
            ).strip()
            self.font_scale = scale if scale and scale != "null" else None
        except Exception as exc:
            self.log(f"读取字体缩放失败: {exc}")
        try:
            data = adb_cmd(
                self.adb,
                self.serial,
                "exec-out",
                "run-as",
                self.package,
                "cat",
                "files/settings/device.preferences_pb",
                binary=True,
                timeout=30,
                check=True,
            )
            if not data:
                raise RuntimeError("empty preferences_pb")
            path = os.path.join(self.work_dir, "device.preferences_pb")
            with open(path, "wb") as handle:
                handle.write(data)
            os.chmod(path, 0o600)
            self.prefs_path = path
            self.prefs_sha256 = hashlib.sha256(data).hexdigest()
            self.log(
                f"已备份 device.preferences_pb（{len(data)} bytes），SHA-256={self.prefs_sha256}"
            )
        except Exception as exc:
            self.log(f"应用偏好备份跳过（非 debug 包或 run-as 不可用）: {exc}")
        self.log(
            f"采集前状态: night={self.night_mode}, font_scale={self.font_scale}, prefs={bool(self.prefs_path)}"
        )

    def restore(self):
        try:
            if self.night_mode in ("yes", "no"):
                adb_cmd(
                    self.adb,
                    self.serial,
                    "shell",
                    "cmd",
                    "uimode",
                    "night",
                    self.night_mode,
                    timeout=20,
                )
            if self.font_scale:
                adb_cmd(
                    self.adb,
                    self.serial,
                    "shell",
                    "settings",
                    "put",
                    "system",
                    "font_scale",
                    self.font_scale,
                    timeout=20,
                )
            if self.prefs_path and os.path.exists(self.prefs_path):
                remote = "/data/local/tmp/biliglass_device_preferences_pb"
                adb_cmd(
                    self.adb,
                    self.serial,
                    "push",
                    self.prefs_path,
                    remote,
                    timeout=30,
                    check=True,
                )
                command = (
                    f"run-as {shlex.quote(self.package)} sh -c "
                    f"'cat {remote} > files/settings/device.preferences_pb'"
                )
                adb_cmd(
                    self.adb,
                    self.serial,
                    "shell",
                    command,
                    timeout=30,
                    check=True,
                )
                adb_cmd(
                    self.adb,
                    self.serial,
                    "shell",
                    "rm",
                    "-f",
                    remote,
                    timeout=20,
                )
                output = adb_cmd(
                    self.adb,
                    self.serial,
                    "shell",
                    "run-as",
                    self.package,
                    "sha256sum",
                    "files/settings/device.preferences_pb",
                    timeout=20,
                    check=True,
                )
                digest = output.strip().split()[0] if output.strip() else ""
                if digest == self.prefs_sha256:
                    self.log(f"device.preferences_pb 已恢复并校验一致: {digest}")
                else:
                    self.log(
                        f"device.preferences_pb 恢复校验失败: device={digest} backup={self.prefs_sha256}"
                    )
            adb_cmd(
                self.adb,
                self.serial,
                "shell",
                "am",
                "force-stop",
                self.package,
                timeout=20,
            )
            adb_cmd(
                self.adb,
                self.serial,
                "shell",
                "am",
                "start",
                "-W",
                "-n",
                f"{self.package}/dev.biliglass.MainActivity",
                timeout=30,
            )
            self.log("已恢复采集前系统主题/字体设置并重启应用")
        except Exception as exc:
            self.log(f"恢复设备状态失败: {exc}")
        finally:
            shutil.rmtree(self.work_dir, ignore_errors=True)


def select_phases(plan_main, plan_extra, requested):
    ordered = []
    for name in plan_main.PHASES:
        ordered.append((name, plan_main.PHASES[name]))
    for name, function in plan_extra.STAGES:
        ordered.append((f"extra:{name}", function))
    aliases = {}
    for name, function in ordered:
        aliases[name] = (name, function)
        if name.startswith("extra:"):
            aliases[name.split(":", 1)[1]] = (name, function)
    if not requested or requested == ["all"]:
        return ordered
    tokens = []
    for item in requested:
        tokens.extend(part.strip() for part in item.split(",") if part.strip())
    selected = []
    seen = set()
    for token in tokens:
        if token == "all":
            return ordered
        if token not in aliases:
            raise SystemExit(
                f"未知 phase: {token}，可用: {', '.join(name for name, _ in ordered)}"
            )
        name, function = aliases[token]
        if name not in seen:
            selected.append((name, function))
            seen.add(name)
    return selected


def prepare_output(out_dir, fresh):
    os.makedirs(out_dir, exist_ok=True)
    if fresh:
        for name in os.listdir(out_dir):
            if name.endswith(".png") or name in (
                "index.jsonl",
                "errors.log",
                "restore.log",
                "emulator.log",
            ):
                target = os.path.join(out_dir, name)
                if os.path.isfile(target):
                    os.remove(target)


def maybe_build(args):
    if not args.build:
        return
    env = os.environ.copy()
    sdk_root = resolve_sdk_root()
    if sdk_root:
        env["ANDROID_HOME"] = sdk_root
        env["ANDROID_SDK_ROOT"] = sdk_root
    log("构建 Debug APK: ./gradlew :app:assembleDebug --console=plain")
    subprocess.run(
        [os.path.join(REPO_ROOT, "gradlew"), ":app:assembleDebug", "--console=plain"],
        cwd=REPO_ROOT,
        env=env,
        check=True,
    )


def preflight_device(args, adb, out_dir, started_emulator):
    devices = list_devices(adb)
    if devices.get(args.serial) != "device":
        if not args.start_emulator:
            raise RuntimeError(
                f"设备 {args.serial} 未连接，且已禁用自动启动（当前: {devices}）"
            )
        process = start_emulator(adb, args.serial, args.avd, args.emulator_timeout, out_dir)
        started_emulator[0] = process
    else:
        log(f"已连接设备 {args.serial}")
    if args.install:
        if not os.path.exists(args.apk):
            raise RuntimeError(f"APK 不存在: {args.apk}")
        log(f"安装 APK: {args.apk}")
        adb_cmd(adb, args.serial, "install", "-r", args.apk, timeout=180, check=True)
    try:
        package_path = adb_cmd(
            adb, args.serial, "shell", "pm", "path", args.pkg, timeout=30, check=True
        ).strip()
    except Exception as exc:
        raise RuntimeError(
            f"应用 {args.pkg} 未安装，请加 --install 或先安装 APK: {exc}"
        ) from exc
    if not package_path:
        raise RuntimeError(f"应用 {args.pkg} 未安装，请加 --install")
    if os.path.exists(args.apk):
        log(f"APK SHA-256: {sha256_file(args.apk)}")
    size_text = adb_cmd(
        adb, args.serial, "shell", "wm", "size", timeout=20
    ).strip()
    density_text = adb_cmd(
        adb, args.serial, "shell", "wm", "density", timeout=20
    ).strip()
    log(f"屏幕: {size_text.splitlines()[-1] if size_text else 'unknown'} | {density_text.splitlines()[-1] if density_text else 'unknown'}")
    if "1080x2400" not in size_text:
        log("警告: 当前屏幕不是 1080x2400，部分坐标点击和截图尺寸校验可能失败")
    if "420" not in density_text:
        log("警告: 当前密度不是 420 dpi，部分坐标点击和校验可能失败")
    adb_cmd(
        adb,
        args.serial,
        "shell",
        "am",
        "start",
        "-W",
        "-n",
        f"{args.pkg}/dev.biliglass.MainActivity",
        timeout=60,
    )
    time.sleep(3.0)
    resumed = adb_cmd(
        adb, args.serial, "shell", "dumpsys", "activity", "activities", timeout=30
    )
    match = re.search(r"topResumedActivity=ActivityRecord\{\S+ u\d+ ([^ ]+)", resumed)
    log(f"前台 Activity: {match.group(1) if match else 'unknown'}")


def build_parser():
    default_output = os.path.join(
        REPO_ROOT,
        "docs",
        "screenshots",
        "biliglass-all-" + datetime.date.today().strftime("%Y%m%d"),
    )
    parser = argparse.ArgumentParser(
        description="自动化采集 BiliGlass 全 UI 双主题截图"
    )
    parser.add_argument("--output", default=default_output, help="截图输出目录")
    parser.add_argument("--apk", default=DEFAULT_APK, help="Debug APK 路径")
    parser.add_argument("--adb", default=None, help="adb 可执行文件路径")
    parser.add_argument("--serial", default="emulator-5554", help="adb 设备序列号")
    parser.add_argument("--avd", default="biliglass_shots", help="自动启动的 AVD 名称")
    parser.add_argument("--pkg", default="dev.biliglass.debug", help="应用包名")
    parser.add_argument(
        "--legacy-index", default=DEFAULT_LEGACY_INDEX, help="旧索引描述回退路径"
    )
    parser.add_argument(
        "--expected-catalog", default=DEFAULT_CATALOG, help="期望状态目录 JSON"
    )
    parser.add_argument(
        "--phases",
        nargs="*",
        default=[],
        help="要运行的 phase 名称（空格或逗号分隔），默认为 all；可用 --list-phases 查看",
    )
    parser.add_argument("--list-phases", action="store_true", help="列出全部 phase 后退出")
    parser.add_argument("--validate-only", action="store_true", help="只校验已有输出目录")
    parser.add_argument("--dry-run", action="store_true", help="只打印配置计划，不触碰设备")
    parser.add_argument("--build", action="store_true", help="先构建 Debug APK")
    parser.add_argument("--install", action="store_true", help="安装或覆盖安装 APK")
    parser.add_argument("--force", action="store_true", help="重拍已存在的截图")
    parser.add_argument("--fresh", action="store_true", help="清空输出目录内既有截图和索引")
    parser.add_argument(
        "--only-state",
        default="",
        help="逗号分隔的状态名 glob，只重拍匹配状态，如 97d-*,203-home-pure-black",
    )
    parser.add_argument(
        "--no-start-emulator",
        dest="start_emulator",
        action="store_false",
        default=True,
        help="设备离线时不自动启动模拟器",
    )
    parser.add_argument(
        "--shutdown-emulator",
        action="store_true",
        help="结束后关闭模拟器（脚本自动启动的模拟器默认也会关闭）",
    )
    parser.add_argument(
        "--emulator-timeout",
        type=int,
        default=180,
        help="模拟器启动等待秒数",
    )
    parser.add_argument(
        "--no-coverage-check",
        action="store_true",
        help="跳过与 state_catalog.json 的状态覆盖对比",
    )
    return parser


def configure_environment(args):
    out_dir = os.path.abspath(args.output)
    adb_path = resolve_adb(args.adb)
    sdk_root = None
    if adb_path:
        candidate = os.path.dirname(os.path.dirname(os.path.abspath(adb_path)))
        if os.path.isdir(candidate):
            sdk_root = candidate
    os.environ["BILIGLASS_SHOT_DIR"] = out_dir
    os.environ["BILIGLASS_ADB"] = adb_path
    os.environ["BILIGLASS_SERIAL"] = args.serial
    os.environ["BILIGLASS_PKG"] = args.pkg
    os.environ["BILIGLASS_ERROR_LOG"] = os.path.join(out_dir, "errors.log")
    os.environ["BILIGLASS_LEGACY_INDEX"] = args.legacy_index
    os.environ["BILIGLASS_FORCE"] = "1" if args.force else "0"
    os.environ["BILIGLASS_STATE_FILTER"] = args.only_state or ""
    if sdk_root:
        os.environ.setdefault("ANDROID_HOME", sdk_root)
        os.environ.setdefault("ANDROID_SDK_ROOT", sdk_root)
    if os.path.join(REPO_ROOT, "scripts") not in sys.path:
        sys.path.insert(0, os.path.join(REPO_ROOT, "scripts"))
    return out_dir, adb_path


def main():
    parser = build_parser()
    args = parser.parse_args()
    out_dir, adb_path = configure_environment(args)
    if args.expected_catalog and not os.path.exists(args.expected_catalog):
        args.expected_catalog = None
    try:
        import screenshot_lib.capture as capture
        import screenshot_lib.plan_extra as plan_extra
        import screenshot_lib.plan_main as plan_main
    except Exception as exc:
        raise SystemExit(f"无法加载截图库: {exc}")
    selected_phases = select_phases(plan_main, plan_extra, args.phases)
    if args.list_phases:
        for name, _ in selected_phases:
            print(name)
        return 0
    catalog = None
    if args.expected_catalog and not args.no_coverage_check:
        try:
            catalog = load_catalog(args.expected_catalog)
        except Exception as exc:
            raise SystemExit(f"无法读取状态目录: {exc}")
    if args.validate_only:
        if not os.path.isdir(out_dir):
            raise SystemExit(f"输出目录不存在: {out_dir}")
        errors, warnings, stats = validate_output(
            out_dir, None if args.no_coverage_check else args.expected_catalog
        )
        for warning in warnings:
            print("WARN:", warning)
        for error in errors:
            print("ERROR:", error)
        if stats:
            print(
                f"校验结果: PNG={stats['png']} states={stats['states']} "
                f"paired={stats['paired']} dimensions={stats['dimensions']}"
            )
        print("VALIDATION", "FAILED" if errors else "PASSED")
        return 1 if errors else 0
    if args.dry_run:
        log(f"仓库: {REPO_ROOT}")
        log(f"输出: {out_dir}")
        log(f"adb: {adb_path}")
        log(f"设备: {args.serial} (AVD {args.avd})")
        log(f"APK: {args.apk}")
        log(f"force={args.force} fresh={args.fresh} only_state={args.only_state or '*'}")
        if catalog is not None:
            total_files = sum(len(themes) for themes in catalog.values())
            log(f"期望状态: {len(catalog)} 个状态 / {total_files} 张 PNG")
        log("将运行 phases: " + ", ".join(name for name, _ in selected_phases))
        return 0
    prepare_output(out_dir, args.fresh)
    if args.expected_catalog and not args.no_coverage_check:
        if catalog is not None:
            log(
                f"状态目录: {len(catalog)} 个状态 / "
                f"{sum(len(themes) for themes in catalog.values())} 张 PNG"
            )
    if args.only_state:
        log(f"状态过滤: {args.only_state}")
    maybe_build(args)
    started_emulator = [None]
    device_state = None
    exit_code = 0
    try:
        preflight_device(args, adb_path, out_dir, started_emulator)
        capture.init_capture(reset=args.fresh)
        device_state = DeviceState(adb_path, args.serial, args.pkg, out_dir)
        device_state.backup()
        failures = []
        for name, function in selected_phases:
            log(f"\n=== phase {name} ===")
            try:
                function()
            except Exception as exc:
                catch = exc
                capture.log_error(f"phase:{name}", catch)
                failures.append(name)
        log("\n重建 index.jsonl ...")
        records = rebuild_index(out_dir, args.legacy_index)
        log(f"索引记录: {len(records)}")
        errors, warnings, stats = validate_output(
            out_dir, None if args.no_coverage_check else args.expected_catalog
        )
        for warning in warnings:
            log("WARN: " + warning)
        for error in errors:
            log("ERROR: " + error)
        if stats:
            log(
                f"采集结果: PNG={stats['png']} states={stats['states']} "
                f"paired={stats['paired']} dimensions={stats['dimensions']}"
            )
        if failures or errors:
            exit_code = 1
        log("VALIDATION " + ("FAILED" if errors else "PASSED"))
    finally:
        if device_state is not None:
            device_state.restore()
        if args.shutdown_emulator or started_emulator[0] is not None:
            try:
                adb_cmd(adb_path, args.serial, "emu", "kill", timeout=20)
                log("已关闭模拟器")
            except Exception as exc:
                log(f"关闭模拟器失败: {exc}")
    return exit_code


if __name__ == "__main__":
    sys.exit(main())
