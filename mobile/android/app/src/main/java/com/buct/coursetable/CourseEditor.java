package com.buct.coursetable;

import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.*;
import java.util.function.Consumer;

final class CourseEditor {
    private final Ui ui;
    private final Course original;
    private final Consumer<Course> onValid;
    private final Sheet sheet;
    private final Button[] days = new Button[7];
    private final TextView[] periods = new TextView[2];
    private int day, start, end;
    private EditText name, teacher, location, weeks, note;
    private WeekNumbers weekGrid;

    CourseEditor(Ui ui, Course original, Consumer<Course> onValid) {
        this.ui = ui;
        this.original = original;
        this.onValid = onValid;
        day = original.weekday;
        start = original.start >= 1 && original.start <= Rules.MAX_PERIOD ? original.start : 0;
        end = original.end >= 1 && original.end <= Rules.MAX_PERIOD ? original.end : 0;
        sheet = new Sheet(ui, original.id == 0 && original.termId != 0 ? "添加课程" : "编辑课程",
                "取消", original.termId == 0 ? "确定" : "保存");
    }

    Sheet show() {
        LinearLayout fields = ui.group(sheet.body, "");
        name = ui.field(fields, "课程名称", original.name, 80, false);
        name.setHint("填写课名");
        location = ui.field(fields, "教室", original.location, 120, false);
        location.setHint("选填");
        teacher = ui.field(fields, "教师", original.teacher, 80, false);
        teacher.setHint("选填");

        LinearLayout time = ui.group(sheet.body, "上课时间");
        LinearLayout weekdays = ui.box(true, 2);
        ui.add(time, weekdays, 0);
        for (int i = 0; i < 7; i++) {
            final int n = i + 1;
            Button b = ui.action(Rules.day(n).substring(1), ui.ink, false, v -> {
                day = n;
                updateTime();
            });
            ui.pad(b, 0, 0);
            b.setContentDescription(Rules.day(n));
            ui.flex(weekdays, b, 0);
            days[i] = b;
        }
        period(time, 0, "开始节");
        period(time, 1, "结束节");
        updateTime();

        LinearLayout range = ui.group(sheet.body, "");
        weeks = ui.field(range, "周次", original.weeks.isEmpty() ? "" : Rules.summary(original.weeks), 150, false);
        weeks.setHint("如 1-8,10-16(双)");
        ui.line(range, 15);
        LinearLayout more = ui.box(false, 0);
        Button pick = ui.action("选择周次", ui.accent, false, v -> {
            if (more.getVisibility() == View.GONE) {
                more.setVisibility(View.VISIBLE);
                ((Button) v).setText("收起周次");
                weeks.clearFocus();
                ui.a.getSystemService(android.view.inputmethod.InputMethodManager.class)
                        .hideSoftInputFromWindow(weeks.getWindowToken(), 0);
                more.post(() -> more.requestRectangleOnScreen(new android.graphics.Rect(0, 0,
                        more.getWidth(), more.getHeight())));
            } else {
                ((Button) v).setText("选择周次");
                more.setVisibility(View.GONE);
            }
        });
        ui.add(range, pick, 0);
        ui.add(sheet.body, more, 0);
        LinearLayout quick = ui.box(true, 0);
        ui.add(more, quick, 5);
        ui.flex(quick, ui.action("1–16周", ui.accent, false, v -> weeks.setText(R.string.weeks_16)), 0);
        ui.flex(quick, ui.action("1–18周", ui.accent, false, v -> weeks.setText(R.string.weeks_18)), 0);
        ui.flex(quick, ui.action("清空", ui.accent, false, v -> weeks.setText("")), 0);
        weekGrid = new WeekNumbers(ui, more, this::toggleWeek);
        weekGrid.showWeeks(original.weeks);
        more.setVisibility(View.GONE);
        weeks.addTextChangedListener(new TextWatcher() {
            @Override public void afterTextChanged(Editable text) { weekGrid.showWeeks(Rules.weeks(text.toString())); }
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
        });

        note = ui.field(ui.group(sheet.body, ""), "备注", original.note, 500, false);
        note.setHint("选填");
        note.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        note.setSingleLine(false);
        note.setImeOptions(EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        note.setMaxLines(5);
        sheet.submit.setOnClickListener(v -> save());
        sheet.show();
        return sheet;
    }

    private void period(LinearLayout group, int index, String label) {
        ui.line(group, 15);
        LinearLayout row = ui.box(true, 0);
        row.setPadding(ui.dp(15), ui.dp(2), ui.dp(5), ui.dp(2));
        ui.flex(row, ui.label(label, 16, ui.ink, false), 0);
        for (int change : new int[]{-1, 1}) {
            Button adjust = ui.action(change > 0 ? "＋" : "−", ui.accent, true, v -> {
                int n = (index == 0 ? start : end) + change;
                if (n < 1 || n > Rules.MAX_PERIOD) return;
                if (index == 0) {
                    start = n;
                    if (end != 0) end = Math.max(end, start);
                } else {
                    end = n;
                    if (start != 0) start = Math.min(start, end);
                }
                updateTime();
            });
            adjust.setContentDescription(label + (change > 0 ? "加一" : "减一"));
            adjust.setTextSize(19);
            adjust.setBackground(new android.graphics.drawable.InsetDrawable(ui.shape(ui.soft, 10), ui.dp(6)));
            row.addView(adjust, new LinearLayout.LayoutParams(ui.dp(48), -2));
            if (change < 0) {
                TextView value = ui.label("", 16, ui.ink, true);
                value.setMinWidth(ui.dp(44));
                value.setGravity(Gravity.CENTER);
                periods[index] = value;
                row.addView(value);
            }
        }
        ui.add(group, row, 0);
    }
    private void updateTime() {
        for (int i = 0; i < days.length; i++) {
            boolean active = day == i + 1;
            days[i].setSelected(active);
            days[i].setTextColor(active ? ui.invert : ui.ink);
            days[i].setBackground(active ? new android.graphics.drawable.InsetDrawable(
                    ui.shape(ui.accent, 18), ui.dp(4)) : null);
        }
        periods[0].setText(start > 0 ? String.valueOf(start) : "待选");
        periods[1].setText(end > 0 ? String.valueOf(end) : "待选");
    }
    private void toggleWeek(int n) {
        String all = "," + Rules.weeks(Ui.value(weeks)) + ",";
        StringBuilder result = new StringBuilder();
        for (int i = 1; i <= Rules.MAX_WEEK; i++) {
            if (all.contains("," + i + ",") != (i == n)) {
                if (result.length() != 0) result.append(',');
                result.append(i);
            }
        }
        weeks.setText(result.length() == 0 ? "" : Rules.summary(result.toString()));
    }
    private void save() {
        Course c = new Course();
        c.id = original.id;
        c.termId = original.termId;
        c.source = original.source;
        c.name = Ui.value(name);
        c.teacher = Ui.value(teacher);
        c.location = Ui.value(location);
        c.weekday = day;
        c.start = start;
        c.end = end;
        c.weeks = Rules.weeks(Ui.value(weeks));
        c.note = Ui.value(note);
        if (c.name.isEmpty()) { name.requestFocus(); name.setError("请填写课程名称"); return; }
        if (day < 1 || day > 7) { ui.toast("请选择上课日"); return; }
        if (c.weeks.isEmpty()) { weeks.requestFocus(); weeks.setError("请选择或填写第 1–30 周内的周次"); return; }
        if (c.problem() != null) { ui.toast(c.problem()); return; }
        sheet.dismiss();
        onValid.accept(c);
    }
}
