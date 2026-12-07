# -*- coding: utf-8 -*-
"""直接测 extract.js 里的 parseWeeks：严格规则 / 宽松规则 / 合并结果分别是多少。"""
import json
import os
import re
import subprocess
import tempfile

HERE = os.path.dirname(os.path.abspath(__file__))
SRC = os.path.join(HERE, "android", "app", "src", "main", "assets", "extract.js")
EDGE = r"C:\Program Files (x86)\Microsoft\Edge\Application\msedge.exe"

CASES = [
    "1-2周,4-5周,7-8周,11-13周(单),14-16周(双),17周",
    "3周,6周,9周,12周,15周",
    "第19周",
    "1-7周,9-11周(单),12-17周",
]


def main():
    with open(SRC, encoding="utf-8") as f:
        src = f.read()

    # 把 IIFE 内部的函数暴露到 window 上（挂在最后一个 })(); 之前）
    head, sep, tail = src.rpartition("})();")
    if not sep:
        print("extract.js 结构不符，找不到结尾")
        return 1
    src2 = (head
            + "window.__pw=parseWeeks;window.__strict=parseWeeksStrict;"
              "window.__loose=parseWeeksLoose;\n"
            + sep + tail)

    calls = "".join(
        "out.push({s:%s,strict:window.__strict(%s),loose:window.__loose(%s),all:window.__pw(%s)});\n"
        % (json.dumps(c, ensure_ascii=False), json.dumps(c, ensure_ascii=False),
           json.dumps(c, ensure_ascii=False), json.dumps(c, ensure_ascii=False))
        for c in CASES
    )
    page = (
        "<!doctype html><html><head><meta charset='utf-8'></head><body>"
        "<pre id='res'></pre><script>" + src2 + "</script>"
        "<script>var out=[];\n" + calls +
        "document.getElementById('res').textContent=JSON.stringify(out);</script>"
        "</body></html>"
    )

    work = tempfile.mkdtemp(prefix="pw-")
    path = os.path.join(work, "t.html")
    with open(path, "w", encoding="utf-8") as f:
        f.write(page)
    prof = tempfile.mkdtemp(prefix="prof-", dir=work)
    out = os.path.join(work, "d.html")
    subprocess.run(
        [EDGE, "--headless=new", "--disable-gpu", "--no-sandbox", "--no-first-run",
         "--user-data-dir=" + prof, "--virtual-time-budget=8000", "--dump-dom",
         "file:///" + path.replace("\\", "/")],
        stdout=open(out, "wb"), stderr=subprocess.DEVNULL, timeout=90,
    )
    with open(out, encoding="utf-8", errors="replace") as f:
        dump = f.read()
    m = re.search(r"<pre id='res'>(.*?)</pre>", dump, re.S) or \
        re.search(r'<pre id="res">(.*?)</pre>', dump, re.S)
    if not m:
        print("没有输出")
        return 1

    raw = m.group(1).strip()
    for a, b in (("&quot;", '"'), ("&amp;", "&"), ("&lt;", "<"), ("&gt;", ">")):
        raw = raw.replace(a, b)
    for row in json.loads(raw):
        print("输入 :", row["s"])
        print("  严格:", row["strict"])
        print("  宽松:", row["loose"])
        print("  合并:", row["all"])
        print()
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
