package com.justepub.reader;

import android.graphics.Bitmap;
import android.graphics.Color;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(minSdk = 28, maxSdk = 37)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class IllustrationsTest {
    @Test public void decodesActualPixelsInReadingOrder() throws Exception {
        try (EpubArchive archive = new EpubArchive(Books.SAMPLE)) {
            EpubParser.Book book = EpubParser.read(archive);
            List<Bitmap> images = new ArrayList<>();
            for (EpubParser.Block block : book.blocks) {
                if (block.image != null) {
                    Bitmap bitmap = Illustrations.decode(archive, block.image, 600, 500);
                    assertNotNull(block.image.alt, bitmap);
                    images.add(bitmap);
                }
            }
            assertEquals(3, images.size());
            Bitmap lighthouse = images.get(0);
            assertEquals(600, lighthouse.getWidth());
            assertEquals(360, lighthouse.getHeight());
            assertEquals(0xffffedc4, lighthouse.getPixel(425, 120));
            Bitmap sailboat = images.get(1);
            assertTrue(Color.red(sailboat.getPixel(180, 120)) > 220);
            Bitmap compass = images.get(2);
            assertEquals(0xff122d42, compass.getPixel(10, 10));
            assertEquals(0xfff3bd76, compass.getPixel(300, 225));
        }
    }

    @Test public void oversizedImagesAreSampled() {
        assertTrue(Illustrations.sample(18000, 24000, 1080, 1920) >= 16);
        assertEquals(1, Illustrations.sample(90, 60, 400, 800));
    }
}
