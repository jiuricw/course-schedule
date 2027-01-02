package com.buct.coursetable;

import android.app.Instrumentation;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Rect;
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import androidx.room.Room;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import java.io.File;
import java.io.FileOutputStream;
import java.lang.reflect.Field;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import static org.junit.Assert.*;

/** No login, network, or modification of an installed timetable. Every test owns a fresh Room. */
@RunWith(AndroidJUnit4.class)
public class HomeFlowTest {
    private final Instrumentation app = InstrumentationRegistry.getInstrumentation();
    private MainActivity activity;
    private Field singleton;
    private Object saved;
    private ScheduleDb isolated;
    private ScheduleDb.Store store;
    private ScheduleDb.Term term;

    @Before public void setup() throws Exception {
        singleton = ScheduleDb.class.getDeclaredField("instance");
        singleton.setAccessible(true);
        saved = singleton.get(null);
        isolated = Room.inMemoryDatabaseBuilder(app.getTargetContext(), ScheduleDb.class).build();
        singleton.set(null, isolated);
        store = isolated.store();
        term = store.current();
    }
    @After public void finish() throws Exception {
        if (activity != null) app.runOnMainSync(activity::finish);
        app.waitForIdleSync();
        ScheduleDb.IO.submit(() -> {}).get(5, TimeUnit.SECONDS);
        singleton.set(null, saved);
        isolated.close();
    }
    private void lesson(String name, int weekday, int start, int end, String room, String weeks) {
        Course c = new Course();
        c.termId = term.id;
        c.name = name;
        c.weekday = weekday;
        c.start = start;
        c.end = end;
        c.location = room;
        c.teacher = "林老师";
        c.weeks = Rules.weeks(weeks);
        store.save(c);
    }
    private void schedule() {
        term.monday = LocalDate.now().with(DayOfWeek.MONDAY).minusWeeks(13).toEpochDay();
        term.name = "2026–2027 第1学期";
        store.activate(term);
        lesson("数据结构", 1,1,2,"理科楼 A302","1-16");
        lesson("高等数学", 3,1,3,"博学楼 B204","1-18");
        lesson("数字媒体设计", 2,3,5,"艺术楼 506","1-16(双)");
        lesson("概率论", 4,4,5,"明德楼 201","1-16");
        lesson("大学物理", 5,1,3,"实验楼 C108","1-16");
        lesson("计算机网络", 2,7,9,"信息楼 203","1-18");
        lesson("羽毛球", 3,6,7,"体育馆","1-16");
        lesson("建筑史", 5,6,8,"文科楼 315","1-14");
        lesson("工程制图", 1,5,7,"工科楼 407","1-18");
        lesson("高等数学", 4,8,9,"博学楼 B204","1-16");
        lesson("跨专业选修与创新实践", 6,11,13,"综合楼 101","1-18(单)");
    }

    private void open() {
        activity = (MainActivity) app.startActivitySync(new Intent(app.getTargetContext(), MainActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        app.waitForIdleSync();
        await("选择周次");
    }

    private AccessibilityNodeInfo node(String text, boolean tap, boolean edit) {
        AccessibilityNodeInfo root = app.getUiAutomation().getRootInActiveWindow();
        if (root == null || !app.getTargetContext().getPackageName().contentEquals(root.getPackageName())) return null;
        List<AccessibilityNodeInfo> matches = root.findAccessibilityNodeInfosByText(text);
        for (boolean strict : new boolean[]{true,false}) {
            for (AccessibilityNodeInfo item : matches) {
                CharSequence label = item.getContentDescription();
                boolean match = text.contentEquals(item.getText() == null ? "" : item.getText())
                        || (label != null && (strict ? text.contentEquals(label) : label.toString().contains(text)));
                if (!match || edit && !item.isEditable()) continue;
                if (!tap) return item;
                while (item != null && !item.isClickable()) item = item.getParent();
                if (item != null) return item;
            }
        }
        return null;
    }
    private AccessibilityNodeInfo find(String text, boolean tap, boolean edit) {
        long end = SystemClock.elapsedRealtime() + 6000;
        while (SystemClock.elapsedRealtime() < end) {
            AccessibilityNodeInfo found = node(text, tap, edit);
            if (found != null) return found;
            SystemClock.sleep(70);
        }
        throw new AssertionError("Missing schedule control: " + text);
    }
    private AccessibilityNodeInfo await(String text) { return find(text, false, false); }
    private void tap(String label) {
        AccessibilityNodeInfo n = find(label, true, false);
        assertTrue("Disabled " + label,n.isEnabled());
        assertTrue("Cannot click " + label,n.performAction(AccessibilityNodeInfo.ACTION_CLICK));
        app.waitForIdleSync();
        SystemClock.sleep(250);
    }
    private void set(String field, String value) {
        Bundle data = new Bundle();
        data.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, value);
        assertTrue(find(field,false,true).performAction(AccessibilityNodeInfo.ACTION_SET_TEXT,data));
        app.waitForIdleSync();
    }
    private void swipe(float x1, float y1, float x2, float y2) {
        Rect rect = new Rect();
        app.getUiAutomation().getRootInActiveWindow().getBoundsInScreen(rect);
        long down = SystemClock.uptimeMillis();
        for (int i = 0; i <= 12; i++) {
            int action = i == 0 ? MotionEvent.ACTION_DOWN : i == 12 ? MotionEvent.ACTION_UP : MotionEvent.ACTION_MOVE;
            MotionEvent e = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action,
                    rect.left + rect.width() * (x1 + (x2 - x1) * i / 12),
                    rect.top + rect.height() * (y1 + (y2 - y1) * i / 12), 0);
            app.sendPointerSync(e);
            e.recycle();
            SystemClock.sleep(20);
        }
        app.waitForIdleSync();
        SystemClock.sleep(320);
    }

    // Explicit opt-in for the synthetic MainActivity only. Never capture a school WebView.
    private void preview(String name) throws Exception {
        if (!"true".equals(InstrumentationRegistry.getArguments().getString("previews"))) return;
        assertTrue(Build.PRODUCT.startsWith("sdk_") || Build.DEVICE.startsWith("emu"));
        assertTrue(app.getTargetContext().getPackageName().endsWith(".debug"));
        assertSame(isolated, singleton.get(null));
        app.waitForIdleSync();
        SystemClock.sleep("week".equals(name) ? 2300 : 560);
        AccessibilityNodeInfo root = app.getUiAutomation().getRootInActiveWindow();
        assertEquals(app.getTargetContext().getPackageName(),root.getPackageName());
        Bitmap image = app.getUiAutomation().takeScreenshot();
        assertNotNull(image);
        File file = new File(app.getTargetContext().getCacheDir(),"demo-" + name + ".png");
        try (FileOutputStream out = new FileOutputStream(file)) {
            assertTrue(image.compress(Bitmap.CompressFormat.PNG,100,out));
        } finally { image.recycle(); }
    }

    @Test public void timetableDatesSheetsAndAgenda() throws Exception {
        schedule();
        open();
        await("第14周");
        await("数据结构");
        await("数字媒体设计");
        assertNull(node("跨专业选修与创新实践", false, false));
        preview("week");
        tap("数据结构");
        await("课程详情");
        await("周次 1-16");
        preview("detail");
        tap("关闭");
        tap("添加课程");
        await("开始节");
        preview("add");
        tap("取消");
        tap("选择周次");
        await("下周");
        preview("picker");
        tap("下周");
        await("第15周");
        assertNull(node("数字媒体设计",false,false));
        tap("本周");
        await("第14周");
        tap("周一，");
        await("工程制图");
        preview("day");
        tap("课表");
        await("第14周");
        tap("日程");
        await("高等数学");
        preview("agenda");
        tap("设置");
        await("节次时间");
        preview("settings");
        tap("编辑学期与开学日期");
        await("学期名称");
        preview("term");
        tap("取消");
        assertEquals(11, store.count(term.id));
    }

    @Test public void createEditAndDeleteOnlyOnConfirmation() throws Exception {
        open();
        await("我的第一张课表");
        preview("empty");
        tap("添加课程");
        set("课程名称","色彩学");
        set("教师","方老师");
        set("教室","报告厅");
        tap("周三");
        tap("开始节加一");
        tap("结束节加一");
        tap("选择周次");
        tap("第3周");
        preview("weeks");
        tap("保存");
        await("色彩学");
        Course saved = store.courses(term.id,3,3).get(0);
        assertEquals(2,saved.start);
        assertEquals(3,saved.end);
        assertEquals("1,3",saved.weeks);
        tap("色彩学");
        tap("编辑");
        set("备注","请带画笔");
        tap("保存");
        await("色彩学");
        assertEquals("请带画笔",store.courses(term.id,1,3).get(0).note);
        tap("色彩学");
        tap("删除课程");
        tap("取消");
        assertEquals(1,store.count(term.id));
        tap("色彩学");
        tap("删除课程");
        tap("删除");
        await("我的第一张课表");
        assertEquals(0,store.count(term.id));
    }

    @Test public void overlappingClassesAndSwipeKeepBothCourses() throws Exception {
        lesson("陶艺", 1,1,3,"工作室","1");
        lesson("声乐", 1,2,2,"音乐厅","1");
        lesson("声乐", 1,2,2,"琴房","2");
        open();
        await("时间重叠");
        preview("overlap");
        tap("时间重叠");
        await("重叠课程");
        await("陶艺");
        tap("声乐");
        await("音乐厅");
        tap("关闭");
        swipe(.85f,.42f,.15f,.42f);
        await("第2周");
        await("琴房");
        assertNull(node("陶艺",false,false));
        swipe(.15f,.42f,.85f,.42f);
        await("第1周");
        await("时间重叠");
    }

    @Test public void duplicateMergeAndReplaceCancellation() throws Exception {
        open();
        tap("导入课表");
        await("学校教务系统");
        preview("import");
        tap("试用模拟课表");
        await("导入预览 · 3 项");
        preview("preview");
        tap("确认保存");
        await("数据结构");
        assertEquals(3,store.count(term.id));
        tap("导入课表");
        tap("试用模拟课表");
        tap("替换本学期全部课程与备注");
        tap("确认保存");
        await("确认替换");
        tap("取消");
        tap("取消");
        assertEquals(1,store.history(term.id).size());
        tap("导入课表");
        tap("试用模拟课表");
        tap("确认保存");
        await("数据结构");
        assertEquals(3,store.count(term.id));
        assertEquals(0,store.history(term.id).get(0).added);
        assertEquals(2,store.history(term.id).size());
    }

    @Test public void firstEveningLessonScrollsIntoView() {
        open();
        await("我的第一张课表");
        tap("添加课程");
        set("课程名称","夜间观测");
        for (int i = 1; i < 14; i++) tap("开始节加一");
        tap("保存");
        assertTrue(await("夜间观测").isVisibleToUser());
        assertEquals(14, store.courses(term.id,1,0).get(0).start);
    }

    @Test public void dragReminderOffPersistsWithoutClick() throws Exception {
        term.reminders = true;
        store.activate(term);
        open();
        tap("设置");
        Rect bounds = new Rect(), screen = new Rect();
        AccessibilityNodeInfo toggle = await("上课前 10 分钟提醒");
        assertTrue(toggle.isChecked());
        toggle.getBoundsInScreen(bounds);
        app.getUiAutomation().getRootInActiveWindow().getBoundsInScreen(screen);
        float x = (bounds.left - screen.left) / (float) screen.width();
        float y = (bounds.centerY() - screen.top) / (float) screen.height();
        float width = bounds.width() / (float) screen.width();
        swipe(x + width * .75f, y, x + width * .06f, y);
        ScheduleDb.IO.submit(() -> {}).get(5, TimeUnit.SECONDS);
        assertFalse(store.current().reminders);
        assertFalse(await("上课前 10 分钟提醒").isChecked());
    }

    @Test public void importedNoteRequiresExplicitShortening() {
        open();
        Course c = new Course();
        c.name = "光学";
        c.weekday = c.start = c.end = 1;
        c.weeks = "1";
        c.note = new String(new char[501]).replace('\0', '文');
        java.util.concurrent.atomic.AtomicReference<Course> edited = new java.util.concurrent.atomic.AtomicReference<>();
        app.runOnMainSync(() -> new Ui(activity).edit(c, edited::set));
        assertEquals(c.note,find("备注",false,true).getText().toString());
        tap("确定");
        assertNull(edited.get());
        set("备注","自主修订");
        tap("确定");
        assertEquals("自主修订", edited.get().note);
    }

    @Test public void lastPeriodAndPinnedHeaderKeepFullDetails() throws Exception {
        String longName = "工程实践与复杂系统的设计方法";
        lesson("短课", 2,1,1,"创新中心 301","1");
        lesson(longName, 7,16,16,"实验中心东楼 407","1");
        open();
        assertTrue(await("短课").isVisibleToUser());
        Rect original = new Rect(), now = new Rect();
        await("选择周次").getBoundsInScreen(original);
        for (int i=0; i<8; i++) {
            AccessibilityNodeInfo last = node(longName,false,false);
            if (last != null && last.isVisibleToUser()) break;
            swipe(.55f,.76f,.55f,.28f);
        }
        assertTrue(await(longName).isVisibleToUser());
        await("选择周次").getBoundsInScreen(now);
        assertEquals(original,now);
        tap(longName);
        await("课程详情");
        assertNotNull(await("实验中心东楼 407"));
        assertFalse(app.getUiAutomation().getRootInActiveWindow()
                .findAccessibilityNodeInfosByText("22:40–23:25").isEmpty());
        tap("关闭");
        tap("全部课程");
        await("短课");
        await(longName);
        tap("关闭");
    }

    @Test public void termSettingsSwitchAndReturnWithDataIntact() throws Exception {
        term.name = "春学期";
        store.activate(term);
        lesson("语言学", 3,1,2,"西楼 102","1");
        open();
        tap("设置");
        tap("节次时间");
        set("第 1 节","07:55-08:45");
        tap("保存");
        tap("新建学期");
        set("学期名称","秋学期");
        tap("保存");
        await("秋学期");
        long next = store.current().id;
        assertNotEquals(term.id,next);
        assertEquals(0,store.count(next));
        tap("课表");
        await("我的第一张课表");
        tap("设置");
        tap("切换学期");
        tap("春学期");
        await("春学期");
        tap("课表");
        await("语言学");
        tap("语言学");
        await("课程详情");
        assertFalse(app.getUiAutomation().getRootInActiveWindow()
                .findAccessibilityNodeInfosByText("07:55–09:35").isEmpty());
        assertEquals(1,store.count(term.id));
        assertEquals(term.id,store.current().id);
    }
}
