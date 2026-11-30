from pathlib import Path
from xml.etree import ElementTree
import json
import re
import subprocess
import sys
import time

PACKAGE = "me.lcfuns.zhiwen.debug"
APK, OUTPUT = map(Path, sys.argv[1:3])
OUTPUT.mkdir(parents=True, exist_ok=True)
serial = subprocess.check_output(["adb", "get-serialno"], text=True).strip()
assert serial.startswith("emulator-"), f"Expected a disposable emulator, got {serial}"
results = []


def adb(*args, timeout=25):
    return subprocess.check_output(["adb", "-s", serial, *map(str, args)], timeout=timeout)


def shell(*args, timeout=25):
    return adb("shell", *args, timeout=timeout).decode(errors="replace").strip()


def label(node):
    return node.get("text", "").strip() or node.get("content-desc", "").strip()


def bounds(node):
    values = tuple(map(int, re.findall(r"-?[0-9]+", node.get("bounds", ""))))
    return values if len(values) == 4 else (0, 0, 0, 0)


def ui_tree():
    data = adb("exec-out", "uiautomator", "dump", "/dev/tty", timeout=20)
    first, last = data.find(b"<?xml"), data.rfind(b"</hierarchy>")
    if first < 0 or last < 0:
        raise ValueError("No live UI hierarchy")
    data = data[first:last + len(b"</hierarchy>")]
    return data, list(ElementTree.fromstring(data).iter("node"))


def wait_ui(name, predicate, timeout=60):
    deadline = time.monotonic() + timeout
    last_data = b""
    last_labels = []
    while time.monotonic() < deadline:
        try:
            data, nodes = ui_tree()
        except (ValueError, ElementTree.ParseError, subprocess.SubprocessError):
            time.sleep(1)
            continue
        last_data = data
        last_labels = sorted({label(node) for node in nodes if label(node)})
        if predicate(nodes):
            (OUTPUT / f"{name}.xml").write_bytes(data)
            return nodes
        time.sleep(0.65)
    (OUTPUT / f"{name}-last.xml").write_bytes(last_data)
    (OUTPUT / f"{name}-timeout.png").write_bytes(adb("exec-out", "screencap", "-p"))
    raise AssertionError(f"{name}: missing expected UI. Last labels: {last_labels}")


def has(nodes, *values):
    labels = {label(node) for node in nodes}
    return all(value in labels for value in values)


def named(nodes, values, bottom=False):
    candidates = []
    for node in nodes:
        if label(node) not in values or node.get("package") != PACKAGE:
            continue
        left, top, right, end = bounds(node)
        if right <= left or end <= top or (bottom and top < 1800):
            continue
        candidates.append(node)
    # Navigation sits at the bottom. Other actions favour an enabled
    # clickable node from the current app before text nested inside it.
    return max(candidates, key=lambda node: (node.get("clickable") == "true", bounds(node)[1]), default=None)


def tap(node):
    left, top, right, bottom = bounds(node)
    assert right > left and bottom > top
    shell("input", "tap", (left + right) // 2, (top + bottom) // 2)
    time.sleep(0.55)


def tap_label(name, *values, bottom=False, timeout=55):
    nodes = wait_ui(name, lambda nodes: named(nodes, values, bottom) is not None, timeout)
    target = named(nodes, values, bottom)
    print(f"Tap {name}: {label(target)} {bounds(target)}")
    tap(target)


def launch():
    resolved = shell("cmd", "package", "resolve-activity", "--brief", "-a", "android.intent.action.MAIN",
                     "-c", "android.intent.category.LAUNCHER", PACKAGE).splitlines()
    activity = resolved[-1]
    assert activity.startswith(PACKAGE + "/"), activity
    shell("am", "start", "-W", "-n", activity, timeout=45)


def chat_ready(nodes):
    return named(nodes, ("聊天", "对话"), bottom=True) is not None and named(nodes, ("工具",), bottom=True) is not None


def finish_onboarding():
    nodes = wait_ui("first-launch", lambda n: chat_ready(n) or named(n, ("跳过", "Skip")) is not None)
    skip = named(nodes, ("跳过", "Skip"))
    if skip is not None and not chat_ready(nodes):
        tap(skip)
    wait_ui("chinese-home", chat_ready)


def image(name, predicate):
    wait_ui(name, predicate)
    time.sleep(0.7)
    data = adb("exec-out", "screencap", "-p")
    assert data.startswith(b"\x89PNG\r\n\x1a\n") and len(data) > 10000
    (OUTPUT / f"{name}.png").write_bytes(data)
    results.append(name)
    print(f"Captured {name} ({len(data)} bytes)")


def settings(mode):
    tap_label(f"{mode}-open-more", "更多", bottom=True)
    # The Settings row can fall below the fold depending on locale and scale.
    for _ in range(7):
        data, nodes = ui_tree()
        entry = named(nodes, ("设置",))
        if entry is not None:
            (OUTPUT / f"{mode}-open-settings.xml").write_bytes(data)
            tap(entry)
            image(f"settings-{mode}", lambda n: has(n, "设置", "搜索设置"))
            return
        if not any(node.get("scrollable") == "true" for node in nodes):
            break
        shell("input", "swipe", 540, 1840, 540, 830, 350)
        time.sleep(0.65)
    tap_label(f"{mode}-open-settings-fallback", "设置", timeout=15)
    image(f"settings-{mode}", lambda n: has(n, "设置", "搜索设置"))


def capture_mode(mode):
    shell("cmd", "uimode", "night", "yes" if mode == "dark" else "no")
    shell("am", "force-stop", PACKAGE)
    launch()
    wait_ui(f"{mode}-chat", chat_ready)
    tap_label(f"{mode}-open-library", "流程", "流程库", bottom=True)
    library = lambda n: named(n, ("本机问答", "本地问答", "Local-only Q&A")) is not None
    image(f"pipeline-library-{mode}", library)
    tap_label(f"{mode}-open-editor", "本机问答", "本地问答", "Local-only Q&A")
    image(f"pipeline-editor-{mode}",
          lambda n: has(n, "输入", "回复") or (has(n, "本机问答") and not has(n, "已分享") and has(n, "返回")))
    shell("input", "keyevent", 4)
    wait_ui(f"{mode}-back-to-library", library)
    tap_label(f"{mode}-open-tools", "工具", bottom=True)
    image(f"tools-{mode}", lambda n: has(n, "工具", "内置工具"))
    settings(mode)


assert shell("getprop", "ro.kernel.qemu") == "1"
assert shell("getprop", "ro.build.version.sdk") == "36"
shell("input", "keyevent", "KEYCODE_WAKEUP")
shell("wm", "dismiss-keyguard")
shell("wm", "size", "1080x2400")
shell("wm", "density", "420")
shell("settings", "put", "system", "font_scale", "1.0")
shell("cmd", "uimode", "night", "no")
adb("install", "-g", APK, timeout=160)
locale_result = shell("cmd", "locale", "set-app-locales", PACKAGE, "--user", 0, "--locales", "zh-Hans-CN")
locale_status = shell("cmd", "locale", "get-app-locales", PACKAGE, "--user", 0)
print(f"Locale: {locale_result} {locale_status}")
assert "zh" in locale_status, locale_status
(OUTPUT / "device.txt").write_text(f"API 36\n{locale_status}\n" + shell("wm", "size") + "\n")
adb("logcat", "-c")
try:
    launch()
    finish_onboarding()
    for mode in ("light", "dark"):
        capture_mode(mode)
    assert len(results) == 8
finally:
    (OUTPUT / "results.json").write_text(json.dumps(results, ensure_ascii=False, indent=2) + "\n")
    (OUTPUT / "logcat-crash.txt").write_bytes(adb("logcat", "-d", "-b", "crash"))
