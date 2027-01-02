package com.buct.coursetable;

import java.text.Normalizer;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.temporal.ChronoUnit;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** The database only holds explicit, ordered week numbers. Empty means unconfirmed. */
final class Rules {
    static final int MAX_WEEK = 30, MAX_PERIOD = 16;
    private static final Pattern RANGE = Pattern.compile(
            "第?(\\d{1,2})(?:周?[-~至到]第?(\\d{1,2}))?周?(?:\\(([单双])周?\\)周?|([单双])周?)?");

    static String weeks(String input) {
        if (input == null || input.isEmpty() || input.length() > 512) return "";
        String text = Normalizer.normalize(input, Normalizer.Form.NFKC)
                .replaceAll("[\\s\\p{Z}\\p{Cf}\\ufe0e\\ufe0f]", "")
                .replaceAll("[‐‑‒–—―−]", "-").replace('週', '周').replace('〜','~')
                .replaceAll("([周)])(?=第?\\d)", "$1,");
        TreeSet<Integer> set = new TreeSet<>();
        for (String part : text.split("[,;、/|·•]", -1)) {
            Matcher m = RANGE.matcher(part);
            if (!m.matches()) return "";
            int start = Integer.parseInt(m.group(1));
            int end = m.group(2) == null ? start : Integer.parseInt(m.group(2));
            if (start < 1 || end < start || end > MAX_WEEK) return "";
            String parity = m.group(3) != null ? m.group(3) : m.group(4);
            boolean added = false;
            for (int w = start; w <= end; w++) {
                if (parity == null || (w % 2 == 1) == parity.equals("单")) {
                    set.add(w);
                    added = true;
                }
            }
            if (!added) return "";
        }
        StringBuilder result = new StringBuilder();
        for (int w : set) {
            if (result.length() != 0) result.append(',');
            result.append(w);
        }
        return result.toString();
    }

    static String summary(String weeks) {
        if (weeks.isEmpty()) return "周次待确认";
        String[] tokens = weeks.split(",");
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < tokens.length; i++) {
            int a = Integer.parseInt(tokens[i]), b = a;
            while (i + 1 < tokens.length && Integer.parseInt(tokens[i + 1]) == b + 1) {
                b++;
                i++;
            }
            if (out.length() != 0) out.append(",");
            out.append(a);
            if (b > a) out.append("-").append(b);
        }
        return out.toString();
    }

    static int week(LocalDate monday, LocalDate today) {
        return (int) Math.floorDiv(ChronoUnit.DAYS.between(monday, today), 7) + 1;
    }

    static boolean validTimes(String text) {
        try {
            String[] lines = text.split("\n");
            if (lines.length != MAX_PERIOD) return false;
            LocalTime previous = LocalTime.MIN;
            for (String line : lines) {
                if (!line.matches("\\d\\d:\\d\\d-\\d\\d:\\d\\d")) return false;
                LocalTime start = LocalTime.parse(line.substring(0, 5));
                LocalTime end = LocalTime.parse(line.substring(6));
                if (start.isBefore(previous) || !end.isAfter(start)) return false;
                previous = end;
            }
            return true;
        } catch (RuntimeException invalid) { return false; }
    }

    static String defaultTimes() {
        return "08:00-08:45\n08:50-09:35\n09:55-10:40\n10:45-11:30\n11:35-12:20\n"
                + "13:30-14:15\n14:20-15:05\n15:25-16:10\n16:15-17:00\n17:05-17:50\n"
                + "18:30-19:15\n19:20-20:05\n20:10-20:55\n21:00-21:45\n21:50-22:35\n22:40-23:25";
    }

    static String day(int n) { return n >= 1 && n <= 7 ? "周" + "一二三四五六日".charAt(n - 1) : "星期待确认"; }
}
