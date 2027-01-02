package com.buct.coursetable;

import android.animation.ValueAnimator;
import android.app.Dialog;
import android.graphics.drawable.GradientDrawable;
import android.view.*;
import android.view.animation.DecelerateInterpolator;
import android.widget.*;

import static android.view.ViewGroup.LayoutParams.*;

/** Bounded, keyboard-resizable content. The actions stay outside the scrolling area. */
final class Sheet extends Dialog {
    final LinearLayout body, footer;
    final TextView heading;
    final Button submit;
    private final LinearLayout card;
    private final Ui ui;

    Sheet(Ui ui, String title, String close, String action) {
        super(ui.a, R.style.ScheduleSheet);
        this.ui = ui;
        setOwnerActivity(ui.a);
        Window window = getWindow();
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        window.setDimAmount(.28f);
        window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
        // A preview or confirmation over a secure school page needs the same protection.
        if ((ui.a.getWindow().getAttributes().flags & WindowManager.LayoutParams.FLAG_SECURE) != 0)
            window.addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        ui.navigation(window);

        FrameLayout scrim = new FrameLayout(ui.a);
        scrim.setOnClickListener(v -> cancel());
        scrim.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        scrim.setPadding(0, ui.dp(16), 0, 0);
        card = new LinearLayout(ui.a) {
            @Override protected void onMeasure(int width, int height) {
                int available = Math.min(MeasureSpec.getSize(width), ui.dp(600));
                super.onMeasure(MeasureSpec.makeMeasureSpec(available, MeasureSpec.EXACTLY), height);
            }
        };
        card.setOrientation(LinearLayout.VERTICAL);
        card.setClickable(true);
        card.setFocusableInTouchMode(true);
        card.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        float r = ui.dp(26);
        GradientDrawable bg = ui.shape(ui.grouped, 0);
        bg.setCornerRadii(new float[]{r,r,r,r,0,0,0,0});
        card.setBackground(bg);
        scrim.addView(card, new FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT,
                Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL));
        LinearLayout header = ui.box(false, 0);
        ui.add(card, header, 0);
        View grip = new View(ui.a);
        ui.round(grip, ui.dark ? 0xff606065 : 0xffc9c9ce, 3);
        LinearLayout.LayoutParams gp = new LinearLayout.LayoutParams(ui.dp(36), ui.dp(5));
        gp.gravity = Gravity.CENTER_HORIZONTAL;
        gp.topMargin = ui.dp(9);
        header.addView(grip, gp);
        LinearLayout bar = ui.box(true, 0);
        ui.pad(bar, 7, 3);
        ui.add(header, bar, 0);
        Button back = ui.action(close, ui.accent, false, v -> cancel());
        submit = action == null ? null : ui.action(action, ui.accent, true, null);
        heading = ui.label(title, 17, ui.ink, true);
        heading.setGravity(Gravity.CENTER);
        if (android.os.Build.VERSION.SDK_INT >= 28) heading.setAccessibilityHeading(true);
        boolean separate = ui.scale > 1.3f || title.length() > 8;
        int side = ui.dp(Math.round(60 * Math.min(1.4f, ui.scale)));
        bar.addView(back, new LinearLayout.LayoutParams(separate ? WRAP_CONTENT : side, WRAP_CONTENT));
        ui.flex(bar, separate ? new Space(ui.a) : heading, 0);
        bar.addView(submit == null ? new Space(ui.a) : submit,
                new LinearLayout.LayoutParams(separate ? WRAP_CONTENT : side, WRAP_CONTENT));
        if (separate) {
            ui.pad(heading, 18, 4);
            ui.add(header, heading, 0);
        }
        drag(header);
        drag(bar);
        drag(heading);

        ScrollView scroll = new ScrollView(ui.a);
        scroll.setVerticalScrollBarEnabled(false);
        body = ui.box(false, 0);
        body.setPadding(ui.dp(16), 0, ui.dp(16), ui.dp(22));
        scroll.addView(body);
        card.addView(scroll, new LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, 1f));
        footer = ui.box(false, 0);
        ui.add(card, footer, 0);
        setContentView(scrim);
        window.setLayout(MATCH_PARENT, MATCH_PARENT);
    }

    @Override protected void onStart() {
        super.onStart();
        card.requestFocus();
        if (ValueAnimator.areAnimatorsEnabled()) {
            card.setTranslationY(ui.dp(45));
            card.animate().translationY(0).setDuration(175).setInterpolator(new DecelerateInterpolator()).start();
        }
    }

    private void drag(View view) {
        view.setOnTouchListener(new View.OnTouchListener() {
            float y;
            @Override public boolean onTouch(View v, MotionEvent event) {
                switch (event.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        card.animate().cancel();
                        y = event.getRawY() - card.getTranslationY();
                        break;
                    case MotionEvent.ACTION_MOVE:
                        card.setTranslationY(Math.max(0, event.getRawY() - y));
                        break;
                    case MotionEvent.ACTION_UP:
                        if (card.getTranslationY() > ui.dp(72)) { cancel(); return true; }
                        v.performClick();
                        // fall through to reset a short drag
                    case MotionEvent.ACTION_CANCEL:
                        card.animate().translationY(0).setDuration(120).start();
                        break;
                    default: break;
                }
                return true;
            }
        });
    }
}
