package com.buct.coursetable;

import android.app.Instrumentation;
import android.content.Intent;
import android.graphics.Bitmap;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.accessibility.AccessibilityNodeInfo;
import android.webkit.*;
import android.widget.EditText;
import androidx.room.Room;
import androidx.test.platform.app.InstrumentationRegistry;
import org.junit.Test;
import java.io.ByteArrayInputStream;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import static org.junit.Assert.*;

/** Android instrumentation only. No network loads and no writes to the user's Room database. */
public class ImportFlowTest {
    private final Instrumentation app = InstrumentationRegistry.getInstrumentation();
    private static final String PAGE = "https://schedule.example.edu/personal";
    private static final String HTML = "<!doctype html><meta charset=utf-8><title>学生个人课表</title>"
            + "<table><tr><th>节次</th><th>周一</th><th>周二</th><th>周三</th></tr>"
            + "<tr><td>3-4</td><td>模拟设计<br>林老师<br>B303<br>待定</td><td></td><td></td></tr></table>";

    private AccessibilityNodeInfo control(String text, boolean editable) {
        long end = SystemClock.elapsedRealtime() + 14000;
        while (SystemClock.elapsedRealtime() < end) {
            AccessibilityNodeInfo root = app.getUiAutomation().getRootInActiveWindow();
            if (root != null && app.getTargetContext().getPackageName().contentEquals(root.getPackageName())) {
                for (AccessibilityNodeInfo n : root.findAccessibilityNodeInfosByText(text)) {
                    if (editable && n.isEditable()) return n;
                    if (!editable && n.isClickable() && text.contentEquals(n.getText())) return n;
                }
            }
            SystemClock.sleep(100);
        }
        throw new AssertionError("Missing app control: " + text);
    }

    private void click(String label) {
        AccessibilityNodeInfo node = control(label,false);
        assertTrue("Disabled " + label, node.isEnabled());
        assertTrue(node.performAction(AccessibilityNodeInfo.ACTION_CLICK));
        app.waitForIdleSync();
        SystemClock.sleep(300);
    }

    private interface Flow {
        void run(LoginActivity login, ScheduleDb.Store store, long term);
    }

    private void withPage(String markup, Flow check) throws Exception {
        withPage(PAGE, markup, null, check);
    }

    private void withPage(String page, String markup, String frame, Flow check) throws Exception {
        // Swap the database only in this test process and restore it even when an assertion fails.
        Field singleton = ScheduleDb.class.getDeclaredField("instance");
        singleton.setAccessible(true);
        Object saved = singleton.get(null);
        ScheduleDb isolated = Room.inMemoryDatabaseBuilder(app.getTargetContext(), ScheduleDb.class).build();
        singleton.set(null, isolated);
        LoginActivity activity = null;
        try {
            ScheduleDb.Store store = isolated.store();
            long term = store.current().id;
            LoginActivity login = (LoginActivity) app.startActivitySync(new Intent(app.getTargetContext(),
                    LoginActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            activity = login;
            app.waitForIdleSync();
            CountDownLatch loaded = new CountDownLatch(1);
            app.runOnMainSync(() -> {
                WebView web = login.findViewById(R.id.loginWebView);
                WebViewClient client = web.getWebViewClient();
                web.getSettings().setBlockNetworkLoads(true);
                web.setWebViewClient(new WebViewClient() {
                    @Override public WebResourceResponse shouldInterceptRequest(WebView v, WebResourceRequest request) {
                        WebResourceResponse blocked = client.shouldInterceptRequest(v, request);
                        if (blocked != null) return blocked;
                        String body = page.equals(request.getUrl().toString()) ? markup :
                                frame != null && request.getUrl().getPath().endsWith("/xskbcx_cxXskbcxIndex.html") ? frame : "";
                        return new WebResourceResponse("text/html", "utf-8",
                                new ByteArrayInputStream(body.getBytes(StandardCharsets.UTF_8)));
                    }
                    @Override public void onPageStarted(WebView v, String url, Bitmap favicon) {
                        client.onPageStarted(v,url,favicon);
                    }
                    @Override public void onPageFinished(WebView v, String url) {
                        client.onPageFinished(v,url);
                        if (page.equals(url) && login.findViewById(R.id.extractBtn).isEnabled()) loaded.countDown();
                    }
                });
                ((EditText)login.findViewById(R.id.urlBar)).setText(page);
                login.findViewById(R.id.goBtn).performClick();
            });
            click("确认域名");
            assertTrue("Synthetic school page did not load", loaded.await(12,TimeUnit.SECONDS));
            assertEquals(0, store.count(term));
            check.run(login, store, term);
        } finally {
            if (activity != null) app.runOnMainSync(activity::finish);
            app.waitForIdleSync();
            ScheduleDb.IO.submit(() -> {}).get(5,TimeUnit.SECONDS);
            singleton.set(null,saved);
            isolated.close();
        }
    }

    @Test public void manualTapPendingWeekCorrectionAndSave() throws Exception {
        withPage(HTML, (login, store, term) -> {
            click("识别当前课表");
            assertFalse("Unresolved week must block saving", control("确认保存", false).isEnabled());
            click("核对并编辑");
            AccessibilityNodeInfo weeks = control("周次", true);
            Bundle text = new Bundle();
            text.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, "1-7(单),10");
            assertTrue(weeks.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, text));
            click("确定");
            assertEquals(0,store.count(term));
            click("确认保存");
            long deadline = SystemClock.elapsedRealtime() + 6000;
            while (store.count(term) == 0 && SystemClock.elapsedRealtime() < deadline) SystemClock.sleep(100);
            List<Course> imported = store.courses(term,3,1);
            assertEquals(1,imported.size());
            Course c = imported.get(0);
            assertEquals("模拟设计", c.name);
            assertEquals("林老师", c.teacher);
            assertEquals("B303", c.location);
            assertEquals("1,3,5,7,10", c.weeks);
            assertEquals(3, c.start);
            assertEquals(4, c.end);
            assertTrue(store.courses(term,2,1).isEmpty());
            assertEquals(1,store.history(term).size());
        });
    }

    @Test public void nestedPortalFindsOnlyTheVisibleCourseAfterRendering() throws Exception {
        String html = "<!doctype html><meta charset=utf-8><div hidden><input type=password></div>"
                + "<section hidden><iframe srcdoc='旧学期'></iframe></section>"
                + "<iframe style='width:95%;height:420px' srcdoc=\"<meta charset=utf-8><div id='kb'>正在加载</div>"
                + "<script>setTimeout(function(){document.getElementById('kb').innerHTML="
                + "'<table><tr><th>课程名称</th><th>星期</th><th>上课节次</th><th>周次</th><th>教室</th><th>任课教师</th></tr>"
                + "<tr><td>模拟制图</td><td>2</td><td>3,4,5</td><td>1-7(单)</td><td>B305</td><td>姜老师</td></tr>"
                + "</table>'},900)</script>\"></iframe>";
        withPage(html, (login, store, term) -> {
            click("识别当前课表");
            click("确认保存");
            long deadline = SystemClock.elapsedRealtime() + 6000;
            while (store.count(term) == 0 && SystemClock.elapsedRealtime() < deadline) SystemClock.sleep(100);
            assertEquals(1, store.count(term));
            Course c = store.courses(term, 3, 2).get(0);
            assertEquals("模拟制图", c.name);
            assertEquals("姜老师", c.teacher);
            assertEquals("B305", c.location);
            assertEquals(3,c.start);
            assertEquals(5,c.end);
            assertEquals("1,3,5,7", c.weeks);
        });
    }

    @Test public void emptyApiNeedsAnotherTapToUseVisibleSchedule() throws Exception {
        // All requests are blocked and served from memory. Only the inner page has the selected term.
        String portal = "<!doctype html><meta charset=utf-8><script>let calls=0;"
                + "window.fetch=async()=>({ok:true,text:async()=>JSON.stringify({kbList:++calls===1?[]:[{}]})});"
                + "</script><iframe width=600 height=420 src='/jwglxt/kbcx/xskbcx_cxXskbcxIndex.html'></iframe>";
        String personal = HTML.replace("待定","1-8周") +
                "<select id=xnm><option selected>2026</option></select>"
                + "<select id=xqm><option value=12 selected>第二学期</option></select>";
        withPage("https://jwglxt.buct.edu.cn/jwglxt/portal", portal, personal, (login, store, term) -> {
            click("识别当前课表");
            control("识别可见课表", false);
            assertEquals(0, store.count(term));
            click("识别可见课表");
            assertTrue(control("确认保存", false).isEnabled());
            assertFalse(app.getUiAutomation().getRootInActiveWindow().findAccessibilityNodeInfosByText("模拟设计").isEmpty());
            click("取消");
            assertEquals(0,store.count(term));
            assertTrue(store.history(term).isEmpty());
        });
    }

    private static String personalGrid() {
        return "<!doctype html><meta charset=utf-8><meta name=viewport content='width=device-width,initial-scale=1'>"
                + "<style>table{table-layout:fixed;width:100%;word-break:break-all}td{padding:8px}</style>"
                + "<h2>个人课表查询</h2><select id=xnm><option value=2026>2026-2027</option></select>"
                + "<select id=xqm><option value=3>1</option><option value=12 selected>2</option></select>"
                + "<button>表格</button><button>列表</button>"
                + "<table id=kbgrid_table_0><tr><td colspan=9>2026-2027学年第2学期<br>模拟个人课表</td></tr>"
                + "<tr><th>时间段</th><th>节次</th><th>星期一</th><th>星期二</th><th>星期三</th>"
                + "<th>星期四</th><th>星期五</th><th>星期六</th><th>星期日</th></tr>"
                + "<tr><td rowspan=3>上午</td><td>1</td><td rowspan=2><div class=timetable_con>"
                + "<div class=title>示例英语4★</div><span class='glyphicon glyphicon-time'></span>"
                + "(1-2节)1-2周,4-5周,7-8周,11-12周,14-15周,17周<br>"
                + "<span class='glyphicon glyphicon-map-marker'></span>北区 二教C-405<br>"
                + "<span class='glyphicon glyphicon-user'></span>林老师<br><span class='glyphicon glyphicon-home'></span>模拟教学班"
                + "</div></td><td></td><td></td><td rowspan=3><div class=timetable_con>"
                + "<div class=title>示例系统原理★</div><span class='glyphicon glyphicon-time'></span>"
                + "(1-3节)1-8周,10-17周<br><span class='glyphicon glyphicon-map-marker'></span>南区 实验楼B-201<br>"
                + "<span class='glyphicon glyphicon-user'></span>陈老师</div></td><td></td><td></td><td></td></tr>"
                + "<tr><td>2</td><td></td><td></td><td></td><td></td><td></td></tr>"
                + "<tr><td>3</td><td></td><td></td><td></td><td></td><td></td><td></td></tr></table>"
                + "<script>Array.from=undefined;window.fetch=async(u,o)=>({ok:true,text:async()=>"
                + "JSON.stringify({kbList:o.body==='xnm=2026&xqm=12&kzlx=ck'?[]:[{xqm:3}]})});</script>";
    }

    @Test public void numericHelpersCannotDropTheWholeWeekList() throws Exception {
        String grid = personalGrid().replace("Array.from=undefined;", "Array.from=undefined;"
                + "const nativeFilter=Array.prototype.filter;"
                + "Array.prototype.filter=function(f,ctx){if(typeof this[0]==='number')return [];"
                + "return nativeFilter.call(this,f,ctx)};");
        checkWeekFlow(grid);
    }

    @Test public void weekFieldsRenderedAfterCourseCardsAreReadWithoutAnotherTap() throws Exception {
        String grid = personalGrid().replace("1-2周,4-5周,7-8周,11-12周,14-15周,17周","<span id=m></span>")
                .replace("1-8周,10-17周","<span id=t></span>")
                .replace("window.fetch=async(u,o)=>(", "window.fetch=async(u,o)=>{setTimeout(()=>{"
                        + "document.getElementById('m').textContent='1-2周,4-5周,7-8周,11-12周,14-15周,17周';"
                        + "document.getElementById('t').textContent='1-8周,10-17周'},500);return (")
                .replace("})});</script>", "})});};</script>");
        checkWeekFlow(grid);
    }

    @Test public void oneMissingWeekDoesNotBlockTheOtherCoursesOrReplaceExistingData() throws Exception {
        withPage(personalGrid().replace("1-8周,10-17周","待定"), (login,store,term) -> {
            Course keep = new Course();
            keep.name = "已保存的模拟课程";
            keep.weeks = "3,5";
            keep.note = "已编辑的备注";
            keep.weekday = 3;
            keep.start = 3;
            keep.end = 4;
            keep.termId = term;
            store.save(keep);
            click("识别当前课表");
            assertTrue(control("只保存 1 项",false).isEnabled());
            assertEquals(1,store.count(term));
            click("只保存 1 项");
            click("确认合并");
            long deadline = SystemClock.elapsedRealtime()+6000;
            while (store.count(term)<2 && SystemClock.elapsedRealtime()<deadline) SystemClock.sleep(100);
            assertEquals(2,store.count(term));
            assertEquals("已编辑的备注",store.courses(term,3,3).get(0).note);
            assertEquals("1,2,4,5,7,8,11,12,14,15,17",store.courses(term,11,1).get(0).weeks);
            assertTrue(store.courses(term,0,4).isEmpty());
            assertFalse(store.history(term).get(0).replaced);
            assertEquals(1,store.history(term).get(0).total);
        });
    }

    @Test public void retryFromPreviewReadsNewWeekFieldsWithoutTyping() throws Exception {
        String page = HTML.replace("待定","<span id=w>待定</span>");
        withPage(page,(login,store,term) -> {
            click("识别当前课表");
            assertFalse(control("确认保存",false).isEnabled());
            app.runOnMainSync(() -> {
                WebView view = login.findViewById(R.id.loginWebView);
                view.evaluateJavascript("document.getElementById('w').innerText='1-7周(单),10周'",null);
            });
            click("重新识别");
            click("确认保存");
            long deadline = SystemClock.elapsedRealtime()+6000;
            while (store.count(term)==0 && SystemClock.elapsedRealtime()<deadline) SystemClock.sleep(100);
            assertEquals("1,3,5,7,10", store.courses(term,3,1).get(0).weeks);
            assertEquals(1,store.history(term).size());
        });
    }

    @Test public void wholeGridWithMissingNumericArraysNeedsNoTypingAndKeepsNotes() throws Exception {
        // 12 slots with two rooms per slot. A numeric-only array failure must
        // not collapse rows, discard weeks or bypass normal deduplication.
        StringBuilder grid = new StringBuilder("<!doctype html><meta charset=utf-8><h2>模拟个人课表</h2>"
                + "<table><tr><th>节次</th><th>星期一</th><th>星期二</th><th>星期三</th><th>星期四</th></tr>");
        for (int start=1; start<=5; start+=2) {
            grid.append("<tr><td>").append(start).append("-").append(start+1).append("</td>");
            for (int day=1; day<=4; day++) {
                grid.append("<td>");
                for (int group=0; group<2; group++) {
                    grid.append("<div class=timetable_con><strong class=title>模拟课程").append(day).append(start)
                            .append("★</strong><br><i class=glyphicon-time></i><font title='节/周'>(")
                            .append(start).append("-").append(start+1).append("节)")
                            .append(group == 0 ? "1-2周,4-5周,7-8周,11-12周,14-15周,17周" : "3周,6周,9-10周,13周,16周")
                            .append("</font><br><i class=glyphicon-map-marker></i>北区 R").append(day).append(start)
                            .append(group == 0 ? "A" : "B")
                            .append("<br><i class=glyphicon-user></i>林老师</div>");
                }
                grid.append("</td>");
            }
            grid.append("</tr>");
        }
        grid.append("</table><script>const regular=Array.prototype.push;"
                + "Array.prototype.push=function(...items){return typeof items[0]==='number'?this.length:"
                + "regular.apply(this,items)};</script>");
        withPage(grid.toString(),(login,store,term) -> {
            Course keep = new Course();
            keep.name = "模拟课程11"; keep.weekday=1; keep.start=1; keep.end=2;
            keep.location = "R11A"; keep.teacher="林老师"; keep.note="保留备注";
            keep.weeks = "1,2,4,5,7,8,11,12,14,15,17"; keep.termId=term;
            store.save(keep);
            click("识别当前课表");
            assertTrue(control("确认保存",false).isEnabled());
            assertFalse(app.getUiAutomation().getRootInActiveWindow()
                    .findAccessibilityNodeInfosByText("已读到周次 24 / 24 项").isEmpty());
            assertEquals(1,store.count(term));
            click("确认保存");
            long deadline=SystemClock.elapsedRealtime()+6000;
            while (store.count(term)<24 && SystemClock.elapsedRealtime()<deadline) SystemClock.sleep(100);
            assertEquals(24,store.count(term));
            assertEquals(23,store.history(term).get(0).added);
            assertEquals("保留备注",store.courses(term,1,1).get(0).note);
            List<Integer> groupA = java.util.Arrays.asList(1,2,4,5,7,8,11,12,14,15,17);
            for (int week=1; week<=30; week++) {
                List<Course> active = store.courses(term,week,0);
                assertEquals(week<=17 ? 12 : 0,active.size());
                for (Course item : active) {
                    assertEquals("R"+item.weekday+item.start+(groupA.contains(week)?"A":"B"),item.location);
                }
            }
        });
    }

    @Test public void incompleteApiCanStillUseScalarWeeksWhenArrayOutputIsLost() throws Exception {
        String grid = personalGrid()
                .replace("Array.from=undefined;", "const regular=Array.prototype.push;"
                        + "Array.prototype.push=function(...items){return typeof items[0]==='number'?this.length:"
                        + "regular.apply(this,items)};")
                .replace("kbList:o.body==='xnm=2026&xqm=12&kzlx=ck'?[]:[{xqm:3}]",
                        "kbList:[{kcmc:'示例英语4',xqj:1,jcs:'1-2',xm:'林老师',cdmc:'二教C-405',zcd:''},"
                        + "{kcmc:'示例系统原理',xqj:4,jcs:'1-3',xm:'陈老师',cdmc:'实验楼B-201',zcd:'1-8周,10-17周'}]");
        checkWeekFlow(grid);
    }

    @Test public void narrowPersonalGridImportsVisibleTermEvenWhenApiIsEmpty() throws Exception {
        checkWeekFlow(personalGrid());
    }

    @Test public void splitWeekNodesSurvivePreviewAndAllWeekQueries() throws Exception {
        String grid = personalGrid()
                .replace("1-2周,4-5周,7-8周,11-12周,14-15周,17周",
                        "<span class=zcd style='display:contents'>1-2周<br>4-5周<br>7-8周</span>"
                        + "<span>11-1<br>2周</span><span>14-1\u20635周</span><br>17周")
                .replace("1-8周,10-17周", " · 上课周次：【１－８周<br>１０－１７周】");
        checkWeekFlow(grid);
    }

    @Test public void incompleteApiWeeksUseTheMatchingCellOnly() throws Exception {
        String grid = personalGrid().replace("1-8周,10-17周", "待定")
                .replace("kbList:o.body==='xnm=2026&xqm=12&kzlx=ck'?[]:[{xqm:3}]",
                        "kbList:[{kcmc:'示例英语4',xqj:1,jcs:'1-2',xm:'林老师',cdmc:'二教C-405',zcd:''},"
                        + "{kcmc:'示例系统原理',xqj:4,jcs:'1-3',xm:'陈老师',cdmc:'实验楼B-201',zcd:'1-8周,10-17周'}]");
        checkWeekFlow(grid);
    }

    private void checkWeekFlow(String markup) throws Exception {
        withPage("https://jwglxt.buct.edu.cn/jwglxt/kbcx/xskbcx_cxXskbcxIndex.html", markup, null,
                (login, store, term) -> {
                    click("识别当前课表");
                    assertTrue(control("确认保存",false).isEnabled());
                    AccessibilityNodeInfo preview = app.getUiAutomation().getRootInActiveWindow();
                    assertFalse(preview.findAccessibilityNodeInfosByText("2026-2027 第2学期").isEmpty());
                    assertFalse(preview.findAccessibilityNodeInfosByText("示例英语4").isEmpty());
                    assertFalse(preview.findAccessibilityNodeInfosByText("周次 1-2、4-5、7-8、11-12、14-15、17").isEmpty());
                    assertFalse(preview.findAccessibilityNodeInfosByText("周次 1-8、10-17").isEmpty());
                    assertEquals(0,store.count(term));
                    click("确认保存");
                    long deadline = SystemClock.elapsedRealtime()+6000;
                    while (store.count(term) < 2 && SystemClock.elapsedRealtime() < deadline) SystemClock.sleep(100);
                    assertEquals(2,store.count(term));
                    Course monday = store.courses(term,11,1).get(0);
                    assertEquals("示例英语4",monday.name);
                    assertEquals("林老师",monday.teacher);
                    assertEquals("二教C-405",monday.location);
                    assertEquals("1,2,4,5,7,8,11,12,14,15,17",monday.weeks);
                    assertEquals(1,monday.start);
                    assertEquals(2,monday.end);
                    assertTrue(store.courses(term,10,1).isEmpty());
                    Course thursday = store.courses(term,10,4).get(0);
                    assertEquals("示例系统原理",thursday.name);
                    assertEquals("陈老师",thursday.teacher);
                    assertEquals("实验楼B-201",thursday.location);
                    assertEquals(1,thursday.start);
                    assertEquals(3,thursday.end);
                    assertTrue(store.courses(term,9,4).isEmpty());
                    List<Integer> mondayWeeks = java.util.Arrays.asList(1,2,4,5,7,8,11,12,14,15,17);
                    for (int week=1; week<=30; week++) {
                        assertEquals("Monday week " + week, mondayWeeks.contains(week), !store.courses(term,week,1).isEmpty());
                        assertEquals("Thursday week " + week, week <= 17 && week != 9, !store.courses(term,week,4).isEmpty());
                    }
                    assertEquals(1,store.history(term).size());
                });
    }

    @Test public void canvasSelectionNeedsReviewAndCancelKeepsRoomEmpty() throws Exception {
        checkCanvas(false);
    }

    @Test public void visibleCanvasInPortalCanBeSelectedAfterImageHint() throws Exception {
        checkCanvas(true);
    }

    private void checkCanvas(boolean embedded) throws Exception {
        String canvas = "<!doctype html><meta charset=utf-8><meta name=viewport content='width=device-width,initial-scale=1'>"
                + "<body style='margin:0;background:white'><canvas id=c width=1480 height=920 style='width:100%'></canvas>"
                + "<script>const g=document.getElementById('c').getContext('2d');"
                + "g.font='56px sans-serif';g.textAlign='center';"
                + "[['星期一',490,100],['星期二',890,100],['星期三',1280,100],['1-2节',125,390],"
                + "['3-4节',125,750],['数据结构',490,260],['李老师',490,350],['A101',490,440],"
                + "['1-8周',490,530]].forEach(p=>g.fillText(...p));</script>";
        String page = !embedded ? canvas : "<!doctype html><meta charset=utf-8>"
                + "<meta name=viewport content='width=device-width,initial-scale=1'>"
                + "<body style='margin:0'><iframe style='border:0;width:100%;height:95vh' srcdoc=\""
                + canvas.replace("\"", "&quot;") + "\"></iframe>";
        withPage(page, (login, store, term) -> {
            SystemClock.sleep(600);
            if (embedded) {
                click("识别当前课表");
                control("框选识别", false);
                long end = SystemClock.elapsedRealtime() + 6000;
                while (SystemClock.elapsedRealtime() < end &&
                        app.getUiAutomation().getRootInActiveWindow().findAccessibilityNodeInfosByText("以图片显示课表").isEmpty())
                    SystemClock.sleep(150);
                assertFalse(app.getUiAutomation().getRootInActiveWindow().findAccessibilityNodeInfosByText("以图片显示课表").isEmpty());
            }
            click("框选识别");
            control("只识别框内",false);
            app.runOnMainSync(() -> {
                WebView web = login.findViewById(R.id.loginWebView);
                android.view.ViewGroup container = (android.view.ViewGroup)web.getParent();
                android.view.View mask = container.getChildAt(container.getChildCount()-2);
                long now = SystemClock.uptimeMillis();
                int width = mask.getWidth();
                int height = Math.min(mask.getHeight()-1, width * 920 / 1480 + 5);
                android.view.MotionEvent down = android.view.MotionEvent.obtain(now, now, 0,1,1,0);
                android.view.MotionEvent up = android.view.MotionEvent.obtain(now, now+100, 1,width-1,height,0);
                mask.dispatchTouchEvent(down);
                mask.dispatchTouchEvent(up);
                down.recycle();
                up.recycle();
            });
            click("只识别框内");
            assertTrue(control("核对并编辑",false).isEnabled());
            assertFalse(control("确认保存",false).isEnabled());
            AccessibilityNodeInfo root = app.getUiAutomation().getRootInActiveWindow();
            assertFalse(root.findAccessibilityNodeInfosByText("数据结构").isEmpty());
            click("取消");
            assertEquals(0,store.count(term));
            assertTrue(store.history(term).isEmpty());
        });
    }
}
