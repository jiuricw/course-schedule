# -*- coding: utf-8 -*-
"""检查打包后的 APK 里那份 extract.js 到底能不能解析出周次。

做法：从 APK 里把 assets/extract.js 抠出来，在无头 Edge 里跑两种真实场景：
  1) 列表视图（网页 DOM 路径）
  2) 正方接口返回的 kbList（接口路径）

用法：
    python check_apk.py
自动挑 mobile 目录下版本号最大的 课程表-v*.apk。
"""
import glob
import json
import os
import re
import subprocess
import sys
import tempfile
import zipfile

HERE = os.path.dirname(os.path.abspath(__file__))
EDGE = r"C:\Program Files (x86)\Microsoft\Edge\Application\msedge.exe"


def newest_apk():
    files = glob.glob(os.path.join(HERE, "\u8bfe\u7a0b\u8868-v*.apk"))
    if not files:
        return None

    def ver(p):
        m = re.search(r"v(\d+)\.(\d+)", os.path.basename(p))
        return (int(m.group(1)), int(m.group(2))) if m else (0, 0)

    return max(files, key=ver)


def read_extract(apk):
    with zipfile.ZipFile(apk) as z:
        names = [n for n in z.namelist() if n.endswith("extract.js")]
        if not names:
            return None
        return z.read(names[0]).decode("utf-8")


def run_page(page, work, name):
    path = os.path.join(work, name + ".html")
    with open(path, "w", encoding="utf-8") as f:
        f.write(page)
    profile = tempfile.mkdtemp(prefix="prof-", dir=work)
    out = os.path.join(work, name + ".dump.html")
    args = [EDGE, "--headless=new", "--disable-gpu", "--no-sandbox", "--no-first-run",
            "--user-data-dir=" + profile, "--virtual-time-budget=20000", "--dump-dom",
            "file:///" + path.replace("\\", "/")]
    with open(out, "wb") as f:
        subprocess.run(args, stdout=f, stderr=subprocess.DEVNULL, timeout=120)
    with open(out, encoding="utf-8", errors="replace") as f:
        dump = f.read()
    m = re.search(r'<pre id="res">(.*?)</pre>', dump, re.S)
    if not m:
        return None
    raw = m.group(1).strip()
    for a, b in (("&quot;", '"'), ("&amp;", "&"), ("&lt;", "<"), ("&gt;", ">")):
        raw = raw.replace(a, b)
    try:
        return json.loads(raw)
    except Exception:
        return {"_raw": raw[:300]}


HARNESS = """<!doctype html><html><head><meta charset="utf-8"></head><body>
%s
<pre id="res"></pre>
<script>window.__CTResult={deliver:function(j){
  document.getElementById('res').textContent=j;}};</script>
<script>var SRC=__SRC__;</script>
%s
<script>try{eval(SRC);}catch(e){document.getElementById('res').textContent=
  JSON.stringify({ok:false,reason:'harness',message:String(e)});}</script>
</body></html>"""


def case_dom(src, work):
    info = ("\u5927\u5b66\u82f1\u8bed3\u2605 \u5468\u6570\uff1a"
            "1-2\u5468,4-5\u5468,7-8\u5468,11-13\u5468(\u5355),"
            "14-16\u5468(\u53cc),17\u5468 \u6821\u533a:\u5317\u533a "
            "\u4e0a\u8bfe\u5730\u70b9\uff1a\u4e8c\u6559C-405 "
            "\u6559\u5e08 \uff1a\u674e\u5c0f\u7532")
    body = ("<table><tr><td>\u661f\u671f</td><td>\u8282\u6b21</td>"
            "<td>\u8bfe\u8868\u4fe1\u606f</td></tr>"
            "<tr><td>\u661f\u671f\u4e00</td><td>1-2</td><td>" + info + "</td></tr></table>")
    page = HARNESS % (body, "")
    return run_page(page.replace("__SRC__", json.dumps(src)), work, "dom")


def case_api(src, work):
    zcds = [
        "1-2\u5468,4-5\u5468,7-8\u5468,11-13\u5468(\u5355),14-16\u5468(\u53cc),17\u5468",
        "3\u5468,6\u5468,9\u5468,12\u5468,15\u5468",
        "\u7b2c19\u5468",
        "1-7\u5468,9-11\u5468(\u5355),12-17\u5468",
    ]
    kb = [{"kcmc": "\u5927\u5b66\u82f1\u8bed3", "xm": "\u674e\u5c0f\u7532",
           "cdmc": "\u4e8c\u6559C-405", "xqj": "1", "jcs": "1-2", "zcd": z}
          for z in zcds]
    mock = ("<script>window.fetch=function(){return Promise.resolve({"
            "text:function(){return Promise.resolve(%s);},status:200});};</script>"
            % json.dumps(json.dumps({"kbList": kb}, ensure_ascii=False), ensure_ascii=False))
    page = HARNESS % ("<div>2026-2027\u5b66\u5e74\u7b2c1\u5b66\u671f</div>", mock)
    return run_page(page.replace("__SRC__", json.dumps(src)), work, "api")


def report(title, res, expect_weeks):
    print("\n=== %s ===" % title)
    if res is None:
        print("  页面没产出结果")
        return False
    print("  ok=%s  source=%s  课程数=%s"
          % (res.get("ok"), res.get("source"), len(res.get("courses") or [])))
    ok = True
    for c in (res.get("courses") or []):
        w = c.get("weeks") or []
        mark = "" if w else "   <-- 空"
        print("    %-10s weeks=%s%s" % (c.get("name"), w, mark))
        if not w:
            note = c.get("weekNote")
            if note:
                print("       weekNote:", note)
            ok = False
    if expect_weeks and not ok:
        print("  !! 有课程周次为空")
    return ok


def main():
    apk = newest_apk()
    if not apk:
        print("找不到 APK")
        return 1
    print("检查 APK:", os.path.basename(apk))
    src = read_extract(apk)
    if not src:
        print("APK 里没有 extract.js")
        return 1

    work = tempfile.mkdtemp(prefix="apkcheck-")
    a = report("列表视图（DOM）", case_dom(src, work), True)
    b = report("正方接口（kbList）", case_api(src, work), True)
    print("\n结论:", "两条路径周次都正常" if (a and b) else "有异常，见上面")
    return 0 if (a and b) else 1


if __name__ == "__main__":
    sys.exit(main())
