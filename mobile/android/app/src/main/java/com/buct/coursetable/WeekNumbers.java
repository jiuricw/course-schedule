package com.buct.coursetable;

import android.widget.Button;
import android.widget.LinearLayout;
import java.util.function.IntConsumer;

/** Same numbered grid for jumping to a week and selecting a course's individual weeks. */
final class WeekNumbers {
    private final Ui ui;
    private final Button[] numbers = new Button[Rules.MAX_WEEK];

    WeekNumbers(Ui ui, LinearLayout container, IntConsumer click) {
        this.ui = ui;
        int columns = ui.scale > 1.55f ? 3 : ui.width() < 350 || ui.scale > 1.25f ? 5 : 6;
        LinearLayout group = ui.group(container, "");
        for (int start = 0; start < Rules.MAX_WEEK; start += columns) {
            LinearLayout row = ui.box(true, 0);
            ui.add(group, row, 0);
            for (int i = start; i < start + columns; i++) {
                int n = i + 1;
                Button b = ui.action(Integer.toString(n), ui.ink, false, v -> click.accept(n));
                b.setContentDescription("第" + n + "周");
                ui.pad(b, 0, 4);
                ui.flex(row, b, 0);
                numbers[i] = b;
            }
        }
    }

    void showWeeks(String weeks) {
        String all = "," + weeks + ",";
        for (int i = 0; i < numbers.length; i++) {
            Button b = numbers[i];
            boolean on = all.contains("," + (i + 1) + ",");
            b.setSelected(on);
            b.setTextColor(on ? ui.invert : ui.ink);
            b.setBackground(on ? new android.graphics.drawable.InsetDrawable(ui.shape(ui.accent, 13), ui.dp(4)) : null);
        }
    }
}
