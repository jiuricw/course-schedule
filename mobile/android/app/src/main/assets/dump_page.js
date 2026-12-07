/**
 * 页面结构导出器。
 *
 * 目标：把「最像课表的那张表」的**每个格子原文**完整取出来，
 * 换行用 ⏎ 标出来（这一点很关键——之前用 innerText 后压平，
 * 看不出文字到底是正常换行还是被窄屏折断成一字一行）。
 *
 * 同时列出页面上所有表格的概况，便于判断有没有选错表。
 */
(function () {
  'use strict';

  function raw(s) {
    return String(s == null ? '' : s).replace(/\u00a0/g, ' ');
  }

  function oneLine(s, max) {
    var t = raw(s).replace(/\r?\n/g, '⏎').replace(/[ \t]+/g, ' ');
    t = t.replace(/^(⏎)+|(⏎)+$/g, '').replace(/(⏎){2,}/g, '⏎');
    if (max && t.length > max) t = t.slice(0, max) + '…';
    return t;
  }

  function tableText(tbl) {
    try {
      return raw(tbl.innerText || tbl.textContent || '');
    } catch (e) {
      return '';
    }
  }

  var out = [];
  out.push('URL   : ' + location.href);
  out.push('TITLE : ' + oneLine(document.title));

  var tables = document.getElementsByTagName('table');
  out.push('TABLES: ' + tables.length);

  // 逐表概况
  var summary = [];
  for (var i = 0; i < tables.length; i++) {
    var t = tables[i];
    var rows = t.rows ? t.rows.length : 0;
    var text = tableText(t);
    var weekHits = (text.match(/\d{1,2}\s*周/g) || []).length;
    var dayHits = (text.match(/星期[一二三四五六日天]/g) || []).length;
    var maxCols = 0;
    for (var r = 0; r < Math.min(rows, 6); r++) {
      var n = t.rows[r].cells ? t.rows[r].cells.length : 0;
      if (n > maxCols) maxCols = n;
    }
    summary.push({
      idx: i, rows: rows, cols: maxCols,
      week: weekHits, day: dayHits, len: text.length,
      score: weekHits * 3 + dayHits * 4 + Math.min(rows, 18)
    });
  }
  summary.sort(function (a, b) { return b.score - a.score; });

  out.push('');
  out.push('== 表格概况（按可能性排序）==');
  for (var s = 0; s < summary.length && s < 8; s++) {
    var m = summary[s];
    out.push('T#' + m.idx + ' rows=' + m.rows + ' cols=' + m.cols
      + ' 周' + m.week + ' 星期' + m.day + ' len=' + m.len + ' score=' + m.score);
  }

  // 最可能的那张表，把每个格子原文完整导出
  if (summary.length) {
    var best = tables[summary[0].idx];
    out.push('');
    out.push('== 最可能的课表 T#' + summary[0].idx + ' 逐格原文 ==');
    var brows = best.rows ? best.rows.length : 0;
    for (var r2 = 0; r2 < brows; r2++) {
      var row = best.rows[r2];
      var cn = row.cells ? row.cells.length : 0;
      out.push('--- R' + r2 + ' (cells=' + cn + ') ---');
      for (var c = 0; c < cn && c < 12; c++) {
        var cell = row.cells[c];
        var txt = oneLine(cell.innerText || cell.textContent || '', 260);
        if (!txt) continue;
        out.push('  [' + c + '] rs=' + (cell.rowSpan || 1) + ' cs=' + (cell.colSpan || 1)
          + ' ' + txt);
      }
    }
  }

  var str = out.join('\n');
  if (str.length > 40000) str = str.slice(0, 40000) + '\n…(超长截断)';
  return str;
})();
