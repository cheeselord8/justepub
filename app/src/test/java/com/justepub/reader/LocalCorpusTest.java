package com.justepub.reader;

import android.graphics.Bitmap;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.*;
import static org.junit.Assume.assumeTrue;

/** Optional local check. Only reads the .epub files in the explicitly configured test directory. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 37)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class LocalCorpusTest {
    @Test public void opensAllIllustrations() throws Exception {
        String directory = System.getenv("JUSTEPUB_TEST_BOOKS");
        assumeTrue(directory != null && !directory.isEmpty());
        File[] files = new File(directory).listFiles((dir, name) -> name.endsWith(".epub"));
        assertNotNull(files);
        assertTrue(files.length > 0);
        List<String> failures = new ArrayList<>();
        for (File file : files) {
            try (EpubArchive archive = new EpubArchive(file)) {
                EpubParser.Book book = EpubParser.read(archive);
                int images = 0;
                for (EpubParser.Block block : book.blocks) {
                    if (block.image == null) continue;
                    images++;
                    Bitmap bitmap = Illustrations.decode(archive, block.image, 600, 800);
                    if (bitmap == null) failures.add(file.getName() + " / " + block.image.document
                            + " / " + block.image.path + " / " + block.image.alt);
                    else bitmap.recycle();
                }
                System.out.printf("%s - %d sections, %d rows, %d images%n", file.getName(),
                        book.chapters.size(), book.blocks.size(), images);
            }
        }
        assertTrue(failures.toString(), failures.isEmpty());
    }
}
