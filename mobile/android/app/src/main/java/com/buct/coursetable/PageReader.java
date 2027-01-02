package com.buct.coursetable;

import android.webkit.WebView;
import android.os.Handler;
import android.os.Looper;
import org.json.JSONObject;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/**
 * No native object or web message handler is installed. evaluateJavascript runs on the main
 * frame. Poll one unpredictable, short-lived result slot, bound to this document and tap.
 */
final class PageReader {
    private final WebView web;
    private final String url;
    private final String slot = "__local_" + UUID.randomUUID().toString().replace("-", "");
    private final BooleanSupplier active;
    private final Consumer<JSONObject> done;
    private boolean closed;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable timeout = () -> finish(null);

    PageReader(WebView web, String url, BooleanSupplier active, Consumer<JSONObject> done) {
        this.web = web;
        this.url = url;
        this.active = active;
        this.done = done;
    }

    private boolean valid() {
        return !closed && active.getAsBoolean() && url.equals(web.getUrl());
    }

    static String asset(WebView web, String name) throws java.io.IOException {
        try (InputStream stream = web.getContext().getAssets().open(name)) {
            ByteArrayOutputStream code = new ByteArrayOutputStream();
            byte[] buffer = new byte[8192];
            int n;
            while ((n = stream.read(buffer)) != -1) code.write(buffer, 0, n);
            return new String(code.toByteArray(), StandardCharsets.UTF_8);
        }
    }

    void start() { start(false); }

    void start(boolean screenOnly) {
        if (!valid()) return;
        try {
            String js = asset(web,"extract.js");
            String key = JSONObject.quote(slot);
            String href = JSONObject.quote(url);
            handler.postDelayed(timeout, 12000);
            web.evaluateJavascript("(function(){if(window!==top||location.href!==" + href + ")return false;"
                    + "const id=" + key + ",page=location.href;"
                    + "const reply=function(value){if(location.href!==page)return;"
                    + "window[id]={id:id,page:page,value:value};setTimeout(function(){delete window[id]},13000)};"
                    + js + "\n(reply,location," + screenOnly + ");return true;})()", ack -> {
                if ("true".equals(ack)) poll(); else finish(null);
            });
        } catch (Exception failure) { finish(null); }
    }
    private void poll() {
        if (!valid()) return;
        web.evaluateJavascript("(function(){const k='" + slot + "';if(window!==top||!window[k])return null;"
                + "const result=window[k];delete window[k];return location.href===result.page?result:false})()", raw -> {
            if (!valid()) return;
            if ("null".equals(raw)) { handler.postDelayed(this::poll, 150); return; }
            if (raw == null || raw.length() > 360000) { finish(null); return; }
            try {
                JSONObject packet = new JSONObject(raw);
                if (slot.equals(packet.optString("id")) && url.equals(packet.optString("page"))) {
                    finish(packet.getJSONObject("value"));
                } else finish(null);
            } catch (Exception invalid) { finish(null); }
        });
    }
    private void finish(JSONObject object) {
        if (!valid()) return;
        closed = true;
        handler.removeCallbacks(timeout);
        done.accept(object);
    }
}
