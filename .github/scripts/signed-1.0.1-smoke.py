import os
import re
import subprocess
import time
import xml.etree.ElementTree as ET
from pathlib import Path


PACKAGE = "me.lcfuns.zhiwen"
SYSTEM = "✓ 系统字体"
CLASSIC = "✓ 原版字体"
output = Path(os.environ["FONT_SMOKE_OUTPUT"])


def adb(*args, timeout=30):
    return subprocess.check_output(["adb", *args], timeout=timeout)


def shell(*args, timeout=30):
    return adb("shell", *args, timeout=timeout).decode(errors="replace").strip()


def dump():
    raw = subprocess.run(
        ["adb", "exec-out", "uiautomator", "dump", "/dev/tty"],
        stdout=subprocess.PIPE, stderr=subprocess.STDOUT, timeout=25, check=False,
    ).stdout.decode(errors="replace")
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


def scroll_to(*labels):
    for _ in range(12):
        tree = dump()
        if tree is None:
            continue
        for label in labels:
            node = visible_node(tree, label)
            if node is not None:
                return node
        scroller = next((node for node in tree.iter("node") if node.get("scrollable") == "true"), None)
        if scroller is None:
            time.sleep(1)
            continue
        left, top, right, bottom = coordinates(scroller)
        x = str((left + right) // 2)
        height = bottom - top
        shell("input", "swipe", x, str(top + height * 4 // 5), x, str(top + height // 4), "420")
    capture("missing-scroll-target")
    raise AssertionError(f"Did not reach {labels!r} after scrolling")


def open_font_picker():
    tap(await_node("更多"))
    tap(scroll_to("设置"))
    scroll_to(SYSTEM, CLASSIC)


def launch():
    shell("am", "force-stop", PACKAGE)
    assert "Status: ok" in shell("am", "start", "-W", "-n", component)


def open_settings():
    tap(await_node("更多"))
    tap(scroll_to("设置"))


assert b"Success" in adb("install", "--no-streaming", os.environ["PREVIOUS_APK"], timeout=180)
shell("input", "keyevent", "82")
shell("cmd", "uimode", "night", "no")
shell("cmd", "locale", "set-app-locales", PACKAGE, "--user", "0", "--locales", "zh-Hans-CN")
shell("pm", "grant", PACKAGE, "android.permission.POST_NOTIFICATIONS")
component = shell("cmd", "package", "resolve-activity", "--brief", PACKAGE).splitlines()[-1]
assert component.startswith(PACKAGE + "/"), component
adb("logcat", "-c")
launch()
tap(await_node("跳过"))
await_node("讲讲日食是怎么发生的")
open_settings()
tap(scroll_to("浅色"))
await_node("✓ 浅色")
capture("01-saved-appearance-in-1.0.0")

assert b"Success" in adb("install", "--no-streaming", "-r", os.environ["UPDATE_APK"], timeout=180)
launch()
await_node("讲讲日食是怎么发生的")
open_settings()
scroll_to("✓ 浅色")
scroll_to(SYSTEM)
capture("02-system-font-after-upgrade")
tap(await_node("原版字体"))
await_node(CLASSIC)
capture("03-original-font-selected")
launch()
open_font_picker()
await_node(CLASSIC)
capture("04-original-font-after-restart")
tap(await_node("系统字体"))
await_node(SYSTEM)
shell("input", "keyevent", "4")
tap(scroll_to("关于"))
scroll_to("GitHub 下载页")
scroll_to("此版本尚未配置国内镜像网站。")
tree = dump()
assert tree is not None
assert visible_node(tree, "自动检查更新") is None
capture("05-manual-download-links")
crash = adb("logcat", "-d", "-b", "crash")
(output / "crash.log").write_bytes(crash)
assert not crash.strip(), crash
print("Signed in-place upgrade preserved onboarding and appearance. Both font choices and manual download links passed.", flush=True)
