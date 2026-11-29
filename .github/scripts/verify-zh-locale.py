#!/usr/bin/env python3
"""Check saved English starter chat display after switching the app to Chinese."""

import hashlib
import json
import os
import re
import subprocess
import sys
import time
import xml.etree.ElementTree as ET
from pathlib import Path

CURRENT = "me.lcfuns.zhiwen.debug"


def adb(*args, timeout=35):
    result = subprocess.run(
        ["adb", *args], capture_output=True, timeout=timeout,
    )
    if result.returncode:
        raise RuntimeError(result.stderr.decode(errors="replace") or result.stdout.decode(errors="replace"))
    return result.stdout


def shell(*args, timeout=35):
    return adb("shell", *args, timeout=timeout).decode(errors="replace").strip()


def check(condition, details):
    if not condition:
        raise AssertionError(details)


def label(node):
    return node.get("text", "") or node.get("content-desc", "")


def labeled(text):
    return lambda node: label(node) == text


def edit_field(node):
    return node.get("class") == "android.widget.EditText"


def is_mainland_region(node):
    return (node.get("package", "").endswith(".settings")
            and node.get("resource-id") == "android:id/locale"
            and label(node) in {"中国", "China", "中国大陆", "China mainland"})


def permission_deny(node):
    return node.get("resource-id", "").endswith((
        "/permission_deny_button", "/permission_deny_and_dont_ask_again_button",
    ))


def enabled_action(node):
    return node.get("action-enabled") == "true"


def ui_nodes(xml):
    root = ET.fromstring(xml)
    parents = {child: node for node in root.iter() for child in node}
    nodes = list(root.iter("node"))
    for node in nodes:
        control = node
        while control is not None and control.get("clickable") != "true":
            control = parents.get(control)
        if control is not None:
            node.set("action-enabled", control.get("enabled", "false"))
            node.set("action-bounds", control.get("bounds", ""))
    return nodes


class Smoke:
    def __init__(self, evidence):
        self.evidence = evidence
        self.results = []

    def snapshot_tree(self):
        raw = adb("exec-out", "uiautomator", "dump", "/dev/tty", timeout=18)
        start = raw.find(b"<?xml")
        end = raw.find(b"</hierarchy>")
        if start == -1 or end == -1:
            raise ValueError(raw.decode(errors="replace")[:250])
        xml = raw[start:end + len(b"</hierarchy>")]
        return xml, ui_nodes(xml)

    def screenshot(self, name):
        png = adb("exec-out", "screencap", "-p")
        check(png.startswith(b"\x89PNG"), "Invalid screenshot")
        (self.evidence / f"{name}.png").write_bytes(png)

    def wait_ui(self, name, predicate, deny_again=False, scroll_steps=0, timeout=60):
        until = time.monotonic() + timeout
        last_xml = b""
        last_error = ""
        while time.monotonic() < until:
            try:
                last_xml, nodes = self.snapshot_tree()
                if any(label(node) == "Pixel Launcher isn't responding" for node in nodes):
                    close = next((node for node in nodes if node.get("resource-id") == "android:id/aerr_close"), None)
                    if close is not None:
                        (self.evidence / f"{name}-launcher-anr.xml").write_bytes(last_xml)
                        self.tap(close)
                        continue
                if deny_again:
                    dialog = next((node for node in nodes if permission_deny(node)), None)
                    if dialog is not None:
                        (self.evidence / f"{name}-repeated-permission.xml").write_bytes(last_xml)
                        self.tap(dialog)
                        continue
                match = next((node for node in nodes if predicate(node)), None)
                if match is not None:
                    (self.evidence / f"{name}.xml").write_bytes(last_xml)
                    return match, nodes
                if scroll_steps:
                    area = next((node for node in nodes if node.get("scrollable") == "true"), None)
                    if area is not None:
                        x1, y1, x2, y2 = map(int, re.findall(r"\d+", area.get("bounds", "")))
                        x = str((x1 + x2) // 2)
                        step = (y2 - y1) // 4
                        start, end = (y2 - step, y1 + step) if scroll_steps > 0 else (y1 + step, y2 - step)
                        shell("input", "swipe", x, str(start), x, str(end), "350")
                        scroll_steps += -1 if scroll_steps > 0 else 1
            except (RuntimeError, ValueError, ET.ParseError, subprocess.TimeoutExpired) as error:
                last_error = str(error)
            time.sleep(0.5)
        (self.evidence / f"{name}-last.xml").write_bytes(last_xml)
        self.screenshot(f"{name}-timeout")
        raise AssertionError(f"Timed out waiting for {name}. {last_error}")

    def tap(self, node):
        check(node.get("action-enabled", node.get("enabled")) == "true", f"Disabled target: {label(node)}")
        x1, y1, x2, y2 = map(int, re.findall(r"\d+", node.get("action-bounds", node.get("bounds", ""))))
        check(x2 > x1 and y2 > y1, "Empty touch bounds")
        shell("input", "tap", str((x1 + x2) // 2), str((y1 + y2) // 2))

    def click(self, name, predicate, scroll_steps=0):
        node, _ = self.wait_ui(name, predicate, scroll_steps=scroll_steps)
        self.tap(node)

    def launch(self, name):
        result = shell("am", "start", "-W", "-n",
                       CURRENT + "/app.knotwork.android.presentation.ui.MainActivity", timeout=80)
        (self.evidence / f"{name}-activity.txt").write_text(result + "\n")
        check("Status: ok" in result, result)

    def stop(self):
        shell("am", "force-stop", CURRENT)

    def chat(self, name):
        return self.wait_ui(name, lambda n: n.get("package") == CURRENT and edit_field(n), deny_again=True)[0]

    def skip(self, text, name):
        button, _ = self.wait_ui(name, labeled(text), deny_again=True)
        self.screenshot(name)
        self.tap(button)
        self.chat(name + "-chat")

    def settings(self, name, more, settings, search):
        self.click(name + "-more", labeled(more))
        self.click(name + "-settings", labeled(settings), scroll_steps=4)
        self.wait_ui(name + "-hub", labeled(search))

    def expect_starter(self, capture, title, pipeline, examples):
        _, nodes = self.wait_ui(capture, labeled(examples[-1]), deny_again=True)
        words = [label(node) for node in nodes]
        check(title in words, f"Missing chat title {title!r}: {words}")
        check(any(pipeline in word for word in words), f"Missing pipeline {pipeline!r}: {words}")
        check(all(example in words for example in examples), f"Missing an example: {words}")
        if title == "新聊天":
            check(words.count(title) >= 2, f"Header and empty-state titles did not both localize: {words}")
            check(not any("Local-only Q&A" in word for word in words), f"English pipeline leaked: {words}")
            check("New Chat" not in words, f"English chat title leaked: {words}")
        self.screenshot(capture)

    def app_languages(self):
        self.launch("english-first-start")
        self.skip("Skip", "onboarding-en")
        self.expect_starter(
            "starter-before-switch", "New Chat", "Local-only Q&A",
            [
                "Explain how a solar eclipse happens",
                "What is the difference between RAM and storage?",
                "Give me three practical tips for sleeping better",
            ],
        )
        self.settings("english", "More", "Settings", "Search settings")
        self.click("app-open-about", labeled("About"), scroll_steps=7)
        self.click("app-open-language", labeled("Language"))
        self.click("app-choose-zh", lambda n: label(n) in {"中文", "简体中文", "中文（简体）"})
        _, nodes = self.wait_ui("app-language-changed", lambda n: label(n) in {"语言", "更多"}, deny_again=True)
        if not any(label(node) == "语言" for node in nodes):
            self.settings("zh-after-picker", "更多", "设置", "搜索设置")
            self.click("zh-after-picker-about", labeled("关于"), scroll_steps=7)
            self.wait_ui("zh-after-picker-language", labeled("语言"))
        self.screenshot("zh-about-light")
        actual = shell("cmd", "locale", "get-app-locales", CURRENT, "--user", "0")
        (self.evidence / "selected-app-locales.txt").write_text(actual + "\n")
        check(re.search(r"\[zh(?:[-,\]])", actual), "App picker did not set Chinese: " + actual)
        self.stop()
        self.launch("app-zh-restart")
        self.wait_ui("zh-after-restart", labeled("更多"), deny_again=True)
        examples = [
            "讲讲日食是怎么发生的",
            "运行内存和存储空间有什么区别？",
            "给我三个改善睡眠的实用建议",
        ]
        self.expect_starter("starter-after-switch", "新聊天", "本机问答", examples)
        self.click("tap-zh-example", labeled(examples[0]))
        self.wait_ui(
            "starter-chinese-composer",
            lambda node: edit_field(node) and node.get("text") == examples[0],
        )
        self.screenshot("starter-chinese-composer")
        return "The same saved English starter chat now shows a Chinese title, pipeline and all three examples"

    def run(self, name, scenario):
        try:
            record = {"case": name, "status": "pass", "detail": scenario()}
        except (AssertionError, OSError, RuntimeError, ValueError, subprocess.TimeoutExpired) as error:
            record = {"case": name, "status": "fail", "detail": str(error)}
            self.screenshot(name + "-failure")
        self.results.append(record)
        print(json.dumps(record, ensure_ascii=False), flush=True)
        (self.evidence / "results.json").write_text(json.dumps(self.results, indent=2, ensure_ascii=False))
        return record["status"] == "pass"


def main():
    apk, output, api = sys.argv[1:]
    evidence = Path(output)
    evidence.mkdir(parents=True, exist_ok=True)
    check(adb("get-serialno").decode().strip().startswith("emulator-") and
          shell("getprop", "ro.kernel.qemu") == "1", "Requires a disposable emulator")
    check(shell("getprop", "ro.build.version.sdk") == api, "Wrong API level")
    adb("logcat", "-c")
    shell("input", "keyevent", "KEYCODE_WAKEUP")
    shell("wm", "dismiss-keyguard")
    shell("cmd", "uimode", "night", "no")
    adb("install", apk, timeout=180)
    with Path(apk).open("rb") as stream:
        apk_hash = hashlib.file_digest(stream, "sha256").hexdigest()
    (evidence / "target.json").write_text(json.dumps(
        {"head": os.environ["TARGET_HEAD"], "api": api, "apk_sha256": apk_hash}, indent=2))
    smoke = Smoke(evidence)
    try:
        smoke.run("saved_english_starter_after_chinese_switch", smoke.app_languages)
    finally:
        (evidence / "crash.txt").write_bytes(adb("logcat", "-b", "crash", "-d"))
    return int(len(smoke.results) != 1 or any(case["status"] != "pass" for case in smoke.results))


if __name__ == "__main__":
    sys.exit(main())
