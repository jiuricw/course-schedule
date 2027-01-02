package com.buct.coursetable;

import java.text.Normalizer;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Assign OCR boxes to the nearest labelled column and row. Never infer a full schedule from paragraphs. */
final class GridReader {
    static final class Box {
        final String text;
        final int x, y, height;
        Box(String text, int x, int y, int height) {
            this.text = Normalizer.normalize(text, Normalizer.Form.NFKC)
                    .replaceAll("\\s+", "").replaceAll("[−–—]", "-");
            this.x = x; this.y = y; this.height = Math.max(height, 1);
        }
    }
    private static final Pattern HEADER = Pattern.compile("^(?:[星呈]期|周|礼拜)([一二三四五六日天1-7])$");
    private static final Pattern PERIOD = Pattern.compile("^第?(\\d{1,2})(?:[-~至](\\d{1,2}))?节?$");
    private static final Pattern WEEKS = Pattern.compile("(第?\\d{1,2}(?:[-~至]\\d{1,2})?周?(?:\\([单双]周?\\))?[,、;]?)+");
    private static int day(Box b) {
        Matcher m = HEADER.matcher(b.text);
        if (!m.matches()) return 0;
        String d = m.group(1);
        int index = "一二三四五六日".indexOf(d.replace('天','日'));
        return index >= 0 ? index + 1 : Integer.parseInt(d);
    }
    private static Box nearest(List<Box> anchors, Box target, boolean byColumn) {
        Box result = null;
        int best = Integer.MAX_VALUE;
        for (Box anchor : anchors) {
            int delta = Math.abs(byColumn ? anchor.x - target.x : anchor.y - target.y);
            if (delta < best) { best = delta; result = anchor; }
        }
        return result;
    }

    static List<Course> parse(List<Box> boxes) {
        if (boxes.size() > 4000) return Collections.emptyList();
        List<Box> columns = new ArrayList<>(), rows = new ArrayList<>();
        List<Course> courses = new ArrayList<>();
        for (Box b : boxes) if (day(b) != 0) columns.add(b);
        if (columns.size() < 2 || columns.size() > 7) return courses;
        columns.sort(Comparator.comparingInt(b -> b.x));
        Box first = columns.get(0);
        Set<Integer> days = new HashSet<>();
        for (Box b : columns)
            if (!days.add(day(b)) || Math.abs(b.y - first.y) > 2 * first.height) return courses;
        Box last = columns.get(columns.size() - 1);
        int dx = (last.x - first.x) / Math.max(columns.size() - 1, day(last) - day(first));
        if (dx <= first.height) return courses;
        for (Box b : boxes) {
            if (b.y > first.y && b.x < first.x - dx * 0.5 && PERIOD.matcher(b.text).matches()) rows.add(b);
        }
        if (rows.isEmpty() || rows.size() > Rules.MAX_PERIOD) return courses;
        rows.sort(Comparator.comparingInt(b -> b.y));
        Map<Box,Map<Box,List<Box>>> cells = new LinkedHashMap<>();
        for (Box b : boxes) {
            if (b.y <= first.y + first.height || b.x < first.x - dx * 0.5 || b.text.isEmpty()) continue;
            Box column = nearest(columns,b,true), row = nearest(rows,b,false);
            if (Math.abs(column.x - b.x) > dx * 0.55) continue;
            int dy = rows.size() == 1 ? 2 * (row.y - first.y) :
                    (rows.get(rows.size()-1).y - rows.get(0).y) / (rows.size()-1);
            if (Math.abs(row.y - b.y) > dy * 0.65) continue;
            cells.computeIfAbsent(column, ignored -> new LinkedHashMap<>())
                    .computeIfAbsent(row, ignored -> new ArrayList<>()).add(b);
        }
        for (Box col : columns) {
            if (!cells.containsKey(col)) continue;
            for (Box row : rows) {
                List<Box> lines = cells.get(col).get(row);
                if (lines == null) continue;
                lines.sort(Comparator.comparingInt((Box b) -> b.y).thenComparingInt(b -> b.x));
                Matcher period = PERIOD.matcher(row.text);
                if (!period.matches()) continue;
                Course c = new Course();
                c.weekday = day(col);
                c.start = Integer.parseInt(period.group(1));
                c.end = period.group(2) == null ? c.start : Integer.parseInt(period.group(2));
                c.review = true;
                for (Box line : lines) {
                    String t = line.text;
                    String w = t.replaceFirst("^(周次|周数)[:：]?", "");
                    if (w.contains("周") && WEEKS.matcher(w).matches()) c.weeks = Rules.weeks(w);
                    else if (t.matches("^(任课)?教师[:：].+")) c.teacher = t.substring(t.indexOf(':') + 1);
                    else if (t.matches("^(教室|地点|上课地点)[:：].+")) c.location = t.substring(t.indexOf(':') + 1);
                    else if (c.name.isEmpty()) c.name = t.replaceFirst("^课程(名称)?[:：]", "");
                    else if (t.matches(".*(教|楼|室|馆|[A-Za-z]?\\d{2,}).*")) c.location = t;
                    else if (c.teacher.isEmpty()) c.teacher = t;
                    else c.note += t + " ";
                }
                if (!c.name.isEmpty()) courses.add(c);
            }
        }
        return courses;
    }
}
