from __future__ import annotations

import os
import re
import subprocess
import time
import xml.etree.ElementTree as ET
from pathlib import Path

PACKAGE = "me.lcfuns.zhiwen"
OUTPUT = Path(os.environ["SCREENSHOT_OUTPUT"])
OUTPUT.mkdir(exist_ok=True, parents=True)
WIDTH, HEIGHT = 1080, 2340


def adb(*args, timeout=25, check=True):
    return subprocess.run(
        ["adb", *args],
        stdout=subprocess.PIPE,
        stderr=subprocess.PIPE,
        timeout=timeout,
        check=check,
    ).stdout


def shell(*args):
    return adb("shell", *args).decode(errors="replace").strip()


def dump():
    raw = adb("exec-out", "uiautomator", "dump", "/dev/tty", timeout=18, check=False)
    xml = re.search(rb"<hierarchy\b.*</hierarchy>", raw, re.DOTALL)
    return ET.fromstring(xml[0]) if xml is not None else None


def label(node):
    return (node.get("text") or node.get("content-desc") or "").strip()


def frame(node):
    return tuple(map(int, re.findall(r"\d+", node.get("bounds", ""))))


def pick(tree, *names, bottom=False):
    for name in names:
        for node in tree.iter("node"):
            bounds = frame(node)
            if label(node) == name and len(bounds) == 4 and (not bottom or bounds[1] > 0.83 * HEIGHT):
                return node
    return None


def tap(node):
    left, top, right, bottom = frame(node)
    shell("input", "tap", str((left + right) // 2), str((top + bottom) // 2))


def wait_for(predicate, timeout=35):
    last_labels = []
    for _ in range(timeout // 2 + 1):
        tree = dump()
        if tree is None:
            continue
        last_labels = [label(node) for node in tree.iter("node") if label(node)]
        deny = next(
            (node for node in tree.iter("node")
             if node.get("resource-id", "").endswith((":id/permission_deny_button", ":id/permission_deny_and_dont_ask_again_button"))),
            None,
        )
        if deny is not None:
            tap(deny)
        elif predicate(tree, last_labels):
            return tree
    raise RuntimeError(f"Expected page not found. Visible labels: {last_labels}")


def tap_text(*names, bottom=False):
    tree = wait_for(lambda tree, labels: pick(tree, *names, bottom=bottom) is not None, timeout=12)
    tap(pick(tree, *names, bottom=bottom))


def has_text(tree, *parts):
    labels = " ".join(label(node) for node in tree.iter("node"))
    return all(part in labels for part in parts)


def capture(filename, ready):
    tree = wait_for(lambda tree, labels: ready(tree))
    time.sleep(0.5)
    png = adb("exec-out", "screencap", "-p")
    if not png.startswith(b"\x89PNG"):
        raise RuntimeError("Unexpected ADB screenshot format")
    (OUTPUT / (filename + ".png")).write_bytes(png)
    (OUTPUT / (filename + ".xml")).write_text(ET.tostring(tree, encoding="unicode"), encoding="utf-8")
    print(f"Captured {filename}", flush=True)


def open_tab(name):
    tap_text(name, bottom=True)


def find_more_row(name):
    open_tab("更多")
    wait_for(lambda tree, labels: has_text(tree, "更多"), timeout=12)
    for _ in range(2):
        shell("input", "swipe", str(WIDTH // 2), "580", str(WIDTH // 2), "1780", "430")
        time.sleep(0.45)
    for _ in range(6):
        tree = wait_for(lambda tree, labels: has_text(tree, "更多"), timeout=12)
        node = pick(tree, name)
        if node is not None:
            tap(node)
            return
        shell("input", "swipe", str(WIDTH // 2), "1780", str(WIDTH // 2), "760", "390")
        time.sleep(0.4)
    raise RuntimeError(f"More row unavailable: {name}")


def back():
    shell("input", "keyevent", "4")
    time.sleep(0.45)


shell("input", "keyevent", "82")
shell("wm", "size", f"{WIDTH}x{HEIGHT}")
shell("wm", "density", "420")
shell("cmd", "uimode", "night", "no")
assert b"Success" in adb("install", "--no-streaming", os.environ["SCREENSHOT_APK"], timeout=175)
shell("cmd", "locale", "set-app-locales", PACKAGE, "--user", "0", "--locales", "zh-Hans-CN")
component = shell("cmd", "package", "resolve-activity", "--brief", PACKAGE).splitlines()[-1]
assert component.startswith(PACKAGE + "/"), component
adb("logcat", "-c")
shell("am", "start", "-n", component)
first = wait_for(lambda tree, labels: pick(tree, "跳过") is not None or has_text(tree, "给智能体发消息"))
skip = pick(first, "跳过")
if skip is not None:
    tap(skip)
    wait_for(lambda tree, labels: has_text(tree, "给智能体发消息"))
    shell("am", "force-stop", PACKAGE)
    shell("am", "start", "-n", component)

capture("01-chat", lambda tree: has_text(tree, "新聊天", "给智能体发消息", "讲讲日食是怎么发生的"))
open_tab("流程")
capture("02-pipeline-library", lambda tree: has_text(tree, "流程库", "本机问答"))
tap_text("本机问答")
capture("03-pipeline-editor", lambda tree: has_text(tree, "本机问答") and not has_text(tree, "流程库", "已保存"))
back()

open_tab("工具")
capture("04-tools", lambda tree: has_text(tree, "内置工具") and has_text(tree, "MCP"))
find_more_row("模型")
capture("05-local-models", lambda tree: has_text(tree, "模型", "可用预设"))
back()

find_more_row("触发器")
capture("06-triggers", lambda tree: has_text(tree, "触发器", "让智能体自主运行"))
tap_text("创建你的第一个触发器", "新建触发器")
capture("06-triggers", lambda tree: has_text(tree, "新建触发器", "何时触发"))

device = [
    "Zhiwen 1.1.6 (official signed FOSS APK)",
    "Android Studio Emulator (Pixel 7 profile)",
    f"Android API {shell('getprop', 'ro.build.version.sdk')}",
    shell("getprop", "ro.build.fingerprint"),
    shell("wm", "size"),
    shell("wm", "density"),
    shell("cmd", "locale", "get-app-locales", PACKAGE, "--user", "0"),
]
(OUTPUT / "source.txt").write_text("\n".join(device) + "\n")
crash = adb("logcat", "-d", "-b", "crash")
if crash.strip():
    (OUTPUT / "crash.txt").write_bytes(crash)
    raise RuntimeError("Android crash buffer is not empty")
