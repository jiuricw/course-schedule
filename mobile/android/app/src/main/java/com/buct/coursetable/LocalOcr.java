package com.buct.coursetable;

import android.app.Dialog;
import android.graphics.*;
import android.net.Uri;
import android.util.Base64;
import android.view.*;
import android.webkit.WebView;
import android.widget.*;
import com.google.mlkit.vision.common.InputImage;
import com.google.mlkit.vision.text.Text;
import com.google.mlkit.vision.text.TextRecognition;
import com.google.mlkit.vision.text.TextRecognizer;
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/** Only an explicitly selected rectangle is sent to the bundled recognizer, in memory. */
final class LocalOcr {
    private final Ui ui;
    private final Runnable done;

    LocalOcr(Ui ui, Runnable done) { this.ui = ui; this.done = done; }

    private static class Selection extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        final Rect rect = new Rect();
        private int anchorX, anchorY;
        Selection(Ui ui) {
            super(ui.a);
            setContentDescription("从课表左上角拖到右下角，包含星期和节次标记");
        }
        @Override protected void onDraw(Canvas canvas) {
            if (rect.isEmpty()) { canvas.drawColor(0x330f1e37); return; }
            canvas.save();
            canvas.clipOutRect(rect);
            canvas.drawColor(0x990f1e37);
            canvas.restore();
            paint.setColor(0xff15a37e);
            paint.setStrokeWidth(5);
            paint.setStyle(Paint.Style.STROKE);
            canvas.drawRect(rect, paint);
        }
        @Override public boolean onTouchEvent(MotionEvent event) {
            int x = Math.min(getWidth(), Math.max(0, (int) event.getX()));
            int y = Math.min(getHeight(), Math.max(0, (int) event.getY()));
            if (event.getActionMasked() == MotionEvent.ACTION_DOWN) {
                anchorX = x; anchorY = y;
                getParent().requestDisallowInterceptTouchEvent(true);
            }
            rect.set(Math.min(x,anchorX), Math.min(y,anchorY), Math.max(x,anchorX), Math.max(y,anchorY));
            invalidate();
            if (event.getActionMasked() == MotionEvent.ACTION_UP) performClick();
            return true;
        }
        @Override public boolean performClick() { super.performClick(); return true; }
        boolean valid() { return rect.width() >= 80 && rect.height() >= 60; }
    }

    void web(WebView web, BooleanSupplier active, Runnable close) {
        FrameLayout parent = (FrameLayout) web.getParent();
        Selection selection = new Selection(ui);
        parent.addView(selection, new FrameLayout.LayoutParams(-1, -1));
        LinearLayout controls = ui.box(true, 4);
        controls.setBackgroundColor(ui.surface);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM);
        parent.addView(controls, lp);
        Runnable cancel = () -> {
            parent.removeView(controls);
            parent.removeView(selection);
            close.run();
        };
        ui.flex(controls, ui.button("取消", false, v -> cancel.run()), 0);
        ui.flex(controls, ui.button("只识别框内", true, v -> {
            if (!active.getAsBoolean()) { cancel.run(); return; }
            if (!selection.valid()) { ui.toast("请拖动框选，包含星期和节次"); return; }
            Rect r = new Rect(selection.rect);
            v.setEnabled(false);
            // Hardware WebView.draw() can return a completely blank bitmap for canvas pages.
            // Crop inside the original frame and never pass the full page to Android.
            try {
                String script = PageReader.asset(web,"region.js") + "(" + r.left + "," + r.top + ","
                        + r.right + "," + r.bottom + "," + web.getWidth() + "," + web.getHeight()
                        + "," + org.json.JSONObject.quote(web.getUrl()) + ")";
                web.evaluateJavascript(script, raw -> {
                    if (selection.getParent() == null) return;
                    cancel.run();
                    if (!active.getAsBoolean()) return;
                    if (raw == null || raw.length() > 2400000 || !raw.startsWith("\"data:image/")) {
                        ui.toast("请框选清晰的课表图片或画布。受限页面请使用学校允许导出的图片。");
                        return;
                    }
                    ui.task(() -> decodeRegion(raw), bitmap -> {
                        if (!active.getAsBoolean()) return;
                        if (bitmap == null) ui.toast("无法读取选区，请缩小范围重试");
                        else recognize(bitmap,active);
                    });
                });
            } catch (Exception error) { cancel.run(); ui.toast("无法读取选区"); }
        }), 8);
    }

    private static Bitmap decodeRegion(String raw) {
        try {
            Object decoded = new org.json.JSONTokener(raw).nextValue();
            if (!(decoded instanceof String)) return null;
            String uri = (String) decoded;
            if (!uri.startsWith("data:image/png;base64,") && !uri.startsWith("data:image/jpeg;base64,")) return null;
            byte[] bytes = Base64.decode(uri.substring(uri.indexOf(',')+1), Base64.DEFAULT);
            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inJustDecodeBounds = true;
            BitmapFactory.decodeByteArray(bytes,0,bytes.length,opts);
            if (opts.outWidth < 32 || opts.outHeight < 32 || opts.outWidth > 2700 || opts.outHeight > 2700
                    || (long) opts.outWidth * opts.outHeight > 4000000) return null;
            return BitmapFactory.decodeByteArray(bytes,0,bytes.length);
        } catch (Exception malformed) { return null; }
    }

    void image(Uri uri) {
        ui.task(() -> {
            try {
                BitmapFactory.Options opts = new BitmapFactory.Options();
                opts.inJustDecodeBounds = true;
                try (InputStream stream = ui.a.getContentResolver().openInputStream(uri)) {
                    BitmapFactory.decodeStream(stream, null, opts);
                }
                if (opts.outHeight < 60 || opts.outWidth < 80 || opts.outWidth > 32000 || opts.outHeight > 32000) return null;
                opts.inSampleSize = 1;
                while (Math.max(opts.outWidth,opts.outHeight) / opts.inSampleSize > 3200) opts.inSampleSize *= 2;
                opts.inJustDecodeBounds = false;
                try (InputStream stream = ui.a.getContentResolver().openInputStream(uri)) {
                    return BitmapFactory.decodeStream(stream, null, opts);
                }
            } catch (Exception invalid) { return null; }
        }, bitmap -> {
            if (bitmap == null) { ui.toast("无法读取图片，请选用清晰的课表截图"); return; }
            Dialog dialog = new Dialog(ui.a, R.style.AppTheme);
            ui.navigation(dialog.getWindow());
            dialog.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
            LinearLayout root = ui.box(false, 12);
            ui.add(root, ui.label("拖动框选课表，包含星期、节次，避开个人信息。", 16, ui.ink, true), 8);
            FrameLayout frame = new FrameLayout(ui.a);
            root.addView(frame, new LinearLayout.LayoutParams(-1, 0, 1f));
            ImageView photo = new ImageView(ui.a);
            photo.setScaleType(ImageView.ScaleType.FIT_CENTER);
            photo.setImageBitmap(bitmap);
            frame.addView(photo, new FrameLayout.LayoutParams(-1, -1));
            Selection selection = new Selection(ui);
            frame.addView(selection, new FrameLayout.LayoutParams(-1, -1));
            LinearLayout controls = ui.box(true, 0);
            ui.add(root, controls, 8);
            ui.flex(controls, ui.button("取消", false, v -> dialog.dismiss()), 0);
            ui.flex(controls, ui.button("只识别框内", true, v -> {
                RectF mapped = new RectF(selection.rect);
                Matrix inverse = new Matrix();
                photo.getImageMatrix().invert(inverse);
                inverse.mapRect(mapped);
                Rect rect = new Rect();
                mapped.roundOut(rect);
                if (!rect.intersect(0,0,bitmap.getWidth(),bitmap.getHeight()) || rect.width() < 80 || rect.height() < 60) {
                    ui.toast("请拖动框选课表区域");
                    return;
                }
                Bitmap crop = Bitmap.createBitmap(bitmap, rect.left,rect.top,rect.width(),rect.height());
                dialog.dismiss();
                recognize(crop, () -> true);
            }), 8);
            dialog.setContentView(root);
            dialog.show();
        });
    }

    static void readBoxes(Bitmap crop, Consumer<List<GridReader.Box>> result, Runnable failure) {
        TextRecognizer model = TextRecognition.getClient(new ChineseTextRecognizerOptions.Builder().build());
        model.process(InputImage.fromBitmap(crop,0))
                .addOnSuccessListener(text -> {
                    List<GridReader.Box> boxes = new ArrayList<>();
                    for (Text.TextBlock block : text.getTextBlocks()) {
                        for (Text.Line line : block.getLines()) {
                            Rect r = line.getBoundingBox();
                            if (r != null) boxes.add(new GridReader.Box(line.getText(),r.centerX(),r.centerY(),r.height()));
                        }
                    }
                    result.accept(boxes);
                }).addOnFailureListener(e -> failure.run()).addOnCompleteListener(task -> model.close());
    }
    private void recognize(Bitmap bitmap, BooleanSupplier active) {
        Sheet busy = new Sheet(ui, "正在本机识别", "取消", null);
        ui.foot(busy.body, "正在匹配星期列和节次行…");
        busy.show();
        readBoxes(bitmap, boxes -> {
            if (!busy.isShowing() || ui.a.isDestroyed() || ui.a.isFinishing()) return;
            busy.dismiss();
            if (!active.getAsBoolean()) return;
            List<Course> courses = GridReader.parse(boxes);
            if (courses.isEmpty()) {
                ui.toast("未定位课表网格，请保留星期和左侧节次，或手动添加");
                return;
            }
            new ImportPreview(ui, courses, "本地图片识别", "", done).show();
        }, () -> {
            if (!busy.isShowing() || ui.a.isDestroyed()) return;
            busy.dismiss();
            ui.toast("本机识别未完成，请尝试更清晰的图片");
        });
    }
}
