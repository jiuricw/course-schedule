package com.buct.coursetable;

import android.app.Instrumentation;
import android.graphics.*;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import androidx.test.platform.app.InstrumentationRegistry;
import org.json.JSONObject;
import org.junit.Test;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import static org.junit.Assert.*;

public class ReaderTest {
    private final Instrumentation app = InstrumentationRegistry.getInstrumentation();

    @Test public void certificateRejectionStopsBrowser() {
        LoginActivity activity = (LoginActivity) app.startActivitySync(new android.content.Intent(app.getTargetContext(),
                LoginActivity.class).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK));
        try {
            app.runOnMainSync(() -> {
                WebView web = activity.findViewById(R.id.loginWebView);
                assertFalse(web.getSettings().getAllowFileAccess());
                assertFalse(web.getSettings().getAllowContentAccess());
                assertEquals(android.webkit.WebSettings.MIXED_CONTENT_NEVER_ALLOW,web.getSettings().getMixedContentMode());
                assertFalse(activity.findViewById(R.id.extractBtn).isEnabled());
                web.setVisibility(android.view.View.VISIBLE);
                java.util.concurrent.atomic.AtomicBoolean cancelled = new java.util.concurrent.atomic.AtomicBoolean();
                activity.rejectCertificate(() -> cancelled.set(true));
                assertTrue(cancelled.get());
                assertFalse(activity.findViewById(R.id.extractBtn).isEnabled());
                assertEquals(android.view.View.GONE,web.getVisibility());
                assertTrue(((android.widget.TextView) activity.findViewById(R.id.loginStatus))
                        .getText().toString().contains("证书验证失败"));
            });
        } finally { app.runOnMainSync(activity::finish); }
    }

    @Test public void mainFrameOnlyAndNoUnknownWeekDefault() throws Exception {
        String page = "https://fixture.example.edu/schedule";
        android.app.Activity activity = app.startActivitySync(new android.content.Intent(app.getTargetContext(),
                LoginActivity.class).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK));
        AtomicReference<String> step = new AtomicReference<>("created");
        AtomicReference<JSONObject> result = new AtomicReference<>();
        CountDownLatch done = new CountDownLatch(1);
        app.runOnMainSync(() -> {
            WebView web = activity.findViewById(R.id.loginWebView);
            web.setVisibility(android.view.View.VISIBLE);
            web.getSettings().setJavaScriptEnabled(true);
            web.getSettings().setBlockNetworkLoads(true);
            String html = "<table><tr><th>节次</th><th>周一</th><th>周二</th><th>周三</th></tr>"
                    + "<tr><td>1-2</td><td>模拟实验<br>何老师<br>A102<br>1-7周(单)</td>"
                    + "<td>模拟设计<br>陈老师<br>B303<br>待定</td><td></td></tr></table>";
            web.setWebViewClient(new WebViewClient() {
                @Override public android.webkit.WebResourceResponse shouldInterceptRequest(WebView v, android.webkit.WebResourceRequest request) {
                    return new android.webkit.WebResourceResponse("text/html","utf-8",
                            new java.io.ByteArrayInputStream(html.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
                }
                @Override public void onPageFinished(WebView v, String url) {
                    step.set("page loaded, URL matches=" + page.equals(v.getUrl()));
                    new PageReader(v, page, () -> true, value -> { result.set(value); done.countDown(); }).start();
                }
            });
            web.loadUrl(page);
        });
        try {
            if (!done.await(16,TimeUnit.SECONDS)) fail("WebView callback timed out at " + step.get());
            assertNotNull(result.get());
            List<Course> courses = ImportPreview.parse(result.get());
            assertEquals(2, courses.size());
            assertEquals("1,3,5,7", courses.get(0).weeks);
            assertEquals("", courses.get(1).weeks);
            assertNotNull(courses.get(1).problem());
        } finally { app.runOnMainSync(activity::finish); }
    }

    @Test public void previewCanRecoverWebWeeksWithoutNumericArrays() throws Exception {
        // Mirror three packets in which the site or WebView altered the numeric array.
        org.json.JSONArray entries = new org.json.JSONArray();
        for (Object lost : new Object[]{new org.json.JSONArray(), "[1,2,4,5,7,8,11,12,14,15,17]", JSONObject.NULL}) {
            entries.put(new JSONObject().put("name","模拟英语4").put("weekday",1).put("start",1).put("end",2)
                    .put("weeks",lost).put("weekText","1-2周,4-5周,7-8周,11-12周,14-15周,17周")
                    .put("review",true).put("weekOnly",true));
        }
        entries.put(new JSONObject().put("name","模拟系统").put("weekday",4).put("start",1).put("end",3)
                .put("weeks","[1,2,5,7]"));
        entries.put(new JSONObject().put("name","合并列不确定").put("weekday",1).put("start",1).put("end",2)
                .put("weekText","1-8周,10-17周").put("review",true));
        entries.put(new JSONObject().put("name","表达式损坏").put("weekday",1).put("start",1).put("end",2)
                .put("weekText","1-2周,40周"));
        JSONObject packet = new JSONObject().put("courses",entries);
        assertEquals("",ImportPreview.parse(packet).get(0).weeks);
        List<Course> rows = ImportPreview.parseWeb(packet);
        for (int i=0; i<3; i++) {
            assertEquals("1,2,4,5,7,8,11,12,14,15,17",rows.get(i).weeks);
            assertFalse(rows.get(i).review);
            assertNull(rows.get(i).problem());
        }
        assertEquals("1,2,5,7",rows.get(3).weeks);
        assertTrue(rows.get(4).review);
        assertNotNull(rows.get(5).problem());
    }

    @Test public void conflictingWeekRepresentationsNeverBecomeACompleteSchedule() throws Exception {
        org.json.JSONArray rows = new org.json.JSONArray();
        for (Object value : new Object[]{"[1,2,3,4]",new org.json.JSONArray("[1,2,3,4]")}) {
            rows.put(new JSONObject().put("name","模拟课程").put("weekday",1).put("start",1).put("end",2)
                    .put("weeks",value).put("weekText","1-2周,4-5周"));
        }
        for (Course item : ImportPreview.parseWeb(new JSONObject().put("courses",rows))) {
            assertTrue(item.weeks.isEmpty());
            assertTrue(item.review);
            assertNotNull(item.problem());
        }
    }

    @Test public void bundledChineseModelOnSyntheticGrid() throws Exception {
        Bitmap image = Bitmap.createBitmap(1480,920,Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(image);
        canvas.drawColor(Color.WHITE);
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        paint.setColor(Color.BLACK);
        paint.setTextSize(56);
        paint.setTextAlign(Paint.Align.CENTER);
        canvas.drawText("星期一",490,100,paint);
        canvas.drawText("星期二",890,100,paint);
        canvas.drawText("星期三",1280,100,paint);
        canvas.drawText("1-2节",125,390,paint);
        canvas.drawText("3-4节",125,750,paint);
        canvas.drawText("数据结构",490,260,paint);
        canvas.drawText("李老师",490,350,paint);
        canvas.drawText("A101",490,440,paint);
        canvas.drawText("1-8周",490,530,paint);
        AtomicReference<List<GridReader.Box>> result = new AtomicReference<>();
        CountDownLatch done = new CountDownLatch(1);
        app.runOnMainSync(() -> LocalOcr.readBoxes(image, rows -> {
            result.set(rows); done.countDown();
        }, done::countDown));
        assertTrue(done.await(60,TimeUnit.SECONDS));
        assertNotNull("Offline recognition failed", result.get());
        List<Course> courses = GridReader.parse(result.get());
        StringBuilder synthetic = new StringBuilder();
        for (GridReader.Box box : result.get()) synthetic.append(box.text).append('@').append(box.x).append(',').append(box.y).append(' ');
        assertFalse("Missing grid in synthetic input " + synthetic, courses.isEmpty());
        Course c = courses.get(0);
        assertEquals("数据结构", c.name);
        assertEquals(1,c.weekday);
        assertEquals(2,c.end);
        assertTrue(c.review);
    }
}
