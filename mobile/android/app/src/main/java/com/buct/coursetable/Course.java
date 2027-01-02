package com.buct.coursetable;

import androidx.annotation.NonNull;
import androidx.room.Entity;
import androidx.room.ForeignKey;
import androidx.room.Index;
import androidx.room.PrimaryKey;

@Entity(tableName = "courses",
        foreignKeys = @ForeignKey(entity = ScheduleDb.Term.class, parentColumns = "id",
                childColumns = "termId", onDelete = ForeignKey.CASCADE),
        indices = @Index(value = {"termId","weekday","start","end","name","teacher","location","weeks"}, unique = true))
public class Course {
    @PrimaryKey(autoGenerate = true) public long id;
    public long termId;
    @NonNull public String name = "", teacher = "", location = "", weeks = "", note = "", source = "手动";
    public int weekday, start, end;
    @androidx.room.Ignore public boolean review;

    String problem() {
        if (name.trim().isEmpty() || name.length() > 80) return "请填写课程名称（最多 80 字）";
        if (teacher.length() > 80 || location.length() > 120 || note.length() > 500) return "教师、地点或备注过长";
        if (weekday < 1 || weekday > 7) return "星期应为 1–7，周一为 1";
        if (start < 1 || start > end || end > Rules.MAX_PERIOD) return "请核对起止节次（1–16）";
        if (weeks.isEmpty() || !weeks.equals(Rules.weeks(weeks))) return "周次待确认，请填写 1–30 内的周次";
        return null;
    }

    String slotLabel() {
        String periods = start > 0 && end >= start ? "第 " + start + (end == start ? "" : "–" + end) + " 节" : "节次待确认";
        return Rules.day(weekday) + "  " + periods;
    }

    String weekLabel() {
        return weeks.isEmpty() ? "周次待确认" : "周次 " + Rules.summary(weeks).replace(',', '、');
    }

    String when() {
        return slotLabel() + "  ·  " + weekLabel();
    }

    String where() {
        return (location.isEmpty() ? "地点未填" : location) + (teacher.isEmpty() ? "" : "  ·  " + teacher);
    }
}
