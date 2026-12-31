"""Configurable ADB helper for exploratory checks on an owned device.

The caller selects the adb executable, device serial, package/activity and
output directory. No network endpoint, device serial or machine path is
embedded. Screenshots are resized for convenient local review. Only inspect
devices and app data that you are authorized to access; evidence and
screenshots can contain local account or reading information and should not
be published.
"""
from __future__ import annotations

import argparse
import hashlib
import io
import json
import os
import re
import shutil
import sqlite3
import subprocess
import sys
import time
import xml.etree.ElementTree as ET
from pathlib import Path

from PIL import Image

ROOT = Path(__file__).resolve().parents[1]
DEFAULT_OUTPUT = ROOT / "build" / "device-qa"
OUT = DEFAULT_OUTPUT
SHOTS = OUT / "screenshots"
EVIDENCE = OUT / "evidence"
ADB = ""
SERIAL = ""
PACKAGE = "cn.siwu.reader.candidate"
ACTIVITY = ""


def resolve_adb(explicit: str | None) -> str | None:
    if explicit:
        return explicit
    found = shutil.which("adb")
    if found:
        return found
    sdk = os.environ.get("ANDROID_HOME") or os.environ.get("ANDROID_SDK_ROOT")
    if sdk:
        for name in ("adb", "adb.exe"):
            candidate = Path(sdk) / "platform-tools" / name
            if candidate.is_file():
                return str(candidate)
    return None


def adb(*args, binary: bool = False, timeout: float = 30):
    result = subprocess.run(
        [ADB, "-s", SERIAL, *[str(arg) for arg in args]],
        capture_output=True, timeout=timeout,
    )
    if result.returncode != 0 and not binary:
        raise RuntimeError(result.stderr.decode("utf-8", "replace")[:400])
    return result.stdout if binary else result.stdout.decode("utf-8", "replace")


def shell(*args, timeout: float = 30):
    return adb("shell", *args, timeout=timeout)


def ensure_outputs():
    for directory in (OUT, SHOTS, EVIDENCE):
        directory.mkdir(parents=True, exist_ok=True)


def start_app():
    shell("am", "start", "-W", "-n", ACTIVITY)
    time.sleep(1.5)


def stop_app():
    shell("am", "force-stop", PACKAGE)
    time.sleep(0.5)


def wake():
    shell("input", "keyevent", "KEYCODE_WAKEUP")
    shell("wm", "dismiss-keyguard")
    time.sleep(0.4)


def dump_xml(name: str | None = None, quiet: bool = False):
    remote = "/sdcard/quillleaf-ui.xml"
    last = None
    for _ in range(5):
        try:
            shell("rm", "-f", remote)
            subprocess.run(
                [ADB, "-s", SERIAL, "shell", "uiautomator", "dump", remote],
                capture_output=True, timeout=25,
            )
            raw = adb("exec-out", "cat", remote, binary=True, timeout=10)
            if raw and b"<hierarchy" in raw:
                root = ET.fromstring(raw)
                if name:
                    ensure_outputs()
                    (EVIDENCE / (name + ".xml")).write_bytes(raw)
                if not quiet:
                    print(f"XML nodes={len(list(root.iter('node')))} bytes={len(raw)}")
                    for index, row in enumerate(summarize(root)):
                        print(index, row)
                return root
            last = "empty or incomplete UI dump"
        except (subprocess.TimeoutExpired, ET.ParseError) as exc:
            last = exc
        time.sleep(0.7)
    raise RuntimeError(f"UI dump failed: {last}")


def summarize(root, limit: int = 180):
    rows = []
    seen = set()
    for node in root.iter("node"):
        text = node.attrib.get("text", "")
        desc = node.attrib.get("content-desc", "")
        if not (text or desc or node.attrib.get("clickable") == "true"):
            continue
        row = (
            text, desc, node.attrib.get("clickable", ""),
            node.attrib.get("checked", ""), node.attrib.get("bounds", ""),
        )
        if row in seen:
            continue
        seen.add(row)
        parts = []
        if text:
            parts.append("text=" + text[:100])
        if desc:
            parts.append("desc=" + desc[:60])
        if row[2] == "true":
            parts.append("click")
        if row[3] in ("true", "false"):
            parts.append("checked=" + row[3])
        parts.append(row[4])
        rows.append(" | ".join(parts))
    return rows[:limit]


def bounds(node):
    return tuple(map(int, re.findall(r"\d+", node.attrib["bounds"])))


def find_node(root, value: str, desc: bool = False, contains: bool = False, index: int = 0):
    key = "content-desc" if desc else "text"
    matches = []
    for node in root.iter("node"):
        current = node.attrib.get(key, "")
        if (value in current) if contains else (current == value):
            matches.append(node)
    return matches[index] if index < len(matches) else None


def tap_node(node, label: str = ""):
    x1, y1, x2, y2 = bounds(node)
    x, y = (x1 + x2) // 2, (y1 + y2) // 2
    shell("input", "tap", x, y)
    print(f"tap {label or node.attrib.get('text') or node.attrib.get('content-desc')} -> {x},{y}")
    time.sleep(0.55)


def tap_text(value: str, desc: bool = False, contains: bool = False, index: int = 0):
    root = dump_xml(quiet=True)
    node = find_node(root, value, desc=desc, contains=contains, index=index)
    if node is None:
        print("UI summary:")
        for row in summarize(root):
            print(" ", row)
        raise SystemExit(f"UI node not found: {value}")
    tap_node(node, value)


def screenshot(name: str):
    ensure_outputs()
    raw = adb("exec-out", "screencap", "-p", binary=True, timeout=20)
    image = Image.open(io.BytesIO(raw)).convert("RGB")
    original = image.size
    image.thumbnail((1280, 1280), Image.Resampling.LANCZOS)
    target = SHOTS / (name + ".png")
    image.save(target)
    print(f"shot {target.name} original={original} saved={image.size}")


def active_id():
    raw = shell("run-as", PACKAGE, "cat", "shared_prefs/session.xml")
    match = re.search(r'name="active">([a-f0-9]{64})<', raw)
    if not match:
        raise RuntimeError("candidate has no active synthetic session")
    return match.group(1)


def db_name():
    return active_id() + ".db"


def pull_bytes(remote: str):
    return adb("exec-out", "run-as", PACKAGE, "cat", remote, binary=True, timeout=30)


def snapshot_db(tag: str):
    ensure_outputs()
    name = db_name()
    raw = pull_bytes("databases/" + name)
    target = EVIDENCE / f"{tag}.db"
    target.write_bytes(raw)
    return target


def file_manifest(tag: str):
    ensure_outputs()
    root = "/data/data/" + PACKAGE
    listing = shell("run-as", PACKAGE, "find", "shared_prefs", "files", "-type", "f")
    rows = {}
    for path in sorted(listing.split()):
        if not path:
            continue
        digest = shell("run-as", PACKAGE, "sha256sum", path).split()[0]
        size = int(shell("run-as", PACKAGE, "stat", "-c", "%s", path).strip())
        rows[path] = {"sha256": digest, "size": size}
    (EVIDENCE / f"{tag}-files.json").write_text(
        json.dumps(rows, indent=2, ensure_ascii=False), encoding="utf-8",
    )
    return rows


def db_values(path: Path):
    conn = sqlite3.connect(path)
    try:
        return dict(conn.execute("select k, v from state"))
    finally:
        conn.close()


def snapshot(tag: str):
    ensure_outputs()
    db = snapshot_db(tag)
    values = db_values(db)
    manifest = file_manifest(tag)
    config = json.loads(values.get("config", "{}"))
    info = {
        "tag": tag,
        "db": db.name,
        "state_keys": len(values),
        "config": config,
        "anchors": {
            key: json.loads(value) for key, value in sorted(values.items())
            if key.startswith("anchor:")
        },
        "positions": sorted(key for key in values if key.startswith("pos:")),
        "annotations_v2": sorted(key for key in values if key.startswith("annotations2:")),
        "migrated": sorted(key for key in values if key.startswith("migrated2:")),
        "dav": {key: values.get(key, "") for key in ("davOn", "davStatus", "davBase")},
        "files": manifest,
    }
    (EVIDENCE / f"{tag}-summary.json").write_text(
        json.dumps(info, indent=2, ensure_ascii=False), encoding="utf-8",
    )
    print(json.dumps({key: info[key] for key in info if key not in ("files", "anchors")}, ensure_ascii=False))
    for key, value in info["anchors"].items():
        print(key, {k: value.get(k) for k in ("cfi", "page", "name", "percentage")})
    return info


DISPLAY_COMMANDS = [
    "wm size", "wm density",
    "settings get system font_scale",
    "settings get system accelerometer_rotation",
    "settings get system user_rotation",
    "settings get system screen_brightness_mode",
    "settings get system screen_brightness",
    "settings get global animator_duration_scale",
    "settings get global window_animation_scale",
    "settings get global transition_animation_scale",
]


def display_settings():
    rows = {}
    for command in DISPLAY_COMMANDS:
        rows[command] = shell(*command.split()).strip()
    return rows


def save_display(name: str):
    ensure_outputs()
    rows = display_settings()
    (EVIDENCE / f"display-{name}.json").write_text(
        json.dumps(rows, indent=2, ensure_ascii=False), encoding="utf-8",
    )
    print(json.dumps(rows, indent=2, ensure_ascii=False))
    return rows


def install(apk: Path):
    ensure_outputs()
    sha = hashlib.sha256(apk.read_bytes()).hexdigest()
    print(f"APK {apk.name} size={apk.stat().st_size} sha256={sha}")
    result = subprocess.run(
        [ADB, "-s", SERIAL, "install", "-r", str(apk)],
        capture_output=True, timeout=180,
    )
    print(result.stdout.decode("utf-8", "replace"))
    print(result.stderr.decode("utf-8", "replace"))
    if result.returncode != 0:
        raise SystemExit(result.returncode)
    (EVIDENCE / "installed-apk.txt").write_text(
        f"{apk.name}\n{apk.stat().st_size}\n{sha}\n", encoding="utf-8",
    )


def main():
    if hasattr(sys.stdout, "reconfigure"):
        sys.stdout.reconfigure(encoding="utf-8")
    parser = argparse.ArgumentParser(
        description="Configurable ADB helper for one explicitly selected device; no device is auto-selected."
    )
    parser.add_argument("--adb", help="adb executable; otherwise use PATH or ANDROID_HOME platform-tools")
    parser.add_argument("--serial", help="device serial or transport id; otherwise use ANDROID_SERIAL")
    parser.add_argument("--package", default="cn.siwu.reader.candidate")
    parser.add_argument("--activity", help="component name; default <package>/cn.siwu.reader.MainActivity")
    parser.add_argument("--output", type=Path, default=DEFAULT_OUTPUT,
                        help="ignored directory for screenshots and evidence (default: build/device-qa)")
    sub = parser.add_subparsers(dest="command", required=True)
    sub.add_parser("start")
    sub.add_parser("stop")
    sub.add_parser("wake")
    sub.add_parser("ui").add_argument("name", nargs="?")
    shot = sub.add_parser("shot")
    shot.add_argument("name")
    tap = sub.add_parser("tap")
    tap.add_argument("x", type=int)
    tap.add_argument("y", type=int)
    text = sub.add_parser("tap-text")
    text.add_argument("value")
    text.add_argument("--desc", action="store_true")
    text.add_argument("--contains", action="store_true")
    text.add_argument("--index", type=int, default=0)
    swipe = sub.add_parser("swipe")
    swipe.add_argument("x1", type=int)
    swipe.add_argument("y1", type=int)
    swipe.add_argument("x2", type=int)
    swipe.add_argument("y2", type=int)
    swipe.add_argument("--ms", type=int, default=300)
    key = sub.add_parser("key")
    key.add_argument("code")
    write = sub.add_parser("type")
    write.add_argument("text")
    snap = sub.add_parser("snapshot")
    snap.add_argument("tag")
    display = sub.add_parser("display")
    display.add_argument("name")
    inst = sub.add_parser("install")
    inst.add_argument("apk", type=Path)
    sub.add_parser("dbinfo")
    args = parser.parse_args()
    global ADB, SERIAL, PACKAGE, ACTIVITY, OUT, SHOTS, EVIDENCE
    ADB = resolve_adb(args.adb)
    if not ADB:
        parser.error("adb not found; pass --adb or make adb available via PATH / ANDROID_HOME")
    SERIAL = args.serial or os.environ.get("ANDROID_SERIAL")
    if not SERIAL:
        parser.error("--serial or ANDROID_SERIAL is required; no device is selected implicitly")
    PACKAGE = args.package
    ACTIVITY = args.activity or PACKAGE + "/cn.siwu.reader.MainActivity"
    OUT = args.output.resolve()
    SHOTS = OUT / "screenshots"
    EVIDENCE = OUT / "evidence"
    if args.command == "start":
        start_app()
    elif args.command == "stop":
        stop_app()
    elif args.command == "wake":
        wake()
    elif args.command == "ui":
        dump_xml(args.name)
    elif args.command == "shot":
        screenshot(args.name)
    elif args.command == "tap":
        shell("input", "tap", args.x, args.y)
        time.sleep(0.55)
    elif args.command == "tap-text":
        tap_text(args.value, desc=args.desc, contains=args.contains, index=args.index)
    elif args.command == "swipe":
        shell("input", "swipe", args.x1, args.y1, args.x2, args.y2, args.ms)
        time.sleep(0.65)
    elif args.command == "key":
        shell("input", "keyevent", args.code)
        time.sleep(0.5)
    elif args.command == "type":
        shell("input", "text", args.text)
    elif args.command == "snapshot":
        snapshot(args.tag)
    elif args.command == "display":
        save_display(args.name)
    elif args.command == "install":
        install(args.apk.resolve())
    elif args.command == "dbinfo":
        values = db_values(snapshot_db("dbinfo"))
        print("keys", len(values))
        print("config", values.get("config", ""))
        for key in sorted(values):
            if key.startswith(("anchor:", "pos:", "annotation", "migrated2:")):
                print(key, values[key][:900])


if __name__ == "__main__":
    main()
