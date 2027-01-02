/* Called once from the main frame after a user tap. The callback is local JS only. */
(function extractSchedule(deliver, page, screenOnly) {
  'use strict';

  /* ==================== 1. 基础工具 ==================== */

  // Only the outer page initiates the read. Use one visible document at a time.
  var document = window.document, entry = page;
  // School pages can provide their own collection helpers. Read the DOM collections
  // directly, including on the login check, without calling page-defined Array.from.
  function visibleElements(root, selector, limit) {
    const elements = root.querySelectorAll(selector);
    const result = [];
    for (let i = 0; i < elements.length && result.length < limit; i++) {
      const element = elements[i];
      try {
        if (visible(element)) result.push(element);
      } catch (error) {
        // A broken image, frame or widget should not interrupt a valid table.
        continue;
      }
    }
    return result;
  }

  function visible(el) {
    if (!el || el.isConnected === false) return false;
    const view = el.ownerDocument.defaultView;
    if (!view) return false;
    const own = view.getComputedStyle(el);
    // display:contents has visible children but no box of its own.
    if (own.visibility !== 'visible' || (!el.getClientRects().length && own.display !== 'contents')) return false;
    // Some tab controls fade out the old term while keeping its layout in the DOM.
    for (let n = el; n; n = n.parentElement) {
      const style = view.getComputedStyle(n);
      if (n.hidden === true || style.display === 'none' || style.opacity === '0' ||
          style.contentVisibility === 'hidden') return false;
    }
    return true;
  }
  var WEEKDAYS = ['一', '二', '三', '四', '五', '六', '日'];
  var ICONS = /[★☆●○◆◇■□▲△▽▼◎※→←↑↓📍🕐⏰📅📌🗓⌚✎✐☑✔✖✗]/gu;

  // 零宽字符：屏幕上看不见，但会把 "1-2周" 变成 "1\u200b-2周"，
  // 正则里的数字和横线就断开 —— 这是「原文看着对、解析却是空」的典型原因。
  var INVISIBLE = /[\u200b-\u200f\u202a-\u202e\u2060-\u206f\ufeff\u00ad\u180e\ufe0e\ufe0f]/g;
  var FULLWIDTH_DIGIT = /[\uff10-\uff19]/g;          // 全角 ０-９
  var DASHES = /[\uff0d\u2010-\u2015\u2212\ufe58\ufe63]/g;

  function normalizeChars(s) {
    return String(s == null ? '' : s)
      .replace(INVISIBLE, '')
      .replace(FULLWIDTH_DIGIT, function (ch) {
        return String.fromCharCode(ch.charCodeAt(0) - 0xfee0);
      })
      .replace(DASHES, '-')
      .replace(/\uff5e|\u301c/g, '~');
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
    flat = flat.replace(/(\d{1,2}(?:[-~至]\d{1,2})?)([,，、])(?=(?:\d{1,2}[-~至]?\d{0,2}[,，、])*\d{1,2}(?:[-~至]\d{1,2})?周)/g, '$1周$2');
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
    // Some school scripts replace Array#filter / indexOf. A fixed-size map
    // keeps all 30 numeric week positions independent of page collection APIs.
    const seen = new Uint8Array(31), ordered = [];
    for (let i = 0; i < out.length; i++) seen[out[i]] = 1;
    for (let n = 1; n <= 30; n++) if (seen[n]) ordered[ordered.length] = n;
    return ordered;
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
    if (/^第?\d{1,2}(?:[,，、]\d{1,2})+节?$/.test(t)) {
      const parts = t.match(/\d+/g).map(Number);
      return parts[0] >= 1 && parts[parts.length-1] <= 16 && parts.every((n,i) => n === parts[0]+i)
        ? {start:parts[0], end:parts[parts.length-1]} : null;
    }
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
    if (!f || f.length > 40) return -1;
    var m = f.match(/^(?:\d{1,4}[-/.年月]\d{1,2}(?:[-/.月]\d{1,2})?日?)?(?:星期|周|礼拜)([一二三四五六日天1-7])/);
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
      if ((/^(?:[一二三四五六七八九十\d]*教|[A-Za-z])[A-Za-z\d阶]*-?\d{2,4}$/.test(t) || /(教室|教学楼|实验楼|实训|机房|微机室|体育场|球场|体育馆|楼|室|馆)/.test(t))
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
      if (!/区$/.test(t) && !looksLikeRoomLine(t) && looksLikeName(t)) return t;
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
    flat = flat.replace(/(?:上课|授课|教学)?(?:周次|周数)[：:]/g,'周数：').replace(/教室[：:]/g,'上课地点：');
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

    // Some lists append the campus or room without a separate field label.
    const weekText = (fields['周数'] || '').replace(/(?:[东南西北中]区|第[一二三四五六七八九十]+微机室|体育场|实验楼).*$/,'');
    const schedule = weekField(weekText);
    var campus = clean(fields['校区'] || '');
    var room = clean(fields['上课地点'] || fields['地点'] || '');
    var teacher = clean(fields['教师'] || fields['任课教师'] || '');

    if (!campus && room) {
      var mr = room.match(/^([\u4e00-\u9fa5]{1,4}区)\s*(.+)$/);
      if (mr) { campus = mr[1]; room = clean(mr[2]); }
    }
    teacher = clean(teacher.replace(/[（(][^)）]*[)）]/g, '')).slice(0, 20);

    return {
      name: name,
      teacher: teacher,
      location: room.slice(0, 40),
      campus: campus,
      start: 0,
      end: 0,
      ...schedule
    };
  }

  /* ==================== 5. 正方「详情格」：一格多课 ==================== */

  var PERIOD_LINE_RE = /[（(]\s*(\d{1,2})\s*[-~－]\s*(\d{1,2})\s*节\s*[)）]/;

  // A detail cell can put each segment on its own line. Stop at the first
  // room, teacher or class label instead of scanning the next course for digits.
  function weekLines(first, details) {
    let field = flatten(first);
    for (const line of details) {
      const part = flatten(line);
      if (/^(?:待定|待确认|未知|未排)/.test(part)) return noWeeks();
      if (!/^(?:(?:上课|授课|教学)?周[次数][:：]?)?(?:[第周週单双\d,，、;；\/／|｜·•~至到()\[\]（）【】\-]+)$/.test(part)) break;
      field += part;
    }
    return weekField(field,false);
  }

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
      var dStart = pi + 1;
      for (var d = dStart; d < (k + 1 < idxs.length ? idxs[k + 1] - 1 : lines.length); d++) details.push(lines[d]);

      const schedule = weekLines(lines[pi].replace(PERIOD_LINE_RE,''),details);

      var room = pickRoom(details);
      var teacher = pickTeacher(details, -1);

      out.push({
        name: name,
        teacher: teacher,
        location: room.room,
        campus: room.campus,
        start: start,
        end: end,
        ...schedule
      });
    }
    return out.length ? out : null;
  }

  // 正方表格用图标划分字段。按 DOM 顺序取图标后的文字，忽略教学班、年级等附加信息。
  // 这样即使屏幕很窄、换了多行，或者所有字段写在一行，也能保留明确的边界。
  const courseBlocks = '.timetable_con,.kbcontent,.course-card,.kb-item,.course-item,[data-course-name]';
  const fieldMarkers = {
    time: '.glyphicon-time,.fa-clock-o,.fa-clock,.time,[title*="节/周"],[title*="节次"],[title*="周次"]',
    location: '.glyphicon-map-marker,.fa-map-marker,.fa-map-marker-alt,.cdmc,.location,[title="上课地点"],[title="教室"],[title="地点"]',
    teacher: '.glyphicon-user,.fa-user,.jsxm,.teacher,[title="教师"],[title="任课教师"],[title="授课教师"]',
    extra: '.glyphicon-home,.fa-home,.glyphicon-tower,.glyphicon-list-alt,[title="教学班"],[title="学分"],[title="学时"]'
  };

  // Only use week attributes on this course and its visible descendants.
  // A title or aria-label is informative only if it explicitly refers to weeks.
  function weekMetadata(root,period) {
    const field = '.zcd,.zcmc,.weeks,.week-range,[data-zcd],[data-zcmc],[data-zc],[data-weeks],[data-week-range]';
    const elements = visibleElements(root,field + ',[title*="周"],[aria-label*="周"],[data-original-title*="周"]',40);
    elements.unshift(root);
    for (const node of elements) {
      if (/^(?:INPUT|TEXTAREA|SELECT|OPTION|BUTTON)$/.test(node.tagName)) continue;
      for (const attribute of ['data-zcd','data-zcmc','data-zc','data-weeks','data-week-range']) {
        const value = node.getAttribute(attribute);
        if (!value) continue;
        const info = timedWeekField(value,period,true);
        if (info.weekText) return info;
      }
      if (node.matches(field) || /^(?:(?:上课|授课|教学)?周[次数]|节(?:次)?[\/／]周次?)$/.test(clean(node.getAttribute('title')))) {
        const info = timedWeekField(node.innerText,period,true);
        if (info.weekText) return info;
      }
      for (const attribute of ['title','aria-label','data-original-title']) {
        const value = node.getAttribute(attribute);
        if (!value || !/周/.test(value)) continue;
        const info = timedWeekField(value,period,false);
        if (info.weekText) return info;
      }
    }
    return noWeeks();
  }

  const clock = '(?:[01]?\\d|2[0-3])[:：][0-5]\\d';
  const times = '(?:上课时间[:：])?\\(?' + clock + '[-~至到]' + clock + '\\)?';
  const leadingClock = new RegExp('^' + times + ',?');
  const trailingClock = new RegExp(',?' + times + '$');
  const unspecified = /待定|待确认|未知|未排|另行通知/;

  function weeksInSlot(time,slot,labelled = false) {
    const after = time.slice(slot.index + slot[0].length).replace(/^[)）]/,'');
    if (after.replace(leadingClock,'')) return weekField(after,labelled);
    // Some templates place the week field before the period.
    return weekField(time.slice(0,slot.index).replace(/[(（]$/,''),labelled);
  }

  function readIconCourse(root) {
    if (!root.querySelector(fieldMarkers.time + ',' + fieldMarkers.location + ',' + fieldMarkers.teacher)) return null;
    const fields = {name:'', time:'', location:'', teacher:''};
    let field = 'name', labelledWeeks = false;
    function visit(node) {
      if (node.nodeType === 3) {
        if (field && fields[field].length < 2000) fields[field] += node.nodeValue;
        return;
      }
      if (node.nodeType !== 1 || /^(?:SCRIPT|STYLE|NOSCRIPT|INPUT|TEXTAREA|SELECT|OPTION|BUTTON|SVG)$/.test(node.tagName)
          || !visible(node)) return;
      if (node.matches(fieldMarkers.extra)) { field = null; return; }
      const calendar = node.matches('.glyphicon-calendar,.fa-calendar,.fa-calendar-alt');
      if (node.matches(fieldMarkers.time) || calendar) {
        field = 'time';
        if (calendar || /周/.test(node.getAttribute('title') || '')) labelledWeeks = true;
      }
      else if (node.matches(fieldMarkers.location)) field = 'location';
      else if (node.matches(fieldMarkers.teacher)) field = 'teacher';
      else if (node.matches('br')) {
        if (field) fields[field] += '\n';
        return;
      }
      for (let child = node.firstChild; child; child = child.nextSibling) visit(child);
    }
    visit(root);
    let name = flatten(fields.name).replace(ICONS,'').replace(/^课程(?:名称)?[:：]/,'');
    let time = flatten(fields.time);
    if (!time) {
      const offset = name.search(/[（(]第?\d{1,2}(?:[-~至]\d{1,2})?节[)）]/);
      if (offset < 1) return null;
      time = name.slice(offset);
      name = name.slice(0,offset);
    }
    const slot = /第?\d{1,2}(?:[-~至到,，、]\d{1,2})*节/.exec(time);
    if (!name || name.length > 80 || !slot) return null;
    const period = parsePeriods(slot[0]);
    let schedule = weeksInSlot(time,slot,labelledWeeks);
    if (!schedule.weekText && !unspecified.test(time)) schedule = weekMetadata(root,period);
    const location = flatten(fields.location).replace(ICONS,'').replace(/^(?:上课地点|教室|地点)[:：]/,'');
    const teacher = flatten(fields.teacher).replace(ICONS,'').replace(/^(?:任课|授课)?教师[:：]/,'');
    return {
      name, start:period ? period.start : 0, end:period ? period.end : 0, ...schedule,
      location:location.replace(/^[\u4e00-\u9fa5]{1,4}区(?=.+)/,''),
      teacher, review:!period
    };
  }

  /* ==================== 5. 通用单元格解析（兜底） ==================== */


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
      if ((c.length > 1 && parts.join('').length >= 4) ||
          (i === 0 && c.length > 1 && lines.length > 1 && looksLikeName(lines[1]))) break;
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
  // Prefer a complete week field over isolated matches from different lines.
  // Keep the room number on the preceding line out of the digit stream.
  function plainWeekField(lines,body,anchor) {
    if (anchor) {
      const tail = body.slice(anchor.index + anchor[0].length).replace(/[东西南北中]区.*$/,'');
      if (unspecified.test(tail) && /[周週]/.test(tail)) return noWeeks();
      const info = weekField(tail,false);
      if (info.weekText) return info;
    }
    for (let i=0; i<lines.length; i++) {
      const first = flatten(lines[i]).replace(ICONS,'');
      if (!/^(?:第?\d|(?:上课|授课|教学)?周[次数])/.test(first) || /节/.test(first)) continue;
      if (unspecified.test(first) && /[周週]/.test(first)) return noWeeks();
      const info = weekLines(first,lines.slice(i+1));
      if (info.weekText) return info;
    }
    return null;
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

    const anchor = body.match(/[（(]第?\d{1,2}(?:[-~至]\d{1,2})?节[)）]/);
    let schedule = plainWeekField(lines,body,anchor);
    if (!schedule) {
      // Older unlabelled layouts can include the week in a single sentence.
      let weekly = [];
      for (const line of lines) weekly = weekly.concat(parseWeeks(flatten(line)));
      schedule = {weeks:finishWeeks(weekly)};
    }

    var periodHint = null;
    var pm = body.match(/[（(]\s*(\d{1,2})\s*[-~－]\s*(\d{1,2})\s*节\s*[)）]/);
    if (pm) {
      var pa = parseInt(pm[1], 10), pb = parseInt(pm[2], 10);
      if (pa >= 1 && pa <= 16 && pb >= pa && pb <= 16) periodHint = { start: pa, end: pb };
    }

    var name = anchor && anchor.index > 0 && anchor.index <= 80 ? body.slice(0,anchor.index) : pickName(text, lines);
    name = clean(name.replace(/[（(]?周数[:：]?.*$/, ''));
    if (!name || name.length < 2) return null;

    var room = pickRoom(lines);
    var teacher = pickTeacher(lines, 0);

    return {
      name: name,
      teacher: teacher,
      location: room.room,
      campus: room.campus,
      start: periodHint ? periodHint.start : 0,
      end: periodHint ? periodHint.end : 0,
      ...schedule
    };
  }

  function looksLikeRoomLine(t) {
    return /(教室|教学楼|实验楼|实训|机房|微机室|体育场|球场|体育馆)/.test(t)
      || /^[\u4e00-\u9fa5]{1,4}区\s+/.test(t);
  }

  /* ==================== 6. 表格工具 ==================== */

  function cellText(cell) {
    try {
      return cell.innerText || '';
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
        var rs = Math.min(100, Math.max(1, cell.rowSpan || 1));
        var cs = Math.min(30, Math.max(1, cell.colSpan || 1));
        if (r > 600 || c > 80) throw new Error();
        // Keep grid offsets even when a site hides whole rows or individual cells.
        var rec = { element: cell, text: visible(cell) ? cellText(cell) : '', rowSpan: rs, colSpan: cs };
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

  function noWeeks() { return {weeks:[],weekText:''}; }

  // Carry a short, numeric-only week expression to Android independently of
  // the expanded array. Never pass the whole cell, HTML or other page text.
  function weekExpression(value, labelled) {
    if (Array.isArray(value)) {
      if (!value.length || value.length > 30) return '';
      let parts = '';
      for (let i = 0; i < value.length; i++) {
        const n = value[i];
        if (typeof n !== 'number' && typeof n !== 'string') return '';
        const segment = weekExpression(n,true);
        if (!segment || parts.length + segment.length > 511) return '';
        parts += (i ? ',' : '') + segment;
      }
      return parts;
    }
    if (typeof value !== 'string' && typeof value !== 'number') return '';
    let text = flatten(value);
    if (!text || text.length > 512) return '';
    text = text.replace(ICONS,'').replace(/[\ue000-\uf8ff]/g,'').replace(/週/g,'周')
      .replace(/[（【〔［\[{｛]/g,'(').replace(/[）】〕］\]}｝]/g,')')
      .replace(/[，、;；/／|｜·•﹐﹑]/g,',').replace(/^[,:：]+|[,。]+$/g,'');
    text = text.replace(leadingClock,'').replace(trailingClock,'');
    // End at an explicit next field, not at an arbitrary unknown token.
    text = text.replace(/(?:上课时间|校区|课程性质|课程类型|课程学时组成|考核方式|教学班|上课地点|任课教师)[:：][^周]*$/,'')
      .replace(/\((?:讲课|实践|上机|实验|理论)\)$/,'').replace(/,+$/,'');

    const label = /^\(?(?:节(?:次)?,)?(?:上课|授课|教学)?(?:周次范围|周次|周数|周安排|起止周|教学周|周(?=[:：]))\)?[:：]?/;
    if (label.test(text)) { labelled = true; text = text.replace(label,''); }
    if (!labelled && !/周/.test(text)) return '';
    if (text[0] === '(' && text[text.length-1] === ')') text = text.slice(1,-1);
    text = text.replace(/([周)])(?=第?\d)/g,'$1,');
    return /^[第周单双\d,~至到()\-]+$/.test(text) && /\d/.test(text) ? text : '';
  }

  // Reject the full field if any range is invalid, including empty parity ranges.
  function weekField(value, labelled = true) {
    const total = typeof value === 'string' && flatten(value).match(/^(.+)[（(]共(\d{1,2})[周週][）)]$/);
    const weekText = weekExpression(total ? total[1] : value,labelled);
    if (!weekText) return noWeeks();
    const weeks = [];
    for (const part of weekText.split(',')) {
      const m = /^第?(\d{1,2})(?:周?[-~至到]第?(\d{1,2}))?周?(?:\(([单双])周?\)周?|([单双])周?)?$/.exec(part);
      if (!m) return {weeks:[],weekText};
      const before = weeks.length;
      const parity = m[3] || m[4];
      pushRange(weeks,Number(m[1]),Number(m[2] || m[1]),parity === '单' ? 'odd' : parity === '双' ? 'even' : null);
      if (before === weeks.length) return {weeks:[],weekText};
    }
    const ordered = finishWeeks(weeks);
    if (total && ordered.length !== Number(total[2])) return noWeeks();
    return {weekText,weeks:ordered};
  }

  function byColumns(grid) {
    for (let r = 0; r < Math.min(6,grid.length); r++) {
      const labels = grid[r].map(c => c && !c.covered ? flatten(c.text) : '');
      const col = pattern => labels.findIndex(x => x && pattern.test(x));
      const name = col(/^(?:课程名称|课名|课程)$/);
      const day = col(/^(?:上课)?(?:星期几?|周几)$/);
      const time = col(/^(?:上课)?(?:节次|节数|节段|时间)$/);
      const weeks = col(/^(?:上课)?(?:周次|周数|教学周)$/);
      const who = col(/^(?:任课教师|授课教师|教师|老师|教师姓名)$/);
      const room = col(/^(?:上课教室|上课地点|地点|教室|教室名称)$/);
      if (name < 0 || time < 0 || (weeks < 0 && who < 0 && room < 0)) continue;
      const out = [];
      for (let i=r+1; i<grid.length; i++) {
        const field = n => n < 0 ? '' : clean(cellAt(grid,i,n));
        const slot = flatten(field(time));
        const when = slot.match(/(?:星期|周|礼拜)([一二三四五六日天1-7])/g);
        const combined = day < 0 && when && when.length === 1;
        const weekday = combined ? detectWeekday(when[0])+1 :
          /^[1-7]$/.test(field(day)) ? Number(field(day)) : detectWeekday(field(day))+1;
        const explicit = slot.match(/第?\d{1,2}(?:[-~至到,，、]\d{1,2})*节/);
        const period = explicit ? parsePeriods(explicit[0]) :
          !combined && !/[周:：]/.test(slot) ? parsePeriods(slot) : null;
        if (!weekday || !field(name)) continue;
        out.push({name:field(name), teacher:field(who), location:field(room), weekday,
          start:period ? period.start : 0, end:period ? period.end : 0,
          ...(weeks >= 0 ? weekField(field(weeks)) : explicit ? weeksInSlot(slot,explicit) : noWeeks())});
      }
      if (out.length) return out;
    }
    return null;
  }

  // Some mobile sites use cards or split the column headings into a separate table.
  function strategyCards(skipTable) {
    const cards = courseBlocks + ',.kb-list > li';
    const nodes = visibleElements(document, cards + ',#kbgrid_table_0 td[id]', 600);
    const out = [];
    for (const node of nodes) {
      if ((skipTable && skipTable.contains(node)) || node.querySelector(cards)) continue;
      const lines = toLines(node.innerText);
      const text = flatten(node.innerText);
      const td = node.closest('td[id]');
      const coord = td && /^([1-7])[-_](\d{1,2})$/.exec(td.id);
      if (node === td && (!coord || !node.querySelector('.title,.kcmc,.course-name'))) continue;
      const day = /(?:星期|礼拜)([一二三四五六日天1-7])|周([一二三四五六日天])/.exec(text);
      const weekday = day ? weekdayIndex(day[1] || day[2])+1 : coord ? Number(coord[1]) : 0;
      if (!weekday) continue;
      const iconCourse = readIconCourse(node);
      if (iconCourse) {
        iconCourse.weekday = weekday;
        if (coord && (Number(coord[1]) !== weekday || Number(coord[2]) !== iconCourse.start)) iconCourse.review = true;
        out.push(iconCourse);
        continue;
      }
      const read = selector => {
        const n = node.querySelector(selector);
        return n && visible(n) ? clean(n.innerText) : '';
      };
      const title = read('.title,.course-name,.kcmc,h2,h3,h4,strong') ||
        node.getAttribute('data-course-name') || lines.find(t => !/^(?:星期|周[一二三四五六日天]|第?\d+[-~至]\d+|节次|时间|任课教师|周次|周数|教师|教室|地点)/.test(t));
      const name = clean((title || '').replace(ICONS,'').replace(/^课程(?:名称)?[：:]/,'').split(/[（(]第?\d+[-~至]\d+节/)[0]);
      if (!name || name.length > 80) continue;
      const periodText = text.match(/(?:第)?\d{1,2}(?:[-~至]\d{1,2})?节/);
      const period = periodText && parsePeriods(periodText[0]);
      const week = text.match(/(?:周数|周次)[：:]?(.+?)(?=校区|上课地点|地点|教室|任课教师|教师|教学班|$)/);
      const hint = flatten(read('.time,[title*="节/周"],[title*="周次"],[title*="周数"]')).replace(/^.*?节[）)]?/,'');
      const teacher = read('[title="教师"],[title="任课教师"],.teacher,.jsxm') ||
        ((text.match(/(?:教师|老师)[：:]([^：:]{1,30}?)(?=教室|上课地点|地点|周次|教学班|$)/)||[])[1] || '');
      const location = read('[title="上课地点"],[title="教室"],[title="地点"],.location,.cdmc') ||
        ((text.match(/(?:上课地点|教室|地点)[：:]([^：:]{1,60}?)(?=任课教师|教师|周次|教学班|$)/)||[])[1] || '');
      const start = period ? period.start : coord ? Number(coord[2]) : 0;
      const end = period ? period.end : start && td ? start+Math.max(1,td.rowSpan)-1 : 0;
      out.push({name,weekday,start,end,teacher:teacher.replace(/^(?:任课)?教师[:：]/,''),
        location:location.replace(/^(?:上课地点|教室|地点)[:：]/,''),
        ...(week ? weekField(week[1]) : hint ? weekField(hint,false) : {weeks:parseWeeks(text)}),
        review:!period || !!(coord && (Number(coord[1]) !== weekday || Number(coord[2]) !== start))});
    }
    return out.length ? {courses:dedupe(out),source:'dom_cards'} : null;
  }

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

    // Unknown periods stay empty. The preview blocks saving until confirmed.
    var out = [];
    for (var r3 = headerRow + 1; r3 < grid.length; r3++) {
      var fallback = periodOfRow[r3];
      var grow = grid[r3] || [];
      function place(course, column, span) {
        for (var offset = 0; offset < span; offset++) {
          var target = weekdayCols[column + offset];
          if (target !== undefined) out.push(Object.assign({}, course, {weekday:target + 1, review:!!course.review || span > 1}));
        }
      }
      for (var c3 = 0; c3 < grow.length; c3++) {
        var wk = weekdayCols[c3];
        if (wk === undefined) continue;
        var cdata = grow[c3];
        if (!cdata || cdata.covered || !cdata.text) continue;
        if (clean(cdata.text).length < 2) continue;

        const cards = visibleElements(cdata.element,courseBlocks,300);
        const entries = cards.length ? cards : [cdata.element];
        let found = false;
        for (const entry of entries) {
          const course = readIconCourse(entry);
          if (!course) continue;
          if (fallback && course.start !== fallback.start) course.review = true;
          place(course,c3,cdata.colSpan);
          found = true;
        }
        if (found) continue;

        var blocks = null;
        try { blocks = parseDetailCell(toLines(cdata.text)); } catch (e) { blocks = null; }

        if (blocks && blocks.length) {
          for (var b = 0; b < blocks.length; b++) {
            var bb = blocks[b];
            place(bb, c3, cdata.colSpan);
          }
          continue;
        }

        var g = null;
        try { g = parseGeneric(cdata.text); } catch (e) { g = null; }
        if (!g) continue;
        g.weekday = wk + 1;
        if (fallback && !g.start) {
          // 从行标签推节次；跨行时用最后一行的结束节次
          var endP = fallback.end;
          if (cdata.rowSpan > 1) {
            var lastRow = Math.min(r3 + cdata.rowSpan - 1, grid.length - 1);
            var lp = periodOfRow[lastRow];
            if (!lp) { out.push(g); continue; }
            endP = lp.end;
          }
          g.start = fallback.start;
          g.end = Math.max(fallback.start, endP);
        }
        place(g, c3, cdata.colSpan);
      }
    }
    return out.length ? out : null;
  }

  /* ==================== 9. 策略编排 ==================== */

  function dedupe(courses) {
    var seen = Object.create(null), out = [];
    for (var i = 0; i < courses.length; i++) {
      var c = courses[i];
      if (!c || !c.name || !(c.weekday >= 1 && c.weekday <= 7)) continue;
      const weeks = c.weeks || [];
      const weekText = c.weekText || weeks.join(',');
      var key = [c.name, c.teacher || '', c.location || '', c.weekday, c.start, c.end,
                 weeks.length ? weeks.join(',') : weekText].join('|');
      if (seen[key]) continue;
      seen[key] = 1;
      out.push({
        name: c.name,
        teacher: c.teacher || '',
        location: c.location || '',
        review: !!c.review || !weeks.length,
        weekOnly: !c.review && !weeks.length,
        weekday: c.weekday,
        start: c.start,
        end: Math.max(c.start, c.end || c.start),
        weeks, weekText
      });
    }
    out.sort(function (a, b) {
      return a.weekday - b.weekday || a.start - b.start || a.name.localeCompare(b.name);
    });
    return out;
  }

  function strategyTables() {
    var tables = document.getElementsByTagName('table');
    if (!tables.length) return null;

    var scored = [];
    for (var i = 0; i < tables.length; i++) {
      if (!visible(tables[i])) continue;
      var sc = scoreTable(tables[i]);
      if (sc >= 18) scored.push({ idx: i, score: sc, tbl: tables[i] });
    }
    scored.sort(function (a, b) { return b.score - a.score; });

    for (var k = 0; k < scored.length && k < 6; k++) {
      var grid;
      try { grid = buildGrid(scored[k].tbl); } catch (e) { continue; }

      var got = null;
      try { got = byColumns(grid) || byListMode(grid); } catch (e) { got = null; }
      if (got && got.length) {
        return { courses: dedupe(got), source: 'dom_list', picked: scored[k].idx };
      }

      try { got = byWeekGrid(grid); } catch (e) { got = null; }
      if (got && got.length) {
        return { courses: dedupe(got), source: 'dom_grid', picked: scored[k].idx };
      }
    }
    return null;
  }

  function yearCode(text) {
    const y = /^(\d{4})(?:-(\d{4}))?$/.exec(flatten(text));
    return y && (!y[2] || Number(y[2]) === Number(y[1])+1) ? y[1] : '';
  }

  function semesterCode(value) {
    return {'1':'3','2':'12','3':'3','12':'12','16':'16'}[flatten(value)] || '';
  }

  function sameTerm(a,b) {
    return a && b && a.xnm === b.xnm && a.xqm === b.xqm;
  }

  function termLabel(term) {
    if (!term) return '';
    return term.xnm + '-' + (Number(term.xnm)+1) + ' 第' + ({'3':1,'12':2,'16':3}[term.xqm]) + '学期';
  }

  // Compare the queried term with the term actually rendered over the grid.
  // A changed selection can leave the last query's rows on screen.
  function currentTerm() {
    const headings = visibleElements(document,'caption,h1,h2,h3,.kb-title,th[colspan],td[colspan]',80);
    let displayed = null;
    for (const heading of headings) {
      const match = flatten(heading.innerText).match(/(\d{4}-\d{4})学年第([一二三123])学期/);
      if (!match || !yearCode(match[1])) continue;
      const term = {xnm:yearCode(match[1]), xqm:{'一':'3','1':'3','二':'12','2':'12','三':'16','3':'16'}[match[2]]};
      if (displayed && !sameTerm(displayed,term)) return {changed:true};
      displayed = term;
    }
    const year = document.querySelector('select#xnm,select[name="xnm"]');
    const semester = document.querySelector('select#xqm,select[name="xqm"]');
    if (!year && !semester) return {request:displayed,displayed};
    if (!year || !semester || year.selectedIndex < 0 || semester.selectedIndex < 0) return {displayed};
    const xnm = yearCode(year.value);
    const option = semester.options[semester.selectedIndex];
    const value = flatten(semester.value);
    let xqm = semesterCode(value);
    if (value === '3' && option && /^(?:第)?[三3](?:学期)?$/.test(flatten(option.text))) xqm = '16';
    if (!xnm || !xqm) return {displayed};
    const request = {xnm,xqm};
    return {request,displayed,changed:displayed && !sameTerm(request,displayed)};
  }

  function timedWeekField(value,period,labelled) {
    if (typeof value !== 'string') return weekField(value,labelled);
    if (value.length > 2048) return noWeeks();
    // Treat formatting as text, never insert API content into the document.
    const text = flatten(value.replace(/<\/?(?:span|font|br|b|i|em|strong|wbr)\b[^>]*>/gi,'')
        .replace(/&(?:nbsp|#160|#xa0);/gi,' '));
    const slot = /[（(]第?\d{1,2}(?:[-~至到,，、]\d{1,2})*节[)）]/.exec(text);
    if (!slot) return weekField(text,labelled);
    const p = parsePeriods(slot[0].slice(1,-1));
    return p && period && p.start === period.start && p.end === period.end ? weeksInSlot(text,slot,labelled) : noWeeks();
  }

  function normalizeKbList(items) {
    var out = [];
    for (var i = 0; i < items.length; i++) {
      var it = items[i] || {};
      var name = clean(String(it.kcmc || '').replace(/<[^>]+>/g, ' '));
      if (!name) continue;
      var wd = parseInt(it.xqj, 10);
      var pc = parsePeriods(it.jcs || it.jc);
      if (!(wd >= 1 && wd <= 7) || !pc) continue;
      let schedule = noWeeks();
      for (const field of [it.zcd, it.zcmc, it.qzcd, it.weeks, it.zc]) {
        const candidate = timedWeekField(field,pc,true);
        if (candidate.weeks.length) { schedule = candidate; break; }
        if (!schedule.weekText) schedule = candidate;
      }

      out.push({
        name: name,
        teacher: clean(String(it.xm || '').replace(/<[^>]+>/g, ' ')),
        location: clean(String(it.cdmc || '').replace(/<[^>]+>/g, ' ')),
        campus: clean(String(it.xqmc || '')),
        weekday: wd,
        start: pc.start,
        end: pc.end,
        ...schedule
      });
    }
    return out;
  }

  async function strategyApi(term) {
    var ctrl = new AbortController();
    var timer = setTimeout(function () { ctrl.abort(); }, 6000);
    try {
      var response = await fetch(page.origin + '/jwglxt/kbcx/xskbcx_cxXsgrkb.html?gnmkdm=N2151&layout=default', {
        method: 'POST', mode: 'same-origin', credentials: 'same-origin', redirect: 'error',
        signal: ctrl.signal, cache: 'no-store',
        headers: {'Content-Type':'application/x-www-form-urlencoded; charset=UTF-8','X-Requested-With':'XMLHttpRequest'},
        body: 'xnm=' + term.xnm + '&xqm=' + term.xqm + '&kzlx=ck'
      });
      if (response.status === 401 || response.status === 403) return {expired:true};
      if (!response.ok || response.redirected) return null;
      var text = await response.text();
      if (text.length > 3000000) return null;
      if (/type=["']password|登录已失效|会话已过期/i.test(text)) return {expired:true};
      var list = JSON.parse(text).kbList;
      if (!Array.isArray(list)) return null;
      if (!list.length) return {empty:true};
      if (list.length > 300) return {limit:true};
      for (const item of list) {
        if (!item) return null;
        if ((item.xnm && yearCode(item.xnm) !== term.xnm) ||
            (item.xqm && semesterCode(item.xqm) !== term.xqm)) return {changed:true};
      }
      var courses = normalizeKbList(list);
      if (courses.length !== list.length) return null;
      return {courses:dedupe(courses), source:'zhengfang_api', term:termLabel(term)};
    } finally { clearTimeout(timer); }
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
      text = document.body ? document.body.innerText : '';
    } catch (e) {
      text = '';
    }
    if (!text || text.length < 8) return null;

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
      if (!/周数|周次/.test(t)) continue;

      var c = null;
      try { c = parseLabeled(t); } catch (e) { c = null; }
      if (!c) continue;

      c.weekday = day;
      if (!c.start || c.start < 1) {
        c.start = per ? per.start : 0;
        c.end = per ? per.end : c.start;
      }
      out.push(c);
    }

    if (!out.length) return null;
    return { courses: dedupe(out), source: 'page_text' };
  }

  /* ==================== 12. 入口 ==================== */

  function isPersonalPage(url, doc) {
    if (url.origin !== 'https://jwglxt.buct.edu.cn') return false;
    if (/^\/jwglxt\/kbcx\/xskbcx_cx(?:XskbcxIndex|Xsgrkb)\.html$/i.test(url.pathname)) return true;
    // A portal can load the personal course view into the same document without changing its path.
    return /^\/jwglxt\//.test(url.pathname) && !!doc.querySelector('#kbgrid_table_0,#xskbcx')
      && !!doc.querySelector('select#xnm') && !!doc.querySelector('select#xqm')
      && /个人课表|我的课表/.test(doc.body.innerText);
  }

  function loginVisible(doc) {
    // Inspect only control types and names. Never read form values.
    const inputs = doc.getElementsByTagName('input');
    for (let i = 0; i < inputs.length; i++) {
      const input = inputs[i];
      if (input.type !== 'password' && input.autocomplete !== 'one-time-code' && !/captcha/i.test(input.name)) continue;
      try { if (visible(input)) return true; } catch (error) { return true; }
    }
    const text = doc.body.innerText;
    return typeof text === 'string' && /会话已过期|请重新登录|登录已失效|登录失败|验证码错误/.test(text.slice(0,2000));
  }

  // Query only visible documents accessible under the browser's same-origin policy.
  // Never follow frame URLs, inspect login fields, or mix courses from different tabs.
  function documents(stats) {
    const found = [];
    function visit(doc, url, path) {
      if (!doc.body || path.length > 5 || found.length >= 18) return;
      if (doc.readyState === 'loading') { stats.loading++; return; }
      if (loginVisible(doc)) { stats.login++; return; }
      const tables = visibleElements(doc,'table',300);
      stats.tables += tables.length;
      for (const image of visibleElements(doc,'canvas,img',300)) {
        try {
          const rect = image.getBoundingClientRect();
          if (rect.width > 150 && rect.height > 100) stats.images++;
        } catch (error) { continue; }
      }
      const marked = visibleElements(doc,'#kbgrid_table_0,.timetable_con,.kbcontent,.course-card,.kb-list',1);
      const score = (isPersonalPage(url,doc) ? 100 : 0) + (marked.length ? 30 : 0)
        + (tables.length ? 12 : 0) + (/(?:个人|我的|学生)课表/.test(doc.body.innerText) ? 18 : 0) + path.length;
      found.push({doc,url,path,score,href:url.href});
      for (const frame of visibleElements(doc,'iframe,frame',32)) {
        try {
          const rect = frame.getBoundingClientRect();
          if (rect.width < 50 || rect.height < 30) continue;
          stats.frames++;
          const child = frame.contentDocument;
          if (!child) { stats.blocked++; continue; }
          const here = child.location;
          const inherited = here.href === 'about:srcdoc' || here.href === 'about:blank';
          if (!inherited && here.origin !== window.location.origin) { stats.blocked++; continue; }
          visit(child,here,path.concat([{frame,child}]));
        } catch (e) { stats.blocked++; }
      }
    }
    visit(window.document,entry,[]);
    return found.sort((a,b) => b.score - a.score);
  }

  function stillHere(target) {
    try {
      return target.url.href === target.href && target.path.every(({frame,child}) =>
        visible(frame) && frame.contentDocument === child);
    } catch (e) { return false; }
  }

  function visibleCourses() {
    let table, cards;
    try { table = strategyTables(); } catch (ignored) {}
    try {
      cards = strategyCards();
      if (table && cards && missingWeeks(table)) {
        // A mobile summary can duplicate the grid without being part of it.
        // Match only separate cards, never a second course inside the same cell.
        const separate = strategyCards(document.getElementsByTagName('table')[table.picked]);
        if (separate) {
          table = fillMissingWeeks(table,separate);
          if (separate.courses.every(card => table.courses.some(row =>
              sameMeeting(card,row) && row.weekText === card.weekText))) return table;
        }
      }
    } catch (ignored) {}
    if (cards && (!table || cards.courses.length > table.courses.length)) return cards;
    if (table && table.courses.length) return table;
    try { return strategyPageText(); } catch (ignored) { return null; }
  }

  function missingWeeks(result) {
    for (const course of result.courses) {
      if (!course.weeks.length) return true;
    }
    return false;
  }

  function sameMeeting(a,b) {
    if (a.weekday !== b.weekday || a.start !== b.start || a.end !== b.end ||
        flatten(a.name).replace(ICONS,'') !== flatten(b.name).replace(ICONS,'')) return false;
    // Disambiguate different groups of the same course when both sources provide the field.
    for (const field of ['teacher','location']) {
      if (a[field] && b[field] && flatten(a[field]) !== flatten(b[field])) return false;
    }
    return true;
  }

  function uniqueMeeting(rows, target) {
    let found = null;
    for (const row of rows) {
      if (!sameMeeting(row,target)) continue;
      if (found) return null;
      found = row;
    }
    return found;
  }

  function fillMissingWeeks(primary,other,verifiedTerm = false) {
    let known = 0, matched = 0;
    const courses = [];
    for (const original of primary.courses) {
      const item = {...original};
      courses.push(item);
      if (item.weeks.length) { known++; continue; }
      const match = uniqueMeeting(other.courses,item);
      if (!item.weekOnly || !match || !match.weekText || (match.review && !match.weekOnly)
          || uniqueMeeting(primary.courses,match) !== original) continue;
      // Without a numeric array the native parser can still use the text.
      // Never displace one unexpanded expression with a second, uncertain one.
      if (!match.weeks.length && item.weekText) continue;
      item.weeks = match.weeks;
      item.weekText = match.weekText;
      item.weekOnly = !match.weeks.length;
      item.review = item.weekOnly;
      matched++;
    }
    if (primary.source === 'zhengfang_api' && !known && !missingWeeks(other)
        && other.courses.length >= courses.length) {
      // No usable API schedule, or all its slots are accounted for and the
      // verified visible grid contains additional classes in the same term.
      if (!matched || (verifiedTerm && matched === courses.length && other.courses.length > courses.length))
        return other;
    }
    return {...primary, courses};
  }

  let stats;
  (async function main() {
    if (window !== window.top) return;
    let asked = false;
    const fail = reason => deliver({ok:false,reason,stats});
    // Retry DOM discovery briefly for asynchronous tabs. There is at most one same-origin API call.
    for (const delay of [0,250,450,650,850]) {
      if (delay) await new Promise(resolve => setTimeout(resolve,delay));
      stats = {tables:0,frames:0,blocked:0,images:0,login:0,loading:0};
      const targets = documents(stats);
      if (!targets.length && stats.login) return fail('login');
      for (const target of targets) {
        if (!stillHere(target)) continue;
        document = target.doc;
        page = target.url;
        let result, empty = false;
        const term = currentTerm();
        if (term.changed) return fail('term_changed');
        if (!screenOnly && !asked && isPersonalPage(page,document) && term.request) {
          asked = true;
          try { result = await strategyApi(term.request); } catch (ignored) {}
          if (!stillHere(target)) return fail('page_changed');
          if (loginVisible(document) || (result && result.expired)) return fail('login');
          const after = currentTerm();
          if (after.changed || !sameTerm(term.request,after.request) || (result && result.changed))
            return fail('term_changed');
          if (result && result.limit) return fail('limit');
          if (result && result.empty) {
            if (!sameTerm(term.request,after.displayed)) return fail('empty');
            empty = true;
            result = null;
          }
        }
        if (!result || missingWeeks(result)) {
          const api = result;
          // The grid can paint titles/rooms first, then fill in all the week
          // fields. Stay on this document, do not query the endpoint again.
          for (const wait of [0,250,450,650,850]) {
            if (wait) {
              await new Promise(resolve => setTimeout(resolve,wait));
              if (!stillHere(target)) return fail('page_changed');
              if (loginVisible(document) || (document !== window.document && loginVisible(window.document))) return fail('login');
              const now = currentTerm();
              if (now.changed || (term.request && !sameTerm(term.request,now.request)) ||
                  (term.displayed && !sameTerm(term.displayed,now.displayed))) return fail('term_changed');
            }
            const dom = visibleCourses();
            result = dom && api ? fillMissingWeeks(api,dom,sameTerm(term.request,term.displayed)) : dom || api;
            if (!result || !missingWeeks(result)) break;
          }
        }
        if (!result || !result.courses.length) {
          if (empty) return fail('empty');
          continue;
        }
        if (result.courses.length > 300) return fail('limit');
        if (!stillHere(target)) return fail('page_changed');
        deliver({ok:true, source:result.source, term:result.term || termLabel(term.displayed || term.request), courses:result.courses});
        return;
      }
    }
    fail(stats.blocked ? 'frame_blocked' : stats.images ? 'image' :
        stats.loading ? 'loading' : stats.login ? 'login' : 'no_courses');
  })().catch(function () { deliver({ok:false, reason:'parse', stats}); });
})
