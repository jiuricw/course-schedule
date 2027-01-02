package com.buct.coursetable;

import android.app.Activity;
import android.content.Intent;
import android.content.res.Configuration;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.*;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.List;
import static android.view.ViewGroup.LayoutParams.*;

/** The home screen renders only local Room data. The school browser is a separate activity. */
public class MainActivity extends Activity {
    private static final int AGENDA = 0, WEEK = 1, SETTINGS = 2;
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("M月d日");
    private Ui ui;
    private ScheduleDb.Store db;
    private ScheduleDb.Term term;
    private int week, day, generation, tab = WEEK, gridY;
    private LinearLayout root, main;
    private ScrollView gridScroll;
    private long savedTerm;

    @Override public void onCreate(Bundle saved) {
        super.onCreate(saved);
        ui = new Ui(this);
        root = ui.box(true, 0);
        main = ui.box(false, 0);
        setContentView(root);
        db = ScheduleDb.open(this);
        if (saved != null) {
            week = saved.getInt("week");
            day = saved.getInt("day");
            tab = saved.getInt("tab", WEEK);
            gridY = saved.getInt("offset");
            savedTerm = saved.getLong("term");
        }
        // Discard the obsolete WebView-to-website handoff if upgrading an old install.
        getSharedPreferences("course_table", MODE_PRIVATE).edit().remove("extracted").apply();
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        state.putInt("week", week);
        state.putInt("day", day);
        state.putInt("tab", tab);
        state.putLong("term", term == null ? savedTerm : term.id);
        state.putInt("offset", gridScroll == null ? gridY : gridScroll.getScrollY());
        super.onSaveInstanceState(state);
    }

    @Override public void onConfigurationChanged(Configuration config) {
        super.onConfigurationChanged(config);
        refresh();
    }
    @Override protected void onResume() {
        super.onResume();
        refresh();
        Reminders.refresh(this);
    }

    private void refresh() {
        int serial = ++generation;
        ui.task(db::current, selected -> {
            if (serial != generation) return;
            if ((savedTerm != 0 && savedTerm != selected.id) || (term != null && term.monday != selected.monday)) resetTerm();
            term = selected;
            savedTerm = term.id;
            if (week == 0) week = Math.max(1, Math.min(Rules.MAX_WEEK, term.currentWeek()));
            int w = week, d = tab == AGENDA ? day : 0;
            ui.task(() -> new Page(db.courseNames(selected.id), db.courses(selected.id, w, d)), page -> {
                if (generation == serial) draw(page);
            });
        });
    }

    private void resetTerm() {
        week = day = gridY = 0;
        gridScroll = null;
    }

    private static final class Page {
        final List<String> names;
        final List<Course> rows;
        Page(List<String> names, List<Course> rows) { this.names = names; this.rows = rows; }
    }

    private void draw(Page page) {
        if (gridScroll != null) gridY = gridScroll.getScrollY();
        gridScroll = null;
        ui.colorsForTerm(page.names);
        root.removeAllViews();
        main.removeAllViews();
        root.addView(main, new LinearLayout.LayoutParams(0, MATCH_PARENT, 1));
        main.setBackgroundColor(tab == SETTINGS ? ui.grouped : ui.surface);
        getWindow().setStatusBarColor(tab == SETTINGS ? ui.grouped : ui.surface);
        if (tab == SETTINGS) {
            ScrollView list = scroll(main);
            LinearLayout content = readingColumn(list, 16);
            new TermSettings(ui, db, term, this::saved).draw(content, this::importCourses);
        } else {
            toolbar();
            ui.line(main, 0);
            LocalDate monday = LocalDate.ofEpochDay(term.monday).plusWeeks(week - 1);
            WeekView view = new WeekView(ui, monday, term.times.split("\n"));
            WeekView.SwipeArea area = new WeekView.SwipeArea(this);
            area.onWeekChange(by -> go(week + by));
            main.addView(area, new LinearLayout.LayoutParams(MATCH_PARENT, 0, 1));
            ui.add(area, view.dates(tab == WEEK, day, d -> {
                day = tab == AGENDA && day == d ? 0 : d;
                tab = AGENDA;
                refresh();
            }), 0);
            ui.line(area, 0);
            ScrollView list = scroll(area);
            if (page.rows.isEmpty()) {
                empty(list, page.names.isEmpty());
            } else if (tab == WEEK) {
                gridScroll = list;
                list.addView(view.grid(page.rows, items -> {
                    if (items.size() == 1) detail(items.get(0));
                    else showCourses("重叠课程", items);
                }));
                list.post(() -> { if (list == gridScroll) list.scrollTo(0, gridY); });
            } else agenda(list, page.rows, monday);
        }
        navigation();
    }

    private ScrollView scroll(LinearLayout parent) {
        ScrollView list = new ScrollView(this);
        list.setFillViewport(true);
        list.setVerticalScrollBarEnabled(false);
        parent.addView(list, new LinearLayout.LayoutParams(MATCH_PARENT, 0, 1));
        return list;
    }
    private LinearLayout readingColumn(ScrollView scroll, int margin) {
        LinearLayout content = ui.box(false, 0);
        int inset = ui.dp(Math.max(margin, (ui.contentWidth() - 600) / 2));
        content.setPadding(inset, ui.dp(8), inset, ui.dp(20));
        scroll.addView(content);
        return content;
    }
    private void toolbar() {
        LinearLayout bar = ui.box(true, 0);
        ui.pad(bar, 5, ui.rail() ? 0 : 7);
        bar.addView(ui.iconButton(R.drawable.ic_courses, "全部课程", false, v -> allCourses()));
        LinearLayout title = ui.box(ui.rail(), 0);
        title.setGravity(Gravity.CENTER_VERTICAL);
        title.setMinimumHeight(ui.dp(50));
        ui.flex(bar, title, 2);
        LinearLayout top = ui.box(true, 0);
        boolean compact = ui.width() < 380 && ui.scale > 1.4f;
        top.addView(ui.label("第" + week + "周", compact ? 18 : 22, ui.swatch, true));
        LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(ui.dp(17), ui.dp(17));
        cp.leftMargin = ui.dp(5);
        top.addView(ui.icon(R.drawable.ic_down, 17, ui.ink), cp);
        TextView subtitle = ui.oneLine(term.name, 13, ui.muted, false);
        if (ui.rail()) {
            title.addView(top);
            ui.flex(title, subtitle, 12);
        } else {
            ui.add(title, top, 0);
            ui.add(title, subtitle, 1);
        }
        title.setContentDescription("选择周次，第" + week + "周，" + term.name);
        ui.clickable(title, 12, v -> weekPicker());
        int current = term.currentWeek();
        if (week != current && current >= 1 && current <= Rules.MAX_WEEK) {
            if (compact) {
                ImageButton back = ui.iconButton(R.drawable.ic_calendar, "本周", false, v -> go(current));
                back.setColorFilter(ui.accent);
                bar.addView(back);
            } else {
                Button back = ui.action("本周", ui.accent, true, v -> go(current));
                ui.pad(back, 5, 0);
                back.setMinimumWidth(ui.dp(48));
                bar.addView(back);
            }
        }
        bar.addView(ui.iconButton(R.drawable.ic_tray, "导入课表", false, v -> importCourses()));
        bar.addView(ui.iconButton(R.drawable.ic_plus, "添加课程", true, v -> newCourse()));
        ui.add(main, bar, 0);
    }

    private void navigation() {
        boolean rail = ui.rail();
        LinearLayout nav = ui.box(!rail, 0);
        nav.setBackgroundColor(ui.surface);
        if (rail) {
            nav.setGravity(Gravity.CENTER);
            root.addView(nav, 0, new LinearLayout.LayoutParams(ui.dp(72), MATCH_PARENT));
            View rule = new View(this);
            rule.setBackgroundColor(ui.rule);
            root.addView(rule, 1, new LinearLayout.LayoutParams(Math.max(1,ui.dp(1) / 2), MATCH_PARENT));
        } else {
            ui.line(main, 0);
            ui.pad(nav, Math.max(0, (ui.width() - 580) / 2), 0);
            ui.add(main, nav, 0);
        }
        int[] outline = {R.drawable.ic_agenda, R.drawable.ic_calendar, R.drawable.ic_settings};
        int[] filled = {R.drawable.ic_agenda_on, R.drawable.ic_calendar_on, R.drawable.ic_settings_on};
        String[] labels = {"日程", "课表", "设置"};
        for (int i = 0; i < labels.length; i++) {
            final int index = i;
            boolean selected = tab == i;
            int color = selected ? ui.ink : ui.muted;
            LinearLayout item = ui.box(false, 0);
            item.setGravity(Gravity.CENTER);
            item.setMinimumHeight(ui.dp(58));
            ui.pad(item, 0, 5);
            item.addView(ui.icon(selected ? filled[i] : outline[i], 25, color));
            TextView t = ui.label(labels[i], 11, color, selected);
            t.setGravity(Gravity.CENTER);
            ui.add(item, t, 2);
            item.setContentDescription(labels[i]);
            item.setSelected(selected);
            ui.clickable(item, 16, v -> {
                if (tab == WEEK && index == WEEK && gridScroll != null) {
                    gridScroll.smoothScrollTo(0, 0);
                    return;
                }
                tab = index;
                day = 0;
                refresh();
            });
            if (rail) ui.add(nav, item, i == 0 ? 0 : 7);
            else ui.flex(nav, item, 0);
        }
    }

    private void empty(ScrollView list, boolean firstRun) {
        LinearLayout content = readingColumn(list, 28);
        content.setGravity(Gravity.CENTER);
        ImageView calendar = ui.icon(R.drawable.ic_calendar, 62, ui.swatch);
        content.addView(calendar);
        TextView title = ui.label(firstRun ? "我的第一张课表" : day > 0 ? "这天没有课" : "这周没有课", 22, ui.ink, true);
        title.setGravity(Gravity.CENTER);
        ui.add(content, title, 18);
        TextView info = ui.label(firstRun ? "先设置开学日期，再从教务系统导入。\n课表保存在手机上，离线也能查看。"
                : day > 0 ? "可以点其他日期，或查看本周日程。" : "左右滑动换周，或查看本学期的全部课程。", 15, ui.muted, false);
        info.setLineSpacing(ui.dp(3), 1);
        info.setGravity(Gravity.CENTER);
        ui.add(content, info, 10);
        Button primary = ui.button(firstRun ? "导入课表" : day > 0 ? "本周日程" : "全部课程", true, v -> {
            if (firstRun) importCourses();
            else if (day > 0) { day = 0; refresh(); }
            else allCourses();
        });
        primary.setMinWidth(ui.dp(164));
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT);
        p.topMargin = ui.dp(24);
        content.addView(primary, p);
        content.addView(ui.action("设置开学日期", ui.accent, false, v ->
                new TermSettings(ui, db, term, this::saved).edit(term)));
    }

    private void agenda(ScrollView list, List<Course> rows, LocalDate first) {
        LinearLayout content = readingColumn(list, 18);
        String[] times = term.times.split("\n");
        int last = 0;
        for (Course c : rows) {
            if (last != c.weekday) {
                last = c.weekday;
                LocalDate date = first.plusDays(last - 1);
                TextView title = ui.label((date.equals(LocalDate.now()) ? "今天" : Rules.day(last)) + "   "
                        + DATE.format(date), 18, ui.ink, true);
                ui.add(content, title, last == rows.get(0).weekday ? 9 : 22);
            }
            LinearLayout card = ui.box(true, 0);
            card.setMinimumHeight(ui.dp(82));
            TextView time = ui.label(WeekPlan.time(times, c.start, c.end).replace("–","\n"), 14, ui.muted, false);
            time.setLineSpacing(ui.dp(4), 1);
            ui.pad(time, 3, 0);
            card.addView(time);
            LinearLayout text = ui.box(false, 13);
            int tint = ui.tint(c);
            ui.round(text, ui.paper[tint], 14);
            ui.flex(card, text, 13);
            ui.add(text, ui.label(c.name, 17, ui.text[tint], true), 0);
            ui.add(text, ui.label("第" + c.start + (c.end == c.start ? "" : "–" + c.end) + "节  ·  " + c.where(),
                    14, ui.text[tint], false), 5);
            if (!c.note.isEmpty()) ui.add(text, ui.label(c.note, 14, ui.text[tint], false), 5);
            ui.clickable(card, 14, v -> detail(c));
            ui.add(content, card, 8);
        }
    }

    private void weekPicker() {
        Sheet sheet = new Sheet(ui, "选择周次", "关闭", null);
        LocalDate start = LocalDate.ofEpochDay(term.monday).plusWeeks(week - 1);
        LinearLayout controls = ui.box(true, 0);
        ui.add(sheet.body, controls, 0);
        Button prev = ui.action("上周", ui.accent, true, v -> { sheet.dismiss(); go(week - 1); });
        Button next = ui.action("下周", ui.accent, true, v -> { sheet.dismiss(); go(week + 1); });
        prev.setEnabled(week > 1);
        next.setEnabled(week < Rules.MAX_WEEK);
        controls.addView(prev);
        TextView range = ui.label(DATE.format(start) + " – " + DATE.format(start.plusDays(6)), 15, ui.ink, true);
        range.setGravity(Gravity.CENTER);
        ui.flex(controls, range, 0);
        controls.addView(next);
        WeekNumbers numbers = new WeekNumbers(ui, sheet.body, n -> { sheet.dismiss(); go(n); });
        numbers.showWeeks(String.valueOf(week));
        int current = term.currentWeek();
        LinearLayout actions = ui.group(sheet.body, "");
        if (current >= 1 && current <= Rules.MAX_WEEK && week != current)
            ui.row(actions, R.drawable.ic_calendar, "切回本周", "第" + current + "周", v -> {
                sheet.dismiss();
                go(current);
            });
        ui.row(actions, R.drawable.ic_settings, "学期设置", term.name, v -> {
            sheet.dismiss();
            tab = SETTINGS;
            refresh();
        });
        sheet.show();
    }

    private void go(int target) {
        if (target < 1 || target > Rules.MAX_WEEK) { ui.toast("可查看第 1–30 周"); return; }
        week = target;
        refresh();
    }
    private void allCourses() {
        long id = term.id;
        ui.task(() -> db.courses(id, 0, 0), items -> {
            if (term.id == id) showCourses("全部课程", items);
        });
    }
    private void showCourses(String title, List<Course> items) {
        Sheet sheet = new Sheet(ui, title, "关闭", null);
        if (items.isEmpty()) {
            ui.foot(sheet.body, "本学期还没有课程");
            ui.add(sheet.body, ui.button("导入课表", true, v -> { sheet.dismiss(); importCourses(); }), 16);
        } else {
            ui.foot(sheet.body, term.name + "  ·  " + items.size() + " 项");
            LinearLayout group = ui.group(sheet.body, "");
            for (Course c : items) {
                ui.row(group, 0, c.name, c.when() + "\n" + c.where(), v -> {
                    sheet.dismiss();
                    detail(c);
                });
            }
        }
        sheet.show();
    }

    private void newCourse() {
        Course c = new Course();
        c.termId = term.id;
        c.weekday = day == 0 ? LocalDate.now().getDayOfWeek().getValue() : day;
        c.start = 1;
        c.end = 2;
        c.weeks = String.valueOf(week);
        edit(c);
    }
    private void edit(Course c) {
        ui.edit(c, changed -> ui.task(() -> { db.save(changed); return changed; }, saved -> {
            day = day == 0 ? 0 : saved.weekday;
            if (!("," + saved.weeks + ",").contains("," + week + ",")) week = Integer.parseInt(saved.weeks.split(",")[0]);
            if (tab == WEEK && (saved.start != c.start || c.id == 0)) {
                WeekView view = new WeekView(ui, LocalDate.ofEpochDay(term.monday), term.times.split("\n"));
                gridY = view.offset(saved.start);
                gridScroll = null;
            }
            saved();
        }));
    }
    private void saved() {
        refresh();
        Reminders.refresh(this);
    }
    private void detail(Course c) {
        Sheet sheet = new Sheet(ui, "课程详情", "关闭", "编辑");
        int key = ui.tint(c);
        LinearLayout hero = ui.box(false, 18);
        ui.round(hero, ui.paper[key], 17);
        ui.add(hero, ui.label(c.name, 22, ui.text[key], true), 0);
        ui.add(hero, ui.label(c.slotLabel() + "  ·  " + WeekPlan.time(term.times.split("\n"), c.start, c.end),
                15, ui.text[key], false), 7);
        ui.add(sheet.body, hero, 8);
        LinearLayout group = ui.group(sheet.body, "");
        ui.row(group, R.drawable.ic_pin, c.location.isEmpty() ? "教室未填" : c.location, "", null);
        ui.row(group, R.drawable.ic_person, c.teacher.isEmpty() ? "教师未填" : c.teacher, "", null);
        ui.row(group, R.drawable.ic_calendar, c.weekLabel(), "", null);
        if (!c.note.isEmpty()) ui.row(group, R.drawable.ic_doc, c.note, "", null);
        ui.foot(sheet.body, "来源 · " + c.source);
        Button remove = ui.action("删除课程", ui.danger, false, v -> {
            sheet.dismiss();
            ui.confirm("删除课程？", c.name + "\n" + c.when() + "\n这条安排的所有上课周和备注都会移除。",
                    "删除", true, () -> ui.task(() -> { db.delete(c.termId, c.id); return true; }, ok -> saved()));
        });
        ui.round(remove, ui.panel, 15);
        ui.add(sheet.body, remove, 16);
        sheet.submit.setOnClickListener(v -> { sheet.dismiss(); edit(c); });
        sheet.show();
    }
    private void importCourses() {
        new Imports(ui, this::imported).show(term.name);
    }
    private void imported() {
        tab = WEEK;
        day = gridY = 0;
        gridScroll = null;
        saved();
    }

    @Override public void onBackPressed() {
        if (tab == WEEK) super.onBackPressed();
        else {
            tab = WEEK;
            day = 0;
            refresh();
        }
    }
    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request == Imports.SCHOOL && result == RESULT_OK) { imported(); return; }
        if (result == RESULT_OK && data != null && (request == Imports.PHOTO || request == Imports.JSON))
            new Imports(ui,this::imported).chosen(request,data.getData());
    }
    @Override public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grants) {
        super.onRequestPermissionsResult(requestCode,permissions,grants);
        if (requestCode != Reminders.REQUEST || term == null) return;
        if (grants.length > 0 && grants[0] == android.content.pm.PackageManager.PERMISSION_GRANTED) {
            new TermSettings(ui,db,term,this::saved).setReminder(true);
        } else ui.toast("未授权通知，提醒保持关闭");
    }
}
