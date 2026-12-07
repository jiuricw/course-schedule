/* 课程表前端逻辑 —— 无框架，纯原生 JS */
'use strict';

const PALETTE = [
  '#4f46e5', '#0891b2', '#059669', '#d97706', '#dc2626',
  '#7c3aed', '#c026d3', '#0284c7', '#65a30d', '#ea580c',
  '#0d9488', '#e11d48', '#2563eb', '#9333ea', '#b45309',
];

const DAY_NAMES = ['周一', '周二', '周三', '周四', '周五', '周六', '周日'];

const state = {
  settings: {},
  courses: [],
  week: 1,
  sid: null,
  captchaShown: false,
  staticMode: false,
  publicMode: false,
  courseMap: new Map(),
};

// 公开模式下预填的教务系统地址（同校同学不用自己找）
const DEFAULT_BASE = 'https://jwglxt.buct.edu.cn/jwglxt';

/* ------------------------------------------------------------------ */
/* 工具                                                                */
/* ------------------------------------------------------------------ */
const $ = (id) => document.getElementById(id);

/* ---------------------------------------------------------------- */
/* 访问口令：只有把服务暴露到公网（内网穿透/云服务器）时才需要配     */
/* 用法 http://<地址>/?token=你的口令，之后会记在本机               */
/* ---------------------------------------------------------------- */
const TOKEN = (() => {
  try {
    const fromUrl = new URLSearchParams(location.search).get('token');
    if (fromUrl) {
      localStorage.setItem('ct_token', fromUrl);
      return fromUrl;
    }
    return localStorage.getItem('ct_token') || '';
  } catch (_) {
    return '';
  }
})();

function apiUrl(path) {
  if (!TOKEN) return path;
  return path + (path.includes('?') ? '&' : '?') + 'token=' + encodeURIComponent(TOKEN);
}

/* ---------------------------------------------------------------- */
/* 原生外壳（安卓 App）桥接                                          */
/*                                                                   */
/* App 里有一个内置浏览器：学生自己登录学校的教务系统，原生侧用      */
/* assets/extract.js 从当前页面提取课表，再通过这个桥交回网页。      */
/* 好处：不限学校、不限教务系统厂商（正方/强智/金智/CAS 都行），     */
/* 而且学号密码永远不离开手机。                                      */
/* ---------------------------------------------------------------- */
const NATIVE = (typeof window.CourseTableNative !== 'undefined') ? window.CourseTableNative : null;

function nativeAvailable() {
  if (!NATIVE) return false;
  try {
    return NATIVE.available() === true;
  } catch (_) {
    return true;   // 有对象就认为能用，别因个别机型调用异常就藏掉入口
  }
}

function openNativeLogin() {
  if (!NATIVE) return;
  try {
    closeModal('importModal');
    NATIVE.openLogin();
  } catch (e) {
    console.error(e);
  }
}

/** 把内置浏览器提取到的课表收下来 */
function consumeNativeTimetable() {
  if (!NATIVE) return false;

  let raw = '';
  try {
    raw = NATIVE.getExtracted() || '';
  } catch (_) {
    return false;
  }
  if (!raw) return false;

  try {
    const parsed = JSON.parse(raw);
    const courses = (parsed.courses || [])
      .filter((c) => c && c.name && c.weekday >= 1 && c.start >= 1)
      .map((c) => ({
        name: c.name,
        teacher: c.teacher || '',
        location: c.location || '',
        campus: c.campus || '',
        weekday: Number(c.weekday),
        start: Number(c.start),
        end: Number(c.end || c.start),
        // 周次统一成数字数组；空的表示「每周」
        weeks: Array.isArray(c.weeks)
          ? c.weeks.map(Number).filter((n) => n >= 1 && n <= 30).sort((a, b) => a - b)
          : [],
      }));
    if (!courses.length) return false;

    state.courses = courses;
    state.settings = state.settings || {};
    writeCache();

    const cur = computeCurrentWeek();
    state.week = cur && cur > 0 ? cur : 1;
    render();
    updateSyncChip(true, Date.now());

    if (!state.settings.termStart) {
      showSettingsStatus('请设置开学第一周的周一，否则周次会算错', 'error');
      openModal('settingsModal');
    }

    try { NATIVE.clearExtracted(); } catch (_) { /* 忽略 */ }
    return true;
  } catch (e) {
    console.error('消费原生课表失败', e);
    return false;
  }
}

// 从内置浏览器返回时，原生侧会调用这个
window.__onNativeReturn = function () {
  consumeNativeTimetable();
};

/* ---------------------------------------------------------------- */
/* 本机缓存：让手机同步一次之后，没网也能打开                        */
/* ---------------------------------------------------------------- */
const CACHE_KEY = 'course-table-data-v1';

function readCache() {
  try {
    const raw = localStorage.getItem(CACHE_KEY);
    return raw ? JSON.parse(raw) : null;
  } catch (_) {
    return null;
  }
}

function writeCache() {
  try {
    localStorage.setItem(CACHE_KEY, JSON.stringify({
      settings: state.settings,
      courses: state.courses,
      savedAt: Date.now(),
    }));
  } catch (_) { /* 无痕模式会失败，忽略即可 */ }
}

function updateSyncChip(online, savedAt) {
  const el = $('syncChip');
  if (!state.courses.length) {
    el.hidden = true;
    return;
  }
  el.hidden = false;
  if (online) {
    el.className = 'sync-chip';
    el.textContent = '已同步';
    el.title = '数据来自本地服务，并已缓存到这台设备';
  } else {
    el.className = 'sync-chip offline';
    const d = savedAt ? new Date(savedAt) : null;
    el.textContent = d ? `离线 · ${fmtDate(d)} 缓存` : '离线';
    el.title = '连不上服务，正在使用本机缓存';
  }
}

function escapeHtml(s) {
  return String(s == null ? '' : s)
    .replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;')
    .replace(/"/g, '&quot;').replace(/'/g, '&#39;');
}

/* ------------------------------------------------------------------ */
/* 课程备注（只存本机）                                                */
/* ------------------------------------------------------------------ */
const NOTES_KEY = 'course-notes-v1';
let detailCourse = null;

/** 同一门课的多次课可能会换教室，用「课名+老师+周几+起始节」作为键 */
function courseKey(c) {
  return [c.name, c.teacher || '', c.weekday, c.start].join('|');
}

function readNotes() {
  try {
    return JSON.parse(localStorage.getItem(NOTES_KEY) || '{}') || {};
  } catch (_) {
    return {};
  }
}

function writeNotes(obj) {
  try {
    localStorage.setItem(NOTES_KEY, JSON.stringify(obj));
  } catch (_) { /* 无痕模式忽略 */ }
}

function noteOf(course) {
  return readNotes()[courseKey(course)] || '';
}

function hashColor(name) {
  let h = 0;
  for (let i = 0; i < name.length; i++) {
    h = (h * 31 + name.charCodeAt(i)) >>> 0;
  }
  return PALETTE[h % PALETTE.length];
}

function weeksToString(weeks) {
  if (!weeks || !weeks.length) return '每周';
  const out = [];
  let i = 0;
  while (i < weeks.length) {
    let j = i;
    while (j + 1 < weeks.length && weeks[j + 1] === weeks[j] + 1) j++;
    out.push(i === j ? String(weeks[i]) : `${weeks[i]}-${weeks[j]}`);
    i = j + 1;
  }
  return out.join(', ') + ' 周';
}

function startOfDay(d) {
  const x = new Date(d);
  x.setHours(0, 0, 0, 0);
  return x;
}

function parseDate(s) {
  if (!s) return null;
  const m = /^(\d{4})-(\d{2})-(\d{2})$/.exec(s);
  if (!m) return null;
  const d = new Date(Number(m[1]), Number(m[2]) - 1, Number(m[3]));
  return isNaN(d) ? null : d;
}

function fmtDate(d) {
  return `${d.getMonth() + 1}/${d.getDate()}`;
}

/** 当前第几周（按开学第一周周一计算） */
function computeCurrentWeek() {
  const start = parseDate(state.settings.termStart);
  if (!start) return null;
  const today = startOfDay(new Date());
  const days = Math.floor((today - start) / 86400000);
  if (days < 0) return 1;
  return Math.floor(days / 7) + 1;
}

/** 第 N 周周一的日期 */
function weekMonday(n) {
  const start = parseDate(state.settings.termStart);
  if (!start) return null;
  const d = new Date(start);
  d.setDate(d.getDate() + (n - 1) * 7);
  return d;
}

/* ------------------------------------------------------------------ */
/* 渲染                                                                */
/* ------------------------------------------------------------------ */
function render() {
  const grid = $('grid');
  const empty = $('empty');
  const periods = Math.max(6, Math.min(16, Number(state.settings.periodsPerDay) || 12));

  const hasCourses = state.courses.length > 0;
  empty.hidden = hasCourses;
  grid.style.display = hasCourses ? '' : 'none';
  $('dateChip').textContent = '';

  if (!hasCourses) {
    $('weekLabel').textContent = '第 ' + state.week + ' 周';
    return;
  }

  grid.style.setProperty('--periods', periods);

  const monday = weekMonday(state.week);
  const today = startOfDay(new Date());

  const frag = document.createDocumentFragment();

  // 表头
  const corner = document.createElement('div');
  corner.className = 'corner';
  frag.appendChild(corner);

  for (let d = 0; d < 7; d++) {
    const head = document.createElement('div');
    head.className = 'day-head';
    head.style.gridRow = '1';
    head.style.gridColumn = String(d + 2);

    let isToday = false;
    if (monday) {
      const dt = new Date(monday);
      dt.setDate(dt.getDate() + d);
      isToday = dt.getTime() === today.getTime();
    }
    if (isToday) head.classList.add('today');

    head.innerHTML =
      `<div>${DAY_NAMES[d]}</div>` +
      (monday ? `<div class="d-date">${fmtDate(new Date(monday.getTime() + d * 86400000))}</div>` : '');
    frag.appendChild(head);
  }

  // 时间列 + 背景格
  for (let p = 1; p <= periods; p++) {
    const tc = document.createElement('div');
    tc.className = 'time-cell';
    tc.style.gridRow = String(p + 1);
    tc.style.gridColumn = '1';
    const time = Array.isArray(state.settings.periodTimes) ? state.settings.periodTimes[p - 1] : null;
    const timeLabel = time && (time.start || time.end)
      ? `<span>${escapeHtml(time.start || '')}${time.end ? `–${escapeHtml(time.end)}` : ''}</span>` : '';
    tc.innerHTML = `<b>${p}</b>${timeLabel}`;
    frag.appendChild(tc);

    for (let d = 1; d <= 7; d++) {
      const bg = document.createElement('div');
      bg.className = 'cell-bg' + (p % 2 === 0 ? ' alt' : '');
      bg.style.gridRow = String(p + 1);
      bg.style.gridColumn = String(d + 1);
      frag.appendChild(bg);
    }
  }

  // 课程
  state.courseMap.clear();
  const visible = state.courses.filter(
    (c) => !c.weeks || c.weeks.length === 0 || c.weeks.includes(state.week)
  );

  // 冲突检测：同一天、节次区间有交叠
  const byDay = new Map();
  for (const c of visible) {
    if (!byDay.has(c.weekday)) byDay.set(c.weekday, []);
    byDay.get(c.weekday).push(c);
  }
  const conflictSet = new Set();
  for (const list of byDay.values()) {
    for (let i = 0; i < list.length; i++) {
      for (let j = i + 1; j < list.length; j++) {
        const a = list[i], b = list[j];
        if (a.start <= b.end && b.start <= a.end) {
          conflictSet.add(a);
          conflictSet.add(b);
        }
      }
    }
  }

  visible.forEach((course, idx) => {
    const el = document.createElement('div');
    el.className = 'course' + (conflictSet.has(course) ? ' conflict' : '');
    el.style.setProperty('--c', hashColor(course.name));
    el.style.gridColumn = String(course.weekday + 1);
    el.style.gridRow = `${course.start + 1} / ${course.end + 2}`;

    const metaBits = [];
    if (course.location) metaBits.push(course.location);
    if (course.teacher) metaBits.push(course.teacher);

    el.innerHTML =
      `<div class="c-name">${escapeHtml(course.name)}</div>` +
      (metaBits.length ? `<div class="c-meta">${escapeHtml(metaBits.join(' · '))}</div>` : '') +
      (noteOf(course) ? '<div class="c-note-dot" title="有备注"></div>' : '');

    const key = 'c' + idx;
    state.courseMap.set(key, course);
    el.addEventListener('click', () => showDetail(key));
    frag.appendChild(el);
  });

  grid.replaceChildren(frag);

  // 周次标签
  $('weekLabel').textContent = '第 ' + state.week + ' 周';

  // 日期提示
  if (monday) {
    const sun = new Date(monday.getTime() + 6 * 86400000);
    $('dateChip').textContent = `${fmtDate(monday)} – ${fmtDate(sun)}`;
  }
}

/* ------------------------------------------------------------------ */
/* 课程详情                                                            */
/* ------------------------------------------------------------------ */
function showDetail(key) {
  const c = state.courseMap.get(key);
  if (!c) return;
  $('detailTitle').textContent = c.name;
  const rows = [
    ['上课时间', `${DAY_NAMES[c.weekday - 1]} 第 ${c.start}-${c.end} 节`],
    ['周次', weeksToString(c.weeks)],
    ['教师', c.teacher || '—'],
    ['地点', c.location || '—'],
  ];
  if (c.campus) rows.push(['校区', c.campus]);

  $('detailBody').innerHTML = rows
    .map(([k, v]) => `<dt>${escapeHtml(k)}</dt><dd>${escapeHtml(v)}</dd>`)
    .join('');

  // 备注
  detailCourse = c;
  const noteEl = $('noteInput');
  if (noteEl) {
    noteEl.value = noteOf(c);
    const hint = $('noteHint');
    if (hint) {
      hint.textContent = '备注只保存在本机';
      hint.className = 'note-hint';
    }
  }

  openModal('detailModal');
}

$('saveNote').addEventListener('click', () => {
  if (!detailCourse) return;
  const k = courseKey(detailCourse);
  const notes = readNotes();
  const val = $('noteInput').value.trim();
  if (val) notes[k] = val;
  else delete notes[k];
  writeNotes(notes);

  const hint = $('noteHint');
  hint.textContent = '已保存 ✓';
  hint.className = 'note-hint saved';

  render();   // 刷新右上角小圆点

  setTimeout(() => {
    hint.textContent = '备注只保存在本机';
    hint.className = 'note-hint';
  }, 1800);
});

/* ------------------------------------------------------------------ */
/* 弹窗                                                                */
/* ------------------------------------------------------------------ */
function openModal(id) {
  $(id).hidden = false;
}
function closeModal(id) {
  $(id).hidden = true;
}

document.addEventListener('click', (e) => {
  const t = e.target;
  if (t instanceof HTMLElement && t.dataset && t.dataset.close) {
    closeModal(t.dataset.close);
  }
  if (t instanceof HTMLElement && t.classList.contains('modal')) {
    closeModal(t.id);
  }
});

document.addEventListener('keydown', (e) => {
  if (e.key === 'Escape') {
    document.querySelectorAll('.modal:not([hidden])').forEach((m) => { m.hidden = true; });
  }
});

/* ------------------------------------------------------------------ */
/* 周切换                                                              */
/* ------------------------------------------------------------------ */
function changeWeek(delta) {
  const next = Math.max(1, Math.min(30, state.week + delta));
  if (next === state.week) return;
  state.week = next;
  render();
}

$('prevWeek').addEventListener('click', () => changeWeek(-1));
$('nextWeek').addEventListener('click', () => changeWeek(1));

// 手机端在课表上左右滑动切周，纵向滑动仍交给页面滚动。
const board = document.querySelector('.board-wrap');
let swipeStart = null;
let suppressBoardClick = false;
board.addEventListener('pointerdown', (e) => {
  if (e.pointerType === 'mouse' || document.querySelector('.modal:not([hidden])')) return;
  swipeStart = { x: e.clientX, y: e.clientY };
}, { passive: true });
board.addEventListener('pointerup', (e) => {
  if (!swipeStart) return;
  const dx = e.clientX - swipeStart.x;
  const dy = e.clientY - swipeStart.y;
  swipeStart = null;
  if (Math.abs(dx) < 48 || Math.abs(dx) < Math.abs(dy) * 1.25) return;
  suppressBoardClick = true;
  changeWeek(dx < 0 ? 1 : -1);
  setTimeout(() => { suppressBoardClick = false; }, 350);
}, { passive: true });
board.addEventListener('pointercancel', () => { swipeStart = null; }, { passive: true });
board.addEventListener('click', (e) => {
  if (!suppressBoardClick) return;
  e.preventDefault();
  e.stopPropagation();
}, true);
$('weekLabel').addEventListener('click', () => {
  const cur = computeCurrentWeek();
  if (cur) {
    state.week = cur;
    render();
  }
});

/* ------------------------------------------------------------------ */
/* 数据加载                                                            */
/* ------------------------------------------------------------------ */
async function api(path, options) {
  const res = await fetch(apiUrl(path), options);
  let data = null;
  try {
    data = await res.json();
  } catch (_) {
    /* 非 JSON */
  }
  if (!res.ok) {
    const msg = (data && data.error) || `请求失败（HTTP ${res.status}）`;
    const err = new Error(msg);
    err.payload = data;
    throw err;
  }
  return data;
}

/** 没带口令时，别静默失败，明确让用户输入一次 */
function askToken(hint) {
  const t = window.prompt(
    (hint || '这个页面需要访问口令') + '\n\n请输入管理员提供的访问口令：'
  );
  if (t && t.trim()) {
    try {
      localStorage.setItem('ct_token', t.trim());
    } catch (_) { /* 无痕模式忽略 */ }
    location.replace(location.pathname + '?token=' + encodeURIComponent(t.trim()));
    return;
  }
  const el = $('empty');
  el.hidden = false;
  const h2 = el.querySelector('h2');
  const p = el.querySelector('p');
  if (h2) h2.textContent = '需要访问口令';
  if (p) p.textContent = '地址后面要加 ?token=你的口令。刷新页面可以重新输入。';
  $('emptyImport').style.display = 'none';
}

/** 静态托管模式：没有后端，数据放在同目录的 data.json */
async function loadStaticData() {
  try {
    const r = await fetch('data.json', { cache: 'no-store' });
    if (!r.ok) return false;
    const d = await r.json();
    if (!d || !Array.isArray(d.courses) || !d.courses.length) return false;
    state.settings = d.settings || {};
    state.courses = d.courses;
    return true;
  } catch (_) {
    return false;   // 有些托管会把 404 重写成 index.html，解析会失败，正常
  }
}

/** 公开模式：课表只存在这台设备的浏览器里，服务器没有副本 */
function loadPublicMode() {
  const cached = readCache();
  state.settings = (cached && cached.settings) || {};
  state.courses = (cached && cached.courses) || [];

  const cur = computeCurrentWeek();
  state.week = cur && cur > 0 ? cur : 1;

  fillSettingsForm();
  render();

  const chip = $('syncChip');
  if (state.courses.length) {
    chip.hidden = false;
    chip.className = 'sync-chip';
    chip.textContent = '本机存储';
    chip.title = '课表只存在这台设备上，服务器没有副本';
    $('empty').hidden = true;
  } else {
    chip.hidden = true;
    const h2 = $('empty').querySelector('h2');
    const p = $('empty').querySelector('p');
    if (h2) h2.textContent = '导入你的课表';
    if (p) p.textContent = '填入你的教务系统账号，抓取完成后只保存在这台设备上。';
  }
  $('importBtn').style.display = '';
  $('settingsBtn').style.display = '';
}

async function loadAll() {
  // 离线单文件模式：数据已经内嵌在页面里，完全不需要网络
  if (window.__EMBEDDED__) {
    state.settings = window.__EMBEDDED__.settings || {};
    state.courses = window.__EMBEDDED__.courses || [];
    const cur0 = computeCurrentWeek();
    state.week = cur0 && cur0 > 0 ? cur0 : 1;
    fillSettingsForm();
    render();
    const chip = $('syncChip');
    chip.hidden = false;
    chip.className = 'sync-chip offline';
    chip.textContent = '离线文件';
    chip.title = '这是导出的离线课表，数据停留在导出那一刻';
    $('importBtn').style.display = 'none';
    $('settingsBtn').style.display = 'none';
    return;
  }

  let online = false;

  // 先问服务端是哪种模式
  let mode = 'personal';
  try {
    const m = await api('/api/mode');
    mode = (m && m.mode) || 'personal';
  } catch (_) { /* 静态托管没有这个接口 */ }

  if (mode === 'public') {
    state.publicMode = true;
    return loadPublicMode();
  }

  try {
    const [s, t] = await Promise.all([
      api('/api/settings'),
      api('/api/timetable'),
    ]);
    state.settings = s.settings || {};
    state.courses = (t.data && t.data.courses) || [];
    online = true;
    writeCache();
  } catch (e) {
    console.error(e);
    const msg = (e.payload && e.payload.error) || e.message || '';

    // 口令缺失：直接问用户，别让他对着白屏猜
    if (!TOKEN && msg.indexOf('口令') >= 0) {
      askToken('服务器要求访问口令');
      return;
    }

    const cached = readCache();

    // 静态托管：没有 /api，改读同目录的 data.json
    if (await loadStaticData()) {
      state.staticMode = true;
      online = true;
      writeCache();
    } else if (cached && Array.isArray(cached.courses) && cached.courses.length) {
      state.settings = cached.settings || {};
      state.courses = cached.courses;
    }
  }

  // 周次初始化
  const cur = computeCurrentWeek();
  state.week = cur && cur > 0 ? cur : 1;

  fillSettingsForm();
  render();

  const cache = readCache();
  updateSyncChip(online, cache && cache.savedAt);

  // 离线时导不了，把导入按钮藏起来，避免点了报错
  $('importBtn').style.display = online ? '' : 'none';

  // 静态托管：没有后端，导入和设置都不可用
  if (state.staticMode) {
    $('importBtn').style.display = 'none';
    $('settingsBtn').style.display = 'none';
    const chip2 = $('syncChip');
    chip2.hidden = false;
    chip2.className = 'sync-chip';
    chip2.textContent = '已发布';
    chip2.title = '数据来自静态托管的 data.json，更新需重新上传';
  }

  // 离线又没有缓存：说清楚是连不上服务，别让用户以为是没课
  if (!online && !state.courses.length) {
    const h2 = $('empty').querySelector('h2');
    const p = $('empty').querySelector('p');
    if (h2) h2.textContent = '连不上本地服务';
    if (p) p.textContent = '确认电脑上的 start.bat 还在运行，并且和手机连的是同一个网络。';
    $('emptyImport').style.display = 'none';
  }
}

/* ------------------------------------------------------------------ */
/* 导入流程                                                            */
/* ------------------------------------------------------------------ */
function fillYearOptions() {
  const sel = $('xnm');
  const now = new Date();
  const y = now.getMonth() >= 7 ? now.getFullYear() : now.getFullYear() - 1;
  sel.innerHTML = '';
  for (let i = 0; i < 4; i++) {
    const yy = y - i;
    const opt = document.createElement('option');
    opt.value = String(yy);
    opt.textContent = `${yy}-${yy + 1} 学年`;
    sel.appendChild(opt);
  }
}

function showImportStatus(text, kind) {
  const el = $('importStatus');
  el.textContent = text;
  el.className = 'status' + (kind === 'ok' ? ' ok' : kind === 'busy' ? ' busy' : '');
  el.hidden = !text;
}

function setImporting(busy) {
  $('doImport').disabled = busy;
  $('doImport').textContent = busy ? '导入中…' : '开始导入';
  $('refreshCaptcha').disabled = busy;
}

function openImport() {
  fillYearOptions();
  const s = state.settings;
  $('baseUrl').value = s.baseUrl || DEFAULT_BASE;
  if (s.username) $('username').value = s.username;
  if (s.xnm) $('xnm').value = s.xnm;
  if (s.xqm) $('xqm').value = s.xqm;
  $('password').value = '';
  showImportStatus('');
  hideCaptcha();
  state.sid = null;
  openModal('importModal');
  setTimeout(() => {
    if (!$('username').value) $('username').focus();
    else if (!$('password').value) $('password').focus();
  }, 50);
}

function hideCaptcha() {
  $('captchaField').hidden = true;
  $('captchaImg').removeAttribute('src');
  $('captcha').value = '';
  state.captchaShown = false;
}

function showCaptcha(dataUrl) {
  $('captchaField').hidden = false;
  $('captchaImg').src = dataUrl;
  state.captchaShown = true;
  setTimeout(() => $('captcha').focus(), 50);
}

async function doImport() {
  const baseUrl = $('baseUrl').value.trim();
  const username = $('username').value.trim();
  const password = $('password').value;
  const captcha = $('captcha').value.trim();

  if (!state.sid) {
    if (!baseUrl) return showImportStatus('请填写教务系统地址', 'error');
    if (!username) return showImportStatus('请填写学号', 'error');
    if (!password) return showImportStatus('请填写密码', 'error');
  }

  setImporting(true);
  showImportStatus('正在登录教务系统…', 'busy');

  try {
    const payload = state.sid
      ? { sid: state.sid, captcha }
      : { baseUrl, username, password };

    const login = await api('/api/zf/login', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify(payload),
    });

    if (login.status === 'need_captcha') {
      state.sid = login.sid;
      if (login.captcha) showCaptcha(login.captcha);
      showImportStatus(login.error || '教务系统要求输入验证码', 'error');
      setImporting(false);
      return;
    }

    state.sid = login.sid;
    showImportStatus('登录成功，正在抓取课表…', 'busy');

    const xnm = $('xnm').value;
    const xqm = $('xqm').value;
    const result = await api('/api/zf/timetable', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ sid: state.sid, xnm, xqm }),
    });

    showImportStatus(`导入成功，共 ${result.count} 门课`, 'ok');
    state.sid = null;
    hideCaptcha();

    // 公开模式：直接用返回的数据，服务器没存
    if (state.publicMode) {
      state.courses = result.courses || [];
      state.settings.xnm = xnm;
      state.settings.xqm = xqm;
    } else {
      const t = await api('/api/timetable');
      state.courses = (t.data && t.data.courses) || [];
    }
    const cur = computeCurrentWeek();
    state.week = cur && cur > 0 ? cur : 1;
    render();
    writeCache();
    updateSyncChip(true, Date.now());
    $('importBtn').style.display = '';

    setTimeout(() => {
      closeModal('importModal');
      if (!state.settings.termStart) {
        showSettingsStatus('请设置开学第一周的周一，否则周次会算错', 'error');
        openModal('settingsModal');
      }
    }, 700);
  } catch (e) {
    const msg = e.message || '导入失败';
    if (!state.sid) hideCaptcha();
    showImportStatus(msg, 'error');
  } finally {
    setImporting(false);
  }
}

$('doImport').addEventListener('click', doImport);

$('refreshCaptcha').addEventListener('click', async () => {
  if (!state.sid) return;
  try {
    const r = await api('/api/zf/captcha', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ sid: state.sid }),
    });
    if (r.captcha) $('captchaImg').src = r.captcha;
    $('captcha').value = '';
    $('captcha').focus();
  } catch (e) {
    showImportStatus(e.message, 'error');
  }
});

$('captchaImg').addEventListener('click', () => $('refreshCaptcha').click());

// 改了账号密码就作废旧会话
['baseUrl', 'username', 'password'].forEach((id) => {
  $(id).addEventListener('input', () => {
    if (state.sid) {
      state.sid = null;
      hideCaptcha();
    }
  });
});

// 回车提交
['password', 'captcha'].forEach((id) => {
  $(id).addEventListener('keydown', (e) => {
    if (e.key === 'Enter') doImport();
  });
});

/* ------------------------------------------------------------------ */
/* 设置                                                                */
/* ------------------------------------------------------------------ */
function fillSettingsForm() {
  $('termStart').value = state.settings.termStart || '';
  $('periodsPerDay').value = state.settings.periodsPerDay || 12;
  renderPeriodTimesEditor();
}

function renderPeriodTimesEditor() {
  const count = Math.max(6, Math.min(16, Number($('periodsPerDay').value) || 12));
  const times = Array.isArray(state.settings.periodTimes) ? state.settings.periodTimes : [];
  $('periodTimesEditor').innerHTML = Array.from({ length: count }, (_, i) => {
    const t = times[i] || {};
    return `<div class="period-time-row"><b>第 ${i + 1} 节</b><input type="time" aria-label="第 ${i + 1} 节开始时间" data-period="${i}" data-edge="start" value="${escapeHtml(t.start || '')}"><span>至</span><input type="time" aria-label="第 ${i + 1} 节结束时间" data-period="${i}" data-edge="end" value="${escapeHtml(t.end || '')}"></div>`;
  }).join('');
}

$('periodsPerDay').addEventListener('input', renderPeriodTimesEditor);

function showSettingsStatus(text, kind) {
  const el = $('settingsStatus');
  el.textContent = text;
  el.className = 'status' + (kind === 'ok' ? ' ok' : '');
  el.hidden = !text;
}

$('settingsBtn').addEventListener('click', () => {
  fillSettingsForm();
  showSettingsStatus('');
  openModal('settingsModal');
});

$('saveSettings').addEventListener('click', async () => {
  const termStart = $('termStart').value;
  const periodsPerDay = Math.max(6, Math.min(16, Number($('periodsPerDay').value) || 12));
  const periodTimes = Array.from({ length: periodsPerDay }, (_, i) => ({ start: '', end: '' }));
  $('periodTimesEditor').querySelectorAll('input[data-period]').forEach((input) => {
    periodTimes[Number(input.dataset.period)][input.dataset.edge] = input.value;
  });

  // 公开模式：设置也只存本机
  if (state.publicMode) {
    state.settings.termStart = termStart;
    state.settings.periodsPerDay = periodsPerDay;
    state.settings.periodTimes = periodTimes;
    const cur0 = computeCurrentWeek();
    state.week = cur0 && cur0 > 0 ? cur0 : 1;
    render();
    writeCache();
    closeModal('settingsModal');
    return;
  }

  try {
    const r = await api('/api/settings', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ termStart, periodsPerDay, periodTimes }),
    });
    state.settings = r.settings;
    const cur = computeCurrentWeek();
    state.week = cur && cur > 0 ? cur : 1;
    render();
    writeCache();
    closeModal('settingsModal');
  } catch (e) {
    showSettingsStatus(e.message, 'error');
  }
});

/* ------------------------------------------------------------------ */
/* 入口                                                                */
/* ------------------------------------------------------------------ */
$('importBtn').addEventListener('click', openImport);
$('emptyImport').addEventListener('click', openImport);

// PWA
if ('serviceWorker' in navigator && window.isSecureContext) {
  navigator.serviceWorker.register('/sw.js').catch(() => {});
}

/* ------------------------------------------------------------------ */
/* 启动动画                                                            */
/* ------------------------------------------------------------------ */
const SPLASH_START = Date.now();

function hideSplash() {
  const el = $('splash');
  if (!el || el.classList.contains('hide')) return;
  const wait = Math.max(0, 900 - (Date.now() - SPLASH_START));
  setTimeout(() => el.classList.add('hide'), wait);
}

/* ------------------------------------------------------------------ */
/* 原生外壳入口（只有装在安卓 App 里才有）                             */
/* ------------------------------------------------------------------ */
if (nativeAvailable()) {
  const nativeBox = $('nativeBox');
  if (nativeBox) nativeBox.hidden = false;
  const nativeBtn = $('nativeImportBtn');
  if (nativeBtn) nativeBtn.addEventListener('click', openNativeLogin);
}

// 兜底：不管数据加载成功与否，2.6 秒后一定收起，避免卡在启动页
setTimeout(hideSplash, 2600);

loadAll().then(function () {
  consumeNativeTimetable();   // 从内置浏览器带回来的课表
  hideSplash();
}, hideSplash);
