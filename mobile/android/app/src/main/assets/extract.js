/**
 * 课表提取器 —— 在「已登录的教务系统页面」里执行。
 *
 * 设计要点（这是第 N 次重写，前几次踩过的坑都写在这里）：
 *
 *  1. 主路径是接口，不是解析 HTML。
 *     绝大多数国产教务系统的课表接口返回结构化 JSON，比 DOM 稳定得多。
 *     正方 jwglxt：POST kbcx/xskbcx_cxXsgrkb.html → {kbList:[...]}
 *
 *  2. 学期代码从页面标题反推，不读下拉框。
 *     页面正文里写着「2026-2027学年第1学期」，比 <select> 的 value 可靠
 *     （下拉框值可能是 "2026-2027"、显示 "1"，而接口要 "3"）。
 *
 *  3. HTTP 走 fetch，失败再用 XMLHttpRequest 重试。
 *     有些教务系统页面覆盖了 fetch 或设了 CSP。
 *
 *  4. DOM 解析必须容忍三种真实情况：
 *     a) 一个格子里有多门课（正方详情格）
 *     b) 手机窄屏把文字折成一字一行
 *     c) 表头拆成两行、或页面有多张干扰表
 *
 *  5. 每个格子、每张表都单独 try/catch。
 *     之前一个格子抛异常就毁掉整次提取，表现为「一门课都没有」。
 *
 *  6. 无论成败都产出 report，失败时弹窗直接显示，不用再猜。
 */
(function () {
  'use strict';

  /* ==================== 1. 基础工具 ==================== */

  var WEEKDAYS = ['一', '二', '三', '四', '五', '六', '日'];
  var ICONS = /[★☆●○◆◇■□▲△▽▼◎※→←↑↓📍🕐⏰📅📌✎✐☑✔✖✗]/g;
  var REPORT = [];

  // 零宽字符：屏幕上看不见，但会把 "1-2周" 变成 "1\u200b-2周"，
  // 正则里的数字和横线就断开 —— 这是「原文看着对、解析却是空」的典型原因。
  var INVISIBLE = /[\u200b-\u200f\u202a-\u202e\u2060\ufeff\u00ad\u180e]/g;
  var FULLWIDTH_DIGIT = /[\uff10-\uff19]/g;          // 全角 ０-９
  var DASHES = /[\uff0d\u2010-\u2015\u2212]/g;       // 各种横线

  function normalizeChars(s) {
    return String(s == null ? '' : s)
      .replace(INVISIBLE, '')
      .replace(FULLWIDTH_DIGIT, function (ch) {
        return String.fromCharCode(ch.charCodeAt(0) - 0xfee0);
      })
      .replace(DASHES, '-')
      .replace(/\uff5e|\u301c/g, '~');
  }

  /** 解析失败时把字符码带出来，确认到底卡在哪个看不见的字符上 */
  function codesOf(s, n) {
    var out = [];
    var str = String(s == null ? '' : s);
    for (var i = 0; i < str.length && i < (n || 12); i++) {
      out.push(str.charCodeAt(i).toString(16));
    }
    return out.join(' ');
  }

  function log(s) {
    REPORT.push(s);
  }

  function clean(s) {
    return normalizeChars(s).replace(/\u00a0/g, ' ').replace(/\s+/g, ' ').trim();
  }

  function flatten(s) {
    return normalizeChars(s).replace(/[\s\u00a0\u3000]+/g, '');
  }

  function toLines(text) {
    return String(text || '')
      .split(/\r?\n/)
      .map(clean)
      .filter(function (s) { return s.length > 0; });
  }

  /* ==================== 2. 周次 / 节次 / 星期 ==================== */

  /** 周次：按逗号切段，每段单独判单双（一门课可能混着单周段和双周段） */
  function parseWeeks(flat) {
    var strict = parseWeeksStrict(flat);
    // 宽松规则允许数字之间夹任意 0~3 个非数字字符，
    // 能吃掉零宽字符、标签残留、以及 "1 1-1 3周" 这种被拆开的情况。
    // 两条都算，取更完整的那个：严格规则有时只能匹配到半个区间
    // （比如 "1\u2061-2周" 只认出 2 周），这时宽松结果更全。
    var loose = parseWeeksLoose(flat);
    return loose.length > strict.length ? loose : strict;
  }

  function pushRange(out, a, b, parity) {
    if (!(a >= 1) || b < a || b > 30) return;
    for (var w = a; w <= b; w++) {
      if (parity === 'odd' && w % 2 === 0) continue;
      if (parity === 'even' && w % 2 === 1) continue;
      out.push(w);
    }
  }

  function parityOf(seg) {
    if (/[（(]单[)）]/.test(seg) || /单周/.test(seg)) return 'odd';
    if (/[（(]双[)）]/.test(seg) || /双周/.test(seg)) return 'even';
    return null;
  }

  function finishWeeks(out) {
    return out.filter(function (v, i, a) { return a.indexOf(v) === i; })
              .sort(function (x, y) { return x - y; });
  }

  function parseWeeksStrict(flat) {
    var out = [];
    var segs = String(flat || '').split(/[,，;；、]/);
    for (var i = 0; i < segs.length; i++) {
      var seg = segs[i];
      var parity = parityOf(seg);
      var re = /(\d{1,2})\s*[-~－至]\s*(\d{1,2})\s*周|(\d{1,2})\s*周/g;
      var m;
      while ((m = re.exec(seg)) !== null) {
        if (seg.charAt(re.lastIndex) === '数') continue;
        if (m[1] !== undefined) {
          pushRange(out, parseInt(m[1], 10), parseInt(m[2], 10), parity);
        } else {
          var n = parseInt(m[3], 10);
          pushRange(out, n, n, parity);
        }
      }
    }
    return finishWeeks(out);
  }

  function parseWeeksLoose(flat) {
    var out = [];
    var segs = String(flat || '').split(/[,，;；、]/);
    for (var i = 0; i < segs.length; i++) {
      var seg = segs[i];
      if (seg.indexOf('周') < 0) continue;
      var parity = parityOf(seg);
      // 只允许跨越「标点/空白/零宽」这类字符，绝不跨过中文或字母，
      // 否则 "(1-2节)1-2周" 会被串成一个假区间。
      // (?!\d) 是关键：没有它 "第19周" 会被拆成 1 和 9，变成 1-9 周。
      var re = /(\d{1,2})(?!\d)[^\d\u4e00-\u9fa5A-Za-z]{1,3}?(\d{1,2})(?!\d)\s*周|(\d{1,2})(?!\d)\s*周/g;
      var m;
      while ((m = re.exec(seg)) !== null) {
        if (seg.charAt(re.lastIndex) === '数') continue;
        if (m[1] !== undefined) {
          pushRange(out, parseInt(m[1], 10), parseInt(m[2], 10), parity);
        } else {
          var n = parseInt(m[3], 10);
          pushRange(out, n, n, parity);
        }
      }
    }
    return finishWeeks(out);
  }

  function parsePeriods(text) {
    var t = flatten(text);
    if (!t) return null;
    var m = t.match(/(\d{1,2})\s*[-~－至到]\s*(\d{1,2})\s*节?/);
    if (m) {
      var a = parseInt(m[1], 10), b = parseInt(m[2], 10);
      if (a >= 1 && a <= 16 && b >= a && b <= 16) return { start: a, end: b };
    }
    m = t.match(/第?\s*(\d{1,2})\s*节/);
    if (m) {
      var n = parseInt(m[1], 10);
      if (n >= 1 && n <= 16) return { start: n, end: n };
    }
    m = t.match(/^(\d{1,2})$/);
    if (m) {
      var k = parseInt(m[1], 10);
      if (k >= 1 && k <= 16) return { start: k, end: k };
    }
    return null;
  }

  function weekdayIndex(ch) {
    if (ch === '天') return 6;
    if (/[1-7]/.test(ch)) return parseInt(ch, 10) - 1;
    return WEEKDAYS.indexOf(ch);
  }

  function detectWeekday(text) {
    var f = flatten(text);
    if (!f || f.length > 8) return -1;
    var m = f.match(/(?:星期|周|礼拜)([一二三四五六日天])/);
    if (m) return weekdayIndex(m[1]);
    m = f.match(/^(mon|tue|wed|thu|fri|sat|sun)/i);
    if (m) {
      return ['mon', 'tue', 'wed', 'thu', 'fri', 'sat', 'sun'].indexOf(m[1].toLowerCase());
    }
    // 「星期一」被折成「期一」或单字「一」
    if (/[一二三四五六日天]$/.test(f) && f.length <= 4) return weekdayIndex(f.slice(-1));
    return -1;
  }

  /* ==================== 3. 教室 / 教师 ==================== */

  var NOT_NAME = /^(考试|考查|必修|选修|公共|专业|未安排|无|男|女|上午|下午|晚上|备注|理论|实验|上机|讲课|实践|学分|学时)$/;

  function looksLikeName(line) {
    var t = clean(line);
    if (/^[\u4e00-\u9fa5]{2,4}$/.test(t)) return true;
    if (/^[\u4e00-\u9fa5]{1,2}[·•][\u4e00-\u9fa5]{1,4}$/.test(t)) return true;
    return false;
  }

  function pickRoom(lines) {
    for (var i = 0; i < lines.length; i++) {
      var t = clean(lines[i]);
      if (!t) continue;
      var m = t.match(/^([\u4e00-\u9fa5]{1,4}区)\s+(.+)$/);
      if (m) return { campus: m[1], room: clean(m[2]) };
      if (/(教室|教学楼|实验楼|实训|机房|微机室|体育场|球场|体育馆|楼|室|馆)/.test(t)
          && t.length <= 28) {
        return { campus: '', room: t };
      }
    }
    return { campus: '', room: '' };
  }

  function pickTeacher(lines, afterIndex) {
    var start = (typeof afterIndex === 'number' && afterIndex >= 0) ? afterIndex + 1 : 0;
    for (var i = start; i < lines.length; i++) {
      var t = clean(lines[i]);
      if (!t || NOT_NAME.test(t) || /\d/.test(t)) continue;
      if (looksLikeName(t)) return t;
    }
    return '';
  }

  /* ==================== 4. 标签式文本：列表视图 ==================== */

  var FIELD_LABELS = ['周数', '校区', '上课地点', '地点', '教师', '任课教师',
    '教学班组成', '教学班', '考核方式', '课程学时组成', '周学时', '总学时',
    '学分', '选课备注', '班级'];

  /**
   * 列表视图里一门课写成一行带标签的文字：
   *
   *   大学英语3★ 周数：1-2周,4-5周 校区:北区 上课地点：二教C-405 教师 ：李小甲
   *              教学班：大学英语3-0003 考核方式：考试 …
   *
   * 有标签就别猜位置，直接按标签取值——教室和教师才拿得到。
   */
  function parseLabeled(text) {
    var flat = flatten(text);
    if (!flat || flat.indexOf('周数') < 0) return null;

    var re = new RegExp('(' + FIELD_LABELS.join('|') + ')\\s*[：:]', 'g');
    var hits = [];
    var m;
    while ((m = re.exec(flat)) !== null) {
      hits.push({ label: m[1], start: m.index, end: re.lastIndex });
    }
    if (!hits.length) return null;

    var fields = {};
    for (var i = 0; i < hits.length; i++) {
      var stop = (i + 1 < hits.length) ? hits[i + 1].start : flat.length;
      var val = clean(flat.slice(hits[i].end, stop));
      if (!fields[hits[i].label]) fields[hits[i].label] = val;
    }

    var name = clean(flat.slice(0, hits[0].start).replace(ICONS, '')
      .replace(/[★☆◇◆●○※]/g, ''));
    if (!name || name.length < 2 || name.length > 40) return null;
    if (PERIOD_LINE_RE.test(name)) return null;

    var weeks = parseWeeks(fields['周数'] || '');
    // 兜底：标签没抓到（或取到空值）就在全文里扫一遍 "N周 / N-M周"
    // 教学班号、学分、学时这些数字后面都不会跟「周」，所以误伤很少
    if (!weeks.length) weeks = parseWeeks(flat);
    var campus = clean(fields['校区'] || '');
    var room = clean(fields['上课地点'] || fields['地点'] || '');
    var teacher = clean(fields['教师'] || fields['任课教师'] || '');

    if (!campus && room) {
      var mr = room.match(/^([\u4e00-\u9fa5]{1,4}区)\s*(.+)$/);
      if (mr) { campus = mr[1]; room = clean(mr[2]); }
    }
    teacher = clean(teacher.replace(/[（(][^)）]*[)）]/g, '')).slice(0, 20);

    var rawW = clean(fields['周数'] || '');
    return {
      name: name,
      teacher: teacher,
      location: room.slice(0, 40),
      campus: campus,
      start: 0,
      end: 0,
      weeks: weeks,
      raw: rawW,
      // 周次没解析出来时带上字符码，便于定位是哪种看不见的字符
      // 始终带上字符码：周次解析出问题时，这一行就能定位是哪种字符
      weekNote: 'codes=' + codesOf(rawW, 10) + ' len=' + rawW.length
    };
  }

  /* ==================== 5. 正方「详情格」：一格多课 ==================== */

  var PERIOD_LINE_RE = /[（(]\s*(\d{1,2})\s*[-~－]\s*(\d{1,2})\s*节\s*[)）]/;

  /**
   * 一个格子可能长这样（一门课一段，段与段之间直接相连）：
   *     大学英语3★
   *       (1-2节)1-2周,4-5周,…
   *      北区 二教C-405
   *      李小甲
   *      大学英语3-0003
   *      …
   *     大学英语3★          ← 第二门课
   *       (1-2节)3周,6周,9周
   *      …
   *
   * 以「(N-M节)」为锚点切块：锚点上一行是课名，锚点前到上一个锚点之间是上一门的明细。
   */
  function parseDetailCell(lines) {
    var idxs = [];
    for (var i = 0; i < lines.length; i++) {
      if (PERIOD_LINE_RE.test(lines[i])) idxs.push(i);
    }
    if (!idxs.length) return null;

    var out = [];
    for (var k = 0; k < idxs.length; k++) {
      var pi = idxs[k];
      var name = clean(String(pi > 0 ? lines[pi - 1] : '').replace(ICONS, ''));
      name = clean(name.replace(/[★☆◇◆●○※]+$/g, ''));
      if (!name || name.length < 2 || NOT_NAME.test(name)) continue;
      if (PERIOD_LINE_RE.test(name)) continue;

      var m = PERIOD_LINE_RE.exec(lines[pi]);
      var start = parseInt(m[1], 10);
      var end = parseInt(m[2], 10);
      if (!(start >= 1 && start <= 16) || end < start || end > 16) continue;

      var details = [];
      var dStart = (k > 0 ? idxs[k - 1] + 1 : 0);
      for (var d = dStart; d <= pi - 2 && d < lines.length; d++) details.push(lines[d]);

      var weeks = parseWeeks(flatten(lines[pi]));
      if (!weeks.length) {
        for (var w = 0; w < details.length; w++) {
          var ww = parseWeeks(flatten(details[w]));
          if (ww.length) { weeks = ww; break; }
        }
      }
      // 还是空就整格扫一遍
      if (!weeks.length) weeks = parseWeeks(flatten(lines.join(' ')));

      var room = pickRoom(details);
      var teacher = pickTeacher(details, -1);

      out.push({
        name: name,
        teacher: teacher,
        location: room.room,
        campus: room.campus,
        start: start,
        end: end,
        weeks: weeks,
        raw: clean(lines[pi])
      });
    }
    return out.length ? out : null;
  }

  /* ==================== 5. 通用单元格解析（兜底） ==================== */

  function uniqWeeks(a) {
    return a.filter(function (v, i, arr) { return arr.indexOf(v) === i; })
            .sort(function (x, y) { return x - y; });
  }

  /** 从若干行里拼出课名（能处理「一字一行」被折断的情况） */
  function pickName(text, lines) {
    var parts = [];
    for (var i = 0; i < lines.length; i++) {
      var t = clean(lines[i]);
      if (!t) continue;
      if (PERIOD_LINE_RE.test(t)) break;      // 到节次行就停
      if (/^\d+$/.test(t)) break;             // 纯数字（节次）
      if (looksLikeRoomLine(t)) break;        // 教室
      if (NOT_NAME.test(t)) break;
      if (t.indexOf('周') >= 0) break;        // 周次行
      var c = clean(t.replace(ICONS, '').replace(/[★☆◇◆●○※]/g, ''));
      if (!c) continue;
      parts.push(c);
      if (parts.join('').length >= 4) break;  // 攒够一个像样的名字
    }
    var name = clean(parts.join(''));
    if (name.length >= 2) return name.slice(0, 40);

    // 兜底：整段文字里把周次/节次剥掉，取第一段
    var body = flatten(text).replace(ICONS, '');
    // 先把「周数：…」之后砍掉，否则「大学英语3周数」里的「3周」会被当成周次，
    // 连前一个字一起吃掉，课名就变成「大学英语数：」
    var cut = body.indexOf('周数');
    if (cut > 1) body = body.slice(0, cut);
    var head = body
      .replace(/([^\d])(\d{1,2})\s*[-~－至]\s*(\d{1,2})\s*周/g, '$1')
      .replace(/([^\d])(\d{1,2})\s*周/g, '$1')
      .replace(/[（(]?\d{1,2}[-~－]\d{1,2}节[)）]?/g, '');
    head = head.split(/[,，;；、|/]/)[0];
    head = clean(head.replace(/[★☆◇◆●○※]/g, ''));
    return head.length >= 2 ? head.slice(0, 40) : '';
  }

  function parseGeneric(text) {
    // 带「周数：」标签的直接走标签解析
    var lab = null;
    try { lab = parseLabeled(text); } catch (e) { lab = null; }
    if (lab) return lab;

    var lines = toLines(text);
    if (!lines.length) return null;

    var flat = flatten(text);
    var body = flat.replace(ICONS, '');

    // 周次：逐行解析和整段解析各算一次，取更完整的那个。
    //   逐行更准（避免「教1-101」和「1-16周」粘一起算成 11-16 周）
    //   整段更全（文字被折成一字一行时，逐行会漏）
    var weeksLine = [];
    for (var i = 0; i < lines.length; i++) {
      var w = parseWeeks(flatten(lines[i]));
      if (w.length) weeksLine = weeksLine.concat(w);
    }
    weeksLine = uniqWeeks(weeksLine);
    var weeksFlat = parseWeeks(body);
    var weeks = weeksFlat.length > weeksLine.length ? weeksFlat : weeksLine;

    var periodHint = null;
    var pm = body.match(/[（(]\s*(\d{1,2})\s*[-~－]\s*(\d{1,2})\s*节\s*[)）]/);
    if (pm) {
      var pa = parseInt(pm[1], 10), pb = parseInt(pm[2], 10);
      if (pa >= 1 && pa <= 16 && pb >= pa && pb <= 16) periodHint = { start: pa, end: pb };
    }

    var name = pickName(text, lines);
    name = clean(name.replace(/[（(]?周数[:：]?.*$/, ''));
    if (!name || name.length < 2) return null;

    var room = pickRoom(lines);
    var teacher = pickTeacher(lines, -1);

    return {
      name: name,
      teacher: teacher,
      location: room.room,
      campus: room.campus,
      start: periodHint ? periodHint.start : 0,
      end: periodHint ? periodHint.end : 0,
      weeks: weeks,
      raw: flat
    };
  }

  function looksLikeRoomLine(t) {
    return /(教室|教学楼|实验楼|实训|机房|微机室|体育场|球场|体育馆)/.test(t)
      || /^[\u4e00-\u9fa5]{1,4}区\s+/.test(t);
  }

  /* ==================== 6. 表格工具 ==================== */

  function cellText(cell) {
    try {
      var t = cell.innerText;
      if (t && t.trim()) return t;
      return cell.textContent || '';
    } catch (e) {
      return '';
    }
  }

  function scoreTable(tbl) {
    if (!tbl || !tbl.rows || tbl.rows.length < 2) return -1;
    var rows = tbl.rows.length;
    var maxCols = 0;
    for (var i = 0; i < Math.min(rows, 8); i++) {
      var n = tbl.rows[i].cells ? tbl.rows[i].cells.length : 0;
      if (n > maxCols) maxCols = n;
    }
    if (maxCols < 2) return -1;

    var text = '';
    try { text = flatten(tbl.innerText || tbl.textContent || '').slice(0, 30000); } catch (e) { text = ''; }

    var score = 0;
    score += Math.min(maxCols, 9) * 3;
    score += Math.min(rows, 18);
    if (/星期[一二三四五六日天]|周[一二三四五六日天]/.test(text)) score += 16;
    if (/\d{1,2}[-~－]\d{1,2}节/.test(text)) score += 12;
    if (/\d{1,2}周/.test(text)) score += 10;
    if (/节次|上午|下午|晚上/.test(text)) score += 6;
    if (maxCols >= 6 && maxCols <= 10) score += 6;
    return score;
  }

  function buildGrid(tbl) {
    var grid = [];
    var rows = tbl.rows;
    for (var r = 0; r < rows.length; r++) {
      if (!grid[r]) grid[r] = [];
      var cells = rows[r].cells;
      var c = 0;
      for (var i = 0; i < cells.length; i++) {
        var cell = cells[i];
        while (grid[r][c]) c++;
        var rs = Math.max(1, cell.rowSpan || 1);
        var cs = Math.max(1, cell.colSpan || 1);
        var rec = { text: cellText(cell), rowSpan: rs, colSpan: cs };
        for (var dr = 0; dr < rs; dr++) {
          if (!grid[r + dr]) grid[r + dr] = [];
          for (var dc = 0; dc < cs; dc++) {
            grid[r + dr][c + dc] = (dr === 0 && dc === 0) ? rec : { covered: true, origin: rec };
          }
        }
        c += cs;
      }
    }
    return grid;
  }

  function cellAt(grid, r, c) {
    var row = grid[r];
    if (!row) return '';
    var cell = row[c];
    if (!cell) return '';
    if (cell.covered) return cell.origin ? cell.origin.text : '';
    return cell.text || '';
  }

  /* ==================== 7. 表格策略 A：列表视图 ==================== */

  function byListMode(grid) {
    for (var r = 0; r < Math.min(grid.length, 4); r++) {
      var row = grid[r] || [];
      var dayCol = -1, perCol = -1, infoCol = -1;
      for (var c = 0; c < row.length; c++) {
        var cell = row[c];
        if (!cell || cell.covered) continue;
        var t = flatten(cell.text);
        if (dayCol < 0 && /星期|周[一二三四五六日天]/.test(t)) { dayCol = c; continue; }
        if (perCol < 0 && /节次|节/.test(t)) { perCol = c; continue; }
        if (infoCol < 0 && /课表|课程|信息|安排/.test(t)) { infoCol = c; continue; }
      }
      if (dayCol < 0 || perCol < 0 || infoCol < 0) continue;

      var out = [];
      for (var r2 = r + 1; r2 < grid.length; r2++) {
        var wd = detectWeekday(cellAt(grid, r2, dayCol));
        if (wd < 0) continue;
        var pc = parsePeriods(cellAt(grid, r2, perCol));
        if (!pc) continue;
        var info = cellAt(grid, r2, infoCol);
        if (!info || info.length < 2) continue;

        // 标签式文本（最可靠）：周数/校区/上课地点/教师 都有明确标签
        var lab = null;
        try { lab = parseLabeled(info); } catch (e) { lab = null; }
        if (lab) {
          lab.weekday = wd + 1;
          lab.start = pc.start;
          lab.end = pc.end;
          out.push(lab);
          continue;
        }

        var blocks = null;
        try { blocks = parseDetailCell(toLines(info)); } catch (e) { blocks = null; }
        if (blocks && blocks.length) {
          for (var b = 0; b < blocks.length; b++) {
            var bb = blocks[b];
            bb.weekday = wd + 1;
            if (!bb.weeks.length) bb.weeks = parseWeeks(flatten(info));
            if (bb.start < 1) { bb.start = pc.start; bb.end = pc.end; }
            out.push(bb);
          }
          continue;
        }
        var g = null;
        try { g = parseGeneric(info); } catch (e) { g = null; }
        if (g) {
          g.weekday = wd + 1;
          if (g.start < 1) { g.start = pc.start; g.end = pc.end; }
          out.push(g);
        }
      }
      if (out.length) return out;
    }
    return null;
  }

  /* ==================== 8. 表格策略 B：周视图网格 ==================== */

  function byWeekGrid(grid) {
    // 找星期表头（支持拆成两行）
    function hitsOfRow(row) {
      var hits = {}, n = 0;
      for (var c = 0; c < (row || []).length; c++) {
        var cell = row[c];
        if (!cell || cell.covered) continue;
        var d = detectWeekday(cell.text);
        if (d >= 0) { hits[c] = d; n++; }
      }
      return { hits: hits, n: n };
    }
    function hitsOfMerged(a, b) {
      var hits = {}, n = 0;
      var len = Math.max((a || []).length, (b || []).length);
      for (var c = 0; c < len; c++) {
        var ta = (a && a[c] && !a[c].covered) ? a[c].text : '';
        var tb = (b && b[c] && !b[c].covered) ? b[c].text : '';
        var d = detectWeekday(ta + tb);
        if (d >= 0) { hits[c] = d; n++; }
      }
      return { hits: hits, n: n };
    }

    var weekdayCols = {}, headerRow = -1;
    for (var r = 0; r < Math.min(grid.length, 6); r++) {
      var one = hitsOfRow(grid[r]);
      if (one.n >= 3) { weekdayCols = one.hits; headerRow = r; break; }
      if (r + 1 < grid.length) {
        var two = hitsOfMerged(grid[r], grid[r + 1]);
        if (two.n >= 3) { weekdayCols = two.hits; headerRow = r + 1; break; }
      }
    }
    if (headerRow < 0) return null;

    // 行 → 节次
    var periodOfRow = {};
    for (var rr = headerRow + 1; rr < grid.length; rr++) {
      var row = grid[rr] || [];
      for (var cc = 0; cc < row.length; cc++) {
        if (weekdayCols[cc] !== undefined) continue;
        if (row[cc] && !row[cc].covered) {
          var p = parsePeriods(row[cc].text);
          if (p) { periodOfRow[rr] = p; break; }
        }
      }
    }

    // 行标签缺失时按行序补（每行两节）
    var seq = 0;
    for (var rf = headerRow + 1; rf < grid.length; rf++) {
      if (!periodOfRow[rf]) {
        periodOfRow[rf] = { start: seq * 2 + 1, end: seq * 2 + 2 };
      } else {
        seq = Math.floor(periodOfRow[rf].end / 2);
      }
      seq++;
    }

    var out = [];
    for (var r3 = headerRow + 1; r3 < grid.length; r3++) {
      var fallback = periodOfRow[r3];
      var grow = grid[r3] || [];
      for (var c3 = 0; c3 < grow.length; c3++) {
        var wk = weekdayCols[c3];
        if (wk === undefined) continue;
        var cdata = grow[c3];
        if (!cdata || cdata.covered || !cdata.text) continue;
        if (clean(cdata.text).length < 2) continue;

        var blocks = null;
        try { blocks = parseDetailCell(toLines(cdata.text)); } catch (e) { blocks = null; }

        if (blocks && blocks.length) {
          for (var b = 0; b < blocks.length; b++) {
            var bb = blocks[b];
            bb.weekday = wk + 1;
            out.push(bb);
          }
          continue;
        }

        var g = null;
        try { g = parseGeneric(cdata.text); } catch (e) { g = null; }
        if (!g) continue;
        g.weekday = wk + 1;
        if (fallback) {
          // 从行标签推节次；跨行时用最后一行的结束节次
          var endP = fallback.end;
          if (cdata.rowSpan > 1) {
            var lastRow = Math.min(r3 + cdata.rowSpan - 1, grid.length - 1);
            var lp = periodOfRow[lastRow];
            if (lp) endP = lp.end;
          }
          g.start = fallback.start;
          g.end = Math.max(fallback.start, endP);
        }
        out.push(g);
      }
    }
    return out.length ? out : null;
  }

  /* ==================== 9. 策略编排 ==================== */

  function dedupe(courses) {
    var seen = {}, out = [];
    for (var i = 0; i < courses.length; i++) {
      var c = courses[i];
      if (!c || !c.name || !(c.weekday >= 1 && c.weekday <= 7) || !(c.start >= 1)) continue;
      var key = [c.name, c.teacher || '', c.location || '', c.weekday, c.start, c.end,
                 (c.weeks || []).join(',')].join('|');
      if (seen[key]) continue;
      seen[key] = 1;
      out.push({
        name: c.name,
        teacher: c.teacher || '',
        location: c.location || '',
        campus: c.campus || '',
        weekday: c.weekday,
        start: c.start,
        end: Math.max(c.start, c.end || c.start),
        weeks: c.weeks || [],
        raw: c.raw || '',
        // 诊断字段必须原样带出去，否则界面上看不到失败原因
        weekNote: c.weekNote || ''
      });
    }
    out.sort(function (a, b) {
      return a.weekday - b.weekday || a.start - b.start || a.name.localeCompare(b.name);
    });
    return out;
  }

  function strategyTables() {
    var tables = document.getElementsByTagName('table');
    log('表格数 ' + tables.length);
    if (!tables.length) return null;

    var scored = [];
    for (var i = 0; i < tables.length; i++) {
      var sc = scoreTable(tables[i]);
      if (sc >= 18) scored.push({ idx: i, score: sc, tbl: tables[i] });
    }
    scored.sort(function (a, b) { return b.score - a.score; });
    log('候选表 ' + scored.length + ' 张，分数 [' + scored.slice(0, 5).map(function (s) { return s.score; }).join(',') + ']');

    for (var k = 0; k < scored.length && k < 6; k++) {
      var grid;
      try { grid = buildGrid(scored[k].tbl); } catch (e) { continue; }

      var got = null;
      try { got = byListMode(grid); } catch (e) { got = null; }
      if (got && got.length) {
        log('表#' + scored[k].idx + ' 列表模式 → ' + got.length + ' 门');
        return { courses: dedupe(got), source: 'dom_list', picked: scored[k].idx };
      }

      try { got = byWeekGrid(grid); } catch (e) { got = null; }
      if (got && got.length) {
        log('表#' + scored[k].idx + ' 周视图 → ' + got.length + ' 门');
        return { courses: dedupe(got), source: 'dom_grid', picked: scored[k].idx };
      }
      log('表#' + scored[k].idx + ' 未解析出课程');
    }
    return null;
  }

  /* ==================== 10. 策略：正方接口 ==================== */

  var API_LOG = [];

  function scrapeTerm() {
    var text = '';
    try { text = document.body ? document.body.innerText || '' : ''; } catch (e) { text = ''; }
    var m = text.match(/(\d{4})\s*[-－]\s*(\d{4})\s*学年第\s*([一二三123])\s*学期/);
    if (!m) return null;
    var code = { '一': '3', '1': '3', '二': '12', '2': '12', '三': '16', '3': '16' }[m[3]] || '3';
    return { xnm: m[1], xqm: code, from: 'caption' };
  }

  function selectTerm() {
    function vals(id) {
      var el = document.getElementById(id), out = [];
      if (!el) return out;
      try {
        if (el.value) out.push(String(el.value).trim());
        if (el.options) {
          for (var i = 0; i < el.options.length; i++) {
            var v = String(el.options[i].value || '').trim();
            if (v) out.push(v);
          }
        }
      } catch (e) { /* 忽略 */ }
      return out;
    }
    var y = vals('xnm').map(function (v) { var m = String(v).match(/(\d{4})/); return m ? m[1] : ''; }).filter(Boolean);
    var s = vals('xqm');
    if (!y.length) return null;
    return { xnm: y[0], xqm: s.length ? s[0] : '3', from: 'select' };
  }

  function candidateTerms() {
    var list = [];
    function add(t) {
      if (!t || !t.xnm || !t.xqm) return;
      for (var i = 0; i < list.length; i++) {
        if (list[i].xnm === t.xnm && list[i].xqm === t.xqm) return;
      }
      list.push(t);
    }
    add(scrapeTerm());
    add(selectTerm());

    var y = new Date().getFullYear();
    if (new Date().getMonth() < 7) y -= 1;
    add({ xnm: String(y), xqm: '3', from: 'guess' });
    add({ xnm: String(y), xqm: '12', from: 'guess' });
    if (list.length) {
      add({ xnm: list[0].xnm, xqm: '3', from: 'guess' });
      add({ xnm: list[0].xnm, xqm: '12', from: 'guess' });
    }
    return list.slice(0, 5);
  }

  function candidateContexts() {
    var list = [];
    var m = location.pathname.match(/^\/([^\/]+)/);
    if (m) {
      var seg = '/' + m[1];
      if (/jwglxt/i.test(m[1])) list.push(seg);
      if (list.indexOf('/jwglxt') < 0) list.push('/jwglxt');
      if (seg !== '/jwglxt' && list.length < 2) list.push(seg);
    } else {
      list.push('/jwglxt');
    }
    return list;
  }

  function postForm(url, body, timeoutMs) {
    return new Promise(function (resolve) {
      var done = false;
      var timer = setTimeout(function () { finish(null, 'timeout'); }, timeoutMs || 8000);

      function finish(text, how) {
        if (done) return;
        done = true;
        clearTimeout(timer);
        resolve({ text: text, how: how || '' });
      }

      function tryXhr() {
        try {
          var x = new XMLHttpRequest();
          x.open('POST', url, true);
          x.withCredentials = true;
          x.setRequestHeader('Content-Type', 'application/x-www-form-urlencoded; charset=UTF-8');
          x.setRequestHeader('X-Requested-With', 'XMLHttpRequest');
          x.onload = function () { finish(x.responseText, 'xhr'); };
          x.onerror = function () { finish(null, 'xhr-error'); };
          x.ontimeout = function () { finish(null, 'xhr-timeout'); };
          x.send(body);
        } catch (e) {
          finish(null, 'xhr-exception');
        }
      }

      try {
        fetch(url, {
          method: 'POST',
          credentials: 'include',
          headers: {
            'Content-Type': 'application/x-www-form-urlencoded; charset=UTF-8',
            'X-Requested-With': 'XMLHttpRequest'
          },
          body: body
        }).then(function (r) {
          return r.text().then(function (t) { return { t: t, s: r.status }; });
        }).then(function (o) {
          finish(o.t, 'fetch:' + o.s);
        }).catch(function () {
          tryXhr();
        });
      } catch (e) {
        tryXhr();
      }
    });
  }

  function normalizeKbList(items) {
    var out = [];
    for (var i = 0; i < items.length; i++) {
      var it = items[i] || {};
      var name = clean(String(it.kcmc || '').replace(/<[^>]+>/g, ' '));
      if (!name) continue;
      var wd = parseInt(it.xqj, 10);
      var pc = parsePeriods(it.jcs);
      if (!(wd >= 1 && wd <= 7) || !pc) continue;
      var rawWeeks = it.zcd || it.zcmc || it.qzcd || it.zc || '';
      var apiWeeks = parseWeeks(flatten(String(rawWeeks)));
      var apiRawW = clean(String(rawWeeks));
      out.push({
        name: name,
        teacher: clean(String(it.xm || '').replace(/<[^>]+>/g, ' ')),
        location: clean(String(it.cdmc || '').replace(/<[^>]+>/g, ' ')),
        campus: clean(String(it.xqmc || '')),
        weekday: wd,
        start: pc.start,
        end: pc.end,
        weeks: apiWeeks,
        raw: apiRawW,
        weekNote: 'codes=' + codesOf(apiRawW, 10) + ' len=' + apiRawW.length
      });
    }
    return out;
  }

  async function strategyApi() {
    var ctx = candidateContexts()[0] || '/jwglxt';
    var terms = candidateTerms().slice(0, 3);
    log('接口：' + ctx + '，学期候选 '
        + terms.map(function (t) { return t.xnm + '-' + t.xqm; }).join(' '));

    for (var ti = 0; ti < terms.length; ti++) {
      var t = terms[ti];
      var url = ctx + '/kbcx/xskbcx_cxXsgrkb.html?gnmkdm=N2151&layout=default';
      var body = 'xnm=' + encodeURIComponent(t.xnm)
        + '&xqm=' + encodeURIComponent(t.xqm)
        + '&kzlx=ck';

      var res = await postForm(url, body, 6000);
      var text = res.text;
      var info = {
        term: t.xnm + '-' + t.xqm,
        how: res.how,
        bytes: text ? text.length : 0,
        head: text ? clean(text).slice(0, 50) : ''
      };

      if (!text) {
        API_LOG.push(info);
        continue;
      }
      var trimmed = text.trim();
      if (trimmed.charAt(0) !== '{') {
        // 返回 HTML 说明这个接口不适用（可能不是正方，或会话失效）
        info.reason = '非 JSON';
        API_LOG.push(info);
        log('接口返回非 JSON，判定为不支持的系统，转页面解析');
        return null;
      }

      var data;
      try {
        data = JSON.parse(trimmed);
      } catch (e) {
        info.reason = 'JSON 解析失败';
        API_LOG.push(info);
        continue;
      }

      var list = data && data.kbList;
      if (!list || !list.length) {
        info.reason = 'kbList 空';
        API_LOG.push(info);
        continue;
      }

      var courses = normalizeKbList(list);
      info.parsed = courses.length;
      if (!courses.length) {
        info.reason = '字段不识别:' + Object.keys(list[0] || {}).slice(0, 8).join(',');
        API_LOG.push(info);
        continue;
      }

      var noWeeks = 0;
      for (var q = 0; q < courses.length; q++) {
        if (!courses[q].weeks.length) noWeeks++;
      }
      if (noWeeks / courses.length >= 0.5) {
        info.reason = '接口无周次';
        API_LOG.push(info);
        log('接口返回 ' + courses.length + ' 门但没有周次，改用页面解析');
        return null;
      }

      API_LOG.push(info);
      log('接口成功 ' + courses.length + ' 门（' + t.xnm + '-' + t.xqm + '）');
      return { courses: dedupe(courses), source: 'zhengfang_api' };
    }
    return null;
  }

  /* ==================== 11. 策略：整页文本 ==================== */

  /**
   * 不依赖表格结构，直接读整页文字。
   *
   * 适合「列表视图」这种排版：
   *     星期一
   *     1-2
   *     大学英语3★ 周数：1-2周,4-5周 … 校区:北区 上课地点：二教C-405 教师 ：李小甲
   *
   * 也适合课表用 div 摆、根本没有 <table> 的系统。
   */
  function strategyPageText() {
    var text = '';
    try {
      text = document.body ? (document.body.innerText || document.body.textContent || '') : '';
    } catch (e) {
      text = '';
    }
    if (!text || text.length < 40) return null;

    var lines = toLines(text);
    var day = 0;
    var per = null;
    var out = [];

    for (var i = 0; i < lines.length; i++) {
      var t = lines[i];
      if (!t) continue;

      // 换星期
      if (t.length <= 6) {
        var d = detectWeekday(t);
        if (d >= 0) { day = d + 1; per = null; continue; }
      }

      // 换节次
      if (/^第?\s*\d{1,2}\s*([-~－至]\s*\d{1,2})?\s*节?$/.test(t)) {
        var p = parsePeriods(t);
        if (p) { per = p; continue; }
      }

      if (!day) continue;
      if (t.indexOf('周数') < 0) continue;

      var c = null;
      try { c = parseLabeled(t); } catch (e) { c = null; }
      if (!c) continue;

      c.weekday = day;
      if (!c.start || c.start < 1) {
        c.start = per ? per.start : 1;
        c.end = per ? per.end : c.start;
      }
      out.push(c);
    }

    if (!out.length) return null;
    log('整页文本 → ' + out.length + ' 门');
    return { courses: dedupe(out), source: 'page_text' };
  }

  /* ==================== 12. 入口 ==================== */

  function deliver(obj) {
    try {
      obj.api = API_LOG.slice(0, 5);
      obj.report = REPORT.slice(0, 12);
    } catch (e) { /* 忽略 */ }
    try {
      if (window.__CTResult && window.__CTResult.deliver) {
        window.__CTResult.deliver(JSON.stringify(obj));
        return;
      }
    } catch (e) { /* 忽略 */ }
    window.__CT_LAST_RESULT = obj;
  }

  (async function main() {
    var result = null;

    try {
      result = await strategyApi();
    } catch (e) {
      API_LOG.push({ error: String(e && e.message || e) });
      result = null;
    }

    if (!result || !result.courses || !result.courses.length) {
      try {
        result = strategyTables();
      } catch (e) {
        log('表格解析异常: ' + (e && e.message || e));
        result = null;
      }
    }

    if (!result || !result.courses || !result.courses.length) {
      try {
        result = strategyPageText();
      } catch (e) {
        log('整页文本异常: ' + (e && e.message || e));
        result = null;
      }
    }

    if (!result || !result.courses || !result.courses.length) {
      deliver({
        ok: false,
        reason: 'no_courses',
        message: '接口、页面表格、整页文字都没能解析出课程',
        diagnostics: {}
      });
      return;
    }

    deliver({ ok: true, source: result.source, courses: result.courses, diagnostics: {} });
  })();
})();
