package com.buct.coursetable;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Bitmap;
import android.net.http.SslError;
import android.os.Bundle;
import android.view.View;
import android.view.animation.AccelerateInterpolator;
import android.webkit.JavascriptInterface;
import android.webkit.SslErrorHandler;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.TextView;

/**
 * 课程表 App 外壳。
 *
 * 页面本体是 web 那一套（周视图、课程详情、备注），
 * 导入走内置浏览器：学生在 WebView 里自己登录教务系统，
 * 由 LoginActivity 从页面里提取课表，密码不经过任何服务器。
 */
public class MainActivity extends Activity {

    private static final int REQ_LOGIN = 1001;

    private WebView webView;
    private View splash;
    private View errorView;
    private TextView errorText;

    /** 暴露给网页的原生能力 */
    public class NativeBridge {
        @JavascriptInterface
        public boolean available() {
            return true;
        }

        @JavascriptInterface
        public void openLogin() {
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    startActivityForResult(
                            new Intent(MainActivity.this, LoginActivity.class), REQ_LOGIN);
                }
            });
        }

        @JavascriptInterface
        public String getExtracted() {
            return getSharedPreferences("course_table", MODE_PRIVATE)
                    .getString("extracted", "");
        }

        @JavascriptInterface
        public void clearExtracted() {
            getSharedPreferences("course_table", MODE_PRIVATE)
                    .edit().remove("extracted").apply();
        }
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        webView = findViewById(R.id.webView);
        splash = findViewById(R.id.splashView);
        errorView = findViewById(R.id.errorView);
        errorText = findViewById(R.id.errorText);

        webView.addJavascriptInterface(new NativeBridge(), "CourseTableNative");

        WebSettings s = webView.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);      // localStorage：课程备注存在这里
        s.setDatabaseEnabled(true);
        s.setCacheMode(WebSettings.LOAD_DEFAULT);
        s.setUseWideViewPort(true);
        s.setLoadWithOverviewMode(true);
        s.setSupportZoom(false);
        s.setBuiltInZoomControls(false);
        s.setAllowFileAccess(false);
        s.setAllowContentAccess(false);
        s.setMediaPlaybackRequiresUserGesture(true);

        webView.setWebViewClient(new WebViewClient() {

            /**
             * 樱花 frp 的「自动 HTTPS」用的是自签名证书，CN 还是 dx.frp-bar.com，
             * 和我们访问的 frp-bar.com 对不上。浏览器会弹「继续前往」允许绕过，
             * WebView 默认直接 cancel，表现出来就是白屏。
             *
             * 这里只对指定的隧道域名放行，其他站点仍然严格校验。
             */
            @Override
            public void onReceivedSslError(WebView view, SslErrorHandler handler, SslError err) {
                String url = (err != null) ? err.getUrl() : null;
                if (url != null && (url.contains("frp-bar.com") || url.contains("natfrp"))) {
                    handler.proceed();
                } else {
                    handler.cancel();
                    showError("证书校验失败，已阻止加载：\n" + url);
                }
            }

            @Override
            public void onPageStarted(WebView view, String url, Bitmap favicon) {
                showSplash();
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                errorView.setVisibility(View.GONE);
                splash.postDelayed(new Runnable() {
                    @Override
                    public void run() {
                        hideSplash();
                    }
                }, 250);
            }

            @Override
            public void onReceivedError(WebView view, WebResourceRequest request,
                                        WebResourceError error) {
                // 只处理主文档的失败，子资源失败不影响使用
                if (request != null && request.isForMainFrame()) {
                    String desc = (error != null) ? String.valueOf(error.getDescription()) : "未知错误";
                    showError("打不开课表\n\n" + desc
                            + "\n\n请确认：\n1. 手机能上网\n2. 服务器还在运行\n3. 隧道地址没变");
                }
            }

            @Override
            public boolean shouldOverrideUrlLoading(WebView view, String url) {
                return false;   // 站内跳转都留在 WebView 里
            }
        });

        Button retry = findViewById(R.id.retryBtn);
        retry.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                errorView.setVisibility(View.GONE);
                showSplash();
                webView.loadUrl(getString(R.string.app_url));
            }
        });

        webView.loadUrl(getString(R.string.app_url));
    }

    private void showSplash() {
        splash.animate().cancel();
        splash.setAlpha(1f);
        splash.setVisibility(View.VISIBLE);
    }

    private void hideSplash() {
        if (splash.getVisibility() != View.VISIBLE) {
            return;
        }
        splash.animate()
                .alpha(0f)
                .setDuration(300)
                .setInterpolator(new AccelerateInterpolator())
                .withEndAction(new Runnable() {
                    @Override
                    public void run() {
                        splash.setVisibility(View.GONE);
                    }
                })
                .start();
    }

    private void showError(String msg) {
        if (errorText != null) {
            errorText.setText(msg);
        }
        errorView.setVisibility(View.VISIBLE);
        hideSplash();
    }

    @Override
    public void onBackPressed() {
        if (errorView.getVisibility() == View.VISIBLE) {
            errorView.setVisibility(View.GONE);
            return;
        }
        if (webView != null && webView.canGoBack()) {
            webView.goBack();
        } else {
            super.onBackPressed();
        }
    }

    @Override
    protected void onDestroy() {
        if (webView != null) {
            webView.loadUrl("about:blank");
            webView.destroy();
            webView = null;
        }
        super.onDestroy();
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_LOGIN) {
            // 通知网页：原生那边可能有新导入的课表
            if (webView != null) {
                webView.evaluateJavascript(
                        "(function(){try{if(window.__onNativeReturn)window.__onNativeReturn();}catch(e){}})()",
                        null);
            }
            errorView.setVisibility(View.GONE);
        }
    }
}
