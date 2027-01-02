package com.buct.coursetable;

import android.view.Gravity;
import android.view.View;
import android.widget.*;
import java.time.LocalDate;
import java.time.DayOfWeek;
import java.time.format.DateTimeFormatter;
import java.time.ZoneId;
import java.util.List;
import static com.buct.coursetable.Ui.value;

final class TermSettings {
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("yyyy年M月d日");
    private final Ui ui;
    private final ScheduleDb.Store db;
    private final ScheduleDb.Term active;
    private final Runnable done;

    TermSettings(Ui ui, ScheduleDb.Store db, ScheduleDb.Term active, Runnable done) {
        this.ui = ui; this.db = db; this.active = active; this.done = done;
    }

    void draw(LinearLayout page, Runnable importCourses) {
        TextView title = ui.label("设置", 28, ui.ink, true);
        ui.pad(title, 4, 0);
        ui.add(page, title, 14);
        LinearLayout current = ui.group(page, "当前学期");
        setting(current, R.drawable.ic_calendar, 2, active.name,
                "开学周一 · " + DATE.format(LocalDate.ofEpochDay(active.monday)), v -> edit(active))
                .setContentDescription("编辑学期与开学日期，" + active.name + "，" + LocalDate.ofEpochDay(active.monday));
        setting(current, R.drawable.ic_book, 5, "切换学期", "", v -> ui.task(db::terms, this::choose));
        setting(current, R.drawable.ic_plus, 1, "新建学期", "", v -> edit(new ScheduleDb.Term()));

        LinearLayout clock = ui.group(page, "时间与提醒");
        setting(clock, R.drawable.ic_clock, 1, "节次时间", "", v -> times());
        LinearLayout reminder = setting(clock, R.drawable.ic_bell, 3, "上课提醒", "提前 10 分钟", null);
        CompoundButton toggle = ui.toggle(active.reminders, "上课前 10 分钟提醒");
        toggle.setOnCheckedChangeListener((button, enabled) -> {
            if (enabled == active.reminders) return;
            setReminder(enabled);
            // Permission requests and denials leave the previous value in effect.
            if (button.isChecked() != active.reminders) button.setChecked(active.reminders);
        });
        reminder.addView(toggle);
        ui.clickable(reminder, 8, v -> toggle.performClick());
        LinearLayout data = ui.group(page, "课程数据");
        setting(data, R.drawable.ic_tray, 0, "导入 / 重新同步", "", v -> importCourses.run());
        setting(data, R.drawable.ic_record, 7, "最近导入记录", "", v -> history());
        ui.foot(page, "课表和备注只保存在这台设备上。");
    }

    private LinearLayout setting(LinearLayout group, int icon, int key, String text, String note,
                                 View.OnClickListener click) {
        LinearLayout row = ui.row(group, icon, text, note, click);
        ImageView mark = (ImageView) row.getChildAt(0);
        mark.setLayoutParams(new LinearLayout.LayoutParams(ui.dp(31), ui.dp(31)));
        ui.round(mark, ui.paper[key], 8);
        ui.pad(mark, 5, 5);
        mark.setColorFilter(ui.text[key]);
        return row;
    }

    private void choose(List<ScheduleDb.Term> items) {
        Sheet sheet = new Sheet(ui, "切换学期", "关闭", null);
        LinearLayout terms = ui.group(sheet.body, "");
        for (ScheduleDb.Term t : items) {
            LinearLayout term = ui.row(terms, 0, t.name, "开学周一 · " + DATE.format(LocalDate.ofEpochDay(t.monday)), null);
            if (t.active) term.addView(ui.icon(R.drawable.ic_check, 23, ui.accent));
            term.setSelected(t.active);
            ui.clickable(term, 10, v -> {
                sheet.dismiss();
                if (!t.active) select(t);
            });
        }
        ui.row(ui.group(sheet.body, ""), R.drawable.ic_plus, "新建学期", "", v -> {
            sheet.dismiss();
            edit(new ScheduleDb.Term());
        });
        sheet.show();
    }

    void setReminder(boolean enabled) {
        if (enabled == active.reminders) return;
        if (enabled && android.os.Build.VERSION.SDK_INT >= 33 &&
                ui.a.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) !=
                        android.content.pm.PackageManager.PERMISSION_GRANTED) {
            ui.a.requestPermissions(new String[]{android.Manifest.permission.POST_NOTIFICATIONS}, Reminders.REQUEST);
            return;
        }
        if (enabled && !ui.a.getSystemService(android.app.NotificationManager.class).areNotificationsEnabled()) {
            ui.toast("请先在系统设置中允许通知");
            return;
        }
        active.reminders = enabled;
        select(active);
        ui.toast(active.reminders ? "已开启，省电模式下可能延迟" : "已关闭本学期提醒");
    }

    private void history() {
        ui.task(() -> db.history(active.id), logs -> {
            Sheet sheet = new Sheet(ui, "最近导入记录", "关闭", null);
            ui.foot(sheet.body, active.name);
            if (logs.isEmpty()) ui.foot(sheet.body, "这个学期还没有导入记录。");
            else {
                LinearLayout rows = ui.group(sheet.body, "");
                java.text.DateFormat format = new java.text.SimpleDateFormat("yyyy/M/d HH:mm", java.util.Locale.CHINA);
                for (ScheduleDb.ImportRecord log : logs) {
                    ui.row(rows, 0, log.source + "  ·  " + format.format(new java.util.Date(log.created)),
                            (log.replaced ? "替换写入 " : "合并新增 ") + log.added + " 项，跳过重复 "
                                    + (log.total - log.added) + " 项", null);
                }
            }
            sheet.show();
        });
    }

    private void times() {
        Sheet sheet = new Sheet(ui, "节次时间", "取消", "保存");
        ui.foot(sheet.body, "按 08:00-08:45 的格式填写，各节时间不能重叠。");
        LinearLayout form = ui.group(sheet.body, "");
        String[] times = active.times.split("\n");
        EditText[] fields = new EditText[times.length];
        for (int i = 0; i < times.length; i++) {
            fields[i] = ui.field(form,"第 " + (i + 1) + " 节",times[i],11,false);
            fields[i].setInputType(android.text.InputType.TYPE_CLASS_DATETIME);
        }
        sheet.submit.setOnClickListener(v -> {
            for (int i = 0; i < times.length; i++) times[i] = value(fields[i]);
            String result = String.join("\n", times);
            if (!Rules.validTimes(result)) { ui.toast("请按 08:00-08:45 填写，时间不能重叠"); return; }
            active.times = result;
            sheet.dismiss();
            select(active);
        });
        sheet.show();
    }

    void edit(ScheduleDb.Term t) {
        Sheet sheet = new Sheet(ui, t.id == 0 ? "新建学期" : "编辑学期", "取消", "保存");
        LinearLayout form = ui.group(sheet.body, "");
        EditText name = ui.field(form, "学期名称", t.id == 0 ? "" : t.name, 36, false);
        name.setHint("如 2026–2027 第1学期");
        LocalDate[] monday = {LocalDate.ofEpochDay(t.monday)};
        ui.line(form, 15);
        LinearLayout dateRow = ui.box(ui.scale < 1.4f, 0);
        dateRow.setPadding(ui.dp(15), 0, ui.dp(5), 0);
        ui.add(form, dateRow, 0);
        TextView label = ui.label("开学周一", 16, ui.ink, false);
        if (dateRow.getOrientation() == LinearLayout.HORIZONTAL) ui.flex(dateRow, label, 0);
        else ui.add(dateRow, label, 12);
        Button date = ui.action(DATE.format(monday[0]), ui.accent, false, null);
        dateRow.addView(date);
        CalendarView picker = new CalendarView(ui.a);
        picker.setFirstDayOfWeek(java.util.Calendar.MONDAY);
        picker.setDate(monday[0].atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli(), false, true);
        picker.setOnDateChangeListener((view, year, month, day) -> {
            monday[0] = LocalDate.of(year, month + 1, day).with(DayOfWeek.MONDAY);
            date.setText(DATE.format(monday[0]));
            picker.setDate(monday[0].atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli(), false, true);
        });
        date.setOnClickListener(v -> picker.setVisibility(picker.getVisibility() == View.VISIBLE ? View.GONE : View.VISIBLE));
        ui.add(form, picker, 0);
        ui.foot(sheet.body, "选择第一周内的任意日期，自动对齐到周一。");
        sheet.submit.setOnClickListener(v -> {
            if (value(name).isEmpty()) { name.setError("请填写学期名称"); return; }
            ScheduleDb.Term changed = new ScheduleDb.Term();
            changed.id = t.id;
            changed.times = t.times;
            changed.reminders = t.reminders;
            changed.name = value(name);
            changed.monday = monday[0].toEpochDay();
            sheet.dismiss();
            select(changed);
        });
        sheet.show();
    }

    private void select(ScheduleDb.Term t) {
        ui.task(() -> { db.activate(t); return true; }, ok -> done.run());
    }
}
