package com.buct.coursetable;

import android.app.Activity;
import android.graphics.Bitmap;
import android.net.http.SslError;
import android.os.Bundle;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.webkit.*;
import android.widget.*;
import java.io.ByteArrayInputStream;
import java.util.Collections;

/** Only the school sees its login form. No JavaScript interface, page dump or copied cookies. */
public class LoginActivity extends Activity {
    private final SchoolOrigins origins = new SchoolOrigins();
    private Ui ui;
    private WebView web;
    private EditText address;
    private TextView origin, status;
    private Button extract, region;
    private String readyUrl;
    private int epoch;
    private boolean failed, asking;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        setContentView(R.layout.activity_login);
        ui = new Ui(this);
        web = findViewById(R.id.loginWebView);
        address = findViewById(R.id.urlBar);
        origin = findViewById(R.id.origin);
        status = findViewById(R.id.loginStatus);
        extract = findViewById(R.id.extractBtn);
        region = findViewById(R.id.ocrBtn);
        ((ImageView) findViewById(R.id.schoolIcon)).setColorFilter(ui.accent);
        ui.round(address, ui.soft, 14);
        ui.round(region, ui.soft, 15);
        ui.round(extract, ui.ink, 15);
        for (int id : new int[]{R.id.backBtn, R.id.authBtn, R.id.goBtn, R.id.extractBtn, R.id.ocrBtn})
            ui.touch(findViewById(id), 14);
        WebView.setWebContentsDebuggingEnabled(false);
        WebSettings s = web.getSettings();
        s.setAllowContentAccess(false);
        s.setAllowFileAccess(false);
        s.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        s.setSafeBrowsingEnabled(true);
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setCacheMode(WebSettings.LOAD_NO_CACHE);
        s.setJavaScriptCanOpenWindowsAutomatically(false);
        s.setGeolocationEnabled(false);
        s.setSupportMultipleWindows(false);
        s.setBuiltInZoomControls(true);
        s.setDisplayZoomControls(false);
        s.setUseWideViewPort(true);
        s.setLoadWithOverviewMode(true);
        CookieManager.getInstance().setAcceptThirdPartyCookies(web, false);
        web.setWebViewClient(new Client());
        clearSession();
        invalidatePage();
        Spinner schools = findViewById(R.id.schoolSpinner);
        ArrayAdapter<CharSequence> adapter = ArrayAdapter.createFromResource(this, R.array.school_names,
                android.R.layout.simple_spinner_item);
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        schools.setAdapter(adapter);
        String[] urls = getResources().getStringArray(R.array.school_urls);
        schools.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> parent, View view, int pos, long id) {
                reset();
                address.setText(urls[pos]);
                address.setSelection(0);
            }
            @Override public void onNothingSelected(AdapterView<?> parent) {}
        });
        findViewById(R.id.goBtn).setOnClickListener(v -> openSchool());
        findViewById(R.id.backBtn).setOnClickListener(v -> back());
        findViewById(R.id.authBtn).setOnClickListener(v -> addAuthDomain());
        address.setOnEditorActionListener((v, action, event) -> {
            if (action != EditorInfo.IME_ACTION_GO) return false;
            openSchool();
            return true;
        });
        extract.setOnClickListener(v -> readPage(false));
        region.setOnClickListener(v -> chooseRegion());
        View content = findViewById(android.R.id.content);
        content.getViewTreeObserver().addOnGlobalLayoutListener(() -> fitSchoolPage(content));
    }

    // Keep the official host visible even when the keyboard occupies most of a short window.
    private void fitSchoolPage(View content) {
        android.view.WindowInsets insets = content.getRootWindowInsets();
        boolean keyboard = android.os.Build.VERSION.SDK_INT >= 30 && insets != null
                ? insets.isVisible(android.view.WindowInsets.Type.ime())
                : content.getRootView().getHeight() - content.getHeight() > ui.dp(120);
        boolean compact = keyboard && web.isShown() && web.hasFocus() && content.getHeight() < ui.dp(350);
        int visibility = compact ? View.GONE : View.VISIBLE;
        if (status.getVisibility() == visibility) return;
        findViewById(R.id.schoolRow).setVisibility(visibility);
        findViewById(R.id.addressRow).setVisibility(visibility);
        findViewById(R.id.recognitionRow).setVisibility(visibility);
        status.setVisibility(visibility);
    }

    private void chooseRegion() {
        final String page = readyUrl;
        if (!current(epoch, page)) return;
        final int version = ++epoch;
        web.evaluateJavascript("document.readyState==='complete' && !document.querySelector("
                + "'input[type=password],input[autocomplete=one-time-code],input[name*=captcha i]')", allowed -> {
            if (!current(version, page)) return;
            if (!"true".equals(allowed)) {
                status.setText("请先完成登录并打开个人课表，不要框选登录页。");
                return;
            }
            status.setText("拖动框选可见课表，包含星期和左侧节次，避开个人信息。");
            extract.setEnabled(false);
            region.setEnabled(false);
            new LocalOcr(ui, this::imported).web(web, () -> current(version,page), () -> {
                if (current(version,page)) {
                    extract.setEnabled(true);
                    region.setEnabled(true);
                    status.setText("可以重新框选，也可以返回导入图片。");
                }
            });
        });
    }

    private boolean current(int version, String page) {
        return !isFinishing() && !isDestroyed() && version == epoch && !failed
                && origins.allows(page) && page.equals(readyUrl) && page.equals(web.getUrl());
    }

    private void readPage(boolean screenOnly) {
        final String page = readyUrl;
        if (!current(epoch, page)) { status.setText("请等待个人课表加载完成"); return; }
        final int version = ++epoch;
        extract.setEnabled(false);
        region.setEnabled(false);
        status.setText("正在读取课程和周次，请勿切换页面…");
        new PageReader(web, page, () -> current(version, page), result -> {
            extract.setEnabled(true);
            region.setEnabled(true);
            if (result == null || !result.optBoolean("ok")) {
                String reason = result == null ? "timeout" : result.optString("reason");
                org.json.JSONObject stats = result == null ? null : result.optJSONObject("stats");
                String counts = stats == null ? "" : getString(R.string.read_counts, stats.optInt("frames"),
                        stats.optInt("tables"), stats.optInt("blocked"));
                switch (reason) {
                    case "login": status.setText("请在学校页面完成登录，进入个人课表后重试。"); break;
                    case "page_changed": case "term_changed":
                        status.setText("请核对学期并点教务页面的「查询」，等表头和课程刷新后再识别。"); break;
                    case "empty":
                        status.setText(getString(R.string.read_empty,counts));
                        ui.confirm("当前页面能看到课程吗？",
                                "学校接口没有返回课程。请核对页面上显示的学年学期，确认后可以只识别可见课表。",
                                "识别可见课表", false, () -> { if (current(version,page)) readPage(true); });
                        break;
                    case "frame_blocked": status.setText(getString(R.string.read_restricted,counts)); break;
                    case "image": status.setText(getString(R.string.read_image,counts)); break;
                    case "timeout": case "loading":
                        status.setText("页面仍在加载或识别超时，请等课表显示完整后重试。"); break;
                    case "limit": status.setText(R.string.read_limit); break;
                    case "no_courses": status.setText(getString(R.string.read_unrecognized,counts)); break;
                    default: status.setText(getString(R.string.read_error,counts));
                }
                return;
            }
            try {
                String source = "zhengfang_api".equals(result.optString("source")) ? "正方学期课表"
                        : "dom_cards".equals(result.optString("source")) ? "网页课程卡片"
                        : "page_text".equals(result.optString("source")) ? "网页文本" : "网页表格";
                String label = result.optString("term", "");
                if (!label.matches("[0-9]{4}-[0-9]{4} 第[1-3]学期")) label = "";
                new ImportPreview(ui, ImportPreview.parseWeb(result), source, label, this::imported, () -> {
                    if (current(version,page)) readPage(screenOnly);
                    else status.setText("网页已变化，请在当前学期的个人课表页重新识别。");
                }).show();
                status.setText("请在预览中核对课程。取消不会写入课表。");
            } catch (Exception invalid) { status.setText("课表数据格式不正确，未写入任何课程。"); }
        }).start(screenOnly);
    }

    private void imported() {
        setResult(RESULT_OK);
        finish();
    }

    private void openSchool() {
        String url = Ui.value(address);
        if (SchoolOrigins.host(url) == null) {
            address.setError("请填写完整的学校官方 HTTPS 地址，仅支持标准端口");
            return;
        }
        confirm(url, true, true);
    }

    private void addAuthDomain() {
        if (web.getVisibility() != View.VISIBLE) { ui.toast("请先打开学校入口"); return; }
        Sheet sheet = new Sheet(ui, "添加认证域名", "取消", "核对");
        LinearLayout form = ui.group(sheet.body, "");
        EditText entry = ui.field(form, "域名", "", 253, false);
        entry.setHint("学校公布的认证域名");
        entry.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_VARIATION_URI
                | android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        entry.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        ui.foot(sheet.body, "只填域名，不含路径。授权仅在本次登录中有效。");
        sheet.submit.setOnClickListener(v -> {
            String name = Ui.value(entry);
            if (!name.matches("[a-zA-Z0-9.-]+") || SchoolOrigins.host("https://" + name) == null) {
                entry.setError("请仅输入学校公布的完整认证域名");
                return;
            }
            sheet.dismiss();
            confirm("https://" + name, false, false);
        });
        sheet.show();
    }

    private void confirm(String url, boolean primary, boolean navigate) {
        String host = SchoolOrigins.host(url);
        if (host == null || asking || isFinishing() || isDestroyed()) return;
        asking = true;
        int version = epoch;
        ui.confirm(primary ? "核对学校官方入口" : "核对认证域名",
                "https://" + host + "\n\n请与学校公布的地址逐字核对。仅在确认属于学校或认证平台后继续，授权仅本次有效。",
                "确认域名", false, () -> {
                    if (epoch != version) return;
                    if (primary) reset();
                    origins.confirm(url);
                    if (navigate) {
                        findViewById(R.id.instructions).setVisibility(View.GONE);
                        web.setVisibility(View.VISIBLE);
                        address.clearFocus();
                        if (primary) {
                            int request = epoch;
                            CookieManager.getInstance().removeAllCookies(ignored -> {
                                if (!isFinishing() && !isDestroyed() && epoch == request && origins.allows(url))
                                    web.loadUrl(url);
                            });
                        } else web.loadUrl(url);
                    } else ui.toast("已允许该域名，请重试学校登录");
                }).setOnDismissListener(d -> asking = false);
    }

    private void reset() {
        invalidatePage();
        origins.reset();
        failed = true;
        if (web.getUrl() != null) {
            web.stopLoading();
            web.setVisibility(View.GONE);
            findViewById(R.id.instructions).setVisibility(View.VISIBLE);
            web.loadUrl("about:blank");
            web.clearHistory();
            clearSession();
        }
        origin.setText("未连接 · 请核对学校入口");
    }
    private void clearSession() {
        CookieManager.getInstance().removeAllCookies(null);
        WebStorage.getInstance().deleteAllData();
        web.clearCache(true);
        web.clearFormData();
    }
    private void invalidatePage() {
        epoch++;
        readyUrl = null;
        extract.setEnabled(false);
        region.setEnabled(false);
    }
    private void stop(String reason) {
        invalidatePage();
        failed = true;
        web.stopLoading();
        web.setVisibility(View.GONE);
        findViewById(R.id.instructions).setVisibility(View.VISIBLE);
        origin.setText("已停止加载");
        status.setText(reason);
    }

    private final class Client extends WebViewClient {
        @Override public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
            String url = request.getUrl().toString();
            if (origins.allows(url)) return false;
            if (request.isForMainFrame()) {
                if (SchoolOrigins.host(url) != null && "GET".equals(request.getMethod())) {
                    confirm(url, false, true);
                } else status.setText("已阻止不受信任的跳转。请检查学校官方入口。");
            }
            return true;
        }
        @Override public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
            if (origins.allows(request.getUrl().toString())) return null;
            // Also enforce for form POSTs and subresources which never reach shouldOverrideUrlLoading.
            return new WebResourceResponse("text/plain", "utf-8", 403, "Blocked",
                    Collections.emptyMap(), new ByteArrayInputStream(new byte[0]));
        }
        @Override public void onPageStarted(WebView view, String url, Bitmap favicon) {
            if ("about:blank".equals(url)) return;
            if (!origins.allows(url)) { stop("域名尚未确认，已阻止加载。"); return; }
            invalidatePage();
            failed = false;
            origin.setText(getString(R.string.school_origin, SchoolOrigins.host(url)));
            status.setText("学校网页加载中…");
            int page = epoch;
            view.postDelayed(() -> {
                if (!isDestroyed() && page == epoch && readyUrl == null)
                    status.setText("加载较慢。请检查网络或学校公布的认证域名，也可返回导入图片。");
            }, 12000);
        }
        @Override public void onPageFinished(WebView view, String url) {
            if (failed || !origins.allows(url) || !url.equals(view.getUrl())) return;
            readyUrl = url;
            origin.setText(getString(R.string.school_origin, SchoolOrigins.host(url)));
            status.setText("请自行登录并选择学年学期。仅在个人课表完整显示后识别。");
            extract.setEnabled(true);
            region.setEnabled(true);
        }
        @Override public void doUpdateVisitedHistory(WebView view, String url, boolean reload) {
            if (readyUrl != null && !readyUrl.equals(url)) {
                invalidatePage();
                if (origins.allows(url) && !failed && url.equals(view.getUrl())) {
                    readyUrl = url;
                    extract.setEnabled(true);
                    region.setEnabled(true);
                }
            }
        }
        @Override public void onReceivedError(WebView view, WebResourceRequest req, WebResourceError error) {
            if (!failed && req.isForMainFrame() && !"about:blank".equals(req.getUrl().toString()))
                stop("无法连接。请检查网络或学校入口，也可导入学校允许导出的课表图片。");
        }
        @Override public void onReceivedHttpError(WebView view, WebResourceRequest req, WebResourceResponse response) {
            if (!failed && req.isForMainFrame()) stop("页面不可用或登录已失效。请核对认证域名并重新登录。");
        }
        @Override public void onReceivedSslError(WebView view, SslErrorHandler handler, SslError error) {
            rejectCertificate(handler::cancel);
        }
    }

    void rejectCertificate(Runnable cancel) {
        cancel.run();
        stop("证书验证失败，已停止登录。请使用学校公布的 HTTPS 入口或联系学校。");
    }

    private void back() {
        if (!failed && web.canGoBack()) {
            WebBackForwardList history = web.copyBackForwardList();
            WebHistoryItem previous = history.getItemAtIndex(history.getCurrentIndex() - 1);
            if (previous != null && origins.allows(previous.getUrl())) { web.goBack(); return; }
        }
        finish();
    }
    @Override public void onBackPressed() { back(); }
    @Override protected void onDestroy() {
        invalidatePage();
        origins.reset();
        web.stopLoading();
        clearSession();
        web.clearHistory();
        web.setWebViewClient(new WebViewClient());
        ((ViewGroup) web.getParent()).removeView(web);
        web.destroy();
        super.onDestroy();
    }
}
