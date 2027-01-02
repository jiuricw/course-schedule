package com.buct.coursetable;

import android.animation.ValueAnimator;
import android.graphics.Canvas;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.text.Layout;
import android.text.TextUtils;
import android.view.*;
import android.widget.*;
import java.time.LocalDate;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.IntConsumer;
import static android.view.ViewGroup.LayoutParams.*;

/** The date strip and timetable use the same time gutter and seven weighted columns. */
final class WeekView {
    private final Ui ui;
    private final LocalDate first;
    private final String[] times;
    private final int gutter, rowHeight;

    WeekView(Ui ui, LocalDate monday, String[] times) {
        this.ui = ui;
        this.first = monday;
        this.times = times;
        gutter = ui.dp(Math.max(40, Math.round(33 * ui.scale + 8)));
        int available = ui.a.getResources().getConfiguration().screenHeightDp;
        // A tall phone shows just over eight periods. Never compress the time labels on short screens.
        rowHeight = ui.dp(Math.max(Math.round(65 * ui.scale), Math.min(84, Math.round((available - 188) / 8.4f))));
    }

    int offset(int period) { return Math.max(0, period - 2) * rowHeight; }

    LinearLayout dates(boolean schedule, int selectedDay, IntConsumer pickDay) {
        LinearLayout dates = ui.box(true, 0);
        int column = (ui.dp(ui.contentWidth()) - (schedule ? gutter : 0)) / 7;
        boolean inline = ui.rail() && column > ui.dp(Math.round(55 * ui.scale));
        ui.pad(dates, 0, inline ? 0 : 5);
        if (schedule) {
            TextView month = ui.label(first.getMonthValue() + (inline ? "月" : "\n月"), 14, ui.ink, true);
            month.setGravity(Gravity.CENTER);
            month.setLineSpacing(ui.dp(1), 1);
            dates.addView(month, new LinearLayout.LayoutParams(gutter, WRAP_CONTENT));
        }
        int daySize = column < ui.dp(Math.round(24 * ui.scale)) ? 12 : 15;
        LocalDate today = LocalDate.now();
        for (int i = 1; i <= 7; i++) {
            final int day = i;
            LocalDate date = first.plusDays(i - 1);
            boolean now = date.equals(today);
            boolean chosen = !schedule && selectedDay == i;
            boolean highlight = chosen || (schedule && now);
            boolean changeMonth = date.getDayOfMonth() == 1 && day != 1 && ui.scale < 1.35f;
            LinearLayout cell = ui.box(inline, 0);
            cell.setMinimumHeight(ui.dp(inline ? 48 : 54));
            cell.setGravity(Gravity.CENTER);
            TextView weekday = ui.label(Rules.day(day).substring(1), daySize, now ? ui.accent : ui.ink, true);
            weekday.setGravity(Gravity.CENTER);
            cell.addView(weekday);
            String value = changeMonth && !highlight ? date.getMonthValue()+"月" : ""+date.getDayOfMonth();
            TextView number = ui.label(value, value.endsWith("月") ? 13 : daySize,
                    highlight ? ui.invert : now ? ui.accent : ui.muted, highlight);
            number.setGravity(Gravity.CENTER);
            int side = Math.min(column - ui.dp(2), ui.dp(Math.max(26, Math.round(24 * ui.scale))));
            number.setSingleLine(true);
            if (highlight) ui.round(number, now ? ui.accent : ui.ink, side);
            LinearLayout.LayoutParams np = new LinearLayout.LayoutParams(
                    highlight ? side : inline ? WRAP_CONTENT : MATCH_PARENT, side);
            if (inline) np.leftMargin = ui.dp(7);
            else np.topMargin = ui.dp(2);
            cell.addView(number, np);
            cell.setSelected(chosen);
            cell.setContentDescription((now ? "今天，" : "") + Rules.day(day) + "，" + date.getMonthValue() + "月"
                    + date.getDayOfMonth() + "日，" + (chosen ? "查看全周日程" : "查看当日日程"));
            ui.clickable(cell, 14, v -> pickDay.accept(day));
            ui.flex(dates, cell, 0);
        }
        return dates;
    }

    LinearLayout grid(List<Course> rows, Consumer<List<Course>> open) {
        LinearLayout table = new LinearLayout(ui.a) {
            final Paint lines = new Paint(Paint.ANTI_ALIAS_FLAG);
            {
                lines.setColor(ui.rule);
                lines.setStrokeWidth(Math.max(1, ui.dp(1) * .55f));
                lines.setPathEffect(new DashPathEffect(new float[]{ui.dp(6), ui.dp(6)}, 0));
            }
            @Override protected void dispatchDraw(Canvas c) {
                for (int i = 1; i < times.length; i++)
                    c.drawLine(gutter, rowHeight * i, getWidth(), rowHeight * i, lines);
                super.dispatchDraw(c);
            }
        };
        table.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout rail = ui.box(false, 0);
        table.addView(rail, new LinearLayout.LayoutParams(gutter, WRAP_CONTENT));
        for (int i = 0; i < times.length; i++) {
            LinearLayout hour = ui.box(false, 0);
            hour.setGravity(Gravity.CENTER);
            TextView number = ui.label(String.valueOf(i + 1), 14, ui.ink, true);
            number.setGravity(Gravity.CENTER);
            hour.addView(number);
            TextView clock = ui.label(times[i].replace("-", "\n"), 11, ui.muted, false);
            clock.setGravity(Gravity.CENTER);
            clock.setLineSpacing(ui.dp(1), 1);
            ui.add(hour, clock, 2);
            hour.setContentDescription("第" + (i + 1) + "节，" + times[i]);
            rail.addView(hour, new LinearLayout.LayoutParams(MATCH_PARENT, rowHeight));
        }
        for (int day = 1; day <= 7; day++) {
            FrameLayout column = new FrameLayout(ui.a);
            table.addView(column, new LinearLayout.LayoutParams(0, rowHeight * times.length, 1));
            for (WeekPlan.Block block : WeekPlan.column(rows, day)) {
                int height = (block.end - block.start + 1) * rowHeight;
                FrameLayout.LayoutParams position = new FrameLayout.LayoutParams(MATCH_PARENT, height);
                position.topMargin = (block.start - 1) * rowHeight;
                FrameLayout target = new FrameLayout(ui.a);
                // Keep the gap inside the tap target so the full column width responds.
                ui.pad(target, 2, 3);
                target.addView(lesson(block, height - ui.dp(6)));
                StringBuilder label = new StringBuilder();
                if (block.courses.size() > 1) label.append("时间重叠，").append(block.courses.size()).append("门，");
                for (Course c : block.courses) label.append(c.name).append("，").append(c.slotLabel())
                        .append("，").append(WeekPlan.time(times, c.start, c.end)).append("，").append(c.where()).append("。");
                target.setContentDescription(label);
                ui.clickable(target, 9, v -> open.accept(block.courses));
                column.addView(target, position);
            }
        }
        return table;
    }

    private FrameLayout lesson(WeekPlan.Block block, int height) {
        Course c = block.courses.get(0);
        int key = ui.tint(c);
        FrameLayout card = new FrameLayout(ui.a);
        ui.round(card, ui.paper[key], 8);
        card.setClipToOutline(true);
        card.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        View edge = new View(ui.a);
        edge.setBackgroundColor(ui.edge[key]);
        card.addView(edge, new FrameLayout.LayoutParams(MATCH_PARENT, ui.dp(5)));
        boolean multiple = block.courses.size() > 1;
        String title = multiple ? block.courses.size() + " 门" : c.name;
        String room = multiple ? "重叠" : c.location;
        float size = ui.width() < 350 ? 11 : ui.width() < 385 ? 12 : ui.width() < 510 ? 13 : 15;
        if (block.start == block.end) size = Math.min(size, 12);
        TextView name = cellText(title, size, ui.text[key], true);
        TextView place = cellText(room, Math.max(11, size - 1), ui.text[key], false);
        LinearLayout words = new LinearLayout(ui.a) {
            int previousWidth;
            @Override protected void onMeasure(int w, int h) {
                int width = MeasureSpec.getSize(w) - getPaddingLeft() - getPaddingRight();
                if (width > 0 && width != previousWidth) {
                    previousWidth = width;
                    fitLabels(name, place, width, height - getPaddingTop() - getPaddingBottom());
                }
                super.onMeasure(w, h);
            }
        };
        words.setOrientation(LinearLayout.VERTICAL);
        words.setGravity(Gravity.CENTER);
        words.setPadding(ui.dp(2), ui.dp(6), ui.dp(2), ui.dp(3));
        card.addView(words, new FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT));
        ui.add(words, name, 0);
        ui.add(words, place, 3);
        return card;
    }

    // Measure the device's Chinese fallback font, not just the Latin font metrics.
    // Reserve space for the classroom when possible, without clipping a half line.
    private void fitLabels(TextView name, TextView place, int width, int height) {
        int exact = View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY);
        for (TextView t : new TextView[]{name, place}) {
            t.setMaxLines(Integer.MAX_VALUE);
            t.measure(exact, View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        }
        Layout title = name.getLayout(), room = place.getLayout();
        int gap = ui.dp(3);
        int reserve = 0;
        if (place.length() > 0) {
            int roomMin = room.getLineBottom(Math.min(room.getLineCount() - 1, 1));
            if (roomMin + gap <= height / 2) reserve = roomMin + gap;
            else if (title.getLineBottom(0) + room.getLineBottom(0) + gap <= height)
                reserve = room.getLineBottom(0) + gap;
        }
        int lines = title.getLineCount();
        while (lines > 1 && title.getLineBottom(lines - 1) > height - reserve) lines--;
        int remaining = height - title.getLineBottom(lines - 1) - gap;
        int location = place.length() == 0 ? 0 : room.getLineCount();
        while (location > 0 && room.getLineBottom(location - 1) > remaining) location--;
        name.setMaxLines(lines);
        place.setVisibility(location == 0 ? View.GONE : View.VISIBLE);
        place.setMaxLines(Math.max(1, location));
    }

    private TextView cellText(String value, float size, int ink, boolean bold) {
        TextView t = ui.label(value, size, ink, bold);
        t.setGravity(Gravity.CENTER);
        if (android.os.Build.VERSION.SDK_INT >= 29)
            t.setBreakStrategy(bold ? android.graphics.text.LineBreaker.BREAK_STRATEGY_BALANCED
                    : android.graphics.text.LineBreaker.BREAK_STRATEGY_SIMPLE);
        t.setHyphenationFrequency(Layout.HYPHENATION_FREQUENCY_NONE);
        t.setEllipsize(TextUtils.TruncateAt.END);
        return t;
    }

    /** Let vertical scrolling, taps and TalkBack pass through. Claim only horizontal drags. */
    static final class SwipeArea extends LinearLayout {
        private final int slop, threshold;
        private IntConsumer turn;
        private float x, y;
        private boolean horizontal, vertical;

        public SwipeArea(android.content.Context context) {
            super(context);
            setOrientation(VERTICAL);
            slop = ViewConfiguration.get(context).getScaledTouchSlop();
            threshold = Math.round(getResources().getDisplayMetrics().density * 46);
        }

        void onWeekChange(IntConsumer turn) { this.turn = turn; }

        @Override public boolean dispatchTouchEvent(MotionEvent event) {
            int action = event.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN) {
                x = event.getX();
                y = event.getY();
                horizontal = vertical = false;
            }
            float dx = event.getX() - x, dy = event.getY() - y;
            if (action == MotionEvent.ACTION_POINTER_DOWN) vertical = true;
            if (action == MotionEvent.ACTION_MOVE && !vertical && !horizontal) {
                if (Math.abs(dx) > slop && Math.abs(dx) > Math.abs(dy) * 1.5f) {
                    horizontal = true;
                    MotionEvent cancel = MotionEvent.obtain(event);
                    cancel.setAction(MotionEvent.ACTION_CANCEL);
                    super.dispatchTouchEvent(cancel);
                    cancel.recycle();
                } else if (Math.abs(dy) > slop) vertical = true;
            }
            if (horizontal) {
                if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                    setTranslationX(0);
                    if (turn != null && !vertical && action == MotionEvent.ACTION_UP && Math.abs(dx) > threshold)
                        turn.accept(dx < 0 ? 1 : -1);
                } else if (ValueAnimator.areAnimatorsEnabled()) {
                    setTranslationX(Math.max(-threshold, Math.min(threshold, dx * .25f)));
                }
                return true;
            }
            return super.dispatchTouchEvent(event) || action == MotionEvent.ACTION_DOWN;
        }
    }
}
