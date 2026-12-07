package com.buct.coursetable;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.DialogInterface;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.net.http.SslError;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.KeyEvent;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.webkit.JavascriptInterface;
import android.webkit.SslErrorHandler;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;
import org.json.JSONTokener;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;

/**
 * 内置浏览器：让学生在 App 里自己登录学校的教务系统，
 * 登录后从当前页面直接提取课表。
 *
 * 好处：不假设任何厂商（正方/强智/金智/URP/CAS 单点登录都行），
 * 而且学号密码只在这个 WebView 里，不经过任何服务器。
 *
 * 提取是异步的（正方要先请求一次课表接口），结果通过
 * window.__CTResult.deliver(json) 回到这里。
 */
public class LoginActivity extends Activity {

    private static final long EXTRACT_TIMEOUT_MS = 20000;

    private WebView web;
    private EditText urlBar;
    private TextView status;
    private Button extractBtn;
    private boolean extracting;
    private final Handler ui = new Handler(Looper.getMainLooper());

    private final Runnable timeoutTask = new Runnable() {
        @Override
        public void run() {
            if (extracting) {
                extracting = false;
                extractBtn.setEnabled(true);
                status.setText("提取超时了，请确认页面已经完全加载，再试一次");
            }
        }
    };

    /** 提取器的回调入口 */
    public class ResultSink {
        @JavascriptInterface
        public void deliver(final String json) {
            ui.post(new Runnable() {
                @Override
                public void run() {
                    finishExtract(json);
                }
            });
        }
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_login);

        web = findViewById(R.id.loginWebView);
        urlBar = findViewById(R.id.urlBar);
        status = findViewById(R.id.loginStatus);
        extractBtn = findViewById(R.id.extractBtn);

        web.addJavascriptInterface(new ResultSink(), "__CTResult");

        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        s.setUseWideViewPort(true);
        s.setLoadWithOverviewMode(true);
        s.setBuiltInZoomControls(true);
        s.setDisplayZoomControls(false);
        s.setSupportZoom(true);

        web.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, String url) {
                return false;   // 站内跳转（含 CAS 重定向）都留在本 WebView
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                urlBar.setText(url);
                if (!extracting && !isFinishing()) {
                    status.setText("v" + appVersion()
                            + " · 登录后打开课表页面，再点右下角「提取课表」");
                }
            }

            @Override
            public void onReceivedSslError(WebView view, final SslErrorHandler handler,
                                           final SslError error) {
                String msg = "这个网站的 HTTPS 证书有问题。\n\n如果这是你们学校的教务系统，"
                        + "可以继续访问；否则请点取消。\n\n"
                        + (error != null ? error.getUrl() : "");
                new AlertDialog.Builder(LoginActivity.this)
                        .setTitle("证书不受信任")
                        .setMessage(msg)
                        .setPositiveButton("继续访问", new DialogInterface.OnClickListener() {
                            @Override
                            public void onClick(DialogInterface d, int w) {
                                handler.proceed();
                            }
                        })
                        .setNegativeButton("取消", new DialogInterface.OnClickListener() {
                            @Override
                            public void onClick(DialogInterface d, int w) {
                                handler.cancel();
                            }
                        })
                        .setCancelable(false)
                        .show();
            }
        });

        String startUrl = getPreferences(MODE_PRIVATE)
                .getString("last_url", getString(R.string.login_start_url));
        urlBar.setText(startUrl);
        status.setText("v" + appVersion() + " · 在下面登录你的教务系统，登录后点「提取课表」");
        web.loadUrl(startUrl);

        findViewById(R.id.backBtn).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                finish();
            }
        });

        findViewById(R.id.goBtn).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                navigate();
            }
        });

        urlBar.setOnEditorActionListener(new TextView.OnEditorActionListener() {
            @Override
            public boolean onEditorAction(TextView v, int actionId, KeyEvent event) {
                if (actionId == EditorInfo.IME_ACTION_GO
                        || (event != null && event.getKeyCode() == KeyEvent.KEYCODE_ENTER)) {
                    navigate();
                    return true;
                }
                return false;
            }
        });

        extractBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                doExtract();
            }
        });

        findViewById(R.id.dumpBtn).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                doDump();
            }
        });

        findViewById(R.id.ocrBtn).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                doOcrCapture();
            }
        });
    }

    /* ---------------- 截图 OCR：截整页 → 上传服务端识别 ---------------- */

    private boolean ocrBusy = false;

    private void doOcrCapture() {
        if (ocrBusy) {
            return;
        }
        ocrBusy = true;
        // 关键：识别结果回来时要走 finishExtract，
        // 它靠 extracting 判断「这是不是本次请求的结果」，不置位就会被直接丢掉
        extracting = true;
        status.setText("正在把整页截成一张图…");

        // 页面比屏幕宽时先缩放，保证 7 天都在图里
        web.postDelayed(new Runnable() {
            @Override
            public void run() {
                final Bitmap bmp = captureFullPage();
                if (bmp == null) {
                    ocrBusy = false;
                    extracting = false;
                    status.setText("截图失败，请等页面加载完再试");
                    return;
                }
                ByteArrayOutputStream bos = new ByteArrayOutputStream();
                bmp.compress(Bitmap.CompressFormat.JPEG, 88, bos);
                int w = bmp.getWidth();
                int h = bmp.getHeight();
                bmp.recycle();
                final byte[] data = bos.toByteArray();
                status.setText("已截图 " + w + "×" + h + "（" + (data.length / 1024) + " KB），正在识别…");

                new Thread(new Runnable() {
                    @Override
                    public void run() {
                        uploadForOcr(data);
                    }
                }).start();
            }
        }, 260);
    }

    /** 把整个页面（不只是可见部分）画到一张大图上，分辨率放大便于 OCR */
    private Bitmap captureFullPage() {
        try {
            int viewW = web.getWidth();
            int viewH = web.getHeight();
            if (viewW <= 0 || viewH <= 0) {
                return null;
            }

            float density = getResources().getDisplayMetrics().density;
            int contentH = (int) (web.getContentHeight() * density);
            if (contentH < viewH) {
                contentH = viewH;
            }

            // 先把 WebView 撑到整页高度，这样 draw() 才能画出全部内容
            View parent = (View) web.getParent();
            android.view.ViewGroup.LayoutParams lp = web.getLayoutParams();
            int oldH = lp.height;
            lp.height = Math.min(contentH, 20000);
            web.setLayoutParams(lp);
            if (parent != null) {
                parent.requestLayout();
            }
            web.measure(
                    View.MeasureSpec.makeMeasureSpec(viewW, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(lp.height, View.MeasureSpec.EXACTLY));
            web.layout(0, 0, viewW, lp.height);

            int outW = Math.min(viewW * 2, 1200);
            long outH = (long) lp.height * outW / viewW;
            // 控制总像素，避免 OOM
            if (outW * outH > 22000000L) {
                outH = 22000000L / outW;
            }

            Bitmap bmp = Bitmap.createBitmap(outW, (int) outH, Bitmap.Config.ARGB_8888);
            Canvas canvas = new Canvas(bmp);
            canvas.drawColor(Color.WHITE);
            float k = (float) outW / viewW;
            canvas.scale(k, k);

            int oldLayer = web.getLayerType();
            web.setLayerType(View.LAYER_TYPE_SOFTWARE, null);
            web.draw(canvas);
            web.setLayerType(oldLayer, null);

            // 还原布局
            lp.height = oldH;
            web.setLayoutParams(lp);
            if (parent != null) {
                parent.requestLayout();
            }
            return bmp;
        } catch (Throwable t) {
            status.setText("截图出错：" + t.getMessage());
            return null;
        }
    }

    private void uploadForOcr(byte[] jpeg) {
        String url = getString(R.string.app_url);
        String base = url;
        String token = "";
        int q = url.indexOf('?');
        if (q >= 0) {
            base = url.substring(0, q);
            for (String part : url.substring(q + 1).split("&")) {
                if (part.startsWith("token=")) {
                    token = part.substring(6);
                }
            }
        }
        String endpoint = base + "/api/ocr" + (token.isEmpty() ? "" : "?token=" + token);

        String body = null;
        String err = null;
        java.net.HttpURLConnection conn = null;
        try {
            java.net.URL u = new java.net.URL(endpoint);
            conn = (java.net.HttpURLConnection) u.openConnection();

            // 内网穿透用的是自签名证书，HttpURLConnection 默认不认，
            // 会抛 CertPathValidatorException。这里对自己配置的服务器放宽校验
            // （WebView 那条路已经在 onReceivedSslError 里放过行，口径一致）。
            if (conn instanceof javax.net.ssl.HttpsURLConnection) {
                javax.net.ssl.HttpsURLConnection https =
                        (javax.net.ssl.HttpsURLConnection) conn;
                javax.net.ssl.SSLSocketFactory factory = trustAllFactory();
                if (factory != null) {
                    https.setSSLSocketFactory(factory);
                }
                https.setHostnameVerifier(new javax.net.ssl.HostnameVerifier() {
                    @Override
                    public boolean verify(String hostname, javax.net.ssl.SSLSession session) {
                        return true;
                    }
                });
            }

            conn.setRequestMethod("POST");
            conn.setConnectTimeout(15000);
            conn.setReadTimeout(90000);
            conn.setDoOutput(true);
            conn.setFixedLengthStreamingMode(jpeg.length);
            conn.setRequestProperty("Content-Type", "image/jpeg");
            conn.getOutputStream().write(jpeg);

            int code = conn.getResponseCode();
            InputStream in = code >= 400 ? conn.getErrorStream() : conn.getInputStream();
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            if (in != null) {
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) > 0) {
                    bos.write(buf, 0, n);
                }
                in.close();
            }
            body = new String(bos.toByteArray(), "UTF-8");
            if (code >= 400) {
                err = "服务器返回 " + code + "：" + body;
            }
        } catch (Throwable t) {
            err = "上传失败：" + t.getMessage();
        } finally {
            if (conn != null) {
                conn.disconnect();
            }
        }

        final String payload = body;
        final String error = err;
        final String finalEndpoint = endpoint;
        ui.post(new Runnable() {
            @Override
            public void run() {
                ocrBusy = false;
                if (error != null) {
                    extracting = false;
                    status.setText(error);
                    Toast.makeText(LoginActivity.this, error, Toast.LENGTH_LONG).show();
                    return;
                }
                if (payload == null || payload.isEmpty()) {
                    extracting = false;
                    status.setText("识别没有返回内容");
                    return;
                }
                status.setText("识别完成");
                finishExtract(payload);
            }
        });
    }

    /** 只给本 App 自己的服务器用：接受自签名证书 */
    private static javax.net.ssl.SSLSocketFactory trustAllFactory() {
        try {
            javax.net.ssl.TrustManager[] managers = new javax.net.ssl.TrustManager[]{
                    new javax.net.ssl.X509TrustManager() {
                        @Override
                        public void checkClientTrusted(java.security.cert.X509Certificate[] chain,
                                                       String authType) {
                        }

                        @Override
                        public void checkServerTrusted(java.security.cert.X509Certificate[] chain,
                                                       String authType) {
                        }

                        @Override
                        public java.security.cert.X509Certificate[] getAcceptedIssuers() {
                            return new java.security.cert.X509Certificate[0];
                        }
                    }
            };
            javax.net.ssl.SSLContext ctx = javax.net.ssl.SSLContext.getInstance("TLS");
            ctx.init(null, managers, new java.security.SecureRandom());
            return ctx.getSocketFactory();
        } catch (Throwable t) {
            return null;
        }
    }

    /** 把页面里所有表格的真实内容导出来，便于针对性修解析规则 */
    private void doDump() {
        String js = readAsset("dump_page.js");
        if (js.isEmpty()) {
            status.setText("导出脚本缺失，请重新安装");
            return;
        }
        status.setText("正在收集页面结构…");
        web.evaluateJavascript(js, new android.webkit.ValueCallback<String>() {
            @Override
            public void onReceiveValue(String value) {
                String text = value;
                try {
                    Object v = new JSONTokener(value).nextValue();
                    if (v instanceof String) {
                        text = (String) v;
                    }
                } catch (Exception e) {
                    // 原样显示
                }
                if (text == null || text.isEmpty()) {
                    status.setText("没读到页面内容");
                    return;
                }
                status.setText("v" + appVersion() + " · 已导出，可复制发我");
                showDump(text);
            }
        });
    }

    private void showDump(final String text) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(10);
        tv.setPadding(26, 26, 26, 26);
        tv.setTextIsSelectable(true);

        ScrollView sv = new ScrollView(this);
        sv.addView(tv);

        new AlertDialog.Builder(this)
                .setTitle("页面结构（共 " + text.length() + " 字）")
                .setView(sv)
                .setPositiveButton("复制", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int w) {
                        copyToClipboard(text);
                    }
                })
                .setNegativeButton("关闭", null)
                .show();
    }

    private void copyToClipboard(String text) {
        try {
            ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            if (cm != null) {
                cm.setPrimaryClip(ClipData.newPlainText("课程表页面结构", text));
                Toast.makeText(this, "已复制，粘贴发我即可", Toast.LENGTH_LONG).show();
            }
        } catch (Exception e) {
            Toast.makeText(this, "复制失败：" + e.getMessage(), Toast.LENGTH_SHORT).show();
        }
    }

    private void navigate() {
        String u = urlBar.getText().toString().trim();
        if (u.isEmpty()) {
            return;
        }
        if (!u.startsWith("http://") && !u.startsWith("https://")) {
            u = "https://" + u;
        }
        web.loadUrl(u);
    }

    private String readAsset(String name) {
        try (InputStream in = getAssets().open(name)) {
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) {
                bos.write(buf, 0, n);
            }
            return bos.toString("UTF-8");
        } catch (Exception e) {
            return "";
        }
    }

    private void doExtract() {
        String js = readAsset("extract.js");
        if (js.isEmpty()) {
            status.setText("提取脚本缺失，请重新安装 App");
            return;
        }
        extracting = true;
        extractBtn.setEnabled(false);
        status.setText("正在识别课表…（正方会先请求一次课表接口）");
        ui.removeCallbacks(timeoutTask);
        ui.postDelayed(timeoutTask, EXTRACT_TIMEOUT_MS);

        // 结果异步回来：window.__CTResult.deliver(json)
        web.evaluateJavascript(js, null);
    }

    private void finishExtract(String payload) {
        if (!extracting) {
            return;   // 超时后迟到的结果，忽略
        }
        extracting = false;
        ui.removeCallbacks(timeoutTask);
        extractBtn.setEnabled(true);

        if (payload == null || payload.isEmpty()) {
            status.setText("没读到结果，请确认课表页已经打开");
            return;
        }

        JSONObject obj;
        try {
            obj = new JSONObject(payload);
        } catch (Exception e) {
            status.setText("结果格式异常：" + e.getMessage());
            return;
        }

        if (!obj.optBoolean("ok")) {
            String msg = obj.optString("message", "没有识别到课表");
            String reason = obj.optString("reason", "");
            String report = buildReport(obj);
            status.setText("识别失败：" + msg);
            new AlertDialog.Builder(this)
                    .setTitle("没找到课表")
                    .setMessage(msg + "\n\n【诊断过程】\n" + report
                            + "\n\n点「导出页面」可把整页结构复制出来发我。")
                    .setPositiveButton("导出页面", new DialogInterface.OnClickListener() {
                        @Override
                        public void onClick(DialogInterface d, int w) {
                            doDump();
                        }
                    })
                    .setNegativeButton("知道了", null)
                    .show();
            return;
        }

        JSONArray arr = obj.optJSONArray("courses");
        final int n = arr == null ? 0 : arr.length();
        if (n == 0) {
            status.setText("认出了表格，但没解析出课程");
            return;
        }

        // Java 侧再兜一层：JS 那边没解析出周次时，这里按原文重新算一遍。
        // 两条独立的实现，一条出问题另一条还能补上。
        int fixedCount = 0;
        for (int i = 0; i < n; i++) {
            JSONObject c = arr.optJSONObject(i);
            if (c == null) {
                continue;
            }
            JSONArray have = c.optJSONArray("weeks");
            if (have != null && have.length() > 0) {
                continue;
            }
            String raw = c.optString("raw", "");
            if (raw.isEmpty()) {
                continue;
            }
            JSONArray fixed = parseWeeksFromText(raw);
            if (fixed.length() > 0) {
                try {
                    c.put("weeks", fixed);
                    fixedCount++;
                } catch (Exception ignored) {
                }
            }
        }
        if (fixedCount > 0) {
            try {
                obj.put("courses", arr);
            } catch (Exception ignored) {
            }
            status.setText("已补算 " + fixedCount + " 门课的周次");
        }

        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < Math.min(n, 7); i++) {
            JSONObject c = arr.optJSONObject(i);
            if (c == null) {
                continue;
            }
            sb.append("· ").append(c.optString("name"));
            String room = c.optString("location");
            if (!room.isEmpty()) {
                sb.append("（").append(room).append("）");
            }
            String teacher = c.optString("teacher");
            if (!teacher.isEmpty()) {
                sb.append(" ").append(teacher);
            }
            // 周次很关键：没解析出来的话课表每周都一样
            JSONArray w = c.optJSONArray("weeks");
            if (w == null || w.length() == 0) {
                sb.append("  [每周]");
            } else {
                sb.append("  第").append(w.optInt(0)).append("-").append(w.optInt(w.length() - 1))
                        .append("周(").append(w.length()).append("次)");
            }
            sb.append("\n");
        }
        if (n > 7) {
            sb.append("… 共 ").append(n).append(" 门课");
        }

        int noWeeks = 0;
        for (int i = 0; i < n; i++) {
            JSONObject c = arr.optJSONObject(i);
            JSONArray w = c == null ? null : c.optJSONArray("weeks");
            if (w == null || w.length() == 0) {
                noWeeks++;
            }
        }
        String warn = "";
        if (noWeeks > 0) {
            warn = "⚠ 有 " + noWeeks + "/" + n + " 门课没解析出周次，\n"
                    + "   这几门会在每一周都显示。\n\n";
        } else {
            warn = "✅ 全部 " + n + " 门课都带周次，切周会正常变化。\n\n";
        }

        final String finalPayload = obj.toString();
        new AlertDialog.Builder(this)
                .setTitle("识别到 " + n + " 门课")
                .setMessage(warn + sb.toString() + "\n\n导入后可以在课程详情里核对，"
                        + "地点/教师不对的话手动改。")
                .setPositiveButton("导入", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int w) {
                        saveAndFinish(finalPayload);
                    }
                })
                .setNeutralButton("查看数据", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int w) {
                        showRaw(finalPayload);
                    }
                })
                .setNegativeButton("再看看", null)
                .show();
    }

    /** 与 JS 侧同一套规则的周次解析，作为最后一道保险 */
    private static JSONArray parseWeeksFromText(String raw) {
        JSONArray out = new JSONArray();
        if (raw == null || raw.isEmpty()) {
            return out;
        }

        // 去掉零宽字符，全角数字转半角
        StringBuilder clean = new StringBuilder();
        for (int i = 0; i < raw.length(); i++) {
            char ch = raw.charAt(i);
            if (ch == '\u200b' || ch == '\u200c' || ch == '\u200d'
                    || ch == '\u200e' || ch == '\u200f' || ch == '\u202a'
                    || ch == '\u202b' || ch == '\u202c' || ch == '\u202d'
                    || ch == '\u202e' || ch == '\u2060' || ch == '\ufeff'
                    || ch == '\u00ad' || ch == '\u180e') {
                continue;
            }
            if (ch >= '\uff10' && ch <= '\uff19') {
                clean.append((char) (ch - 0xfee0));
            } else if (ch == '\uff0d') {
                clean.append('-');
            } else {
                clean.append(ch);
            }
        }
        String text = clean.toString();

        java.util.TreeSet<Integer> set = new java.util.TreeSet<Integer>();
        java.util.regex.Pattern range =
                java.util.regex.Pattern.compile("(\\d{1,2})\\s*[-~－至]\\s*(\\d{1,2})\\s*周");
        java.util.regex.Pattern single =
                java.util.regex.Pattern.compile("(\\d{1,2})(?!\\d)\\s*周");

        for (String seg : text.split("[,，;；、]")) {
            boolean odd = seg.contains("(单)") || seg.contains("（单）") || seg.contains("单周");
            boolean even = seg.contains("(双)") || seg.contains("（双）") || seg.contains("双周");

            java.util.regex.Matcher m = range.matcher(seg);
            while (m.find()) {
                addWeeks(set, Integer.parseInt(m.group(1)), Integer.parseInt(m.group(2)), odd, even);
            }
            java.util.regex.Matcher s = single.matcher(seg);
            while (s.find()) {
                // 「周数：」不是周次
                if (s.end() < seg.length() && seg.charAt(s.end()) == '数') {
                    continue;
                }
                int v = Integer.parseInt(s.group(1));
                addWeeks(set, v, v, odd, even);
            }
        }

        for (Integer v : set) {
            out.put(v);
        }
        return out;
    }

    private static void addWeeks(java.util.TreeSet<Integer> set, int a, int b,
                                 boolean odd, boolean even) {
        if (a < 1 || b < a || b > 30) {
            return;
        }
        for (int w = a; w <= b; w++) {
            if (odd && w % 2 == 0) {
                continue;
            }
            if (even && w % 2 == 1) {
                continue;
            }
            set.add(w);
        }
    }

    private String appVersion() {
        try {
            return getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
        } catch (Exception e) {
            return "?";
        }
    }

    /** 把提取过程的诊断信息拼成几行文字 */
    private String buildReport(JSONObject obj) {
        StringBuilder sb = new StringBuilder();
        JSONArray rep = obj.optJSONArray("report");
        if (rep != null) {
            for (int i = 0; i < rep.length(); i++) {
                sb.append("· ").append(rep.optString(i)).append("\n");
            }
        }
        JSONArray api = obj.optJSONArray("api");
        if (api != null && api.length() > 0) {
            sb.append("· 接口明细：\n");
            for (int i = 0; i < api.length(); i++) {
                JSONObject o = api.optJSONObject(i);
                if (o == null) {
                    continue;
                }
                sb.append("    ").append(o.optString("term", "?"))
                        .append("  ").append(o.optString("how", "?"))
                        .append("  ").append(o.optInt("bytes", 0)).append("B");
                String r = o.optString("reason", "");
                if (!r.isEmpty()) {
                    sb.append("  ").append(r);
                }
                sb.append("\n");
            }
        }
        if (sb.length() == 0) {
            sb.append("（无诊断信息）");
        }
        return sb.toString();
    }

    /** 把提取到的原始数据摊开显示，方便排查到底是哪一步丢了信息 */
    private void showRaw(String payload) {
        String text = payload;
        try {
            JSONObject o = new JSONObject(payload);
            JSONArray a = o.optJSONArray("courses");
            StringBuilder sb = new StringBuilder();
            sb.append("来源: ").append(o.optString("source", "?")).append("\n");
            JSONObject diag = o.optJSONObject("diagnostics");
            if (diag != null) {
                sb.append("诊断: ").append(diag.toString()).append("\n");
            }
            JSONArray rep0 = o.optJSONArray("report");
            if (rep0 != null && rep0.length() > 0) {
                sb.append("过程:\n");
                for (int i = 0; i < rep0.length(); i++) {
                    sb.append("  · ").append(rep0.optString(i)).append("\n");
                }
            }
            JSONArray api0 = o.optJSONArray("api");
            if (api0 != null && api0.length() > 0) {
                sb.append("接口:\n");
                for (int i = 0; i < api0.length(); i++) {
                    sb.append("  ").append(api0.optString(i)).append("\n");
                }
            }
            sb.append("课程数: ").append(a == null ? 0 : a.length()).append("\n\n");
            if (a != null) {
                for (int i = 0; i < a.length(); i++) {
                    JSONObject c = a.optJSONObject(i);
                    if (c == null) {
                        continue;
                    }
                    sb.append(c.optString("name")).append("\n");
                    JSONArray w = c.optJSONArray("weeks");
                    sb.append("  周次: ").append(w == null ? "[]" : w.toString()).append("\n");
                    // 原文是解析周次的依据，出问题时一眼能看出是文本不对还是解析不对
                    String raw = c.optString("raw", "");
                    if (!raw.isEmpty()) {
                        sb.append("  原文: ")
                          .append(raw.length() > 70 ? raw.substring(0, 70) : raw)
                          .append("\n");
                    }
                    // 周次没解析出来时，这里给出每个字符的码位，
                    // 用来确认是不是混进了看不见的字符
                    String note = c.optString("weekNote", "");
                    if (!note.isEmpty()) {
                        sb.append("  字符码: ").append(note).append("\n");
                    }
                    sb.append("  周").append(c.optInt("weekday"))
                      .append("  ").append(c.optInt("start")).append("-")
                      .append(c.optInt("end")).append("节  ")
                      .append(c.optString("location")).append("\n\n");
                }
            }
            text = sb.toString();
        } catch (Exception e) {
            // 解析失败就原样显示
        }

        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(11);
        tv.setPadding(36, 36, 36, 36);
        tv.setTextIsSelectable(true);

        ScrollView sv = new ScrollView(this);
        sv.addView(tv);

        new AlertDialog.Builder(this)
                .setTitle("提取到的原始数据")
                .setView(sv)
                .setPositiveButton("关闭", null)
                .show();
    }

    private void saveAndFinish(String json) {
        getSharedPreferences("course_table", MODE_PRIVATE)
                .edit().putString("extracted", json).apply();
        getPreferences(MODE_PRIVATE)
                .edit().putString("last_url", web.getUrl()).apply();
        Toast.makeText(this, "已导入，回到首页查看", Toast.LENGTH_SHORT).show();
        setResult(RESULT_OK);
        finish();
    }

    @Override
    public void onBackPressed() {
        if (web != null && web.canGoBack()) {
            web.goBack();
        } else {
            super.onBackPressed();
        }
    }

    @Override
    protected void onDestroy() {
        ui.removeCallbacks(timeoutTask);
        if (web != null) {
            web.destroy();
            web = null;
        }
        super.onDestroy();
    }
}
