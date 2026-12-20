package com.justepub.reader;

import android.app.Activity;
import android.app.AlertDialog;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.os.Build;
import android.os.Bundle;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsets;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

abstract class Screen extends Activity {
    static final int BG = 0xff080808, SURFACE = 0xff181a19, LINE = 0xff292c2a;
    static final int PRIMARY = 0xfff3f2eb, SECONDARY = 0xffa4aaa6, ACCENT = 0xffc6e7d4;
    Library library;
    LinearLayout root;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        library = new Library(this);
        root = column();
        root.setBackgroundColor(BG);
        if (Build.VERSION.SDK_INT >= 30) {
            getWindow().setDecorFitsSystemWindows(false);
            root.setOnApplyWindowInsetsListener((view, insets) -> {
                android.graphics.Insets bars = insets.getInsets(
                        WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                view.setPadding(bars.left, bars.top, bars.right, bars.bottom);
                return insets;
            });
        }
        setContentView(root);
    }

    LinearLayout column() {
        LinearLayout view = new LinearLayout(this);
        view.setOrientation(LinearLayout.VERTICAL);
        return view;
    }

    LinearLayout row() {
        LinearLayout view = new LinearLayout(this);
        view.setGravity(Gravity.CENTER_VERTICAL);
        return view;
    }

    TextView label(CharSequence text, int sp, int color, boolean bold) {
        TextView view = new TextView(this);
        view.setText(text);
        view.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        view.setTextColor(color);
        view.setGravity(Gravity.CENTER_VERTICAL);
        if (bold) view.setTypeface(Typeface.DEFAULT_BOLD);
        return view;
    }

    Button button(String text, String description, boolean filled) {
        Button view = new Button(this);
        view.setAllCaps(false);
        view.setText(text);
        view.setTextSize(TypedValue.COMPLEX_UNIT_SP, filled ? 15 : 21);
        view.setContentDescription(description);
        view.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        view.setTextColor(filled ? BG : PRIMARY);
        view.setMinHeight(dp(48));
        view.setMinimumHeight(0);
        view.setMinWidth(0);
        view.setMinimumWidth(0);
        view.setPadding(filled ? dp(15) : 0, 0, filled ? dp(15) : 0, 0);
        if (Build.VERSION.SDK_INT >= 21) view.setStateListAnimator(null);
        StateListDrawable background = new StateListDrawable();
        int down = filled ? 0xff9ecab3 : LINE;
        background.addState(new int[]{android.R.attr.state_pressed}, rounded(down, 12));
        background.addState(new int[]{android.R.attr.state_focused}, rounded(down, 12));
        background.addState(new int[0], rounded(filled ? ACCENT : Color.TRANSPARENT, 12));
        view.setBackground(background);
        return view;
    }

    GradientDrawable rounded(int fill, int radius) {
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(fill);
        bg.setCornerRadius(dp(radius));
        return bg;
    }

    void divider() {
        View line = new View(this);
        line.setBackground(new ColorDrawable(LINE));
        root.addView(line, -1, dp(1));
    }

    static LinearLayout.LayoutParams flexible() {
        return new LinearLayout.LayoutParams(0, -2, 1);
    }

    static LinearLayout.LayoutParams remaining() {
        return new LinearLayout.LayoutParams(-1, 0, 1);
    }

    int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    boolean gone() {
        return isFinishing() || isDestroyed();
    }

    void error(String title, String detail) {
        if (gone()) return;
        new AlertDialog.Builder(this).setTitle(title).setMessage(detail)
                .setPositiveButton("OK", null).show();
    }

    static String message(Throwable error) {
        if (error instanceof OutOfMemoryError) return "This book is too large for the available memory.";
        if (error instanceof SecurityException) return "Choose the file again to grant read access.";
        if (error instanceof java.io.FileNotFoundException) return "The selected file is no longer available.";
        if (error instanceof java.io.IOException && error.getMessage() != null) return error.getMessage();
        return "The EPUB is damaged, encrypted, or uses an unsupported format.";
    }
}
