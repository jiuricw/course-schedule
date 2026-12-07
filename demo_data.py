# -*- coding: utf-8 -*-
"""生成一份演示课表，用来在导入前先看看界面效果。

    python demo_data.py          写入演示数据
    python demo_data.py --clear  清空，回到空状态

演示数据的开学日期会按「今天正好是第 13 周」倒推，所以打开就能看到课。
"""

import json
import os
import sys
from datetime import date, timedelta

HERE = os.path.dirname(os.path.abspath(__file__))
DATA = os.path.join(HERE, "data")
SETTINGS = os.path.join(DATA, "settings.json")
TIMETABLE = os.path.join(DATA, "timetable.json")

DEMO_COURSES = [
    # (课名, 教师, 地点, 周几, 起始节, 结束节, 周次)
    ("高等数学 A", "张伟", "教1-101", 1, 1, 2, list(range(1, 17))),
    ("数据结构", "李娜", "实验楼302", 1, 3, 4, list(range(1, 17))),
    ("大学物理", "王强", "教2-204", 1, 5, 6, list(range(1, 17))),
    ("大学英语", "陈静", "外语楼205", 2, 1, 2, list(range(1, 17))),
    ("数据结构", "李娜", "实验楼302", 2, 3, 4, list(range(1, 17))),
    ("形势与政策", "刘洋", "教3-101", 2, 7, 8, [3, 4, 5, 6, 8, 9]),
    ("高等数学 A", "张伟", "教1-101", 3, 1, 2, list(range(1, 17))),
    ("体育（篮球）", "赵勇", "体育馆", 3, 3, 4, list(range(1, 17))),
    ("操作系统", "孙丽", "教1-305", 4, 1, 2, list(range(1, 17))),
    ("大学物理", "王强", "教2-204", 4, 3, 4, list(range(1, 17))),
    ("程序设计实验", "李娜", "实验楼302", 4, 5, 8, list(range(1, 16, 2))),
    ("大学英语", "陈静", "外语楼205", 5, 1, 2, list(range(1, 17))),
    ("离散数学", "周杰", "教1-201", 5, 3, 4, list(range(1, 17))),
    ("职业生涯规划", "吴敏", "教4-102", 5, 9, 10, list(range(5, 13))),
]


def write_demo() -> None:
    # 已经有真实课表时不要直接覆盖
    if os.path.exists(TIMETABLE) and "--force" not in sys.argv:
        try:
            with open(TIMETABLE, "r", encoding="utf-8") as f:
                existing = json.load(f)
            if existing.get("courses"):
                print("检测到你已经导入过课表（%d 门课）。" % len(existing["courses"]))
                print("继续会覆盖掉它。确实要用演示数据请加 --force：")
                print()
                print("    python demo_data.py --force")
                return
        except (json.JSONDecodeError, OSError):
            pass

    os.makedirs(DATA, exist_ok=True)

    today = date.today()
    monday_this_week = today - timedelta(days=today.weekday())
    term_start = monday_this_week - timedelta(weeks=12)  # 今天正好第 13 周

    courses = [
        {
            "name": name, "teacher": teacher, "location": loc,
            "weekday": wd, "start": st, "end": en, "weeks": weeks, "campus": "",
        }
        for name, teacher, loc, wd, st, en, weeks in DEMO_COURSES
    ]

    with open(TIMETABLE, "w", encoding="utf-8") as f:
        json.dump({"courses": courses, "term": "第一学期（演示数据）",
                   "xnm": str(today.year), "xqm": "3"},
                  f, ensure_ascii=False, indent=2)

    settings = {}
    if os.path.exists(SETTINGS):
        try:
            with open(SETTINGS, "r", encoding="utf-8") as f:
                settings = json.load(f)
        except json.JSONDecodeError:
            settings = {}
    settings.setdefault("baseUrl", "")
    settings.setdefault("username", "")
    settings["termStart"] = term_start.isoformat()
    settings.setdefault("periodsPerDay", 12)
    settings.setdefault("xnm", str(today.year))
    settings.setdefault("xqm", "3")

    with open(SETTINGS, "w", encoding="utf-8") as f:
        json.dump(settings, f, ensure_ascii=False, indent=2)

    print(f"已写入演示数据：{len(courses)} 门课")
    print(f"开学第一周周一：{term_start}（今天算第 13 周）")
    print("刷新页面即可看到。")


def clear() -> None:
    for path in (TIMETABLE,):
        if os.path.exists(path):
            os.remove(path)
    print("已清空课表数据（设置保留）。刷新页面即可。")


if __name__ == "__main__":
    if "--clear" in sys.argv:
        clear()
    else:
        write_demo()
