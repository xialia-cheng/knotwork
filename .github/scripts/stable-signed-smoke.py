import json
import os
import re
import subprocess
import time
import xml.etree.ElementTree as ET
from pathlib import Path

out = Path(os.environ["SMOKE_OUTPUT"])
out.mkdir(exist_ok=True, parents=True)
apk = os.environ["SIGNED_APK"]
package = "me.lcfuns.zhiwen"
permission = "android.permission.POST_NOTIFICATIONS"

def adb(*args, timeout=30, check=True):
    return subprocess.run(
        ["adb", *args], timeout=timeout, check=check,
        stdout=subprocess.PIPE, stderr=subprocess.STDOUT,
    ).stdout

def shell(*args, **kwargs):
    return adb("shell", *args, **kwargs).decode(errors="replace").strip()

def dump():
    raw = adb("exec-out", "uiautomator", "dump", "/dev/tty", timeout=12, check=False)
    text = raw.decode(errors="replace")
    xml = re.search(r"<hierarchy\b.*</hierarchy>", text, re.DOTALL)
    return None if xml is None else ET.fromstring(xml.group(0))

def labels(tree):
    return {node.get("text") or node.get("content-desc") for node in tree.iter("node")} - {None, ""}

def tap(node):
    x1, y1, x2, y2 = map(int, re.findall(r"\d+", node.attrib["bounds"]))
    shell("input", "tap", str((x1 + x2) // 2), str((y1 + y2) // 2))

def await_screen(test, handle_permission=False):
    until = time.monotonic() + 38
    last = set()
    dialog = False
    while time.monotonic() < until:
        tree = dump()
        if tree is None:
            continue
        last = labels(tree)
        deny = next((x for x in tree.iter("node") if x.get("resource-id", "").endswith(
            (":id/permission_deny_button", ":id/permission_deny_and_dont_ask_again_button")
        )), None)
        if handle_permission and deny is not None:
            tap(deny)
            dialog = True
            continue
        if test(last):
            return tree, dialog
    raise AssertionError(f"Expected screen not reached: {last}")

def guide(text):
    return any("跳过" in item for item in text) and any(
        "织问" in item or "模型" in item or "欢迎" in item or "下一" in item for item in text
    )

def chat(text):
    return any("给智能体发消息" in item for item in text)

def prepare(fresh, grant):
    shell("am", "force-stop", package)
    if fresh:
        assert shell("pm", "clear", package) == "Success"
        shell("cmd", "locale", "set-app-locales", package, "--user", "0", "--locales", "zh-Hans-CN")
    if grant:
        shell("pm", "grant", package, permission)
    adb("logcat", "-c")

def launch(label, expected, dialog=False, capture=False, trace=False):
    target = "/data/misc/perfetto-traces/" + label + ".pftrace"
    if trace:
        trace_pid = shell(
            "perfetto", "--background-wait", "-o", target, "-t", "18s",
            "--app", package, "sched", "freq", "idle", "am", "wm", "gfx",
            "view", "binder_driver", "dalvik",
        ).splitlines()[-1]
        assert trace_pid.isdecimal(), trace_pid
    t = time.monotonic()
    timing = shell("am", "start", "-W", "-n", component, timeout=24)
    tree, saw_dialog = await_screen(expected, handle_permission=dialog)
    ready_upper_ms = round((time.monotonic() - t) * 1000)
    (out / (label + ".am.txt")).write_text(timing + "\n")
    (out / (label + ".xml")).write_text(ET.tostring(tree, encoding="unicode"))
    if capture:
        (out / (label + ".png")).write_bytes(adb("exec-out", "screencap", "-p"))
    (out / (label + ".gfx.txt")).write_text(shell("dumpsys", "gfxinfo", package, "framestats") + "\n")
    logs = adb("logcat", "-d", "-v", "threadtime")
    (out / (label + ".log.txt")).write_bytes(logs)
    crash = adb("logcat", "-d", "-b", "crash")
    (out / (label + ".crash.txt")).write_bytes(crash)
    assert not crash.strip(), label
    if trace:
        time.sleep(max(0, 19.5 - (time.monotonic() - t)))
        adb("pull", target, str(out / (label + ".pftrace")))
        assert (out / (label + ".pftrace")).stat().st_size > 1024
    times = dict(re.findall(r"^(LaunchState|TotalTime|WaitTime|Status):\s*(.+)", timing, re.MULTILINE))
    assert times.get("Status") == "ok" and times.get("LaunchState") == "COLD", timing
    result = {"case": label, **times, "uiObservedByMs": ready_upper_ms, "notificationDialog": saw_dialog}
    results.append(result)
    (out / "results.json").write_text(json.dumps(results, indent=2) + "\n")
    print(json.dumps(result), flush=True)
    return tree, saw_dialog

def skip(tree):
    node = next(x for x in tree.iter("node") if "跳过" in x.get("text", ""))
    tap(node)
    await_screen(chat)

shell("input", "keyevent", "82")
shell("cmd", "uimode", "night", "no")
abis = shell("getprop", "ro.product.cpu.abilist")
(out / "abi.txt").write_text(abis + "\n")
print(f"Emulator ABIs: {abis}", flush=True)
installation = adb("install", "--no-streaming", apk, timeout=175, check=False).decode()
(out / "install.txt").write_text(installation)
if "INSTALL_FAILED_NO_MATCHING_ABIS" in installation:
    (out / "result.txt").write_text("emulator-missing-arm64-translation\n")
    print("This emulator does not support the APK ABI.", flush=True)
    raise SystemExit(0)
assert "Success" in installation, installation

component = shell("cmd", "package", "resolve-activity", "--brief", package).splitlines()[-1]
assert component.startswith(package + "/"), component
(out / "device.txt").write_text("\n".join([
    shell("getprop", "ro.build.fingerprint"), shell("getprop", "ro.build.version.sdk"),
    shell("wm", "size"), shell("wm", "density"), component,
]) + "\n")

results = []
prepare(fresh=True, grant=False)
tree, dialog = launch("install-default", guide, dialog=True, capture=True)
assert dialog, "Fresh launch did not show the notification prompt"
skip(tree)
prepare(fresh=False, grant=True)
tree, _ = launch("returning", chat, capture=True)
composer = next(
    node for node in tree.iter("node")
    if node.get("class") == "android.widget.EditText" and node.get("clickable") == "true"
)
tap(composer)
for _ in range(5):
    interaction = dump()
    if interaction is not None and any(
        node.get("class") == "android.widget.EditText" and node.get("focused") == "true"
        for node in interaction.iter("node")
    ):
        break
else:
    raise AssertionError("One tap did not focus the chat composer")
shell("input", "text", "releasecheck")
typed, _ = await_screen(lambda text: any("releasecheck" in item for item in text))
(out / "composer-typed.xml").write_text(ET.tostring(typed, encoding="unicode"))
assert not adb("logcat", "-d", "-b", "crash").strip()
(out / "result.txt").write_text("signed-apk-onboarding-and-chat-passed\n")
