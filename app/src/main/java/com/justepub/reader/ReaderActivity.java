package com.justepub.reader;

import android.app.AlertDialog;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Layout;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewTreeObserver;
import android.widget.AbsListView;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;

import java.io.IOException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/** A separate activity lets Android handle both KitKat's Back key and predictive Back. */
public final class ReaderActivity extends Screen {
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable save = this::savePosition;
    private Future<?> opening;
    private String uri;
    private EpubArchive archive;
    private EpubParser.Book book;
    private ListView list;
    private ReadingRows rows;
    private TextView size, progress;
    private int fontSize, currentChapter = -1;
    private int pending = -1, retained = -1, restoreGeneration;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        uri = getIntent().getStringExtra("uri");
        fontSize = library.preferences.getInt("font_size", 20);
        if (uri == null) {
            finish();
            return;
        }
        toolbar();
        TextView loading = label("Opening book…", 16, SECONDARY, false);
        loading.setGravity(Gravity.CENTER);
        root.addView(loading, remaining());
        opening = worker.submit(() -> {
            EpubArchive source = null;
            try {
                source = library.open(uri);
                EpubParser.Book content = EpubParser.read(source);
                EpubArchive opened = source;
                runOnUiThread(() -> {
                    if (gone()) {
                        close(opened);
                        return;
                    }
                    archive = opened;
                    book = content;
                    root.removeView(loading);
                    showBook();
                });
            } catch (Exception | OutOfMemoryError | StackOverflowError e) {
                close(source);
                runOnUiThread(() -> {
                    if (gone()) return;
                    new AlertDialog.Builder(this).setTitle("Could not open this EPUB")
                            .setMessage(message(e)).setPositiveButton("Library", null)
                            .setOnDismissListener(dialog -> finish()).show();
                });
            }
        });
    }

    private void toolbar() {
        LinearLayout bar = row();
        bar.setPadding(dp(4), dp(6), dp(6), dp(6));
        Button back = button("‹", "Back to library", false);
        back.setTextSize(32);
        back.setOnClickListener(v -> finish());
        bar.addView(back, dp(48), dp(48));
        LinearLayout info = column();
        info.setPadding(dp(4), 0, dp(2), 0);
        TextView title = label(getIntent().getStringExtra("title"), 16, PRIMARY, true);
        title.setSingleLine();
        title.setEllipsize(TextUtils.TruncateAt.END);
        info.addView(title);
        progress = label("", 12, SECONDARY, false);
        progress.setSingleLine();
        progress.setEllipsize(TextUtils.TruncateAt.END);
        info.addView(progress);
        info.setMinimumHeight(dp(48));
        info.setGravity(Gravity.CENTER_VERTICAL);
        info.setOnClickListener(v -> contents());
        info.setContentDescription(title.getText() + ", show sections");
        bar.addView(info, flexible());
        Button less = button("−", "Decrease text size", false);
        Button more = button("+", "Increase text size", false);
        less.setOnClickListener(v -> resize(-1));
        more.setOnClickListener(v -> resize(1));
        size = label(String.valueOf(fontSize), 14, ACCENT, true);
        size.setGravity(Gravity.CENTER);
        bar.addView(less, dp(48), dp(48));
        bar.addView(size, dp(30), dp(48));
        bar.addView(more, dp(48), dp(48));
        root.addView(bar, -1, -2);
        divider();
    }

    private void showBook() {
        list = new ListView(this) {
            @Override protected void onMeasure(int widthSpec, int heightSpec) {
                // KitKat measures the adapter's children using the padding at measure time.
                int margin = Math.max(dp(20), (MeasureSpec.getSize(widthSpec) - dp(680)) / 2);
                if (margin != getPaddingLeft()) setPadding(margin, 0, margin, 0);
                super.onMeasure(widthSpec, heightSpec);
            }

            @Override protected void onSizeChanged(int w, int h, int oldw, int oldh) {
                int offset = anchor();
                super.onSizeChanged(w, h, oldw, oldh);
                if (oldw > 0 && w > 0 && h > 0) restore(offset);
            }
        };
        list.setSaveEnabled(false);
        list.setDivider(null);
        list.setScrollBarStyle(View.SCROLLBARS_OUTSIDE_OVERLAY);
        list.setSelector(new ColorDrawable(Color.TRANSPARENT));
        list.setCacheColorHint(BG);
        list.setItemsCanFocus(true);
        rows = new ReadingRows(this, archive, book, worker, fontSize);
        list.setAdapter(rows);
        root.addView(list, remaining());
        int offset = library.preferences.getInt("anchor:" + uri,
                library.preferences.getInt("reader_offset:" + uri, 0));
        restore(offset);
        list.setOnScrollListener(new AbsListView.OnScrollListener() {
            @Override public void onScrollStateChanged(AbsListView view, int state) { }

            @Override public void onScroll(AbsListView view, int first, int visible, int total) {
                if (pending >= 0 || visible == 0 || gone()) return;
                updateProgress();
                handler.removeCallbacks(save);
                handler.postDelayed(save, 350);
            }
        });
    }

    private void contents() {
        if (book == null) return;
        String[] titles = new String[book.chapters.size()];
        for (int i = 0; i < titles.length; i++) titles[i] = book.chapters.get(i).title;
        new AlertDialog.Builder(this).setTitle("Sections")
                .setSingleChoiceItems(titles, currentChapter, (dialog, index) -> {
                    dialog.dismiss();
                    restore(book.blocks.get(book.chapters.get(index).firstRow).offset);
                }).setNegativeButton("Cancel", null).show();
    }

    private void resize(int delta) {
        int next = Math.max(14, Math.min(34, fontSize + delta));
        if (next == fontSize) return;
        int offset = anchor();
        fontSize = next;
        size.setText(String.valueOf(next));
        library.preferences.edit().putInt("font_size", next).apply();
        if (rows != null) {
            rows.setFontSize(next);
            restore(offset);
        }
    }

    /** A clipped row can still be attached when only its trailing margin remains on screen. */
    private int firstContentChild() {
        int index = 0;
        while (index + 1 < list.getChildCount()) {
            View child = list.getChildAt(index);
            if (child.getBottom() > child.getPaddingBottom()) break;
            index++;
        }
        return index;
    }

    /** Save the character at the start of the first visible line. */
    private int anchor() {
        if (pending >= 0) return pending;
        if (list == null || list.getChildCount() == 0) return 0;
        int first = firstContentChild();
        EpubParser.Block block = book.blocks.get(list.getFirstVisiblePosition() + first);
        View child = list.getChildAt(first);
        if (child instanceof TextView) {
            TextView text = (TextView) child;
            Layout layout = text.getLayout();
            if (layout != null) {
                int y = Math.max(0, -child.getTop() - text.getTotalPaddingTop());
                int line = layout.getLineForVertical(y);
                int start = block.offset + layout.getLineStart(line);
                // Rounding down again after every font change would slowly move the reader backwards.
                if (retained >= start && retained < block.offset + layout.getLineEnd(line)) return retained;
                retained = -1;
                return start;
            }
        }
        return block.offset;
    }

    private void restore(int offset) {
        pending = Math.max(0, Math.min(book.length - 1, offset));
        int generation = ++restoreGeneration;
        int index = book.rowAt(pending);
        list.setSelectionFromTop(index, 0);
        // Wait until the target row has a Layout at the new width and font size.
        list.getViewTreeObserver().addOnPreDrawListener(new ViewTreeObserver.OnPreDrawListener() {
            @Override public boolean onPreDraw() {
                list.getViewTreeObserver().removeOnPreDrawListener(this);
                if (gone() || generation != restoreGeneration) return true;
                View row = list.getChildAt(index - list.getFirstVisiblePosition());
                if (row instanceof TextView) {
                    TextView text = (TextView) row;
                    Layout layout = text.getLayout();
                    int local = Math.min(text.length(), pending - book.blocks.get(index).offset);
                    if (layout != null && local > 0) {
                        int line = layout.getLineForOffset(local);
                        int top = line == 0 ? 0 : text.getTotalPaddingTop() + layout.getLineTop(line);
                        // ListView can snap a selected row back to its start when it has focus.
                        // Scroll the measured text directly, one viewport at a time (API 19+).
                        int step = list.getHeight() - 1;
                        int left = row.getTop() + top;
                        while (step > 0 && left > 0) {
                            int previous = row.getTop();
                            list.scrollListBy(Math.min(step, left));
                            if (row.getTop() >= previous) break;
                            left = row.getTop() + top;
                        }
                    }
                }
                retained = pending;
                pending = -1;
                updateProgress();
                handler.removeCallbacks(save);
                handler.postDelayed(save, 350);
                return true;
            }
        });
    }

    private int percent() {
        if (list.getChildCount() == 0) return 0;
        int last = list.getChildCount() - 1;
        if (list.getLastVisiblePosition() == book.blocks.size() - 1
                && list.getChildAt(last).getBottom() <= list.getHeight()) return 100;
        return Math.min(99, (int) (100L * anchor() / book.length));
    }

    private void updateProgress() {
        int first = list.getFirstVisiblePosition() + firstContentChild();
        while (currentChapter + 1 < book.chapters.size()
                && book.chapters.get(currentChapter + 1).firstRow <= first) currentChapter++;
        while (currentChapter > 0 && book.chapters.get(currentChapter).firstRow > first) currentChapter--;
        progress.setText(getString(R.string.progress, currentChapter + 1, book.chapters.size(), percent()));
    }

    private void savePosition() {
        handler.removeCallbacks(save);
        if (book == null || list.getChildCount() == 0 || pending >= 0) return;
        library.preferences.edit().putInt("anchor:" + uri, anchor())
                .putInt("progress:" + uri, percent()).apply();
    }

    @Override protected void onPause() {
        savePosition();
        super.onPause();
    }

    @Override public void onTrimMemory(int level) {
        super.onTrimMemory(level);
        if (rows != null) rows.trim();
    }

    @Override protected void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        if (opening != null) opening.cancel(true);
        if (rows != null) rows.dispose();
        worker.shutdownNow();
        close(archive);
        super.onDestroy();
    }

    private static void close(EpubArchive source) {
        if (source != null) {
            try { source.close(); } catch (IOException ignored) { }
        }
    }
}
