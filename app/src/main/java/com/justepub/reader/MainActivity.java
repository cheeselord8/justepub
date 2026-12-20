package com.justepub.reader;

import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.text.TextUtils;
import android.util.LruCache;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

public final class MainActivity extends Screen {
    private static final int REQUEST_EPUBS = 42;
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final ShelfAdapter adapter = new ShelfAdapter();
    private final LruCache<String, Bitmap> covers = new LruCache<>(12);
    private ArrayList<Library.Book> books;
    private TextView status;
    private Button add;
    private Future<?> importTask;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        worker.execute(library::cleanInterruptedImports);
        books = library.books();
        LinearLayout heading = row();
        heading.setPadding(dp(20), dp(20), dp(20), dp(18));
        LinearLayout titles = column();
        TextView title = label("JustEpub", 28, PRIMARY, true);
        title.setTypeface(Typeface.SERIF, Typeface.BOLD);
        titles.addView(title);
        status = label("", 13, SECONDARY, false);
        status.setPadding(0, dp(3), 0, 0);
        titles.addView(status);
        heading.addView(titles, flexible());
        add = button("+  Add EPUB", "Add EPUB books", true);
        add.setOnClickListener(v -> chooseEpubs());
        heading.addView(add);
        root.addView(heading, -1, -2);
        divider();

        ListView shelf = new ListView(this);
        shelf.setDivider(new ColorDrawable(LINE));
        shelf.setDividerHeight(dp(1));
        shelf.setCacheColorHint(BG);
        shelf.setAdapter(adapter);
        shelf.setOnItemClickListener((parent, view, index, id) -> {
            Library.Book book = books.get(index);
            Intent intent = new Intent(this, ReaderActivity.class);
            intent.putExtra("uri", book.uri);
            intent.putExtra("title", book.title);
            startActivity(intent);
        });
        shelf.setOnItemLongClickListener((parent, view, index, id) -> {
            confirmRemove(books.get(index));
            return true;
        });
        root.addView(shelf, remaining());

        LinearLayout empty = column();
        empty.setGravity(Gravity.CENTER);
        empty.setPadding(dp(20), 0, dp(20), dp(40));
        ImageView mark = new ImageView(this);
        mark.setImageResource(R.mipmap.ic_launcher);
        empty.addView(mark, dp(96), dp(96));
        TextView message = label("Your library is empty", 21, PRIMARY, false);
        message.setTypeface(Typeface.SERIF);
        message.setGravity(Gravity.CENTER);
        empty.addView(message);
        TextView hint = label("Tap Add EPUB to choose books from your device.", 14, SECONDARY, false);
        hint.setGravity(Gravity.CENTER);
        hint.setPadding(dp(12), dp(10), dp(12), 0);
        empty.addView(hint);
        root.addView(empty, remaining());
        shelf.setEmptyView(empty);
        refresh();
    }

    @Override protected void onResume() {
        super.onResume();
        books = library.books();
        refresh();
    }

    private void refresh() {
        boolean importing = importTask != null;
        add.setEnabled(!importing);
        add.setAlpha(importing ? 0.55f : 1f);
        status.setText(importing ? "Adding books…" : books.isEmpty() ? "Library"
                : books.size() + (books.size() == 1 ? " book" : " books"));
        adapter.notifyDataSetChanged();
    }

    private void chooseEpubs() {
        // Old providers often advertise .epub as a generic ZIP or application/octet-stream.
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE).setType("*/*")
                .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try {
            startActivityForResult(intent, REQUEST_EPUBS);
        } catch (ActivityNotFoundException missing) {
            try {
                startActivityForResult(intent.setAction(Intent.ACTION_GET_CONTENT), REQUEST_EPUBS);
            } catch (ActivityNotFoundException noPicker) {
                error("No file picker", "Install a file manager to select EPUB files.");
            }
        }
    }

    @Override protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQUEST_EPUBS || resultCode != RESULT_OK || data == null || importTask != null) return;
        LinkedHashSet<Uri> selected = new LinkedHashSet<>();
        if (data.getData() != null) selected.add(data.getData());
        ClipData clip = data.getClipData();
        if (clip != null) {
            for (int i = 0; i < clip.getItemCount(); i++) {
                Uri uri = clip.getItemAt(i).getUri();
                if (uri != null) selected.add(uri);
            }
        }
        if (selected.isEmpty()) return;
        importTask = worker.submit(() -> {
            int added = 0, index = 0;
            ArrayList<String> errors = new ArrayList<>();
            for (Uri uri : selected) {
                if (Thread.currentThread().isInterrupted()) return;
                int current = ++index;
                if (selected.size() > 1) runOnUiThread(() -> {
                    if (!gone()) status.setText(getString(R.string.adding, current, selected.size()));
                });
                try {
                    if (library.add(uri, added)) added++;
                } catch (Exception | OutOfMemoryError | StackOverflowError e) {
                    errors.add(library.displayName(uri) + "\n" + message(e));
                }
            }
            boolean unchanged = added == 0;
            runOnUiThread(() -> {
                if (gone()) return;
                books = library.books();
                importTask = null;
                refresh();
                if (!errors.isEmpty()) error(errors.size() == 1 ? "Could not add one book" : "Could not add some books",
                        TextUtils.join("\n\n", errors));
                else if (unchanged) Toast.makeText(this, "Already in your library", Toast.LENGTH_SHORT).show();
            });
        });
        refresh();
    }

    private void confirmRemove(Library.Book book) {
        new AlertDialog.Builder(this).setTitle("Remove this book?")
                .setMessage("Remove “" + book.title + "” and its reading position? The original file stays on your device.")
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Remove", (dialog, which) -> {
                    worker.execute(() -> {
                        library.remove(book.uri);
                        runOnUiThread(() -> {
                            if (gone()) return;
                            covers.remove(book.uri);
                            books = library.books();
                            refresh();
                        });
                    });
                }).show();
    }

    @Override protected void onDestroy() {
        if (importTask != null) importTask.cancel(true);
        worker.shutdown();
        covers.evictAll();
        super.onDestroy();
    }

    private final class ShelfAdapter extends BaseAdapter {
        @Override public int getCount() { return books.size(); }
        @Override public Library.Book getItem(int position) { return books.get(position); }
        @Override public long getItemId(int position) { return position; }

        @Override public View getView(int position, View recycled, ViewGroup parent) {
            ShelfRow holder = recycled == null ? new ShelfRow() : (ShelfRow) recycled.getTag();
            Library.Book book = getItem(position);
            holder.title.setText(book.title);
            holder.author.setText(book.author.isEmpty() ? book.fileName : book.author);
            int progress = library.preferences.getInt("progress:" + book.uri, -1);
            holder.progress.setText(progress < 0 ? "Unread" : progress == 100 ? "Finished" : progress + "% read");
            if (holder.task != null) holder.task.cancel(false);
            Bitmap cached = covers.get(book.uri);
            holder.cover.setTag(book);
            if (cached != null) {
                holder.cover.setImageBitmap(cached);
                return holder.view;
            }
            holder.cover.setImageResource(R.mipmap.ic_launcher);
            if (worker.isShutdown()) return holder.view;
            holder.task = worker.submit(() -> {
                java.io.File file = library.thumbnail(book.uri);
                if (!file.isFile()) return;
                Bitmap cover = BitmapFactory.decodeFile(file.getPath());
                if (cover != null) runOnUiThread(() -> {
                    if (gone()) return;
                    covers.put(book.uri, cover);
                    if (holder.cover.getTag() == book) holder.cover.setImageBitmap(cover);
                });
            });
            return holder.view;
        }
    }

    private final class ShelfRow {
        Future<?> task;
        final LinearLayout view = row();
        final ImageView cover = new ImageView(MainActivity.this);
        final TextView title = label("", 18, PRIMARY, true);
        final TextView author = label("", 14, SECONDARY, false);
        final TextView progress = label("", 12, ACCENT, false);

        ShelfRow() {
            view.setTag(this);
            view.setPadding(dp(20), dp(18), dp(20), dp(18));
            cover.setBackground(rounded(SURFACE, 4));
            cover.setScaleType(ImageView.ScaleType.FIT_CENTER);
            view.addView(cover, dp(58), dp(84));
            LinearLayout details = column();
            details.setPadding(dp(16), 0, 0, 0);
            title.setMaxLines(2);
            title.setEllipsize(TextUtils.TruncateAt.END);
            details.addView(title);
            author.setMaxLines(1);
            author.setEllipsize(TextUtils.TruncateAt.END);
            author.setPadding(0, dp(4), 0, dp(8));
            details.addView(author);
            details.addView(progress);
            view.addView(details, flexible());
        }
    }
}
