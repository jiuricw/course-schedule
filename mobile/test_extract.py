# -*- coding: utf-8 -*-
"""用无头 Edge 验证 extract.js 在各种课表排版下的解析结果。

    python test_extract.py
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
    ("F_api_without_weeks", J_SELECTS + E, [1, 2, 4, 5, 7, 8, 11, 13, 14, 16, 17], "empty_zcd", "大学英语3"),
    # 接口能通且有周次 → 直接用接口数据
    ("G_api_with_weeks", J_SELECTS + E, None, "with_weeks", None),
]

FIXTURES += [
    ("R_no_term", E, [1,2,4,5,7,8,11,13,14,16,17], "with_weeks", "大学英语3"),
    ("S_login", '<input type="password">' + J_SELECTS + A, "fail", "with_weeks", None),
    ("T_captcha", '<input name="captcha">' + A, "fail", None, None),
    ("U_expired", '<p>会话已过期，请重新登录</p>' + A, "fail", None, None),
    ("V_empty", "<table><tr><th>节次</th><th>周一</th></tr></table>", "fail", None, None),
    ("W_no_week", A.replace("1-16周", "待定"), [], None, "高等数学A"),
    ("X_colspan", '<table><tr><th>节次</th><th>周一</th><th>周二</th><th>周三</th></tr>'
        '<tr><td>2-3</td><td colspan="2">模拟设计<br>林老师<br>A305<br>1-3,5-7周</td><td></td></tr></table>',
        [1,2,3,5,6,7], None, "模拟设计"),
    ("Y_duplicate", O+O, [1,2,4,5,7,8,11,13,14,16,17], None, "大学英语3"),
    ("Z_other_origin", J_SELECTS + A, list(range(1,17)), "other", "高等数学A"),
    ("AA_selected", J_SELECTS.replace('value="1" selected>1', 'value="3">1</option><option value="12" selected>2') + A,
        list(range(1,17)), "with_weeks", "接口课"),
    ("AB_no_period", A.replace("第1-2节","上午"), list(range(1,17)), None, "高等数学A"),
    ("AC_api_empty", J_SELECTS + A, "fail", "empty", None),
    ("AD_login_fail", '<div>登录失败，验证码错误</div>' + A, "fail", None, None),
    ("AE_api_expired", J_SELECTS + A, "fail", "expired", None),
    ("AF_slow", J_SELECTS + A, list(range(1,17)), "timeout", "高等数学A"),
]
def embedded(body, attrs=""):
    return "<iframe style='width:650px;height:420px' " + attrs + " srcdoc='" + html.escape(body, quote=True) + "'></iframe>"


FRAME = embedded("<h2>个人课表</h2>" + A)
DATED = A.replace("星期一", "星期一<br>2026年9月7日").replace("星期二", "周二<br>2026/09/08").replace(
    "星期三", "星期三 09月09日").replace("星期四", "周四 2026/9/10").replace("星期五", "星期五 11/09/2026")
ROWS = ("<table><tr><th>课程名称</th><th>星期</th><th>上课节次</th><th>周次</th><th>教室</th><th>任课教师</th></tr>"
        "<tr><td>模拟制图</td><td>2</td><td>3,4,5</td><td>1-7(单)</td><td>B305</td><td>姜老师</td></tr></table>")
CARDS = ("<div class='kbcontent'><h3>模拟实验</h3><div>周三 第5-6节</div><div>周次：2-8周(双)</div>"
         "<div>教室：E202</div><div>教师：赵老师</div></div>")
ZF = ("<table id='kbgrid_table_0'><tr><td id='2-3'><div class='timetable_con'>"
      "<span class='title'>模拟算法★</span><br><span class='time'>(3-5节)1-7周(单)</span>"
      "<br><span title='上课地点'>A102</span><br><span title='教师'>徐老师</span></div></td></tr></table>")
FIXTURES += [
    ("AG_frame", "<nav>门户 / 教务</nav>" + FRAME, list(range(1,17)), None, "高等数学A"),
    ("AH_nested", embedded(embedded(N)), [1,2,4,5,7,8,11,13,14,16,17], None, "大学英语3"),
    ("AI_active", "<div hidden>" + A.replace("高等数学A", "旧课程") + "</div>" + FRAME,
     list(range(1,17)), None, "高等数学A"),
    ("AJ_hidden_auth", "<div hidden><input type=password></div>" + A, list(range(1,17)), None, "高等数学A"),
    ("AK_late", "<div id='kb'>正在加载</div><script>setTimeout(()=>document.getElementById('kb').innerHTML="
      + json.dumps(A) + ",550)</script>", list(range(1,17)), None, "高等数学A"),
    ("AL_date", DATED, list(range(1,17)), None, "高等数学A"),
    ("AM_rows", ROWS, [1,3,5,7], None, "模拟制图"),
    ("AN_cards", CARDS, [2,4,6,8], None, "模拟实验"),
    ("AO_zf", ZF, [1,3,5,7], None, "模拟算法"),
    ("AP_inaccessible", embedded(A,"sandbox"), "fail", None, None),
    ("AQ_hidden_frame", "<div style='display:none'>" + FRAME + "</div>", "fail", None, None),
    ("AR_frame_login", embedded("<input type=password>" + A), "fail", None, None),
    ("AS_empty_visible", J_SELECTS + A, list(range(1,17)), "empty", "高等数学A"),
    ("AT_switch", J_SELECTS + A, "fail", "switch", None),
    ("AU_hidden_row", ROWS.replace("<tr><td>模拟制图", "<tr hidden><td>旧学期</td><td>1</td>"
        "<td>1-2</td><td>1-2周</td><td>A101</td><td>姜老师</td></tr><tr><td>模拟制图"),
        [1,3,5,7], None, "模拟制图"),
    ("AV_inactive", "<section style='opacity:0'>" + A + "</section>" + ROWS, [1,3,5,7], None, "模拟制图"),
    ("AW_school_cell", ZF.replace("class='timetable_con'", "class='entry'"), [1,3,5,7], None, "模拟算法"),
    ("AX_combined", "<table><tr><th>课程名称</th><th>上课时间</th><th>教室</th><th>教师</th></tr>"
        "<tr><td>模拟设计</td><td>星期四 第1-2节 {第2-8周(双)}</td><td>C503</td><td>任老师</td></tr>"
        "</table>", [2,4,6,8], None, "模拟设计"),
    ("AY_canvas", embedded("<canvas width=600 height=350></canvas>"), "fail", None, None),
]

# 正方表格视图的合成样例。使用虚构的课程与教师，不含账号、个人标题或网页原文。
PHONE_WEEKS = [1, 2, 4, 5, 7, 8, 11, 12, 14, 15, 17]
PHONE_TERM = """
<h2>个人课表查询</h2>
<select id="xnm"><option value="2026" selected>2026-2027</option></select>
<select id="xqm"><option value="3">1</option><option value="12" selected>2</option></select>
<button>查询</button><button>表格</button><button>列表</button>
"""


def phone_grid(wrapped=False):
    def field(text):
        return "<br>".join(text) if wrapped else text

    def entry(name, time, room, teacher):
        return (
            '<div class="timetable_con"><div class="title">' + field(name) + '★</div>'
            '<span class="glyphicon glyphicon-time"></span>' + field(time) + '<br>'
            '<span class="glyphicon glyphicon-map-marker"></span>' + field(room) + '<br>'
            '<span class="glyphicon glyphicon-user"></span>' + field(teacher) + '<br>'
            '<span class="glyphicon glyphicon-home"></span>' + field(name + '-0023') + '<br>'
            '<span class="glyphicon glyphicon-home"></span>2025</div>'
        )

    return (PHONE_TERM + '<style>table{table-layout:fixed;width:330px;word-break:break-all}'
            'td,th{padding:8px} .timetable_con{color:blue} .title{font-weight:bold}</style>'
            '<table id="kbgrid_table_0"><tr><td colspan="9"><span>2026-2027学年第2学期</span>'
            '<strong>模拟个人课表</strong><br>★-讲课◇-上机●-实践○-实验</td></tr>'
            '<tr><th>时间段</th><th>节次</th>' +
            "".join("<th>" + field("星期" + d) + "</th>" for d in "一二三四五六日") + '</tr>'
            '<tr><td rowspan="3">上午</td><td>1</td><td id="1-1" rowspan="2">' +
            entry("示例英语4", "(1-2节)1-2周,4-5周,7-8周,11-12周,14-15周,17周",
                  "北区 二教C-405", "林老师") +
            '</td><td></td><td></td><td id="4-1" rowspan="3">' +
            entry("示例系统原理", "(1-3节)1-8周,10-17周", "南区 实验楼B-201", "陈老师") +
            '</td><td></td><td></td><td></td></tr>'
            '<tr><td>2</td><td></td><td></td><td></td><td></td><td></td></tr>'
            '<tr><td>3</td><td></td><td></td><td></td><td></td><td></td><td></td></tr></table>')


PHONE_GRID = phone_grid()
PHONE_WRAP = phone_grid(True)
MONDAY_TEXT = "1-2周,4-5周,7-8周,11-12周,14-15周,17周"
THURSDAY_TEXT = "1-8周,10-17周"
THURSDAY_WEEKS = [*range(1,9), *range(10,18)]


def week_grid(monday, thursday=THURSDAY_TEXT):
    """Keep the same course, room and period while varying just the week markup."""
    return PHONE_GRID.replace(MONDAY_TEXT, monday).replace(THURSDAY_TEXT, thursday)


def week_spans(text):
    return "<br>".join("<span>" + part + "</span>" for part in text.split(","))


def plain_week_grid(monday, thursday):
    # The same layout with no clock icon, or other site-specific CSS classes.
    grid = week_grid(monday, thursday).replace('class="timetable_con"', 'class="entry"')
    grid = grid.replace('class="title"', 'class="label"').replace(' id="1-1"', '').replace(' id="4-1"', '')
    return re.sub(r'<span class="glyphicon [^"]+"></span>', '', grid)


# A portal can redefine array helpers. Its course rows still look fine even
# when the helper discards every numeric week between extraction and preview.
NUMBER_FILTER = """<script>
const builtinFilter = Array.prototype.filter;
Array.prototype.filter = function(fn,ctx) {
  if (typeof this[0] === 'number') return [];
  return builtinFilter.call(this,fn,ctx);
};
</script>"""
NUMBER_INDEX = """<script>
const builtinIndex = Array.prototype.indexOf;
Array.prototype.indexOf = function(value,offset) {
  if (typeof value === 'number') return -1;
  return builtinIndex.call(this,value,offset);
};
</script>"""


def delayed_week_grid():
    return week_grid('<span id="m"></span>', '<span id="t"></span>') + (
        "<script>setTimeout(()=>{document.getElementById('m').textContent='" + MONDAY_TEXT + "';"
        "document.getElementById('t').textContent='" + THURSDAY_TEXT + "'},600)</script>")


WEEK_GRIDS = {
    "DM_slot_tooltip": week_grid(
        '<span data-original-title="(1-2节)' + MONDAY_TEXT + '"></span>',
        '<span title="(1-3节)' + THURSDAY_TEXT + '"></span>'),
    "DN_composite_time": week_grid(MONDAY_TEXT + "<br>上课时间：08:00至09:35",
                                    THURSDAY_TEXT + "<br>课程性质：必修"),
    "DO_week_annotation": week_grid(MONDAY_TEXT + "（共11周）", THURSDAY_TEXT + "（共16周）"),
    "DP_calendar": week_grid('<br><span class="glyphicon glyphicon-calendar"></span>1-2,4-5,7-8,11-12,14-15,17',
                              '<br><i class="fa fa-calendar"></i>1-8,10-17'),
    "DQ_icon_head": week_grid('<span title="周次">周次</span>：' + MONDAY_TEXT + '（讲课）',
                              '<span title="周次">周次</span>：' + THURSDAY_TEXT + '（实践）'),
    "DR_line_hint": week_grid("第1-2周,4-5周,7-8周,11-12周,14-15周,17周<br>校区：北区",
                               "1-8周,10-17周<br>课程类型：讲课"),
    "DS_text_scope": week_grid('<span title="节/周">' + MONDAY_TEXT + '</span><br>课程学时组成：讲课32',
                                '<span class="time">' + THURSDAY_TEXT + '</span><br>课程学时组成：讲课48'),
    "CY_numeric_filter": NUMBER_FILTER + PHONE_GRID,
    "CZ_numeric_index": NUMBER_INDEX + PHONE_GRID,
    "DA_delayed_weeks": delayed_week_grid(),
    "DB_week_time_label": week_grid("节/周：" + MONDAY_TEXT, "节次/周次：" + THURSDAY_TEXT),
    "DC_trailing_clock": week_grid(MONDAY_TEXT + "<br>08:00-09:35", THURSDAY_TEXT + "（08:00~10:40）"),
    "DD_font_symbols": week_grid("\ue023" + MONDAY_TEXT + "\ue062", "\ue023" + THURSDAY_TEXT),
    "DE_separate_week_field": week_grid('<br><span title="上课时间">08:00-09:35</span><br>'
                                        '<span title="周数">' + MONDAY_TEXT + '</span>',
                                        '<br>08:00~10:40<br>上课周次：' + THURSDAY_TEXT),
    "DF_week_alias": week_grid("第１～２週，４～５週，７～８週，１１～１２週，１４～１５週，１７週",
                               "1—8週，10—17週"),
    "DG_week_labels": week_grid("【周次】" + MONDAY_TEXT, "【上课周数】：" + THURSDAY_TEXT),
    "BT_separate_nodes": week_grid(week_spans(MONDAY_TEXT), week_spans(THURSDAY_TEXT)),
    "BU_invisible": week_grid("１\u2061－２周，４－５周，７－８周，１１－１\u2063２周，１４－１５周，１７周",
                              "1\u2062-8周，10﹣17周"),
    "BV_delimiter": week_grid(" · 上课周次：【" + MONDAY_TEXT + "】", " / 周数：" + THURSDAY_TEXT),
    "BW_display_contents": week_grid('<span style="display:contents">' + MONDAY_TEXT + '</span>',
                                     '<span style="display:contents">' + THURSDAY_TEXT + '</span>'),
    "BX_title": week_grid('<span class="zcd" title="周次：' + MONDAY_TEXT + '"></span>',
                          '<span data-zcd="1-8,10-17"></span>'),
    "BY_folded": week_grid("第1周至第2周、4-5周、7-8周、11-1<br>2周、14-1<br>5周、第17周",
                           "第1周到第8周；第10至17周"),
    "BZ_labeled": week_grid("周次：" + "、".join(map(str,PHONE_WEEKS)), "周数：1-8、10-17"),
    "CA_mixed_ranges": week_grid("1-2、4-5、7-8、11-12、14-15、17周", "1-8周/10-17周"),
    "CB_decoration": week_grid("🗓️ " + MONDAY_TEXT, "（" + THURSDAY_TEXT + "）"),
    "CC_split_markers": week_grid('<span class="week">1–2周</span><span>4~5周</span>'
                                  '<span>7-8周</span><span>11-12周</span><span>14-15周</span><span>17周</span>',
                                  "1-8周<br>10-17周"),
    "CD_hidden": week_grid('<span hidden>3周,6周,9周</span>' + MONDAY_TEXT,
                           '<span style="display:none">9周</span>' + THURSDAY_TEXT),
    "CE_generated": week_grid('<span class="zcd" data-zcd="1-2,4-5,7-8,11-12,14-15,17"></span>',
                              '<span class="weeks" data-weeks="1-8,10-17"></span>'),
    "CQ_plain_detail": plain_week_grid("1-2周<br>4-5周<br>7-8周<br>11-1<br>2周<br>14-15周<br>17周",
                                       "1-8周<br>10-17周"),
    "CR_plain_field": plain_week_grid("<br>周次：" + MONDAY_TEXT, "<br>周次：" + THURSDAY_TEXT),
    "CS_week_metadata": week_grid('<span title="周数" data-original-title="周次：' + MONDAY_TEXT + '"></span>',
                                  '<span aria-label="上课周次：' + THURSDAY_TEXT + '"></span>'),
    "CT_week_parts": week_grid("1-2周、4-5周<br>7-8周<br>11-1<br>2周<br>14-1<br>5周、17周",
                               "第1-8周、<br>10-17周"),
}
FIXTURES += [(name,body,PHONE_WEEKS,None,"示例英语4") for name,body in WEEK_GRIDS.items()]

PHONE_PLAIN = PHONE_WRAP.replace('class="timetable_con"', 'class="entry"').replace(
    'class="title"', 'class="label"')
PHONE_NO_IDS = PHONE_GRID.replace(' id="1-1"', '').replace(' id="4-1"', '')
PHONE_TWO_IN_ONE = PHONE_GRID.replace(
    '</div></td><td></td><td></td><td id="4-1"', '</div><div class="timetable_con">'
    '<div class="title">模拟实验A◇</div><span class="glyphicon glyphicon-time"></span>(1-2节)3-9周(单)'
    '<span class="glyphicon glyphicon-map-marker"></span>实验楼B-301'
    '<span class="glyphicon glyphicon-user"></span>赵老师</div></td><td></td><td></td><td id="4-1"')
SECOND_TERM = "2026-2027 第2学期"
FIXTURES += [
    ("AZ_phone_grid", PHONE_GRID, PHONE_WEEKS, None, "示例英语4"),
    ("BA_wrap_grid", PHONE_WRAP, PHONE_WEEKS, None, "示例英语4"),
    ("BB_plain_grid", PHONE_PLAIN, PHONE_WEEKS, None, "示例英语4"),
    ("BC_legacy", "<script>Array.from=undefined;</script>" + PHONE_GRID, PHONE_WEEKS, None, "示例英语4"),
    ("BD_legacy_login", "<script>Array.from=undefined;</script><input type=password>" + PHONE_GRID,
     "fail", None, None),
    ("BE_api_grid", PHONE_GRID, PHONE_WEEKS, "offline", "示例英语4"),
    ("BF_compact_grid", PHONE_GRID.replace('<br>', '').replace('class="title"', 'class="name"')
        .replace('class="timetable_con"', 'class="entry"'), PHONE_WEEKS, None, "示例英语4"),
    ("BG_empty_grid", PHONE_GRID, PHONE_WEEKS, "empty", "示例英语4"),
    ("BH_other_term", PHONE_GRID.replace("学年第2学期", "学年第1学期"), "fail", "offline", None),
    ("BI_no_ids", PHONE_NO_IDS, PHONE_WEEKS, None, "示例英语4"),
    ("BJ_two_in_one", PHONE_TWO_IN_ONE, None, None, None),
    ("BK_no_weeks", PHONE_GRID.replace("1-2周,4-5周,7-8周,11-12周,14-15周,17周","待定"),
        [], None, "示例英语4"),
    ("BL_other_code", PHONE_GRID, PHONE_WEEKS, "second_code", "示例英语4"),
    ("BM_hidden_old", PHONE_GRID.replace('<div class="timetable_con">',
        '<div class="timetable_con" style="display:none">失效课程</div><div class="timetable_con">'),
     PHONE_WEEKS, None, "示例英语4"),
    ("BN_bad_image", "<img id='logo'><script>document.getElementById('logo').getClientRects="
        "function(){throw Error('broken image layout')}</script>" + PHONE_GRID, PHONE_WEEKS, None, "示例英语4"),
    ("BO_old_api", "<script>Array.from=undefined;Array.prototype.some=undefined;</script>" + PHONE_GRID,
        PHONE_WEEKS, "second_code", "示例英语4"),
    ("BP_no_clock", PHONE_GRID.replace('<span class="glyphicon glyphicon-time"></span>', ''),
        PHONE_WEEKS, None, "示例英语4"),
    ("BQ_split_term", PHONE_GRID.replace("学年第2学期","学年<br>第<br>2<br>学期")
        .replace('value="12" selected','value="2" selected'), PHONE_WEEKS, "empty", "示例英语4"),
    ("BR_table_in_frame", embedded(PHONE_GRID), PHONE_WEEKS, None, "示例英语4"),
    ("BS_fallback_login", "<input type='password'><img id='logo'><script>document.getElementById('logo').getClientRects="
        "function(){throw Error('broken image layout')}</script>" + PHONE_GRID, "fail", None, None),
    ("CF_parity", week_grid("1-8周（单周），10-17周（双）", "2-8双周、11-15（单）周"),
        [1,3,5,7,10,12,14,16], None, "示例英语4"),
    ("CG_missing", week_grid("待定", "1-2周,第0周"), [], None, "示例英语4"),
    ("CH_partial", week_grid("1-2周,待定", "2-8周,18-17周"), [], None, "示例英语4"),
    ("CI_ambiguous", week_grid("2025", "第33周"), [], None, "示例英语4"),
    ("CJ_list_label", L.replace("1-2周,4-5周,7-8周,11-13周(单),14-16周(双),17周", "1-2、4-5、7-8、11-12、14-15、17"),
        PHONE_WEEKS, None, "大学英语3"),
    ("CK_api_partial", week_grid(MONDAY_TEXT,"待定"), PHONE_WEEKS, "partial_weeks", "示例英语4"),
    ("CL_api_fields", week_grid("待定","待定"), PHONE_WEEKS, "alt_weeks", "示例英语4"),
    ("CM_no_cross", week_grid(MONDAY_TEXT, "待定").replace("示例英语4","另一个课程"),
        [], "partial_weeks", "示例英语4"),
    ("CN_odd_separate", week_grid("第1-13周(单)、第14-16周(双)、第17周","第19周"),
        [1,3,5,7,9,11,13,14,16,17], None, "示例英语4"),
    ("CO_field_before", PHONE_GRID.replace("(1-2节)" + MONDAY_TEXT, "周次：" + MONDAY_TEXT + "<br>(1-2节)"),
        PHONE_WEEKS, None, "示例英语4"),
    ("CP_week_header", week_grid("1-2周,4-5周,7-8周,11-12周,14-15周,17周", "第1-8周<br>第10-17周")
        .replace('class="glyphicon glyphicon-time"', 'class="glyphicon glyphicon-time" title="节次/周次"'),
        PHONE_WEEKS,None,"示例英语4"),
    ("CU_card_pieces", CARDS.replace("2-8周(双)", "第2-8周(双)<br>第11-13周(单)"),
        [2,4,6,8,11,13], None, "模拟实验"),
    ("CV_plain_pending", plain_week_grid("1-2周,待定", "1-8周,第40周"), [], None, "示例英语4"),
    ("CW_ambiguous_group", PHONE_TWO_IN_ONE.replace("模拟实验A◇", "示例英语4◇")
        .replace("实验楼B-301", "二教C-405").replace("赵老师", "林老师"), [],
        "partial_weeks", "示例英语4"),
    ("CX_bare_slot", week_grid("1-2,4-5,7-8,11-12,14-15,17","1-8,10-17")
        .replace('class="glyphicon glyphicon-time"', 'class="glyphicon glyphicon-time" title="节/周"'),
        PHONE_WEEKS, None, "示例英语4"),
    ("DH_api_number_filter", NUMBER_FILTER + week_grid("待定", "待定"), PHONE_WEEKS, "second_code", "示例英语4"),
    ("DI_api_decorated", week_grid("待定", "待定"), PHONE_WEEKS, "formatted", "示例英语4"),
    ("DJ_late_api_partial", delayed_week_grid(), PHONE_WEEKS, "partial_weeks", "示例英语4"),
    ("DK_late_switch", delayed_week_grid() +
        "<script>setTimeout(()=>document.querySelector('#xqm').selectedIndex=0,100)</script>",
        "fail", "partial_weeks", None),
    ("DL_late_login", delayed_week_grid() +
        "<script>setTimeout(()=>document.body.insertAdjacentHTML('afterbegin','<input type=password>'),100)</script>",
        "fail", None, None),
    ("DT_bad_summary", week_grid("1-2周,4-5周（共8周）", "待定"), [], None, "示例英语4"),
    ("DU_bad_tooltip", week_grid('<span title="(3-4节)1-18周"></span>', "待定"), [], None, "示例英语4"),
    ("DV_api_ranges", week_grid("待定", "待定"), PHONE_WEEKS, "segments", "示例英语4"),
    ("DW_api_groups", PHONE_TWO_IN_ONE, None, "all_missing", None),
    ("DX_wrong_suffix", week_grid("1-2周,待定（共2周）", "1-2周,33周（讲课）"), [], None, "示例英语4"),
    ("DY_empty_text", week_grid("8:00-9:35","(08:00-10:40)"), [], None, "示例英语4"),
    ("DZ_semantic_group", week_grid("待定",THURSDAY_TEXT) +
     '<div class="course-card"><h3>示例英语4</h3><div>周一 第1-2节</div><div>周次：' + MONDAY_TEXT +
     '</div><div>教室：二教C-405</div><div>教师：林老师</div></div>',
     PHONE_WEEKS,None,"示例英语4"),
    ("EA_plain_late_digit", A.replace("1-16周", "1-2周,4-5周,7-8周,11-1<br>2周,14-1<br>5周,17周"),
     PHONE_WEEKS, None,"高等数学A"),
    ("EB_plain_invalid", A.replace("1-16周", "1-6周,第31周"), [],None,"高等数学A"),
    ("EC_plain_unknown", A.replace("1-16周", "1-6周,待定"), [],None,"高等数学A"),
    ("ED_one_line_invalid", K.replace("1-2周,4-5周,7-8周,11-13周(单),14-16周(双),17周", "1-2周,31周"),
     [],None,"大学英语3"),
    ("EE_broken_parts", week_grid('<span class="zcd">1-2周</span>,待定', "待定"), [],None,"示例英语4"),
    ("EF_other_week_order", PHONE_GRID.replace("(1-2节)" + MONDAY_TEXT, MONDAY_TEXT + "<br>(1-2节) 08:00-09:35"),
     PHONE_WEEKS,None,"示例英语4"),
    ("EG_labels_after_clock", week_grid("上课时间：08:00-09:35<br>周次：" + MONDAY_TEXT,
                                       "上课时间：08:00-10:40<br>周次：" + THURSDAY_TEXT),
     PHONE_WEEKS,None,"示例英语4"),
    ("EH_invisible_font", week_grid('<span style="color:blue" title="节/周">' + MONDAY_TEXT + '</span><br>【课程安排】',
                                      '<span title="节/周">' + THURSDAY_TEXT + '</span><br>【课程安排】'),
     PHONE_WEEKS,None,"示例英语4"),
    ("EI_cross_groups", week_grid("待定",THURSDAY_TEXT) +
     '<div class="course-card"><h3>示例英语4</h3><div>周一 第1-2节</div><div>周次：' + MONDAY_TEXT +
     '</div><div>教室：实验楼F-201</div><div>教师：林老师</div></div>',
     None,None,None),
]
MOCK_API = {
    "segments": ("window.fetch=async()=>({ok:true,text:async()=>JSON.stringify({kbList:["
                 "{kcmc:'示例英语4',xqj:1,jcs:'1-2',zcd:['1-2周','4-5周','7-8周','11-12周','14-15周','17周'],"
                 "xm:'林老师',cdmc:'二教C-405'},"
                 "{kcmc:'示例系统原理',xqj:4,jcs:'1-3',weeks:['1-8','10-17'],xm:'陈老师',cdmc:'实验楼B-201'}]})})"),
    "all_missing": ("window.fetch=async()=>({ok:true,text:async()=>JSON.stringify({kbList:["
                    "{kcmc:'示例英语4',xqj:1,jcs:'1-2',zcd:'',xm:'林老师',cdmc:'二教C-405'},"
                    "{kcmc:'示例系统原理',xqj:4,jcs:'1-3',zcd:'',xm:'陈老师',cdmc:'实验楼B-201'}]})})"),
    "formatted": ("window.fetch=async()=>({ok:true,text:async()=>JSON.stringify({kbList:["
                  "{kcmc:'示例英语4',xqj:'1',jcs:'1-2',zcd:'<span>(1-2节)1-2周,4-5周,7-8周,<br/>11-12周,14-15周,17周</span>',"
                  "xm:'林老师',cdmc:'二教C-405'},"
                  "{kcmc:'示例系统原理',xqj:4,jcs:'1-3',zcd:'1-8周,&nbsp;10-17周',xm:'陈老师',cdmc:'实验楼B-201'}]})})"),
    "partial_weeks": ("window.fetch=async()=>({ok:true,text:async()=>JSON.stringify({kbList:["
                      "{kcmc:'示例英语4',xqj:'1',jcs:'1-2',zcd:'',xm:'林老师',cdmc:'二教C-405'},"
                      "{kcmc:'示例系统原理',xqj:'4',jcs:'1-3',zcd:'1-8周,10-17周',xm:'陈老师',cdmc:'实验楼B-201'}]})})"),
    "alt_weeks": ("window.fetch=async()=>({ok:true,text:async()=>JSON.stringify({kbList:["
                   "{kcmc:'示例英语4',xqj:'1',jcs:'1-2',zcd:'待定',zcmc:'1-2,4-5,7-8,11-12,14-15,17',"
                   "xm:'林老师',cdmc:'二教C-405'},"
                   "{kcmc:'示例系统原理',xqj:'4',jcs:'1-3',zcd:[1,2,3,4,5,6,7,8,10,11,12,13,14,15,16,17],"
                   "xm:'陈老师',cdmc:'实验楼B-201'}]})})"),
    "second_code": ("window.fetch=async()=>({ok:true,text:async()=>JSON.stringify({kbList:["
                    "{kcmc:'示例英语4',xqj:'1',jcs:'1-2',zcd:'1-2周,4-5周,7-8周,11-12周,14-15周,17周',"
                    "xm:'林老师',cdmc:'二教C-405',xnm:'2026-2027',xqm:2},"
                    "{kcmc:'示例系统原理',xqj:'4',jcs:'1-3',zcd:'1-8周,10-17周',"
                    "xm:'陈老师',cdmc:'实验楼B-201',xnm:'2026',xqm:12}]})})"),
    "offline": "window.fetch=async()=>({ok:false,status:500})",
    "switch": "window.fetch=async()=>{document.querySelector('#xqm').selectedIndex=-1;"
              "return {ok:true,text:async()=>JSON.stringify({kbList:[]})}}",
    "empty": "window.fetch=async()=>({ok:true,text:async()=>JSON.stringify({kbList:[]})})",
    "expired": "window.fetch=async()=>({ok:false,status:401})",
    "timeout": "window.fetch=(url,opt)=>new Promise((resolve,reject)=>opt.signal.addEventListener('abort',()=>reject()))",
    # 返回 kbList 但没有周次字段
    "empty_zcd": (
        "window.fetch=function(){return Promise.resolve({ok:true,text:function(){"
        "return Promise.resolve(JSON.stringify({kbList:["
        "{kcmc:'接口返回的课',xqj:'3',jcs:'5-6',zcd:''}]}));}});};"
    ),
    # 返回完整数据
    "with_weeks": (
        "window.fetch=function(){return Promise.resolve({ok:true,text:function(){"
        "return Promise.resolve(JSON.stringify({kbList:["
        "{kcmc:'接口课',xm:'某老师',cdmc:'A101',xqj:'3',jcs:'5-6',zcd:'1-16周'}]}));}});};"
    ),
    # 只在参数被正确规范化时才返回数据（考查 2026-2027 → 2026、学期 1 → 3）
    "strict_terms": (
        "window.fetch=function(url,opt){var b=(opt&&opt.body)||'';"
        "var ok=b.indexOf('xnm=2026')>=0&&b.indexOf('xqm=3')>=0;"
        "var kb=ok?[{kcmc:'接口课',xm:'某老师',cdmc:'A101',xqj:'3',jcs:'5-6',zcd:'1-16周'}]:[];"
        "return Promise.resolve({ok:true,text:function(){"
        "return Promise.resolve(JSON.stringify({kbList:kb}));}});};"
    ),
}


def build_page(body, extract_src, mock=None, screen_only=False):
    mock_js = MOCK_API.get(mock, "") if mock else ""
    return (
        "<!doctype html><html><head><meta charset='utf-8'><title>t</title></head><body>"
        + body
        + "<pre id='res'></pre>"
        + ("<script>" + mock_js + "</script>" if mock_js else "")
        + "<script>var SRC=" + json.dumps(extract_src) + ";</script>"
        + "<script>var page=" + ("new URL('https://jwglxt.buct.edu.cn/jwglxt/kbcx/xskbcx_cxXskbcxIndex.html')" if mock and mock != "other" else "location") + ";"
        + "var requests=[];var mockFetch=window.fetch;window.fetch=function(url,opt){"
          "requests.push([url,opt.body,opt.mode,opt.redirect]);return mockFetch(url,opt);};"
          "document.addEventListener('DOMContentLoaded',function(){try{eval(SRC)(function(data){data.requests=requests;"
          "document.getElementById('res').textContent=JSON.stringify(data);},page," + json.dumps(screen_only) + ");}catch(e){"
          "document.getElementById('res').textContent=JSON.stringify("
          "{ok:false,reason:'harness',message:String(e)});}});</script>"
        + "</body></html>"
    )


def run_edge(page_path, workdir, budget=25000):
    profile = tempfile.mkdtemp(prefix="edgeprof-", dir=workdir)
    out = os.path.join(workdir, "dump.html")
    err = os.path.join(workdir, "dump.err")
    url = "file:///" + page_path.replace("\\", "/")
    args = [EDGE, "--edge-skip-compat-layer-relaunch", "--headless=new", "--disable-gpu", "--no-sandbox", "--no-first-run",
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
    selected = set(sys.argv[1:])
    unknown = selected - {fixture[0] for fixture in FIXTURES}
    if unknown:
        print("用例不存在", sorted(unknown))
        return 1
    for name, body, expect_weeks, mock, expect_name in FIXTURES:
        if selected and name not in selected:
            continue
        path = os.path.join(work, name + ".html")
        screen_only = name == "AS_empty_visible"
        with open(path, "w", encoding="utf-8") as f:
            f.write(build_page(body, extract_src, mock, screen_only))

        res = extract_result(run_edge(path, work))
        print("\n[%s]" % name)

        if res is None:
            print("   ❌ 没拿到结果（脚本未执行完？）")
            failed += 1
            continue

        requests = res.get("requests", [])
        calls = 1 if mock and not screen_only and name not in ("R_no_term", "S_login", "Z_other_origin", "BH_other_term") else 0
        if len(requests) != calls or res.get("reason") in ("harness","parse"):
            print("   ❌ 请求次数或脚本错误", res.get("reason"), requests)
            failed += 1
        if requests:
            url, body, mode, redirect = requests[0]
            code = "12" if name in ("AA_selected", "BE_api_grid", "BG_empty_grid", "BL_other_code",
                                     "BO_old_api", "BQ_split_term", "CK_api_partial","CL_api_fields","CM_no_cross",
                                     "CW_ambiguous_group","DH_api_number_filter","DI_api_decorated",
                                     "DJ_late_api_partial","DK_late_switch","DV_api_ranges","DW_api_groups") else "3"
            if (body != f"xnm=2026&xqm={code}&kzlx=ck" or mode != "same-origin" or redirect != "error"
                    or not url.startswith("https://jwglxt.buct.edu.cn/jwglxt/kbcx/")):
                print("   ❌ 学期或请求范围错误")
                failed += 1

        if expect_weeks == "fail":
            reasons = {"S_login":"login", "T_captcha":"login", "U_expired":"login", "V_empty":"no_courses",
                       "AC_api_empty":"empty", "AD_login_fail":"login", "AE_api_expired":"login",
                       "AP_inaccessible":"frame_blocked", "AQ_hidden_frame":"no_courses", "AR_frame_login":"login",
                       "AT_switch":"term_changed", "AY_canvas":"image","BD_legacy_login":"login",
                       "BH_other_term":"term_changed", "BS_fallback_login":"login",
                       "DK_late_switch":"term_changed", "DL_late_login":"login"}
            if not res.get("ok") and res.get("reason") == reasons.get(name,"no_courses"):
                print("   ✅ 正确判定为非课表页面（%s）" % res.get("reason"))
            else:
                print("   ❌ 应拒绝导入或错误分类不符", res.get("reason"))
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
            wtxt = ("周次 " + ",".join(str(x) for x in w)) if w else "待确认"
            print("      %s %s-%s节  %-14s %-8s %-20s %s" % (
                "一二三四五六日"[c["weekday"] - 1], c["start"], c["end"],
                (c.get("name") or "")[:14], (c.get("teacher") or "-")[:8],
                (c.get("location") or "-")[:20], wtxt[:34]))

        checks = {
            "A_zhengfang": lambda: courses[2]["teacher"] == "周小丙" and courses[0]["location"] == "教1-101",
            "C_rowspan": lambda: courses[0]["end"] == 2,
            "M_multi_course_cell": lambda: len(courses) == 3 and {c["location"] for c in courses} ==
                {"二教C-405", "实验楼F-304", "第八微机室-实验楼A410"},
            "X_colspan": lambda: [c["weekday"] for c in courses] == [1,2] and all(c["review"] for c in courses),
            "Y_duplicate": lambda: len(courses) == 3,
            "AM_rows": lambda: (courses[0]["weekday"],courses[0]["start"],courses[0]["end"],courses[0]["teacher"],courses[0]["location"]) == (2,3,5,"姜老师","B305"),
            "AN_cards": lambda: (courses[0]["weekday"],courses[0]["start"],courses[0]["end"],courses[0]["teacher"],courses[0]["location"]) == (3,5,6,"赵老师","E202"),
            "AO_zf": lambda: (courses[0]["weekday"],courses[0]["start"],courses[0]["end"],courses[0]["teacher"],courses[0]["location"]) == (2,3,5,"徐老师","A102"),
            "AS_empty_visible": lambda: res["source"] == "dom_grid" and len(courses) == 6,
            "AU_hidden_row": lambda: len(courses) == 1,
            "AW_school_cell": lambda: (courses[0]["weekday"],courses[0]["start"],courses[0]["end"]) == (2,3,5),
            "AX_combined": lambda: (courses[0]["weekday"],courses[0]["start"],courses[0]["end"],courses[0]["teacher"],courses[0]["location"]) == (4,1,2,"任老师","C503"),
            "BJ_two_in_one": lambda: len(courses) == 3 and any(
                c["name"] == "模拟实验A" and c["weeks"] == [3,5,7,9] and c["weekday"] == 1
                and c["location"] == "实验楼B-301" and c["teacher"] == "赵老师" for c in courses),
            "BK_no_weeks": lambda: courses[0]["review"] and courses[0]["start"] == 1,
            "BL_other_code": lambda: res["source"] == "zhengfang_api",
            "BO_old_api": lambda: res["source"] == "zhengfang_api",
            "CF_parity": lambda: courses[1]["weeks"] == [2,4,6,8,11,13,15] and not any(c["review"] for c in courses),
            "CG_missing": lambda: all(c["review"] and not c["weeks"] for c in courses),
            "CH_partial": lambda: all(c["review"] and not c["weeks"] for c in courses),
            "CI_ambiguous": lambda: all(c["review"] and not c["weeks"] for c in courses),
            "CM_no_cross": lambda: courses[0]["review"] and courses[1]["weeks"] == THURSDAY_WEEKS,
            "CN_odd_separate": lambda: courses[1]["weeks"] == [19],
            "CV_plain_pending": lambda: all(not c["weeks"] for c in courses),
            "CW_ambiguous_group": lambda: courses[0]["review"] and courses[1]["weeks"] == THURSDAY_WEEKS,
            "DW_api_groups": lambda: len(courses) == 3 and not any(c["review"] for c in courses)
                and {(c["name"],c["weekday"],c["start"],c["end"],c["location"],tuple(c["weeks"])) for c in courses} == {
                    ("示例英语4",1,1,2,"二教C-405",tuple(PHONE_WEEKS)),
                    ("示例系统原理",4,1,3,"实验楼B-201",tuple(THURSDAY_WEEKS)),
                    ("模拟实验A",1,1,2,"实验楼B-301",(3,5,7,9))},
            "DX_wrong_suffix": lambda: all(not c["weeks"] for c in courses),
            "DY_empty_text": lambda: all(not c["weeks"] for c in courses),
            "EI_cross_groups": lambda: any(c["location"]=="二教C-405" and not c["weeks"] and c["review"] for c in courses)
                and any(c["location"]=="实验楼F-201" and c["weeks"]==PHONE_WEEKS for c in courses),
            "AB_no_period": lambda: courses[0]["start"] == 0,
        }
        if name in WEEK_GRIDS or name in {"AZ_phone_grid","BA_wrap_grid","BB_plain_grid","BC_legacy","BE_api_grid","BF_compact_grid",
                    "BG_empty_grid","BI_no_ids","BL_other_code","BM_hidden_old","BN_bad_image",
                    "BO_old_api","BP_no_clock","BQ_split_term","BR_table_in_frame","CK_api_partial",
                    "CL_api_fields","CO_field_before","CP_week_header","CX_bare_slot",
                    "DH_api_number_filter","DI_api_decorated","DJ_late_api_partial","DV_api_ranges","DZ_semantic_group",
                    "EF_other_week_order","EG_labels_after_clock","EH_invisible_font"}:
            expected = [
                ("示例英语4",1,1,2,PHONE_WEEKS,"林老师","二教C-405"),
                ("示例系统原理",4,1,3,THURSDAY_WEEKS,"陈老师","实验楼B-201"),
            ]
            fields = ("name","weekday","start","end","weeks","teacher","location")
            if ([tuple(c[k] for k in fields) for c in courses] != expected or any(c["review"] for c in courses)
                    or res.get("term") != SECOND_TERM):
                print("   ❌ 手机表格课程字段错误")
                failed += 1
        if name in checks and not checks[name]():
            print("   ❌ 字段、合并或去重断言失败")
            failed += 1

        if mock == "empty_zcd":
            src = res.get("source") or ""
            if src.startswith("dom"):
                print("   ✅ 接口没周次 → 正确回退到页面解析（%s）" % src)
            else:
                print("   ❌ 应回退到页面解析，实际 %s" % src)
                failed += 1
        elif mock == "with_weeks" and name != "R_no_term":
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
