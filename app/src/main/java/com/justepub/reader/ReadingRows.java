package com.justepub.reader;

import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Typeface;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.style.RelativeSizeSpan;
import android.text.style.StyleSpan;
import android.text.style.SubscriptSpan;
import android.text.style.SuperscriptSpan;
import android.text.style.TypefaceSpan;
import android.text.style.UnderlineSpan;
import android.util.LruCache;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.TextView;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;

import static com.justepub.reader.EpubParser.*;

final class ReadingRows extends BaseAdapter {
    private final ReaderActivity activity;
    private final EpubArchive archive;
    private final Book book;
    private final ExecutorService worker;
    private int fontSize;
    private volatile boolean disposed;

    private final LruCache<String, Bitmap> cache = new LruCache<String, Bitmap>(
            (int) Math.min(20 * 1024 * 1024, Runtime.getRuntime().maxMemory() / 8)) {
        @Override protected int sizeOf(String key, Bitmap value) { return value.getByteCount(); }
    };

    ReadingRows(ReaderActivity activity, EpubArchive archive, Book book,
                ExecutorService worker, int fontSize) {
        this.activity = activity;
        this.archive = archive;
        this.book = book;
        this.worker = worker;
        this.fontSize = fontSize;
    }

    void setFontSize(int next) {
        fontSize = next;
        notifyDataSetChanged();
    }

    void trim() { cache.evictAll(); }

    void dispose() {
        disposed = true;
        trim();
    }

    @Override public int getCount() { return book.blocks.size(); }
    @Override public Block getItem(int position) { return book.blocks.get(position); }
    @Override public long getItemId(int position) { return position; }
    @Override public int getViewTypeCount() { return 2; }
    @Override public int getItemViewType(int position) { return getItem(position).image == null ? 0 : 1; }

    @Override public View getView(int index, View recycled, ViewGroup parent) {
        Block block = getItem(index);
        if (block.image != null) {
            Plate plate = recycled == null ? new Plate() : (Plate) recycled;
            int width = parent.getWidth() - parent.getPaddingLeft() - parent.getPaddingRight();
            int height = parent.getHeight();
            if (width <= 0) width = activity.getResources().getDisplayMetrics().widthPixels;
            if (height <= 0) height = activity.getResources().getDisplayMetrics().heightPixels;
            plate.bind(index, block.image, width, Math.max(activity.dp(120), height - activity.dp(32)));
            return plate;
        }
        TextView text;
        if (recycled == null) {
            text = new TextView(activity);
            text.setTextIsSelectable(true);
            text.setHighlightColor(0x6677ba99);
            text.setLineSpacing(activity.dp(3), 1.12f);
            text.setIncludeFontPadding(true);
        } else {
            text = (TextView) recycled;
        }
        boolean heading = block.kind == HEADING || block.kind == SUBHEAD;
        boolean caption = block.kind == CAPTION;
        boolean quote = block.kind == QUOTE;
        float scale = block.kind == HEADING ? 1.45f : heading ? 1.22f : caption ? 0.82f : 1;
        int inset = quote ? activity.dp(15) : 0;
        text.setPadding(inset, activity.dp(heading || index == 0 ? 18 : 6),
                inset, activity.dp(index == getCount() - 1 ? 40 : heading ? 10 : 6));
        text.setGravity(caption ? Gravity.CENTER : Gravity.START);
        text.setTextSize(fontSize * scale);
        text.setTextColor(caption ? Screen.SECONDARY : heading ? Screen.PRIMARY : 0xffdeded8);
        text.setTypeface(caption ? Typeface.DEFAULT : Typeface.SERIF,
                heading ? Typeface.BOLD : quote ? Typeface.ITALIC : Typeface.NORMAL);
        text.setText(styled(block));
        return text;
    }

    private static CharSequence styled(Block block) {
        if (block.runs == null) return block.text;
        SpannableString result = new SpannableString(block.text);
        for (Run run : block.runs) {
            int font = run.style & (BOLD | ITALIC);
            if (font != 0) span(result, new StyleSpan(font), run);
            if ((run.style & UNDERLINE) != 0) span(result, new UnderlineSpan(), run);
            if ((run.style & MONO) != 0) span(result, new TypefaceSpan("monospace"), run);
            if ((run.style & (SUP | SUB)) != 0) {
                span(result, new RelativeSizeSpan(0.75f), run);
                span(result, (run.style & SUP) != 0 ? new SuperscriptSpan() : new SubscriptSpan(), run);
            }
        }
        return result;
    }

    private static void span(SpannableString result, Object style, Run run) {
        result.setSpan(style, run.start, run.end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
    }

    private Bitmap load(Image source, int width, int height) {
        try {
            return Illustrations.decode(archive, source, width, height);
        } catch (Exception | OutOfMemoryError | StackOverflowError failed) {
            trim();
            return null;
        }
    }

    private final class Plate extends FrameLayout {
        final ImageView picture;
        final TextView label;
        String key;
        Future<?> task;

        Plate() {
            super(activity);
            setPadding(0, activity.dp(10), 0, activity.dp(10));
            picture = new ImageView(activity);
            picture.setScaleType(ImageView.ScaleType.FIT_CENTER);
            addView(picture, new LayoutParams(-1, -2, Gravity.CENTER));
            label = activity.label("", 14, Screen.SECONDARY, false);
            label.setGravity(Gravity.CENTER);
            label.setPadding(activity.dp(10), activity.dp(14), activity.dp(10), activity.dp(14));
            label.setBackground(activity.rounded(Screen.SURFACE, 6));
            addView(label, new LayoutParams(-1, -2, Gravity.CENTER));
        }

        void bind(int index, Image source, int width, int height) {
            String cacheKey = width + "x" + height + (source.path != null ? ":file:" + source.path : ":row:" + index);
            String request = index + ":" + cacheKey;
            if (request.equals(key) || disposed) return;
            key = request;
            if (task != null) task.cancel(false);
            Bitmap cached = cache.get(cacheKey);
            if (cached != null) {
                show(source, cached, width, height);
                return;
            }
            picture.setImageDrawable(null);
            picture.setOnClickListener(null);
            picture.setContentDescription(null);
            picture.setVisibility(GONE);
            label.setVisibility(VISIBLE);
            label.setText(R.string.loading_illustration);
            label.setMinHeight(Math.min(width, height) / 2);
            task = worker.submit(() -> {
                if (disposed) return;
                Bitmap result = cache.get(cacheKey);
                if (result == null) result = load(source, width, height);
                if (disposed) return;
                if (result != null) cache.put(cacheKey, result);
                Bitmap decoded = result;
                activity.runOnUiThread(() -> {
                    if (!disposed && !activity.gone() && request.equals(key)) {
                        show(source, decoded, width, height);
                    }
                });
            });
        }

        void show(Image source, Bitmap result, int width, int height) {
            String alt = source.alt.isEmpty() ? "Illustration" : source.alt;
            if (result == null) {
                label.setText(source.alt.isEmpty() ? activity.getString(R.string.image_missing)
                        : activity.getString(R.string.image_missing_description, alt));
                label.setMinHeight(activity.dp(56));
                return;
            }
            label.setVisibility(GONE);
            float scale = Math.min(width / (float) result.getWidth(), height / (float) result.getHeight());
            scale = Math.min(activity.getResources().getDisplayMetrics().density, scale);
            int w = Math.max(1, Math.round(result.getWidth() * scale));
            int h = Math.max(1, Math.round(result.getHeight() * scale));
            picture.setLayoutParams(new LayoutParams(w, h, Gravity.CENTER));
            picture.setBackgroundColor(result.hasAlpha() ? Color.WHITE : Color.TRANSPARENT);
            picture.setContentDescription(alt + ", tap to enlarge");
            picture.setImageBitmap(result);
            picture.setVisibility(VISIBLE);
            picture.setOnClickListener(v -> {
                PictureDialog viewer = new PictureDialog(activity, result, alt);
                viewer.show();
                int edge = Math.min(2048, Math.max(width, height) * 2);
                Future<?> full = worker.submit(() -> {
                    Bitmap detail = load(source, edge, edge);
                    activity.runOnUiThread(() -> {
                        if (!disposed && viewer.isShowing() && detail != null) viewer.setBitmap(detail);
                    });
                });
                viewer.setOnDismissListener(dialog -> full.cancel(false));
            });
        }
    }
}
