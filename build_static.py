# -*- coding: utf-8 -*-
"""把课表打包成「纯静态网站」，可以直接上传到任何静态托管。

    python build_static.py

生成 dist/ 目录，里面是完整的静态站点：

    dist/index.html
    dist/style.css
    dist/app.js
    dist/icon.svg
    dist/manifest.webmanifest
    dist/sw.js
    dist/data.json          ← 你的课表数据

把这个目录整个上传到静态托管即可。页面会自动发现没有 /api，
改为读取同目录的 data.json。

课表有变动时：本地重新导入 → 再跑一次本脚本 → 覆盖上传 data.json 就够了。
"""

import json
import os
import shutil
import sys
from datetime import datetime

HERE = os.path.dirname(os.path.abspath(__file__))
WEB = os.path.join(HERE, "web")
DATA = os.path.join(HERE, "data")
OUT = os.path.join(HERE, "dist")

COPY = ["index.html", "style.css", "app.js", "icon.svg",
        "manifest.webmanifest", "sw.js"]


def read(path: str) -> str:
    with open(path, "r", encoding="utf-8") as f:
        return f.read()


def write(path: str, text: str) -> None:
    with open(path, "w", encoding="utf-8", newline="\n") as f:
        f.write(text)


def main() -> int:
    tt_path = os.path.join(DATA, "timetable.json")
    if not os.path.exists(tt_path):
        print("还没有课表数据。先运行 python app.py 导入一次。")
        return 1

    with open(tt_path, "r", encoding="utf-8") as f:
        tt = json.load(f)
    courses = tt.get("courses") or []
    if not courses:
        print("课表是空的，先导入。")
        return 1

    settings = {}
    st_path = os.path.join(DATA, "settings.json")
    if os.path.exists(st_path):
        with open(st_path, "r", encoding="utf-8") as f:
            settings = json.load(f)

    if os.path.isdir(OUT):
        shutil.rmtree(OUT)
    os.makedirs(OUT)

    # 1) 复制静态资源，并把绝对路径改成相对路径（方便部署到子目录）
    for name in COPY:
        src = os.path.join(WEB, name)
        if not os.path.exists(src):
            print(f"警告：缺少 {name}")
            continue
        text = read(src)

        if name == "index.html":
            for old, new in (
                ('href="/style.css"', 'href="style.css"'),
                ('src="/app.js"', 'src="app.js"'),
                ('href="/manifest.webmanifest"', 'href="manifest.webmanifest"'),
                ('href="/icon.svg"', 'href="icon.svg"'),
            ):
                text = text.replace(old, new)

        elif name == "app.js":
            text = text.replace("register('/sw.js')", "register('sw.js')")

        elif name == "manifest.webmanifest":
            try:
                m = json.loads(text)
                m["start_url"] = "./"
                m["scope"] = "./"
                for icon in m.get("icons", []):
                    icon["src"] = "icon.svg"
                text = json.dumps(m, ensure_ascii=False, indent=2)
            except json.JSONDecodeError:
                pass

        elif name == "sw.js":
            text = text.replace(
                "['/', '/index.html', '/style.css', '/app.js', '/icon.svg', '/manifest.webmanifest']",
                "['./', 'index.html', 'style.css', 'app.js', 'icon.svg', 'manifest.webmanifest']",
            )
            text = text.replace("caches.match('/index.html')", "caches.match('index.html')")

        write(os.path.join(OUT, name), text)

    # 2) 生成 data.json
    payload = {
        "settings": {
            "termStart": settings.get("termStart", ""),
            "periodsPerDay": settings.get("periodsPerDay", 12),
        },
        "courses": courses,
        "term": tt.get("term", ""),
        "publishedAt": datetime.now().strftime("%Y-%m-%d %H:%M"),
    }
    write(os.path.join(OUT, "data.json"),
          json.dumps(payload, ensure_ascii=False, indent=2))

    total = sum(
        os.path.getsize(os.path.join(OUT, n)) for n in os.listdir(OUT)
        if os.path.isfile(os.path.join(OUT, n))
    )

    print("静态站点已生成：dist/")
    print(f"  课程数  ：{len(courses)}")
    print(f"  学期    ：{payload['term'] or '（未记录）'}")
    print(f"  总大小  ：{total / 1024:.0f} KB")
    print()
    print("部署方式（任选其一）：")
    print("  1. 腾讯云 CloudBase 静态托管 → 把 dist 里所有文件传上去（推荐，国内快）")
    print("  2. Cloudflare Pages → 直接拖整个 dist 目录（免备案，但国内速度不稳）")
    print("  3. 任何支持静态文件的服务器 → 把 dist 上传到网站根目录")
    print()
    print("更新课表：本地重新导入 → 再跑一次本脚本 → 只覆盖上传 data.json")
    return 0


if __name__ == "__main__":
    sys.exit(main())
