"""Offline UI smoke test for a fresh disposable emulator. Leaves the demo timetable installed."""
import argparse
import re
import secrets
import subprocess
import time
from xml.etree import ElementTree

def shell(*parts):
    return subprocess.check_output(["adb", "-s", args.serial, "shell", *parts], timeout=30).decode("utf-8")


def launch():
    output = shell("am", "start", "-W", "-n", package + "/com.buct.coursetable.MainActivity")
    if "Status: ok" not in output:
        raise RuntimeError("Activity not started")


def page():
    # Only run on a dedicated emulator. Inspect the app UI, never the school login screen.
    for _ in range(3):
        time.sleep(.4)
        path = "/data/local/tmp/course-demo-" + secrets.token_hex(6) + ".xml"
        shell("uiautomator", "dump", path)
        try:
            data = shell("cat", path)
        finally:
            shell("rm", "-f", path)
        if "</hierarchy>" not in data:
            continue
        xml = data.split("</hierarchy>")[0] + "</hierarchy>"
        nodes = ElementTree.fromstring(xml).iter("node")
        # Native icon buttons and dense week cells expose their accessible labels.
        result = {}
        for element in nodes:
            if element.get("package") != package:
                continue
            for label in (element.get("text"), element.get("content-desc")):
                if label:
                    result[label] = element.get("bounds")
        if result:
            return result
    raise RuntimeError("No schedule screen from the specified package")


def tap(label):
    current = page()
    if label not in current:
        matches = [s for s in current if s.startswith(label + "，")]
        if len(matches) != 1:
            raise AssertionError(f"Expected control {label}")
        label = matches[0]
    x1,y1,x2,y2 = map(int, re.findall(r"\d+", current[label]))
    shell("input", "tap", str((x1+x2)//2), str((y1+y2)//2))


def preview(button):
    tap(button)
    tap("试用模拟课表")
    assert "导入预览 · 3 项" in page()


def open_history():
    tap("设置")
    visible = page()
    if "最近导入记录" not in visible:
        # In short windows the settings list continues below the navigation bar.
        assert "节次时间" in visible or "切换学期" in visible
        left, top, right, _ = map(int, re.findall(r"\d+", visible["课表"]))
        x = str((left + right) // 2)
        shell("input", "swipe", x, str(top * 3 // 4), x, str(top // 4), "400")
    tap("最近导入记录")


def assert_week(n, expected, absent):
    labels = page()
    assert f"第{n}周" in labels or any(f"选择周次，第{n}周，" in s for s in labels)
    assert any(s.startswith("数据结构，周一  第 3–4 节") for s in labels)
    assert any(s.startswith(expected + "，") for s in labels)
    assert not any(s.startswith(absent + "，") for s in labels)


def offline():
    assert shell("settings", "get", "global", "airplane_mode_on").strip() == "1"
    assert "Active default network: none" in shell("dumpsys", "connectivity")



if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("--serial", required=True)
    parser.add_argument("--release", action="store_true")
    args = parser.parse_args()
    if not re.fullmatch(r"emulator-\d+", args.serial):
        parser.error("Only use a dedicated test emulator.")
    package = "com.buct.coursetable" + ("" if args.release else ".debug")

    offline()
    launch()
    if "我的第一张课表" not in page():
        raise RuntimeError("Requires an empty test install. Will not reset or replace any existing data.")
    preview("导入课表")
    tap("取消")
    assert "我的第一张课表" in page()
    print("Cancel left the timetable empty.")
    preview("导入课表")
    tap("确认保存")
    assert_week(1, "计算机网络", "软件工程实验")
    tap("选择周次")
    tap("下周")
    assert_week(2, "软件工程实验", "计算机网络")
    tap("本周")
    print("Week filters and multi-period courses OK.")
    preview("导入课表")
    tap("确认保存")
    open_history()
    assert any("跳过重复 3 项" in text for text in page())
    tap("关闭")
    print("No duplicates after a second import.")
    shell("am", "force-stop", package)
    offline()
    launch()
    assert_week(1, "计算机网络", "软件工程实验")
    tap("全部课程")
    assert any("3 项" in text for text in page())
    tap("关闭")
    print("Offline process restart OK.")
