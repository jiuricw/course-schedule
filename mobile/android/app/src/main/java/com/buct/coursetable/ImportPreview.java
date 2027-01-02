package com.buct.coursetable;

import android.view.View;
import android.widget.*;
import org.json.JSONArray;
import org.json.JSONObject;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

final class ImportPreview {
    private final Ui ui;
    private final ScheduleDb.Store db;
    private final ArrayList<Course> courses;
    private final String source, termName;
    private final Runnable done, retry;
    private TextView progress;
    private boolean changed;
    private Sheet dialog;
    private Button save, retryButton;
    private LinearLayout rows;
    private CompoundButton replace;
    private ScheduleDb.Term term;

    ImportPreview(Ui ui, List<Course> list, String source, String termName, Runnable done) {
        this(ui,list,source,termName,done,null);
    }

    ImportPreview(Ui ui, List<Course> list, String source, String termName, Runnable done, Runnable retry) {
        this.ui = ui;
        this.retry = retry;
        this.courses = new ArrayList<>(list);
        this.source = source;
        this.termName = termName;
        this.done = done;
        db = ScheduleDb.open(ui.a);
    }

    static ArrayList<Course> parse(JSONObject result) throws Exception {
        JSONArray items = result.getJSONArray("courses");
        if (items.length() > 300 || items.length() == 0) throw new IllegalArgumentException();
        ArrayList<Course> list = new ArrayList<>();
        for (int i = 0; i < items.length(); i++) {
            JSONObject obj = items.getJSONObject(i);
            Course c = new Course();
            c.name = obj.optString("name", "").trim();
            c.teacher = obj.optString("teacher", "").trim();
            c.location = obj.optString("location", "").trim();
            c.note = obj.optString("note", "").trim();
            c.weekday = integer(obj.opt("weekday"));
            c.start = integer(obj.opt("start"));
            c.end = integer(obj.opt("end"));
            JSONArray weeks = obj.optJSONArray("weeks");
            if (weeks != null && weeks.length() <= Rules.MAX_WEEK) {
                StringBuilder w = new StringBuilder();
                for (int j = 0; j < weeks.length(); j++) {
                    if (j > 0) w.append(',');
                    w.append(integer(weeks.opt(j)));
                }
                c.weeks = Rules.weeks(w.toString());
            }
            c.review = obj.optBoolean("review");
            list.add(c);
        }
        return list;
    }

    // Files accept the documented array format only. WebView also supplies
    // a bounded week expression, independent of the school's array helpers.
    static ArrayList<Course> parseWeb(JSONObject result) throws Exception {
        ArrayList<Course> courses = parse(result);
        JSONArray rows = result.getJSONArray("courses");
        for (int i = 0; i < courses.size(); i++) {
            Course course = courses.get(i);
            JSONObject row = rows.getJSONObject(i);
            String textWeeks = webWeeks(row.opt("weekText"));
            if (course.weeks.isEmpty()) course.weeks = webWeeks(row.opt("weeks"));
            if (!course.weeks.isEmpty() && !textWeeks.isEmpty() && !course.weeks.equals(textWeeks)) {
                // Conflicting representations must never become the union of two schedules.
                course.weeks = "";
                course.review = true;
                continue;
            }
            if (course.weeks.isEmpty()) course.weeks = textWeeks;
            if (!course.weeks.isEmpty() && row.optBoolean("weekOnly")) course.review = false;
        }
        return courses;
    }

    private static String webWeeks(Object value) {
        if (!(value instanceof String)) return "";
        String text = ((String) value).trim();
        if (text.length() > 512) return "";
        if (text.startsWith("[") && text.endsWith("]")) text = text.substring(1, text.length() - 1);
        return Rules.weeks(text);
    }

    private static int integer(Object value) {
        if (value instanceof Number) {
            Number number = (Number) value;
            int integer = number.intValue();
            return number.doubleValue() == integer ? integer : 0;
        }
        if (value instanceof String && ((String) value).matches("[0-9]{1,2}")) return Integer.parseInt((String)value);
        return 0;
    }

    void show() {
        if (courses.isEmpty()) { ui.toast("没有识别到有效课程，原课表已保留"); return; }
        ui.task(db::current, selected -> {
            term = selected;
            dialog = new Sheet(ui, "导入预览", "取消", null);
            LinearLayout form = dialog.body;
            String info = source + (termName.isEmpty() ? "" : "  ·  " + termName)
                    + "\n保存到「" + term.name + "」  ·  首周 " + LocalDate.ofEpochDay(term.monday);
            ui.foot(form, info);
            progress = ui.label("", 14, ui.positive, true);
            ui.pad(progress, 12, 0);
            ui.add(form, progress, 7);
            LinearLayout option = ui.row(ui.group(form, ""), 0, "替换本学期全部课程", "默认合并去重，保留已有备注", null);
            replace = ui.toggle(false, "替换本学期全部课程与备注");
            option.addView(replace);
            ui.clickable(option, 12, v -> { if (replace.isEnabled()) replace.performClick(); });
            TextView explanation = (TextView) ((LinearLayout) option.getChildAt(0)).getChildAt(1);
            replace.setOnCheckedChangeListener((button, checked) -> {
                explanation.setText(checked ? "这会删除本学期原有的课程与备注" : "默认合并去重，保留已有备注");
                explanation.setTextColor(checked ? ui.danger : ui.muted);
            });
            rows = ui.box(false, 0);
            ui.add(form, rows, 0);
            ui.line(dialog.footer, 0);
            LinearLayout actions = ui.box(true, 0);
            ui.pad(actions, 16, 10);
            ui.add(dialog.footer, actions, 0);
            retryButton = ui.action("重新识别", ui.accent, true, v -> reRead());
            actions.addView(retryButton);
            save = ui.button("确认保存", true, v -> confirm());
            ui.flex(actions, save, 0);
            draw();
            dialog.show();
        });
    }

    private void draw() {
        rows.removeAllViews();
        int unresolved = 0, missingWeeks = 0;
        for (int i = 0; i < courses.size(); i++) {
            int index = i;
            Course c = courses.get(i);
            boolean pending = c.problem() != null || c.review;
            if (pending) unresolved++;
            if (c.weeks.isEmpty()) missingWeeks++;
            LinearLayout card = ui.group(rows, "");
            card.setPadding(ui.dp(15), ui.dp(4), ui.dp(12), ui.dp(13));
            LinearLayout top = ui.box(ui.scale <= 1.3f && ui.width() >= 350, 0);
            ui.add(card, top, 0);
            TextView name = ui.label(c.name.isEmpty() ? "未命名课程" : c.name, 17, pending ? ui.danger : ui.ink, true);
            LinearLayout actions = ui.box(true, 0);
            if (top.getOrientation() == LinearLayout.HORIZONTAL) ui.flex(top, name, 0);
            else ui.add(top, name, 9);
            top.addView(actions);
            ui.clickable(card, 16, v -> {
                dialog.hide();
                Sheet editor = ui.edit(c, updated -> { courses.set(index, updated); changed = true; draw(); });
                editor.setOnDismissListener(d -> resumePreview());
            });
            Button edit = ui.action(pending ? "核对并编辑" : "修改", ui.accent, false, v -> card.performClick());
            edit.setTextSize(14);
            edit.setMinimumWidth(ui.dp(48));
            actions.addView(edit);
            Button remove = ui.action("移除", ui.muted, false, v -> { courses.remove(index); changed = true; draw(); });
            remove.setTextSize(14);
            remove.setMinimumWidth(ui.dp(48));
            actions.addView(remove);
            ui.add(card, ui.label(c.slotLabel(), 14, ui.muted, false), 0);
            ui.add(card, ui.label(c.weekLabel(), 15, c.weeks.isEmpty() ? ui.danger : ui.ink, true), 4);
            ui.add(card, ui.label(c.where() + (c.note.isEmpty() ? "" : "\n" + c.note), 14, ui.muted, false), 4);
        }
        dialog.heading.setText(ui.a.getString(R.string.preview_count, courses.size()));
        int ready = courses.size() - unresolved;
        boolean web = retry != null;
        if (web) {
            String summary = "已读到周次 " + (courses.size() - missingWeeks) + " / " + courses.size() + " 项";
            if (missingWeeks > 0) summary += "\n可点「重新识别」，或取消预览后切换教务页的「列表」再识别。";
            if (unresolved > 0 && ready > 0) summary += "\n可先保存完整课程，待确认项会跳过。";
            progress.setText(summary);
        } else {
            progress.setText(unresolved == 0 ? "核对后即可保存" : "请核对或移除待确认项。");
        }
        if (unresolved > 0) progress.append("  " + unresolved + " 项待确认");
        if (courses.isEmpty()) progress.setText("已移除所有课程，本次不会写入课表。");
        retryButton.setVisibility(web && (missingWeeks > 0 || courses.isEmpty()) ? View.VISIBLE : View.GONE);
        progress.setTextColor(unresolved == 0 ? ui.positive : ui.danger);
        if (unresolved > 0 || courses.isEmpty()) replace.setChecked(false);
        replace.setEnabled(unresolved == 0 && !courses.isEmpty());
        replace.setAlpha(replace.isEnabled() ? 1f : .45f);
        save.setText(web && unresolved > 0 && ready > 0 ? "只保存 " + ready + " 项" : "确认保存");
        save.setEnabled(ready > 0 && (web || unresolved == 0));
        save.setAlpha(save.isEnabled() ? 1f : .55f);
    }

    private void resumePreview() {
        if (!ui.a.isDestroyed() && !ui.a.isFinishing()) dialog.show();
    }
    private void ask(String title, String message, String label, boolean destructive, Runnable next) {
        dialog.hide();
        ui.confirm(title, message, label, destructive, next).setOnCancelListener(d -> resumePreview());
    }
    private void reRead() {
        Runnable reload = () -> { dialog.dismiss(); retry.run(); };
        if (!changed) { reload.run(); return; }
        ask("重新识别当前课表？", "本次预览的修改会丢失，已保存的课表不受影响。", "继续", true, reload);
    }
    private void confirm() {
        ArrayList<Course> ready = new ArrayList<>();
        for (Course c : courses) if (c.problem() == null && !c.review) ready.add(c);
        if (ready.isEmpty()) return;
        if (ready.size() < courses.size()) {
            if (retry == null) return;
            ask("仅合并 " + ready.size() + " 项完整课程？", "还有 " + (courses.size()-ready.size()) + " 项待确认，本次不保存。"
                    + "已有课程和备注会保留，保存后可以留在教务页重新识别。", "确认合并", false, () -> save(ready, false));
        } else if (replace.isChecked()) {
            ask("替换「" + term.name + "」？", "原有课程和备注将被删除，其他学期不受影响。",
                    "确认替换", true, () -> save(ready, true));
        } else save(ready,false);
    }
    private void save(List<Course> ready, boolean overwrite) {
        dialog.dismiss();
        ui.task(() -> db.apply(term.id, ready, source, overwrite), added -> {
            String message = "已保存 " + added + " 项，跳过重复 " + (ready.size() - added) + " 项";
            if (ready.size() < courses.size()) {
                ui.toast(message + "，另有 " + (courses.size() - ready.size()) + " 项待确认");
                return;
            }
            ui.toast(message);
            done.run();
        });
    }
}
