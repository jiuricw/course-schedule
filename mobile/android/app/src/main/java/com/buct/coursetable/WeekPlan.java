package com.buct.coursetable;

import java.util.ArrayList;
import java.util.List;

/** Layout for a single week, after Room has filtered out inactive courses. */
final class WeekPlan {
    static final class Block {
        final int start;
        int end;
        final List<Course> courses = new ArrayList<>();

        Block(Course first) {
            start = first.start;
            end = first.end;
            courses.add(first);
        }
    }

    // Store.courses orders by weekday and start. Join intersecting intervals only;
    // using the running end preserves nested and chained overlaps in the picker.
    static List<Block> column(List<Course> rows, int day) {
        ArrayList<Block> result = new ArrayList<>();
        Block last = null;
        for (Course c : rows) {
            if (c.weekday != day) continue;
            if (last == null || c.start > last.end) {
                last = new Block(c);
                result.add(last);
            } else {
                last.courses.add(c);
                last.end = Math.max(last.end, c.end);
            }
        }
        return result;
    }

    static String time(String[] times, int start, int end) {
        return times[start - 1].substring(0, 5) + "–" + times[end - 1].substring(6);
    }
}
