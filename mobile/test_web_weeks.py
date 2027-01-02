# -*- coding: utf-8 -*-
"""端到端测试：网页层到底有没有按周次过滤课程。

做法：
  1. 取本地服务上的 index.html / style.css / app.js，内联成一个单页
  2. 注入一个假的安卓原生桥，返回一份带周次的课表
  3. 用无头 Edge 打开，模拟点 6 次「下一周」
  4. 把每周实际渲染出的课程名写进 <title>，再解析出来

    python test_web_weeks.py
"""
import html
import json
import os
import re
import shutil
import subprocess
import sys
import tempfile

HERE = os.path.dirname(os.path.abspath(__file__))
WEB = os.path.join(HERE, "..", "web")
EDGE = r"C:\Program Files (x86)\Microsoft\Edge\Application\msedge.exe"

# 两门课：一门只在第 1/3/5 周，一门每周都上
COURSES = [
    {"name": "只在单周课", "teacher": "张三", "location": "A101",
     "weekday": 1, "start": 1, "end": 2, "weeks": [1, 3, 5]},
    {"name": "每周都上的课", "teacher": "李四", "location": "B202",
     "weekday": 2, "start": 3, "end": 4, "weeks": []},
    {"name": "只在第十九周", "teacher": "王五", "location": "C303",
     "weekday": 3, "start": 5, "end": 6, "weeks": [19]},
]

MOCK = """
window.CourseTableNative = {
  available: function () { return true; },
  openLogin: function () {},
  getExtracted: function () {
    return %s;
  },
  clearExtracted: function () {}
};
""" % json.dumps(json.dumps({"courses": COURSES}, ensure_ascii=False), ensure_ascii=False)

DRIVE = """
<script>
window.addEventListener('load', function () {
  setTimeout(function () {
    var out = [];
    function snap() {
      var names = [];
      var els = document.querySelectorAll('.course .c-name');
      for (var i = 0; i < els.length; i++) names.push(els[i].textContent);
      var label = document.getElementById('weekLabel');
      out.push((label ? label.textContent : '?') + ' => [' + names.join('|') + ']');
    }
    snap();
    var next = document.getElementById('nextWeek');
    for (var k = 0; k < 6; k++) {
      if (next) next.click();
      snap();
    }
    document.title = 'RESULT::' + out.join(' ;; ');
  }, 1200);
});
</script>
"""


def build_page():
    with open(os.path.join(WEB, "index.html"), encoding="utf-8") as f:
        page = f.read()
    with open(os.path.join(WEB, "style.css"), encoding="utf-8") as f:
        css = f.read()
    with open(os.path.join(WEB, "app.js"), encoding="utf-8") as f:
        js = f.read()

    page = page.replace('<link rel="stylesheet" href="/style.css">', "<style>" + css + "</style>")
    page = page.replace('<link rel="manifest" href="/manifest.webmanifest">', "")
    page = page.replace('<link rel="icon" href="/icon.svg">', "")
    page = page.replace('<link rel="apple-touch-icon" href="/icon-180.png">', "")
    page = page.replace('<link rel="apple-touch-icon" sizes="192x192" href="/icon-192.png">', "")
    page = page.replace(
        '<script src="/app.js"></script>',
        "<script>" + MOCK + "</script><script>" + js + "</script>" + DRIVE,
    )
    return page


def run_edge(page_text, workdir):
    path = os.path.join(workdir, "t.html")
    with open(path, "w", encoding="utf-8") as f:
        f.write(page_text)
    profile = tempfile.mkdtemp(prefix="webprof-", dir=workdir)
    out = os.path.join(workdir, "dump.html")
    err = os.path.join(workdir, "dump.err")
    args = [EDGE, "--edge-skip-compat-layer-relaunch", "--headless=new", "--disable-gpu", "--no-sandbox", "--no-first-run",
            "--user-data-dir=" + profile, "--virtual-time-budget=15000", "--dump-dom",
            "file:///" + path.replace("\\", "/")]
    with open(out, "wb") as f, open(err, "wb") as fe:
        subprocess.run(args, stdout=f, stderr=fe, timeout=120)
    with open(out, encoding="utf-8", errors="replace") as f:
        return f.read()


def main():
    work = tempfile.mkdtemp(prefix="webtest-")
    dump = run_edge(build_page(), work)

    m = re.search(r"<title>(.*?)</title>", dump, re.S)
    if not m:
        print("没拿到结果，页面可能没跑起来")
        return 1
    title = html.unescape(m.group(1))
    if "RESULT::" not in title:
        print("页面脚本没执行完，title =", title[:120])
        return 1

    payload = title.split("RESULT::", 1)[1]
    rows = [r.strip() for r in payload.split(";;") if r.strip()]

    print("=" * 60)
    print("  按周渲染结果")
    print("=" * 60)
    ok = True
    expect = {
        1: {"只在单周课", "每周都上的课"},
        2: {"每周都上的课"},
        3: {"只在单周课", "每周都上的课"},
        4: {"每周都上的课"},
        5: {"只在单周课", "每周都上的课"},
        6: {"每周都上的课"},
    }
    for row in rows:
        label, names = row.split("=>", 1)
        got = set(n.strip() for n in names.strip(" []").split("|") if n.strip())
        week = int(re.search(r"(\d+)", label).group(1)) if re.search(r"(\d+)", label) else -1
        want = expect.get(week)
        flag = ""
        if want is not None:
            if got == want:
                flag = "✅"
            else:
                flag = "❌ 应为 %s" % sorted(want)
                ok = False
        print("  %-8s %-40s %s" % (label.strip(), ",".join(sorted(got)) or "(空)", flag))

    print()
    print("结论:", "周次过滤正常" if ok else "周次过滤有问题")
    print("测试目录:", work)
    return 0 if ok else 1


if __name__ == "__main__":
    sys.exit(main())
