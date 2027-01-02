package com.buct.coursetable;

import android.app.Activity;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.InsetDrawable;
import android.graphics.drawable.RippleDrawable;
import android.graphics.drawable.StateListDrawable;
import android.os.Build;
import android.text.InputFilter;
import android.text.InputType;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.view.inputmethod.EditorInfo;
import android.widget.*;
import java.util.concurrent.Callable;
import java.util.function.Consumer;

import static android.view.ViewGroup.LayoutParams.*;

final class Ui {
    final Activity a;
    final int ink, muted, surface, panel, grouped, accent, swatch, invert, soft, rule, selected, positive, danger;
    final int[] paper, text, edge;
    final boolean dark;
    private final java.util.Map<String, Integer> palette = new java.util.HashMap<>();
    final float scale;

    Ui(Activity activity) {
        a = activity;
        ink = a.getColor(R.color.ink);
        muted = a.getColor(R.color.muted);
        surface = a.getColor(R.color.surface);
        panel = a.getColor(R.color.panel);
        grouped = a.getColor(R.color.grouped);
        soft = a.getColor(R.color.soft);
        rule = a.getColor(R.color.rule);
        accent = a.getColor(R.color.accent);
        swatch = a.getColor(R.color.swatch);
        invert = a.getColor(R.color.invert);
        selected = a.getColor(R.color.selected);
        positive = a.getColor(R.color.positive);
        danger = a.getColor(R.color.danger);
        dark = Color.red(surface) < 128;
        paper = a.getResources().getIntArray(R.array.lesson_paper);
        text = a.getResources().getIntArray(R.array.lesson_ink);
        edge = a.getResources().getIntArray(R.array.lesson_edge);
        scale = a.getResources().getConfiguration().fontScale;
        navigation(a.getWindow());
    }

    void navigation(Window window) {
        View decor = window.getDecorView();
        if (Build.VERSION.SDK_INT >= 30 && window.getInsetsController() != null) {
            int light = android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
                    | android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS;
            window.getInsetsController().setSystemBarsAppearance(dark ? 0 : light, light);
        } else if (!dark) {
            decor.setSystemUiVisibility(decor.getSystemUiVisibility() | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
                    | View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR);
        }
    }
    int dp(int v) { return Math.round(a.getResources().getDisplayMetrics().density * v); }
    int width() { return a.getResources().getConfiguration().screenWidthDp; }
    boolean rail() {
        int height = a.getResources().getConfiguration().screenHeightDp;
        return width() >= 560 && height < 500;
    }
    int contentWidth() { return width() - (rail() ? 73 : 0); }
    void colorsForTerm(java.util.List<String> names) {
        palette.clear();
        for (String name : names) palette.putIfAbsent(name, palette.size() % paper.length);
    }
    int tint(Course c) { return palette.getOrDefault(c.name, 0); }
    LinearLayout box(boolean row, int padding) {
        LinearLayout l = new LinearLayout(a);
        l.setOrientation(row ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
        if (row) l.setGravity(Gravity.CENTER_VERTICAL);
        pad(l, padding, padding);
        return l;
    }
    void pad(View v, int h, int y) { v.setPadding(dp(h), dp(y), dp(h), dp(y)); }
    GradientDrawable shape(int color, int radius) {
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(color);
        bg.setCornerRadius(dp(radius));
        return bg;
    }
    void round(View v, int color, int radius) { v.setBackground(shape(color, radius)); }
    void touch(View v, int radius) {
        v.setForeground(new RippleDrawable(ColorStateList.valueOf(dark ? 0x38ffffff : 0x24000000),
                null, shape(Color.WHITE, radius)));
        v.setFocusable(true);
    }
    void clickable(View view, int radius, View.OnClickListener action) {
        view.setOnClickListener(action);
        touch(view, radius);
    }
    void add(LinearLayout box, View view, int gap) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT);
        p.topMargin = dp(gap);
        box.addView(view, p);
    }
    void flex(LinearLayout row, View v, int left) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f);
        p.leftMargin = dp(left);
        row.addView(v, p);
    }
    void line(LinearLayout parent, int inset) {
        View line = new View(a);
        line.setBackgroundColor(rule);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(MATCH_PARENT, Math.max(1, dp(1) / 2));
        p.leftMargin = dp(inset);
        parent.addView(line, p);
    }
    TextView label(String text, float size, int color, boolean bold) {
        TextView t = new TextView(a);
        t.setText(text);
        t.setTextSize(size);
        t.setTextColor(color);
        t.setIncludeFontPadding(false);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }
    TextView oneLine(String text, int size, int color, boolean bold) {
        TextView t = label(text, size, color, bold);
        t.setSingleLine(true);
        t.setEllipsize(TextUtils.TruncateAt.END);
        return t;
    }
    ImageView icon(int res, int size, int color) {
        ImageView view = new ImageView(a);
        view.setImageResource(res);
        view.setColorFilter(color);
        view.setScaleType(ImageView.ScaleType.FIT_CENTER);
        view.setLayoutParams(new LinearLayout.LayoutParams(dp(size), dp(size)));
        view.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        return view;
    }
    ImageButton iconButton(int res, String description, boolean filled, View.OnClickListener click) {
        ImageButton b = new ImageButton(a, null, 0);
        b.setLayoutParams(new LinearLayout.LayoutParams(dp(48), dp(48)));
        b.setImageResource(res);
        b.setScaleType(ImageView.ScaleType.FIT_CENTER);
        b.setColorFilter(filled ? invert : ink);
        pad(b, filled ? 13 : 11, filled ? 13 : 11);
        if (filled) b.setBackground(new InsetDrawable(shape(ink, 10), dp(8)));
        b.setContentDescription(description);
        b.setTooltipText(description);
        clickable(b, 20, click);
        return b;
    }
    Button action(String text, int color, boolean bold, View.OnClickListener click) {
        Button b = new Button(a, null, 0);
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        b.setMinHeight(dp(48));
        b.setMinimumHeight(dp(48));
        b.setAllCaps(false);
        b.setGravity(Gravity.CENTER);
        b.setIncludeFontPadding(false);
        b.setTextSize(16);
        b.setText(text);
        b.setTextColor(new ColorStateList(new int[][] {new int[]{-android.R.attr.state_enabled}, new int[0]},
                new int[]{(color & 0x00ffffff) | 0x70000000, color}));
        if (bold) b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setStateListAnimator(null);
        pad(b, 10, 6);
        clickable(b, 14, click);
        return b;
    }
    Button button(String text, boolean primary, View.OnClickListener action) {
        Button b = action(text, primary ? invert : ink, true, action);
        round(b, primary ? ink : soft, 15);
        return b;
    }
    LinearLayout group(LinearLayout parent, String title) {
        if (!title.isEmpty()) {
            TextView t = label(title, 13, muted, false);
            pad(t, 13, 0);
            if (Build.VERSION.SDK_INT >= 28) t.setAccessibilityHeading(true);
            add(parent, t, 20);
        }
        LinearLayout group = box(false, 0);
        round(group, panel, 17);
        group.setClipToOutline(true);
        add(parent, group, title.isEmpty() ? 12 : 7);
        return group;
    }
    void foot(LinearLayout parent, String note) {
        TextView t = label(note, 13, muted, false);
        pad(t, 12, 0);
        add(parent, t, 7);
    }
    LinearLayout row(LinearLayout group, int icon, String title, String subtitle, View.OnClickListener click) {
        if (group.getChildCount() > 0) line(group, icon == 0 ? 16 : 54);
        LinearLayout row = box(true, 0);
        row.setMinimumHeight(dp(54));
        pad(row, 15, 11);
        if (icon != 0) row.addView(icon(icon, 23, ink));
        LinearLayout words = box(false, 0);
        flex(row, words, icon == 0 ? 0 : 14);
        add(words, label(title, 16, ink, false), 0);
        if (!subtitle.isEmpty()) add(words, label(subtitle, 13, muted, false), 3);
        if (click != null) {
            row.addView(icon(R.drawable.ic_next, 16, muted));
            clickable(row, 8, click);
        }
        add(group, row, 0);
        return row;
    }
    CompoundButton toggle(boolean checked, String description) {
        // The app uses the framework Activity / Material theme, with no AppCompat runtime.
        Switch s = new Switch(a);
        s.setShowText(false);
        s.setContentDescription(description);
        s.setMinHeight(dp(48));
        s.setSwitchMinWidth(dp(50));
        GradientDrawable thumb = new GradientDrawable() {
            @Override public void draw(android.graphics.Canvas canvas) {
                int save = canvas.save();
                canvas.scale(.86f, .86f, getBounds().exactCenterX(), getBounds().exactCenterY());
                super.draw(canvas);
                canvas.restoreToCount(save);
            }
        };
        thumb.setShape(GradientDrawable.OVAL);
        thumb.setColor(Color.WHITE);
        thumb.setSize(dp(30), dp(30));
        s.setThumbDrawable(thumb);
        StateListDrawable track = new StateListDrawable();
        for (boolean on : new boolean[]{true, false}) {
            GradientDrawable bar = shape(on ? 0xff179653 : dark ? 0xff5c5c62 : 0xffc8c8ce, 16);
            bar.setSize(dp(50), dp(30));
            track.addState(on ? new int[]{android.R.attr.state_checked} : new int[0], bar);
        }
        s.setTrackDrawable(track);
        s.setSplitTrack(false);
        s.setChecked(checked);
        return s;
    }
    EditText field(LinearLayout group, String title, String text, int max, boolean number) {
        if (group.getChildCount() > 0) line(group, 15);
        boolean stack = scale > 1.4f || title.length() > 6;
        LinearLayout row = box(!stack, 0);
        pad(row, 15, stack ? 8 : 2);
        TextView label = label(title, 16, ink, false);
        row.addView(label);
        EditText e = new EditText(a);
        e.setBackground(null);
        e.setTextSize(16);
        e.setTextColor(ink);
        e.setHintTextColor(muted);
        e.setIncludeFontPadding(false);
        e.setSingleLine(true);
        e.setInputType(number ? InputType.TYPE_CLASS_NUMBER : InputType.TYPE_CLASS_TEXT
                | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        e.setImeOptions(EditorInfo.IME_ACTION_NEXT | EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        e.setText(text);
        // Switching input types can reapply filters. Let Course.problem() reject an
        // oversized import until the user shortens it explicitly.
        if (text.length() <= max) e.setFilters(new InputFilter[]{new InputFilter.LengthFilter(max)});
        e.setGravity(Gravity.CENTER_VERTICAL | (stack ? Gravity.START : Gravity.END));
        e.setMinimumHeight(dp(48));
        e.setId(View.generateViewId());
        label.setLabelFor(e.getId());
        e.setContentDescription(title);
        pad(e, 0, 6);
        if (stack) add(row, e, 0);
        else flex(row, e, 14);
        add(group, row, 0);
        return e;
    }
    void toast(String text) { Toast.makeText(a, text, Toast.LENGTH_SHORT).show(); }

    <T> void task(Callable<T> work, Consumer<T> done) {
        ScheduleDb.IO.execute(() -> {
            try {
                T result = work.call();
                a.runOnUiThread(() -> { if (!a.isDestroyed() && !a.isFinishing()) done.accept(result); });
            } catch (Exception e) {
                a.runOnUiThread(() -> {
                    if (!a.isDestroyed() && !a.isFinishing())
                        toast("操作未完成，请检查课程是否重复或存储空间是否充足");
                });
            }
        });
    }
    static String value(EditText e) { return e.getText().toString().trim(); }

    Sheet edit(Course course, Consumer<Course> onValid) { return new CourseEditor(this, course, onValid).show(); }
    Sheet confirm(String title, String message, String action, boolean destructive, Runnable next) {
        Sheet sheet = new Sheet(this, title, "取消", null);
        TextView note = label(message, 16, ink, false);
        note.setLineSpacing(dp(3), 1f);
        pad(note, 5, 8);
        add(sheet.body, note, 0);
        Button go = button(action, !destructive, v -> {
            sheet.dismiss();
            next.run();
        });
        if (destructive) {
            go.setTextColor(danger);
            round(go, panel, 15);
        }
        add(sheet.body, go, 16);
        sheet.show();
        return sheet;
    }
}
