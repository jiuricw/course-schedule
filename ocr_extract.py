# -*- coding: utf-8 -*-
"""从课表截图的 OCR 结果里还原课程。

输入是 OCR 引擎给出的「行文本 + 包围盒」，输出与网页提取器一致的课程结构，
两条通道共用后面的导入逻辑。

两种版式都支持：
  · 列表式：星期一 / 星期二 是纵向行标题（三列，手机屏能看全）
  · 网格式：星期一…星期日 在表头同一行，按横坐标分列

还原里最容易错的几处，这里都做了处理：
  1. 节次只认「1-2」「3-5」「第3节」，绝不把「1-7周」当成节次
  2. 先把同一视觉行的碎片聚成一行，再按行处理（OCR 的 y 会差几个像素）
  3. 含「周数」的行才是一门课的开头，其余是上一门被换行切开的续行
  4. 续行如果接在「教师」「上课地点」这类标签后面（冒号被切掉了），补回冒号

用法：
    python ocr.py ocr.json
"""
import json
import re
import sys

WEEKDAY_CHARS = "一二三四五六日天"

_CJK_GAP = re.compile(r"(?<=[\u4e00-\u9fa5])\s+(?=[\u4e00-\u9fa5])")
_DASH = re.compile(r"(?<=\d)\s*[一—–－~]\s*(?=\d)")


def norm(text):
    t = str(text or "").replace("\u00a0", " ")
    t = _CJK_GAP.sub("", t)
    t = _DASH.sub("-", t)
    t = re.sub(r"\s*[：:]\s*", "：", t)
    t = re.sub(r"\s*[（(]\s*", "(", t)
    t = re.sub(r"\s*[）)]", ")", t)
    t = re.sub(r"\s{2,}", " ", t)
    return t.strip()


# --------------------------------------------------------------------------
# 字段解析
# --------------------------------------------------------------------------

def parse_weeks(text):
    out = []
    for seg in re.split(r"[,，;；、]", str(text or "")):
        parity = None
        if re.search(r"\(单\)|单周", seg):
            parity = "odd"
        elif re.search(r"\(双\)|双周", seg):
            parity = "even"
        for m in re.finditer(r"(\d{1,2})\s*[-~至]\s*(\d{1,2})\s*周|(\d{1,2})\s*周", seg):
            if seg[m.end():m.end() + 1] == "数":
                continue
            if m.group(1) is not None:
                a, b = int(m.group(1)), int(m.group(2))
            else:
                a = b = int(m.group(3))
            if a < 1 or b < a or b > 30:
                continue
            for w in range(a, b + 1):
                if parity == "odd" and w % 2 == 0:
                    continue
                if parity == "even" and w % 2 == 1:
                    continue
                out.append(w)
    return sorted(set(out))


def parse_periods(text):
    """只认明确的节次写法，绝不把「1-7周」当成节次。"""
    t = norm(text)
    m = re.fullmatch(r"(\d{1,2})\s*[-~至]\s*(\d{1,2})", t)
    if m:
        a, b = int(m.group(1)), int(m.group(2))
        if 1 <= a <= 16 and a <= b <= 16:
            return a, b
    m = re.fullmatch(r"第?\s*(\d{1,2})\s*节", t)
    if m and 1 <= int(m.group(1)) <= 16:
        n = int(m.group(1))
        return n, n
    m = re.search(r"(\d{1,2})\s*[-~至]\s*(\d{1,2})\s*节", t)
    if m:
        a, b = int(m.group(1)), int(m.group(2))
        if 1 <= a <= 16 and a <= b <= 16:
            return a, b
    m = re.fullmatch(r"(\d{1,2})", t)
    if m and 1 <= int(m.group(1)) <= 16:
        n = int(m.group(1))
        return n, n
    return None


def detect_weekday(text):
    t = norm(text)
    if len(t) > 10:
        return -1
    m = re.search(r"(?:星期|周|礼拜)([" + WEEKDAY_CHARS + r"])", t)
    if m:
        ch = m.group(1)
        return 6 if ch == "天" else WEEKDAY_CHARS.index(ch)
    if t and len(t) <= 4 and t[-1] in WEEKDAY_CHARS:
        ch = t[-1]
        return 6 if ch == "天" else WEEKDAY_CHARS.index(ch)
    return -1


FIELD_LABELS = ["周数", "校区", "上课地点", "地点", "教师", "任课教师",
                "教学班组成", "教学班", "考核方式", "课程学时组成", "周学时",
                "总学时", "学分", "选课备注", "班级"]

_LABEL_RE = re.compile("(" + "|".join(FIELD_LABELS) + r")\s*[：:]")
_TRAILING_LABEL = re.compile(
    r"(周数|校区|上课地点|地点|教师|任课教师|教学班组成|教学班|考核方式)$")


def parse_labeled(text):
    t = norm(text)
    hits = list(_LABEL_RE.finditer(t))
    if not hits:
        return None

    fields = {}
    for i, h in enumerate(hits):
        stop = hits[i + 1].start() if i + 1 < len(hits) else len(t)
        fields.setdefault(h.group(1), t[h.end():stop].strip())

    name = re.sub(r"[★☆◇◆●○※]", "", t[:hits[0].start()]).strip()
    name = re.sub(r"\s+", " ", name)
    if len(name) < 2 or len(name) > 40:
        return None

    weeks = parse_weeks(fields.get("周数", "")) or parse_weeks(t)

    room = (fields.get("上课地点") or fields.get("地点") or "").strip()
    campus = (fields.get("校区") or "").strip()
    teacher = (fields.get("教师") or fields.get("任课教师") or "").strip()

    m = re.match(r"^([\u4e00-\u9fa5]{1,4}区)\s*(.+)$", room)
    if m and not campus:
        campus, room = m.group(1), m.group(2).strip()

    return {
        "name": name,
        "teacher": teacher[:20],
        "location": room[:40],
        "campus": campus,
        "weeks": weeks,
    }


# --------------------------------------------------------------------------
# 按视觉行聚合
# --------------------------------------------------------------------------

def _bbox(line):
    words = line.get("words") or []
    if not words:
        return 0, 0, 0, 0
    x0 = min(w["x"] for w in words)
    y0 = min(w["y"] for w in words)
    x1 = max(w["x"] + w["w"] for w in words)
    y1 = max(w["y"] + w["h"] for w in words)
    return x0, y0, x1, y1


def _lines(payload):
    out = []
    for line in payload.get("lines") or []:
        text = norm(line.get("text"))
        if not text:
            continue
        x0, y0, x1, y1 = _bbox(line)
        out.append({
            "text": text, "x": x0, "y": y0, "x1": x1, "y1": y1,
            "cy": (y0 + y1) // 2, "cx": (x0 + x1) // 2,
            "h": max(1, y1 - y0),
        })
    out.sort(key=lambda r: (r["y"], r["x"]))
    return out


def _rows(lines, tol=15):
    """把同一视觉行的碎片聚在一起（OCR 的 y 常差几个像素）。"""
    rows = []
    for ln in lines:
        if rows and abs(ln["y"] - rows[-1][0]) <= tol:
            rows[-1][1].append(ln)
        else:
            rows.append([ln["y"], [ln]])
    return [(y, sorted(ls, key=lambda r: r["x"])) for y, ls in rows]


def _dedupe(courses):
    seen, out = set(), []
    for c in courses:
        if not c.get("name") or not (1 <= c.get("weekday", 0) <= 7) or c.get("start", 0) < 1:
            continue
        key = (c["name"], c.get("teacher", ""), c.get("location", ""),
               c["weekday"], c["start"], tuple(c.get("weeks") or []))
        if key in seen:
            continue
        seen.add(key)
        out.append(c)
    out.sort(key=lambda c: (c["weekday"], c["start"], c["name"]))
    return out


# --------------------------------------------------------------------------
# 把一组视觉行还原成课程
# --------------------------------------------------------------------------

def _extract_group(rows, day):
    xs = [ln["x"] for _, ls in rows for ln in ls if "周数" in ln["text"]]
    if not xs:
        return []
    x0 = min(xs)

    cur = None
    cur_period = None
    blocks = []

    for _, ls in rows:
        label = None
        content = []
        for ln in ls:
            if ln["x"] < x0 - 20 and len(ln["text"]) <= 8:
                label = ln
            else:
                content.append(ln)

        if label:
            p = parse_periods(label["text"])
            if p:
                cur_period = p

        text = "".join(ln["text"] for ln in content)
        if not text:
            continue

        if "周数" in text:
            if cur:
                blocks.append(cur)
            cur = {"text": text, "period": cur_period}
        elif cur:
            prev = cur["text"]
            if _TRAILING_LABEL.search(prev):
                prev += "："          # 冒号被换行切掉了
            cur["text"] = prev + text

    if cur:
        blocks.append(cur)

    courses = []
    for b in blocks:
        parsed = parse_labeled(b["text"])
        if not parsed:
            continue
        parsed["weekday"] = day + 1
        p = b["period"] or parse_periods(b["text"]) or (1, 1)
        parsed["start"], parsed["end"] = p
        courses.append(parsed)
    return courses


# --------------------------------------------------------------------------
# 列表式
# --------------------------------------------------------------------------

def by_list_layout(rows):
    marks = []
    for i, (_, ls) in enumerate(rows):
        for ln in ls:
            if ln["x"] < 160:
                d = detect_weekday(ln["text"])
                if d >= 0:
                    marks.append((i, d, ln))
                break
    if len(marks) < 2:
        return None

    courses = []
    for k, (idx, day, mark) in enumerate(marks):
        end = marks[k + 1][0] if k + 1 < len(marks) else len(rows)
        seg = []
        for y, ls in rows[idx:end]:
            seg.append((y, [ln for ln in ls if ln is not mark]))
        courses.extend(_extract_group(seg, day))

    return _dedupe(courses) if courses else None


# --------------------------------------------------------------------------
# 网格式
# --------------------------------------------------------------------------

def by_grid_layout(rows):
    header = None
    for i, (_, ls) in enumerate(rows):
        text = "".join(ln["text"] for ln in ls)
        if text.count("星期") >= 3:
            header = i
            break
    if header is None:
        return None

    htext = "".join(ln["text"] for ln in rows[header][1])
    cols = []
    for m in re.finditer(r"(?:星期|周)([" + WEEKDAY_CHARS + r"])", htext):
        ch = m.group(1)
        cols.append(6 if ch == "天" else WEEKDAY_CHARS.index(ch))
    if len(cols) < 3:
        return None

    x_start = rows[header][1][0]["x"]
    x_end = rows[header][1][-1]["x1"]
    span = max(1, x_end - x_start)
    centers = [x_start + span * (i + 0.5) / len(cols) for i in range(len(cols))]

    buckets = {i: [] for i in range(len(cols))}
    for y, ls in rows[header + 1:]:
        for ln in ls:
            col = min(range(len(cols)), key=lambda i: abs(centers[i] - ln["cx"]))
            buckets[col].append((y, [ln]))

    courses = []
    for i, day in enumerate(cols):
        grouped = []
        for y, ls in buckets[i]:
            if grouped and grouped[-1][0] == y:
                grouped[-1][1].extend(ls)
            else:
                grouped.append((y, list(ls)))
        courses.extend(_extract_group(grouped, day))

    return _dedupe(courses) if courses else None


# --------------------------------------------------------------------------
# 入口
# --------------------------------------------------------------------------

def reconstruct(payload):
    lines = _lines(payload)
    if not lines:
        return {"ok": False, "reason": "no_lines", "message": "截图里没识别到文字"}

    rows = _rows(lines)

    for fn, name in ((by_list_layout, "list"), (by_grid_layout, "grid")):
        try:
            courses = fn(rows)
        except Exception:
            courses = None
        if courses:
            return {"ok": True, "source": "ocr_" + name,
                    "courses": courses, "lines": len(lines)}

    return {"ok": False, "reason": "no_courses",
            "message": "识别到 %d 行文字，但没还原出课程" % len(lines),
            "lines": len(lines)}


def main():
    path = sys.argv[1] if len(sys.argv) > 1 else "ocr.json"
    with open(path, encoding="utf-8-sig") as f:
        payload = json.load(f)

    res = reconstruct(payload)
    if not res.get("ok"):
        print("失败:", res)
        return 1

    print("识别到 %d 门课（来源 %s）\n" % (len(res["courses"]), res["source"]))
    for c in res["courses"]:
        print("  周%d %-5s %-16s %-8s %-20s 周次 %s"
              % (c["weekday"], "%d-%d" % (c["start"], c["end"]), c["name"],
                 c.get("teacher") or "-", c.get("location") or "-", c["weeks"]))
    return 0


if __name__ == "__main__":
    sys.exit(main())
