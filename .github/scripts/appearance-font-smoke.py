import os
import re
import subprocess
import time
import xml.etree.ElementTree as ET
from pathlib import Path


PACKAGE = "me.lcfuns.zhiwen.debug"
SYSTEM = "✓ 系统字体"
CLASSIC = "✓ 原版字体"
output = Path(os.environ["FONT_SMOKE_OUTPUT"])


def adb(*args, timeout=30):
    return subprocess.check_output(["adb", *args], timeout=timeout)


def shell(*args, timeout=30):
    return adb("shell", *args, timeout=timeout).decode(errors="replace").strip()


def dump():
    raw = adb("exec-out", "uiautomator", "dump", "/dev/tty").decode(errors="replace")
    xml = re.search(r"<hierarchy\b.*</hierarchy>", raw, re.DOTALL)
    return ET.fromstring(xml.group(0)) if xml else None


def coordinates(node):
    return tuple(map(int, re.findall(r"\d+", node.attrib["bounds"])))


def visible_node(tree, label):
    return next(
        (node for node in tree.iter("node")
         if label in (node.get("text"), node.get("content-desc"))
         and node.get("bounds", "[0,0][0,0]") != "[0,0][0,0]"),
        None,
    )


def await_node(label):
    until = time.monotonic() + 45
    while time.monotonic() < until:
        tree = dump()
        if tree is None:
            continue
        node = visible_node(tree, label)
        if node is not None:
            return node
    if tree is not None:
        (output / "last-screen.xml").write_text(ET.tostring(tree, encoding="unicode"))
    raise AssertionError(f"Did not find {label!r}")


def tap(node):
    left, top, right, bottom = coordinates(node)
    shell("input", "tap", str((left + right) // 2), str((top + bottom) // 2))


def capture(label):
    (output / f"{label}.png").write_bytes(adb("exec-out", "screencap", "-p"))
    tree = dump()
    if tree is not None:
        (output / f"{label}.xml").write_text(ET.tostring(tree, encoding="unicode"))


def open_font_picker():
    tap(await_node("更多"))
    tap(await_node("设置"))
    for _ in range(10):
        tree = dump()
        if tree is None:
            continue
        if any(visible_node(tree, label) is not None for label in (SYSTEM, CLASSIC)):
            return
        scroller = next(node for node in tree.iter("node") if node.get("scrollable") == "true")
        left, top, right, bottom = coordinates(scroller)
        x = str((left + right) // 2)
        height = bottom - top
        shell("input", "swipe", x, str(top + height * 4 // 5), x, str(top + height // 4), "420")
    capture("missing-font-picker")
    raise AssertionError("Font picker was not visible after scrolling Settings")


def launch():
    shell("am", "force-stop", PACKAGE)
    assert "Status: ok" in shell("am", "start", "-W", "-n", component)


assert b"Success" in adb("install", "--no-streaming", os.environ["FONT_SMOKE_APK"], timeout=180)
shell("input", "keyevent", "82")
shell("cmd", "uimode", "night", "no")
shell("cmd", "locale", "set-app-locales", PACKAGE, "--user", "0", "--locales", "zh-Hans-CN")
shell("pm", "grant", PACKAGE, "android.permission.POST_NOTIFICATIONS")
component = shell("cmd", "package", "resolve-activity", "--brief", PACKAGE).splitlines()[-1]
assert component.startswith(PACKAGE + "/"), component
adb("logcat", "-c")
launch()
tap(await_node("跳过"))
open_font_picker()
await_node(SYSTEM)
capture("01-system-default")
tap(await_node("原版字体"))
await_node(CLASSIC)
capture("02-original-fonts")
launch()
open_font_picker()
await_node(CLASSIC)
capture("03-original-after-restart")
tap(await_node("系统字体"))
await_node(SYSTEM)
capture("04-back-to-system")
crash = adb("logcat", "-d", "-b", "crash")
(output / "crash.log").write_bytes(crash)
assert not crash.strip(), crash
print("System defaults, original font selection, restart persistence, and return to system verified.", flush=True)
