# -*- coding: utf-8 -*-
"""把当前课表导出成一个自包含的 HTML 文件。

    python export_single.py

生成 `课程表-离线版.html`，里面已经内嵌了样式、脚本和课表数据，
不依赖服务端、不依赖网络，拷到手机或电脑上双击就能看。

适合「人在外面、只想看课表」的场景。数据停留在导出那一刻，
课表有变动时重新导出一次即可。
"""

import base64
import json
import os
import sys
from datetime import datetime

HERE = os.path.dirname(os.path.abspath(__file__))
WEB = os.path.join(HERE, "web")
DATA = os.path.join(HERE, "data")
OUT = os.path.join(HERE, "课程表-离线版.html")


def read(path: str) -> str:
    with open(path, "r", encoding="utf-8") as f:
        return f.read()


def main() -> int:
    tt_path = os.path.join(DATA, "timetable.json")
    st_path = os.path.join(DATA, "settings.json")

    if not os.path.exists(tt_path):
        print("还没有课表数据。先在电脑上导入一次，再导出。")
        return 1

    with open(tt_path, "r", encoding="utf-8") as f:
        timetable = json.load(f)
    courses = timetable.get("courses") or []
    if not courses:
        print("课表是空的，先导入再导出。")
        return 1

    settings = {}
    if os.path.exists(st_path):
        with open(st_path, "r", encoding="utf-8") as f:
            settings = json.load(f)

    payload = {
        "settings": {
            "termStart": settings.get("termStart", ""),
            "periodsPerDay": settings.get("periodsPerDay", 12),
        },
        "courses": courses,
        "exportedAt": datetime.now().strftime("%Y-%m-%d %H:%M"),
        "term": timetable.get("term", ""),
    }
    data_json = json.dumps(payload, ensure_ascii=False)
    # 防止数据里出现 </script> 把脚本标签截断
    data_json = data_json.replace("</", "<\\/")

    html = read(os.path.join(WEB, "index.html"))
    css = read(os.path.join(WEB, "style.css"))
    js = read(os.path.join(WEB, "app.js"))
    icon_b64 = base64.b64encode(
        read(os.path.join(WEB, "icon.svg")).encode("utf-8")
    ).decode("ascii")
    icon_uri = f"data:image/svg+xml;base64,{icon_b64}"

    replacements = [
        ('<link rel="manifest" href="/manifest.webmanifest">', ""),
        ('<link rel="icon" href="/icon.svg">',
         f'<link rel="icon" href="{icon_uri}">'),
        ('<link rel="apple-touch-icon" href="/icon.svg">',
         f'<link rel="apple-touch-icon" href="{icon_uri}">'),
        ('<link rel="stylesheet" href="/style.css">',
         f"<style>\n{css}\n</style>"),
        ('<script src="/app.js"></script>',
         f"<script>window.__EMBEDDED__={data_json};</script>\n"
         f"<script>\n{js}\n</script>"),
    ]
    for old, new in replacements:
        if old not in html:
            print(f"警告：index.html 里没找到 {old!r}，可能页面结构变了")
        html = html.replace(old, new)

    html = html.replace(
        "<title>课程表</title>",
        f"<title>课程表 · {payload['exportedAt']}</title>",
    )

    with open(OUT, "w", encoding="utf-8") as f:
        f.write(html)

    size_kb = os.path.getsize(OUT) / 1024
    print(f"已生成：{os.path.basename(OUT)}")
    print(f"  课程数  ：{len(courses)}")
    print(f"  学期    ：{payload['term'] or '（未记录）'}")
    print(f"  开学日期：{payload['settings']['termStart'] or '（未设置，周次可能不准）'}")
    print(f"  导出时间：{payload['exportedAt']}")
    print(f"  文件大小：{size_kb:.0f} KB")
    print()
    print("把这个文件发到手机上（微信「文件传输助手」最方便），")
    print("用浏览器打开即可，不需要电脑开机，也不需要网络。")
    return 0


if __name__ == "__main__":
    sys.exit(main())
