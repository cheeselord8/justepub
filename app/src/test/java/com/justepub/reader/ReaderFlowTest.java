package com.justepub.reader;

import android.app.Activity;
import android.app.Dialog;
import android.content.ClipData;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.drawable.BitmapDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.ListView;
import android.widget.TextView;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;
import org.robolectric.shadows.ShadowDialog;

import java.io.File;
import java.io.FileOutputStream;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

@RunWith(RobolectricTestRunner.class)
@Config(minSdk = 24, maxSdk = 37, qualifiers = "w360dp-h800dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class ReaderFlowTest {
    @Rule public TemporaryFolder temp = new TemporaryFolder();

    private static void waitFor(BooleanSupplier condition) throws Exception {
        long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        do {
            shadowOf(Looper.getMainLooper()).idleFor(40, TimeUnit.MILLISECONDS);
            if (condition.getAsBoolean()) return;
            Thread.sleep(10);
        } while (System.nanoTime() < until);
        fail("The reader did not finish loading.");
    }

    private static <T extends View> T find(View view, Class<T> type) {
        if (type.isInstance(view)) return type.cast(view);
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                T result = find(group.getChildAt(i), type);
                if (result != null) return result;
            }
        }
        return null;
    }

    @Test public void importReadReflowReopenAndRemove() throws Exception {
        try (ActivityController<MainActivity> controller = Robolectric.buildActivity(MainActivity.class).setup()) {
            MainActivity main = controller.get();
            Library library = main.library;
            Uri uri = Uri.fromFile(Books.SAMPLE.getCanonicalFile());
            main.onActivityResult(42, Activity.RESULT_OK, new Intent().setData(uri));
            ListView shelf = find(main.root, ListView.class);
            waitFor(() -> shelf.getCount() == 1);
            assertEquals("Night Watch", library.books().get(0).title);
            assertTrue(library.copy(uri.toString()).isFile());
            shelf.performItemClick(shelf.getChildAt(0), 0, 0);
            Intent launch = shadowOf(main).getNextStartedActivity();
            assertEquals(ReaderActivity.class.getName(), launch.getComponent().getClassName());
            try (ActivityController<ReaderActivity> first = Robolectric.buildActivity(
                    ReaderActivity.class, launch).setup()) {
                ReaderActivity reader = first.get();
                waitFor(() -> find(reader.root, ListView.class) != null);
                ListView list = find(reader.root, ListView.class);
                waitFor(() -> {
                    ImageView image = find(list, ImageView.class);
                    return image != null && image.getDrawable() instanceof BitmapDrawable;
                });
                assertTrue(find(list, ImageView.class).getHeight() > 0);
                assertEquals("The first signal", ((TextView) list.getChildAt(0)).getText().toString());
                if (Build.VERSION.SDK_INT >= 28) checkRenderedPageAndZoom(reader, list);
                for (int i = 0; i < list.getChildCount(); i++) {
                    View row = list.getChildAt(i);
                    assertTrue("Reading row clipped", row.getRight() <= list.getWidth() - list.getPaddingRight());
                }
                list.setSelectionFromTop(8, 0);
                waitFor(() -> list.getFirstVisiblePosition() == 8);
                java.util.ArrayList<View> buttons = new java.util.ArrayList<>();
                reader.root.findViewsWithText(buttons, "Increase text size", View.FIND_VIEWS_WITH_CONTENT_DESCRIPTION);
                buttons.get(0).performClick();
                waitFor(() -> library.preferences.getInt("font_size", 0) == 21);
                assertEquals(8, list.getFirstVisiblePosition());
            }
            int position = library.preferences.getInt("anchor:" + uri, -1);
            assertTrue("Reading position should survive exiting the reader", position > 0);
            try (ActivityController<ReaderActivity> second = Robolectric.buildActivity(
                    ReaderActivity.class, launch).setup()) {
                ReaderActivity reader = second.get();
                waitFor(() -> find(reader.root, ListView.class) != null);
                ListView list = find(reader.root, ListView.class);
                waitFor(() -> list.getFirstVisiblePosition() == 8);
            }
            library.remove(uri.toString());
            assertTrue(library.books().isEmpty());
            assertFalse(library.copy(uri.toString()).exists());
            assertFalse(library.preferences.contains("anchor:" + uri));
            assertTrue(new File(uri.getPath()).isFile());
        }
    }

    private static void checkRenderedPageAndZoom(ReaderActivity reader, ListView list) throws Exception {
        // Check the actual composited page, including list recycling, layout and ImageView scaling.
        View page = reader.root;
        Bitmap frame = Bitmap.createBitmap(page.getWidth(), page.getHeight(), Bitmap.Config.ARGB_8888);
        page.draw(new Canvas(frame));
        ImageView art = find(list, ImageView.class);
        int[] origin = new int[2], position = new int[2];
        page.getLocationInWindow(origin);
        art.getLocationInWindow(position);
        int x = position[0] - origin[0] + art.getWidth() * 425 / 600;
        int y = position[1] - origin[1] + art.getHeight() / 3;
        int moon = frame.getPixel(x, y);
        assertTrue("Moon missing from the rendered page", Color.red(moon) > 250
                && Color.green(moon) > 225 && Color.blue(moon) > 180 && Color.blue(moon) < 210);
        if (Build.VERSION.SDK_INT == 37) {
            File dir = new File("build/reports/reader");
            assertTrue(dir.isDirectory() || dir.mkdirs());
            try (FileOutputStream stream = new FileOutputStream(new File(dir, "api37.png"))) {
                assertTrue(frame.compress(Bitmap.CompressFormat.PNG, 100, stream));
            }
        }
        frame.recycle();
        assertTrue(art.performClick());
        Dialog viewer = ShadowDialog.getLatestDialog();
        assertTrue(viewer instanceof PictureDialog);
        assertTrue(viewer.isShowing());
        ImageView full = find(viewer.getWindow().getDecorView(), ImageView.class);
        waitFor(() -> full.getWidth() > 0);
        Matrix before = new Matrix(full.getImageMatrix());
        assertTrue(full.performClick());
        assertNotEquals(before, full.getImageMatrix());
        viewer.dismiss();
        shadowOf(Looper.getMainLooper()).idleFor(80, TimeUnit.MILLISECONDS);
        assertEquals(0, list.getFirstVisiblePosition());
    }

    @Test @Config(sdk = {28, 37})
    public void repeatedSizeChangesKeepTheOriginalCharacterOnTheFirstLine() throws Exception {
        String text = "These are the words in a very long paragraph. ".repeat(110);
        File epub = Books.zip(temp.newFile(), "book.opf", Books.opf(Books.item("p", "p.htm"), Books.ref("p")),
                "p.htm", "<p>" + text + "</p>");
        Uri uri = Uri.fromFile(epub);
        Library library = new Library(RuntimeEnvironment.getApplication());
        assertTrue(library.add(uri, 0));
        int target = 652;
        // Simulate upgrading from the previous reader, before the new anchor has been written.
        library.preferences.edit().putInt("reader_offset:" + uri, target).apply();
        Intent launch = new Intent().putExtra("uri", uri.toString()).putExtra("title", "Reflow");
        try (ActivityController<ReaderActivity> ctl = Robolectric.buildActivity(ReaderActivity.class, launch).setup()) {
            ReaderActivity reader = ctl.get();
            waitFor(() -> find(reader.root, ListView.class) != null);
            ListView list = find(reader.root, ListView.class);
            waitFor(() -> list.getChildCount() > 0);
            shadowOf(Looper.getMainLooper()).idleFor(800, TimeUnit.MILLISECONDS);
            TextView first = (TextView) list.getChildAt(0);
            assertTrue("Offset " + library.preferences.getInt("anchor:" + uri, -1) + " top " + first.getTop()
                    + " rows " + first.getLineCount() + " length " + first.length() + " width " + first.getWidth()
                    + " height " + first.getHeight() + " container " + list.getHeight(), first.getTop() < 0);
            for (int i = 0; i < 8; i++) {
                java.util.ArrayList<View> buttons = new java.util.ArrayList<>();
                reader.root.findViewsWithText(buttons, (i < 4 ? "Increase" : "Decrease") + " text size",
                        View.FIND_VIEWS_WITH_CONTENT_DESCRIPTION);
                buttons.get(0).performClick();
                shadowOf(Looper.getMainLooper()).idleFor(500, TimeUnit.MILLISECONDS);
                assertEquals(0, list.getFirstVisiblePosition());
                TextView paragraph = (TextView) list.getChildAt(0);
                int firstLine = paragraph.getLayout().getLineForVertical(-paragraph.getTop() - paragraph.getTotalPaddingTop());
                assertEquals("Character lost on resize " + i, paragraph.getLayout().getLineForOffset(target), firstLine);
            }
        }
        assertEquals(target, library.preferences.getInt("anchor:" + uri, -1));
    }

    @Test @Config(sdk = {24, 37})
    public void mixedBatchSkipsDuplicatesAndKeepsBothValidBooks() throws Exception {
        try (ActivityController<MainActivity> controller = Robolectric.buildActivity(MainActivity.class).setup()) {
            MainActivity main = controller.get();
            Library library = main.library;
            Uri first = Uri.fromFile(Books.SAMPLE.getCanonicalFile());
            Uri broken = Uri.fromFile(temp.newFile());
            Uri second = Uri.fromFile(Books.zip(temp.newFile(), "book.opf",
                    Books.opf(Books.item("p", "p.htm"), Books.ref("p")), "p.htm", "<p>A book.</p>"));
            ClipData selections = ClipData.newRawUri("Books", first);
            selections.addItem(new ClipData.Item(broken));
            selections.addItem(new ClipData.Item(second));
            Intent data = new Intent().setData(first);
            data.setClipData(selections);
            main.onActivityResult(42, Activity.RESULT_OK, data);
            ListView shelf = find(main.root, ListView.class);
            waitFor(() -> shelf.getCount() == 2);
            assertEquals(first.toString(), library.books().get(0).uri);
            assertEquals(second.toString(), library.books().get(1).uri);
            assertFalse(library.copy(broken.toString()).exists());
            assertFalse(library.add(first, 0));
            assertTrue(new File(second.getPath()).delete());
            try (EpubArchive archive = library.open(second.toString())) {
                assertEquals("A book.", EpubParser.read(archive).blocks.get(0).text);
            }
        }
    }

    @Test @Config(sdk = {28, 37})
    public void trailingMarginAtTopDoesNotChangeTheCurrentSectionOrAnchor() throws Exception {
        Uri uri = Uri.fromFile(Books.zip(temp.newFile(), "book.opf",
                Books.opf(Books.item("x", "x.htm") + Books.item("y", "y.htm"), Books.ref("x") + Books.ref("y")),
                "x.htm", "<p>First</p>", "y.htm", "<h1>Second</h1>" + "<p>Chapter text</p>".repeat(50)));
        Library library = new Library(RuntimeEnvironment.getApplication());
        assertTrue(library.add(uri, 0));
        Intent launch = new Intent().putExtra("uri", uri.toString()).putExtra("title", "Margins");
        try (ActivityController<ReaderActivity> ctl = Robolectric.buildActivity(ReaderActivity.class, launch).setup()) {
            ReaderActivity reader = ctl.get();
            waitFor(() -> find(reader.root, ListView.class) != null);
            ListView list = find(reader.root, ListView.class);
            waitFor(() -> list.getChildCount() > 2);
            list.scrollListBy(list.getChildAt(0).getHeight() - 2);
            shadowOf(Looper.getMainLooper()).idleFor(500, TimeUnit.MILLISECONDS);
            assertEquals(2, list.getChildAt(0).getBottom());
            java.util.ArrayList<View> matches = new java.util.ArrayList<>();
            reader.root.findViewsWithText(matches, "2 / 2", View.FIND_VIEWS_WITH_TEXT);
            assertEquals(1, matches.size());
        }
        assertEquals(7, library.preferences.getInt("anchor:" + uri, -1));
    }

    @Test @Config(sdk = {24, 37})
    public void interruptedCopyAndMissingLegacyCopyCanBeRetried() throws Exception {
        Library library = new Library(RuntimeEnvironment.getApplication());
        Uri first = Uri.fromFile(Books.SAMPLE.getCanonicalFile());
        Uri next = Uri.fromFile(Books.zip(temp.newFile(), "book.opf",
                Books.opf(Books.item("p", "p.htm"), Books.ref("p")), "p.htm", "<p>Example.</p>"));
        assertTrue(library.add(first, 0));
        java.util.concurrent.FutureTask<Boolean> attempt = new java.util.concurrent.FutureTask<>(() -> {
            Thread.currentThread().interrupt();
            return library.add(next, 1);
        });
        new Thread(attempt).start();
        java.util.concurrent.ExecutionException error = assertThrows(java.util.concurrent.ExecutionException.class,
                () -> attempt.get(10, TimeUnit.SECONDS));
        assertTrue(error.getCause() instanceof java.io.IOException);
        assertEquals(1, library.books().size());
        assertTrue(library.copy(first.toString()).isFile());
        assertFalse(library.copy(next.toString()).exists());
        assertTrue(library.add(next, 1));
        assertTrue(library.copy(next.toString()).delete());
        library.preferences.edit().putInt("reader_offset:" + next, 23).apply();
        assertTrue(library.add(next, 1));
        assertEquals(2, library.books().size());
        assertEquals(23, library.preferences.getInt("reader_offset:" + next, 0));
        assertTrue(library.copy(next.toString()).isFile());
    }

    @Test @Config(sdk = {28, 37})
    public void damagedImageHasDescriptionAndTheNextIllustrationStillRenders() throws Exception {
        Uri uri = Uri.fromFile(Books.zip(temp.newFile(), "book.opf",
                Books.opf(Books.item("p", "p.htm"), Books.ref("p")),
                "p.htm", "<p>Before</p><img src='lost.jpg' alt='A red circle'/><p>After</p>"
                    + "<svg viewBox='0 0 120 40'><rect width='120' height='40' fill='#7cbbff'/></svg>",
                "lost.jpg", "broken"));
        Library library = new Library(RuntimeEnvironment.getApplication());
        assertTrue(library.add(uri, 0));
        Intent launch = new Intent().putExtra("uri", uri.toString()).putExtra("title", "Broken picture");
        try (ActivityController<ReaderActivity> ctl = Robolectric.buildActivity(ReaderActivity.class, launch).setup()) {
            ReaderActivity reader = ctl.get();
            waitFor(() -> find(reader.root, ListView.class) != null);
            ListView list = find(reader.root, ListView.class);
            waitFor(() -> list.getChildCount() == 4 &&
                    find(list.getChildAt(3), ImageView.class).getDrawable() instanceof BitmapDrawable);
            assertEquals("Illustration unavailable\nA red circle",
                    find(list.getChildAt(1), TextView.class).getText().toString());
            assertEquals("After", ((TextView) list.getChildAt(2)).getText().toString());
            Bitmap bitmap = ((BitmapDrawable) find(list.getChildAt(3), ImageView.class).getDrawable()).getBitmap();
            assertEquals(0xff7cbbff, bitmap.getPixel(10, 10));
        }
    }
}
