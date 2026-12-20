package com.justepub.reader;

import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.net.Uri;
import android.provider.OpenableColumns;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.UUID;

/** Keep the original preference keys so an upgrade can reopen existing document grants. */
final class Library {
    // Both activities can migrate an old document. Serialize changes on worker threads only.
    private static final Object FILES = new Object();

    static final class Book {
        final String uri, fileName, title, author;

        Book(String uri, String fileName, String title, String author) {
            this.uri = uri;
            this.fileName = fileName;
            this.title = title;
            this.author = author;
        }
    }

    private final Context context;
    final SharedPreferences preferences;

    Library(Context context) {
        this.context = context.getApplicationContext();
        preferences = context.getSharedPreferences("justepub_library", Context.MODE_PRIVATE);
    }

    ArrayList<Book> books() {
        ArrayList<Book> books = new ArrayList<>();
        try {
            JSONArray array = new JSONArray(preferences.getString("books", "[]"));
            for (int i = 0; i < array.length(); i++) {
                JSONObject obj = array.optJSONObject(i);
                if (obj == null || obj.optString("uri").isEmpty() || obj.optString("title").isEmpty()) continue;
                books.add(new Book(obj.optString("uri"), obj.optString("fileName"),
                        obj.optString("title"), obj.optString("author")));
            }
        } catch (JSONException ignored) { }
        return books;
    }

    private SharedPreferences.Editor editBooks(ArrayList<Book> books) {
        JSONArray array = new JSONArray();
        try {
            for (Book book : books) {
                array.put(new JSONObject().put("uri", book.uri).put("fileName", book.fileName)
                        .put("title", book.title).put("author", book.author));
            }
        } catch (JSONException invalid) {
            throw new IllegalStateException(invalid);
        }
        return preferences.edit().putString("books", array.toString());
    }

    void cleanInterruptedImports() {
        synchronized (FILES) {
            File[] stale = context.getFilesDir().listFiles((dir, name) ->
                    name.startsWith("import-") && name.endsWith(".tmp"));
            if (stale != null) for (File file : stale) file.delete();
        }
    }

    private String id(String uri) {
        return UUID.nameUUIDFromBytes(uri.getBytes(StandardCharsets.UTF_8)).toString();
    }

    File copy(String uri) {
        return new File(context.getFilesDir(), id(uri) + ".epub");
    }

    File thumbnail(String uri) {
        return new File(context.getCacheDir(), id(uri) + ".png");
    }

    EpubArchive open(String uri) throws IOException {
        File file = copy(uri);
        if (!file.isFile()) {
            try {
                synchronized (FILES) {
                    if (!file.isFile()) copyFromProvider(Uri.parse(uri));
                }
            } catch (SecurityException | java.io.FileNotFoundException missing) {
                throw new IOException("Access to the original file expired. Add the EPUB again from the library.");
            }
        }
        return new EpubArchive(file);
    }

    /** Save each completed copy independently so an interrupted batch can be selected again. */
    boolean add(Uri uri, int index) throws IOException {
        synchronized (FILES) {
            ArrayList<Book> books = books();
            String key = uri.toString();
            for (int i = books.size() - 1; i >= 0; i--) {
                if (!books.get(i).uri.equals(key)) continue;
                if (copy(key).isFile()) return false;
                // Re-selecting a file can repair a legacy library entry whose grant expired.
                books.remove(i);
            }
            Book book = copyFromProvider(uri);
            books.add(Math.min(index, books.size()), book);
            if (!editBooks(books).commit()) throw new IOException("Unable to save the library. Check free space.");
            return true;
        }
    }

    private Book copyFromProvider(Uri uri) throws IOException {
        String key = uri.toString();
        String name = displayName(uri);
        File temp = File.createTempFile("import-", ".tmp", context.getFilesDir());
        try {
            // Providers can return non-seekable streams and temporary grants. Copy exactly once.
            try (InputStream input = context.getContentResolver().openInputStream(uri);
                 FileOutputStream output = new FileOutputStream(temp)) {
                if (input == null) throw new IOException("Cannot read the selected file.");
                byte[] buffer = new byte[65536];
                long total = 0;
                int count;
                while ((count = input.read(buffer)) != -1) {
                    total += count;
                    if (total > 1024L * 1024 * 1024) throw new IOException("The file exceeds 1 GiB.");
                    if (Thread.currentThread().isInterrupted()) throw new IOException("Import cancelled.");
                    output.write(buffer, 0, count);
                }
            }
            Book book;
            try (EpubArchive archive = new EpubArchive(temp)) {
                String title = archive.title.isEmpty() ? name.replaceFirst("(?i)\\.epub$", "") : archive.title;
                book = new Book(key, name, title.isEmpty() ? "Untitled" : title, archive.author);
                if (archive.cover != null) makeThumbnail(key, archive);
            } catch (java.util.zip.ZipException e) {
                throw new IOException("This file is damaged, encrypted, or isn't an EPUB.");
            }
            if (Thread.currentThread().isInterrupted()) throw new IOException("Import cancelled.");
            if (!temp.renameTo(copy(key))) throw new IOException("Cannot store a private copy of this book.");
            return book;
        } finally {
            if (temp.exists()) temp.delete();
        }
    }

    private void makeThumbnail(String key, EpubArchive archive) {
        EpubParser.Image image = new EpubParser.Image(archive.cover, null, archive.cover, "");
        try {
            Bitmap cover = Illustrations.decode(archive, image, 120, 180);
            if (cover == null) return;
            try (FileOutputStream stream = new FileOutputStream(thumbnail(key))) {
                cover.compress(Bitmap.CompressFormat.PNG, 100, stream);
            }
        } catch (Exception | OutOfMemoryError | StackOverflowError ignored) {
            // A damaged cover must never keep the rest of the book out of the library.
        }
    }

    void remove(String uri) {
        synchronized (FILES) {
            ArrayList<Book> books = books();
            for (int i = books.size() - 1; i >= 0; i--) {
                if (uri.equals(books.get(i).uri)) books.remove(i);
            }
            editBooks(books).remove("reader_offset:" + uri).remove("position:" + uri)
                    .remove("anchor:" + uri).remove("progress:" + uri).apply();
            copy(uri).delete();
            thumbnail(uri).delete();
        }
        try {
            context.getContentResolver().releasePersistableUriPermission(
                    Uri.parse(uri), Intent.FLAG_GRANT_READ_URI_PERMISSION);
        } catch (SecurityException | IllegalArgumentException ignored) { }
    }

    String displayName(Uri uri) {
        ContentResolver resolver = context.getContentResolver();
        try (Cursor cursor = resolver.query(uri, new String[]{OpenableColumns.DISPLAY_NAME},
                null, null, null)) {
            if (cursor != null && cursor.moveToFirst() && !cursor.isNull(0)) return cursor.getString(0);
        } catch (RuntimeException ignored) { }
        String path = uri.getLastPathSegment();
        return path == null ? "Untitled.epub" : path.substring(path.lastIndexOf('/') + 1);
    }
}
