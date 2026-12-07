# -*- coding: utf-8 -*-
"""用无头 Edge 验证 extract.js 在各种课表排版下的解析结果。

    python test_extract.py
"""
import html
import json
import os
import shutil
import subprocess
import sys
import tempfile

HERE = os.path.dirname(os.path.abspath(__file__))
SRC = os.path.join(HERE, "android", "app", "src", "main", "assets", "extract.js")
EDGE = r"C:\Program Files (x86)\Microsoft\Edge\Application\msedge.exe"

# ---------- A: 正方风格（第1-2节 / 星期一 / 多行单元格） ----------
A = """
<table>
  <tr><th>节次</th><th>星期一</th><th>星期二</th><th>星期三</th><th>星期四</th><th>星期五</th></tr>
  <tr>
    <td>第1-2节</td>
    <td>高等数学A<br>张伟<br>教1-101<br>1-16周</td>
    <td>大学英语3<br>李小甲<br>二教C-405<br>1-16周</td>
    <td></td>
    <td>数据结构<br>王小乙<br>二教D-409<br>1-15周(单)</td>
    <td></td>
  </tr>
  <tr>
    <td>第3-4节</td>
    <td></td>
    <td>离散数学<br>周小丙<br>一教A-212<br>1-17周</td>
    <td>普通物理(Ⅱ)<br>陈小丁<br>一教A阶-202<br>2-18周</td>
    <td></td>
    <td>电路与模拟电子技术<br>许戊<br>一教A-303<br>1-18周</td>
  </tr>
</table>
"""

# ---------- B: 强智风格（周一~周日 / 1-2 节） ----------
B = """
<table class="Nsb_r_list">
  <tr><td>时间</td><td>周一</td><td>周二</td><td>周三</td><td>周四</td><td>周五</td><td>周六</td><td>周日</td></tr>
  <tr><td>1-2</td><td>马克思主义基本原理<br>林小己<br>二教C-302<br>1-13周</td><td></td><td></td><td></td><td></td><td></td><td></td></tr>
  <tr><td>3-4</td><td></td><td>形势与政策（II）<br>赵小庚<br>一教B-104<br>16-17周</td><td></td><td>MATLAB基础与应用<br>吴辛<br>第四微机室-实验楼A406<br>1-9周</td><td></td><td></td><td></td></tr>
</table>
"""

# ---------- C: 带 rowspan 的跨节次表格 ----------
C = """
<table>
  <tr><th>节次</th><th>星期一</th><th>星期二</th><th>星期三</th></tr>
  <tr>
    <td>1</td>
    <td rowspan="2">数据结构实验<br>王小乙<br>第八微机室-实验楼A410<br>1-8周,10-16周</td>
    <td>体育(Ⅲ)<br>阿小壬<br>体育场-篮球场07<br>1-17周</td>
    <td></td>
  </tr>
  <tr><td>2</td><td></td><td>大学物理实验<br>郑小癸<br>实验楼B-101<br>3-16周(双)</td></tr>
</table>
"""

# ---------- E: 窄屏「一字一行」+ 混合单双周（真实截图复刻） ----------
E = """
<table>
  <tr>
    <td>时间段</td><td>节次</td>
    <td>星期一</td><td>星期二</td><td>星期三</td><td>星期四</td><td>星期五</td><td>星期六</td><td>星期日</td>
  </tr>
  <tr>
    <td>上午</td><td>1</td>
    <td rowspan="2">大<br>学<br>英<br>语3<br>★<br>(1-2<br>节)1<br>-2<br>周,4<br>-5<br>周,7<br>-8<br>周,1<br>1-1<br>3周<br>(单),<br>14-<br>16<br>周<br>(双),<br>17<br>周<br>北区</td>
    <td></td><td></td><td></td><td></td><td></td><td></td>
  </tr>
  <tr><td>上午</td><td>2</td><td></td><td></td><td></td><td></td><td></td><td></td></tr>
</table>
"""

# ---------- D: 不是课程表的页面（应判定失败） ----------
D = """
<table>
  <tr><th>学号</th><th>姓名</th><th>专业</th></tr>
  <tr><td>0000000000</td><td>张三</td><td>计算机科学与技术</td></tr>
</table>
"""

# ---------- H: 页面里有多张表，第一张是空的干扰表 ----------
H = """
<table><tr><td>学年</td><td>2026-2027</td></tr><tr><td>学期</td><td>1</td></tr></table>
<table>
  <tr><th>节次</th><th>星期一</th><th>星期二</th><th>星期三</th><th>星期四</th><th>星期五</th></tr>
  <tr><td>1-2</td><td></td><td></td><td></td><td></td><td></td></tr>
  <tr><td>3-4</td><td></td><td></td><td></td><td></td><td></td></tr>
  <tr><td>5-6</td><td></td><td></td><td></td><td></td><td></td></tr>
  <tr><td>7-8</td><td></td><td></td><td></td><td></td><td></td></tr>
</table>
<table>
  <tr><th>节次</th><th>星期一</th><th>星期二</th><th>星期三</th><th>星期四</th><th>星期五</th></tr>
  <tr><td>1-2</td><td>高等数学A<br>张伟<br>教1-101<br>1-16周</td><td></td><td></td><td></td><td></td></tr>
</table>
"""

# ---------- I: 表头拆成两行（「星期」/「一」） ----------
I = """
<table>
  <tr><td>节次</td><td>星期</td><td>星期</td><td>星期</td><td>星期</td><td>星期</td></tr>
  <tr><td></td><td>一</td><td>二</td><td>三</td><td>四</td><td>五</td></tr>
  <tr><td>1-2</td><td>大学英语3<br>李小甲<br>二教C-405<br>1-16周</td><td></td><td></td><td></td><td></td></tr>
</table>
"""

# ---------- J: 学年下拉是 "2026-2027"、学期是 "1"，接口只认 2026/3 ----------
J_SELECTS = """
<select id="xnm"><option value="2026-2027" selected>2026-2027</option></select>
<select id="xqm"><option value="1" selected>1</option></select>
"""

# ---------- K: 复刻真实页面的周视图（标题行 + 时间段/节次） ----------
K = """
<table>
  <tr><td colspan="9">2026-2027学年第1学期</td></tr>
  <tr><td>时间段</td><td>节次</td><td>星期一</td><td>星期二</td><td>星期三</td>
      <td>星期四</td><td>星期五</td><td>星期六</td><td>星期日</td></tr>
  <tr>
    <td rowspan="3">上午</td><td>1</td>
    <td>大学英语3★(1-2节)1-2周,4-5周,7-8周,11-13周(单),14-16周(双),17周</td>
    <td>数据结构实验◇(1-4节)第1-8周,10-16周</td>
    <td></td><td></td><td></td><td></td><td></td>
  </tr>
  <tr><td>2</td><td></td><td></td><td></td><td></td><td></td><td></td><td></td></tr>
  <tr>
    <td>3</td>
    <td>电路与模拟电子技术★(3-5节)1-9周,11-18周</td>
    <td></td><td></td><td></td><td></td><td></td><td></td>
  </tr>
</table>
"""

# ---------- L: 列表视图（星期 | 节次 | 课表信息） ----------
L = """
<table>
  <tr><td colspan="3">2026-2027学年第1学期</td></tr>
  <tr><td>星期</td><td>节次</td><td>课表信息</td></tr>
  <tr><td rowspan="2">星期一</td><td>1-2</td>
      <td>大学英语3★ 周数：1-2周,4-5周,7-8周,11-13周(单),14-16周(双),17周 北区</td></tr>
  <tr><td>3-4</td><td>数据结构实验◇ 周数：第1-8周,10-16周 第八微机室</td></tr>
  <tr><td>星期二</td><td>1-2</td><td>体育(Ⅲ) 周数：1-17周 体育场</td></tr>
</table>
"""

# ---------- M: 真实单元格（一个格子里两门课，十几个字段） ----------
M = """
<table>
  <tr><td colspan="9">2026-2027学年第1学期 示例生的课表</td></tr>
  <tr><td>时间段</td><td>节次</td><td>星期一</td><td>星期二</td><td>星期三</td>
      <td>星期四</td><td>星期五</td><td>星期六</td><td>星期日</td></tr>
  <tr>
    <td rowspan="2">上午</td><td>1</td>
    <td>大学英语3★<br> (1-2节)1-2周,4-5周,7-8周,11-13周(单),14-16周(双),17周<br><br>
        北区 二教C-405<br><br> 李小甲<br><br> 大学英语3-0003<br><br> 2025<br><br>
        考试<br><br> 讲课:32<br><br> 2<br><br> 32<br><br> 2.0<br><br>
        大学英语3★<br> (1-2节)3周,6周,9周,12周,15周<br><br>
        北区 实验楼F-304<br><br> 李小甲<br><br> 大学英语3-0003<br><br> 2025<br><br>
        考试<br><br> 讲课:32<br><br> 2<br><br> 32<br><br> 2.0</td>
    <td></td><td></td><td></td><td></td><td></td><td></td>
  </tr>
  <tr>
    <td>2</td>
    <td>数据结构实验◇<br> (1-4节)第19周<br><br> 北区 第八微机室-实验楼A410<br><br>
        王小乙<br><br> 数据结构实验-0003<br><br> 计科0001;计科0002<br><br> 考查<br><br>
        上机:32<br><br> 32<br><br> 32<br><br> 1.0</td>
    <td></td><td></td><td></td><td></td><td></td><td></td>
  </tr>
</table>
"""

# ---------- N: 真实列表视图（rowspan + 标签式字段） ----------
def _info(name, weeks, room, teacher, extra=""):
    return ("%s★ 周数：%s 校区:北区 上课地点：%s 教师 ：%s "
            "教学班：%s-0003 教学班组成：计科0001;计科0002 考核方式：考试 %s"
            % (name, weeks, room, teacher, name, extra))


N = ("<table>"
     "<tr><td colspan='3'>2026-2027学年第1学期 示例生的课表 学号：0000000000</td></tr>"
     "<tr><td>星期</td><td>节次</td><td>课表信息</td></tr>"
     "<tr><td rowspan='7'>星期一</td><td rowspan='2'>1-2</td><td>"
     + _info("大学英语3", "1-2周,4-5周,7-8周,11-13周(单),14-16周(双),17周", "二教C-405", "李小甲")
     + "</td></tr>"
     "<tr><td>" + _info("大学英语3", "3周,6周,9周,12周,15周", "实验楼F-304", "李小甲") + "</td></tr>"
     "<tr><td>1-4</td><td>" + _info("数据结构实验", "第19周", "第八微机室-实验楼A410", "王小乙") + "</td></tr>"
     "<tr><td>3-5</td><td>" + _info("数据结构", "1-7周,9-11周(单),12-17周", "二教D-409", "王小乙") + "</td></tr>"
     "<tr><td>6-7</td><td>" + _info("离散数学", "1-9周,11-17周", "一教A-212", "周小丙") + "</td></tr>"
     "<tr><td>6-9</td><td>" + _info("数据结构实验", "第19周", "第八微机室-实验楼A410", "王小乙") + "</td></tr>"
     "<tr><td>8-9</td><td>" + _info("体育(Ⅲ)", "1-2周,5-9周,11-17周", "体育场（南区）-篮球场07", "阿小壬·示例名") + "</td></tr>"
     "<tr><td rowspan='2'>星期二</td><td>1-4</td><td>"
     + _info("数据结构实验", "第19周", "第八微机室-实验楼A410", "王小乙") + "</td></tr>"
     "<tr><td>3-5</td><td>" + _info("大学物理实验(II)", "3-9周,11-16周", "未排地点", "郑小癸") + "</td></tr>"
     "</table>")

# ---------- O: 完全没有表格，课表是 div 摆的 ----------
O = ("<div>星期 节次 课表信息</div>"
     "<div>星期一</div>"
     "<div>1-2</div>"
     "<div>" + _info("大学英语3", "1-2周,4-5周,7-8周,11-13周(单),14-16周(双),17周", "二教C-405", "李小甲") + "</div>"
     "<div>3-5</div>"
     "<div>" + _info("数据结构", "1-7周,9-11周(单),12-17周", "二教D-409", "王小乙") + "</div>"
     "<div>星期二</div>"
     "<div>1-4</div>"
     "<div>" + _info("数据结构实验", "第19周", "第八微机室-实验楼A410", "王小乙") + "</div>")

# ---------- P: 混入零宽字符 / 全角数字（页面上完全看不见） ----------
P = (
    "<table>"
    "<tr><td>星期</td><td>节次</td><td>课表信息</td></tr>"
    "<tr><td>星期一</td><td>1-2</td><td>"
    "\u5927\u5b66\u82f1\u8bed3\u2605 \u5468\u6570\uff1a"
    "1\u200b-2\u5468,4\u200b-5\u5468,7-8\u5468 "
    "\u6821\u533a:\u5317\u533a \u4e0a\u8bfe\u5730\u70b9\uff1a\u4e8c\u6559C-405 "
    "\u6559\u5e08 \uff1a\u674e\u5c0f\u7532"
    "</td></tr>"
    "<tr><td>星期二</td><td>3-5</td><td>"
    "\u6570\u636e\u7ed3\u6784\u2605 \u5468\u6570\uff1a"
    "\uff11-\uff17\u5468,\uff11\uff12-\uff11\uff17\u5468 "
    "\u6821\u533a:\u5317\u533a \u4e0a\u8bfe\u5730\u70b9\uff1a\u4e8c\u6559D-409 "
    "\u6559\u5e08 \uff1a\u738b\u5c0f\u4e59"
    "</td></tr>"
    "</table>"
)

# ---------- Q: 数字之间夹着奇怪字符（严格规则漏掉，靠宽松兜底） ----------
Q = (
    "<table>"
    "<tr><td>星期</td><td>节次</td><td>课表信息</td></tr>"
    "<tr><td>星期一</td><td>1-2</td><td>"
    "\u5927\u5b66\u82f1\u8bed3\u2605 \u5468\u6570\uff1a"
    "1\u2061-2\u5468,4\u2061-5\u5468,7\u2061-8\u5468 "
    "\u6821\u533a:\u5317\u533a \u4e0a\u8bfe\u5730\u70b9\uff1a\u4e8c\u6559C-405 "
    "\u6559\u5e08 \uff1a\u674e\u5c0f\u7532"
    "</td></tr>"
    "</table>"
)

FIXTURES = [
    # name, html, 期望周次, mock, 期望课名
    ("A_zhengfang", A, None, None, None),
    ("B_qiangzhi", B, None, None, None),
    ("C_rowspan", C, None, None, None),
    ("E_narrow_shattered", E, [1, 2, 4, 5, 7, 8, 11, 13, 14, 16, 17], None, "大学英语3"),
    ("D_not_a_timetable", D, "fail", None, None),
    ("H_multi_table", H, list(range(1, 17)), None, "高等数学A"),
    ("I_split_header", I, list(range(1, 17)), None, "大学英语3"),
    # 学年写成 2026-2027、学期写成 1，接口只认 2026/3 → 考查参数规范化
    ("J_term_normalize", J_SELECTS + E, list(range(1, 17)), "strict_terms", "接口课"),
    # 复刻真实页面：标题行 + 时间段/节次 的周视图
    ("K_real_grid", K, [1, 2, 4, 5, 7, 8, 11, 13, 14, 16, 17], None, "大学英语3"),
    # 列表视图（星期 / 节次 / 课表信息）
    ("L_list_view", L, [1, 2, 4, 5, 7, 8, 11, 13, 14, 16, 17], None, "大学英语3"),
    # 真实单元格：一格两门课（最贴近实际的情况）
    ("M_multi_course_cell", M, [1, 2, 4, 5, 7, 8, 11, 13, 14, 16, 17], None, "大学英语3"),
    # 真实列表视图：rowspan + 标签式字段（周数/校区/上课地点/教师）
    ("N_real_list", N, [1, 2, 4, 5, 7, 8, 11, 13, 14, 16, 17], None, "大学英语3"),
    # 没有 table，课表是 div 摆的 → 走整页文本
    ("O_no_table", O, [1, 2, 4, 5, 7, 8, 11, 13, 14, 16, 17], None, "大学英语3"),
    # 混入零宽字符和全角数字（屏幕上完全看不见，但会打断正则）
    ("P_invisible_chars", P, [1, 2, 4, 5, 7, 8], None, "大学英语3"),
    # 数字之间夹着 \u2061 这类字符：严格规则失败，宽松兜底要能救回来
    ("Q_loose_fallback", Q, [1, 2, 4, 5, 7, 8], None, "大学英语3"),
    # 接口能通，但 zcd 是空的 → 必须回退到解析页面表格
    ("F_api_without_weeks", E, [1, 2, 4, 5, 7, 8, 11, 13, 14, 16, 17], "empty_zcd", "大学英语3"),
    # 接口能通且有周次 → 直接用接口数据
    ("G_api_with_weeks", E, None, "with_weeks", None),
]

MOCK_API = {
    # 返回 kbList 但没有周次字段
    "empty_zcd": (
        "window.fetch=function(){return Promise.resolve({text:function(){"
        "return Promise.resolve(JSON.stringify({kbList:["
        "{kcmc:'接口返回的课',xqj:'3',jcs:'5-6',zcd:''}]}));}});};"
    ),
    # 返回完整数据
    "with_weeks": (
        "window.fetch=function(){return Promise.resolve({text:function(){"
        "return Promise.resolve(JSON.stringify({kbList:["
        "{kcmc:'接口课',xm:'某老师',cdmc:'A101',xqj:'3',jcs:'5-6',zcd:'1-16周'}]}));}});};"
    ),
    # 只在参数被正确规范化时才返回数据（考查 2026-2027 → 2026、学期 1 → 3）
    "strict_terms": (
        "window.fetch=function(url,opt){var b=(opt&&opt.body)||'';"
        "var ok=b.indexOf('xnm=2026')>=0&&b.indexOf('xqm=3')>=0;"
        "var kb=ok?[{kcmc:'接口课',xm:'某老师',cdmc:'A101',xqj:'3',jcs:'5-6',zcd:'1-16周'}]:[];"
        "return Promise.resolve({text:function(){"
        "return Promise.resolve(JSON.stringify({kbList:kb}));}});};"
    ),
}


def build_page(body, extract_src, mock=None):
    mock_js = MOCK_API.get(mock, "") if mock else ""
    return (
        "<!doctype html><html><head><meta charset='utf-8'><title>t</title></head><body>"
        + body
        + "<pre id='res'></pre>"
        + "<script>window.__CTResult={deliver:function(j){"
          "document.getElementById('res').textContent=j;}};</script>"
        + ("<script>" + mock_js + "</script>" if mock_js else "")
        + "<script>var SRC=" + json.dumps(extract_src) + ";</script>"
        + "<script>try{eval(SRC);}catch(e){"
          "document.getElementById('res').textContent=JSON.stringify("
          "{ok:false,reason:'harness',message:String(e)});}</script>"
        + "</body></html>"
    )


def run_edge(page_path, workdir, budget=25000):
    profile = tempfile.mkdtemp(prefix="edgeprof-", dir=workdir)
    out = os.path.join(workdir, "dump.html")
    err = os.path.join(workdir, "dump.err")
    url = "file:///" + page_path.replace("\\", "/")
    args = [EDGE, "--headless=new", "--disable-gpu", "--no-sandbox", "--no-first-run",
            "--user-data-dir=" + profile,
            "--virtual-time-budget=%d" % budget, "--dump-dom", url]
    with open(out, "wb") as f, open(err, "wb") as fe:
        subprocess.run(args, stdout=f, stderr=fe, timeout=120)
    if not os.path.exists(out):
        return ""
    with open(out, "r", encoding="utf-8", errors="replace") as f:
        return f.read()


def extract_result(dump):
    marker = '<pre id="res">'
    i = dump.find(marker)
    if i < 0:
        return None
    j = dump.find("</pre>", i)
    raw = html.unescape(dump[i + len(marker):j]).strip()
    if not raw:
        return None
    try:
        return json.loads(raw)
    except json.JSONDecodeError:
        return {"_raw": raw[:300]}


def main():
    if not os.path.exists(SRC):
        print("找不到 extract.js")
        return 1
    with open(SRC, "r", encoding="utf-8") as f:
        extract_src = f.read()

    work = tempfile.mkdtemp(prefix="extract-test-")
    print("=" * 62)
    print("  课表提取器测试")
    print("=" * 62)

    failed = 0
    for name, body, expect_weeks, mock, expect_name in FIXTURES:
        path = os.path.join(work, name + ".html")
        with open(path, "w", encoding="utf-8") as f:
            f.write(build_page(body, extract_src, mock))

        res = extract_result(run_edge(path, work))
        print("\n[%s]" % name)

        if res is None:
            print("   ❌ 没拿到结果（脚本未执行完？）")
            failed += 1
            continue

        if expect_weeks == "fail":
            if not res.get("ok"):
                print("   ✅ 正确判定为非课表页面（%s）" % res.get("reason"))
            else:
                print("   ❌ 不该识别成功")
                failed += 1
            continue

        if not res.get("ok"):
            print("   ❌ 失败: %s %s" % (res.get("reason"), res.get("message", "")))
            failed += 1
            continue

        courses = res.get("courses", [])
        print("   ✅ 解析出 %d 门课（来源：%s）" % (len(courses), res.get("source")))
        for c in courses[:8]:
            w = c.get("weeks") or []
            wtxt = ("周次 " + ",".join(str(x) for x in w)) if w else "每周"
            print("      %s %s-%s节  %-14s %-8s %-20s %s" % (
                "一二三四五六日"[c["weekday"] - 1], c["start"], c["end"],
                (c.get("name") or "")[:14], (c.get("teacher") or "-")[:8],
                (c.get("location") or "-")[:20], wtxt[:34]))

        if mock == "empty_zcd":
            src = res.get("source") or ""
            if src.startswith("dom"):
                print("   ✅ 接口没周次 → 正确回退到页面解析（%s）" % src)
            else:
                print("   ❌ 应回退到页面解析，实际 %s" % src)
                failed += 1
        elif mock == "with_weeks":
            if res.get("source") == "zhengfang_api":
                print("   ✅ 正确采用接口返回的数据")
            else:
                print("   ❌ 应采用接口数据，实际 %s" % res.get("source"))
                failed += 1

        if expect_weeks is not None:
            got = courses[0].get("weeks") if courses else []
            if got == expect_weeks:
                print("   ✅ 周次正确: %s" % (got,))
            else:
                print("   ❌ 周次不符，期望 %s 实际 %s" % (expect_weeks, got))
                failed += 1

        if expect_name is not None:
            got_name = courses[0].get("name") if courses else None
            if got_name == expect_name:
                print("   ✅ 课名正确: %s" % got_name)
            else:
                print("   ❌ 课名不符，期望 %r 实际 %r" % (expect_name, got_name))
                failed += 1

    print("\n" + "=" * 62)
    print("  失败项: %d" % failed)
    print("  测试目录: %s" % work)
    return 1 if failed else 0


if __name__ == "__main__":
    sys.exit(main())
