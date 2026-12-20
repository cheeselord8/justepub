package com.justepub.reader;

import android.graphics.Bitmap;
import android.graphics.Color;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;

import static com.justepub.reader.Books.*;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 37)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class ImageFormatsTest {
    @Rule public TemporaryFolder temp = new TemporaryFolder();

    private byte[] raster(String format) throws Exception {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        // Bitmap.compress does not encode GIF or BMP. These are one-pixel red test patterns.
        if (format.equals("gif")) return Base64.getDecoder().decode(
                "R0lGODlhAQABAPAAAP8AAP8AACwAAAAAAQABAEAIBAABBAQAOw==");
        if (format.equals("bmp")) return Base64.getDecoder().decode(
                "Qk06AAAAAAAAADYAAAAoAAAAAQAAAAEAAAABABgAAAAAAAQAAAAAAAAAAAAAAAAAAAAAAAAAAAD/AA==");
        Bitmap img = Bitmap.createBitmap(32, 32, Bitmap.Config.ARGB_8888);
        img.eraseColor(Color.RED);
        Bitmap.CompressFormat encoder = format.equals("webp") ? Bitmap.CompressFormat.WEBP_LOSSLESS
                : format.equals("png") ? Bitmap.CompressFormat.PNG : Bitmap.CompressFormat.JPEG;
        assertTrue(img.compress(encoder, 100, bytes));
        return bytes.toByteArray();
    }

    private void checkRedImages(File file, int expected) throws Exception {
        try (EpubArchive archive = new EpubArchive(file)) {
            int images = 0;
            for (EpubParser.Block block : EpubParser.read(archive).blocks) {
                if (block.image == null) continue;
                Bitmap result = Illustrations.decode(archive, block.image, 420, 500);
                assertNotNull(block.image.alt, result);
                int pixel = result.getPixel(result.getWidth() / 2, result.getHeight() / 2);
                assertTrue(block.image.alt, Color.red(pixel) > 230 && Color.green(pixel) < 15);
                images++;
            }
            assertEquals(expected, images);
        }
    }

    @Test public void decodesAllAdvertisedRasterFormatsAndInlineData() throws Exception {
        List<Object> entries = new ArrayList<>();
        StringBuilder html = new StringBuilder("<body>");
        for (String type : new String[]{"jpg", "gif", "webp", "bmp", "png"}) {
            entries.add("art." + type);
            entries.add(raster(type));
            html.append("<img alt='" + type + "' src='art." + type + "'/>");
        }
        html.append("<img alt='data' src='data:image/png;base64,")
                .append(Base64.getEncoder().encodeToString(raster("png"))).append("'/>");
        html.append("<picture><source srcset='data:image/png;base64,")
                .append(Base64.getEncoder().encodeToString(raster("png")))
                .append(" 1x, missing.png 2x'/><img src='lost.png' alt='source'/></picture>")
                .append("<img alt='lazy' src='data:image/gif;base64,QQ==' data-original='art.png'/>");
        entries.add("body.xhtml");
        entries.add(html.append("</body>"));
        entries.add("content.opf");
        entries.add(opf(item("i", "body.xhtml"), ref("i")));
        checkRedImages(zip(temp.newFile(), entries.toArray()), 8);
    }

    @Test public void imageOnlyChaptersAndLinkedSvgResolveRelativeToTheRightFile() throws Exception {
        String svg = "<svg xmlns='http://www.w3.org/2000/svg' viewBox='0 0 32 32'>"
                + "<image width='32' height='32' href='../art/a%20b'/></svg>";
        String html = "<object data='../svg/plate.svg' type='image/svg+xml'></object>"
                + "<svg xmlns='http://www.w3.org/2000/svg'><image href='../art/a%20b' /></svg>"
                + "<svg:svg xmlns:svg='http://www.w3.org/2000/svg'>"
                + "<svg:image xlink:href='../art/a%20b'/></svg:svg>";
        File file = zip(temp.newFile(), "package.opf", opf(item("a", "text/p.html")
                        + "<item id='s' href='svg/plate.svg' media-type='image/svg+xml'/>"
                        + "<item id='r' href='art/a%20b' media-type='image/png'/>", ref("a") + ref("s") + ref("r")),
                "text/p.html", html, "svg/plate.svg", svg, "art/a b", raster("png"));
        checkRedImages(file, 5);
    }

    @Test public void noSixMiBOrFortyMiBCutoff() throws Exception {
        // A valid small PNG with trailing bytes keeps this regression test cheap to generate.
        byte[] padded = Arrays.copyOf(raster("png"), 7 * 1024 * 1024);
        List<Object> entries = new ArrayList<>();
        StringBuilder html = new StringBuilder();
        for (int i = 0; i < 7; i++) {
            entries.add(i + ".png");
            entries.add(i == 6 ? raster("png") : padded);
            html.append("<img src='" + i + ".png'/>");
        }
        entries.add("body.html");
        entries.add(html);
        entries.add("content.opf");
        entries.add(opf(item("a", "body.html"), ref("a")));
        checkRedImages(zip(temp.newFile(), entries.toArray()), 7);
    }

    @Test public void largeInlineDataIsRecoveredOnDemandFromTheCorrectChapter() throws Exception {
        String base64 = Base64.getEncoder().encodeToString(Arrays.copyOf(raster("png"), 1024 * 1024));
        String chapter = "<p>Before</p><img alt='Plate' src='data:image/png;base64," + base64 + "'/><p>After</p>";
        List<Object> entries = new ArrayList<>();
        StringBuilder manifest = new StringBuilder(), spine = new StringBuilder();
        for (int i = 0; i < 10; i++) {
            String name = i + ".xhtml";
            manifest.append(item("p" + i, name));
            spine.append(ref("p" + i));
            entries.add(name);
            entries.add(i == 9 ? "<h1>Last</h1>" + chapter : chapter);
        }
        entries.add("content.opf");
        entries.add(opf(manifest.toString(), spine.toString()));
        try (EpubArchive archive = new EpubArchive(zip(temp.newFile(), entries.toArray()))) {
            EpubParser.Book book = EpubParser.read(archive);
            assertEquals(31, book.blocks.size());
            assertEquals("After", book.blocks.get(30).text);
            EpubParser.Image last = book.blocks.get(29).image;
            assertTrue(last.available());
            assertNull("Base64 retained by the reading list", last.embedded);
            Bitmap bitmap = Illustrations.decode(archive, last, 480, 600);
            assertEquals(Color.RED, bitmap.getPixel(8, 8));
        }
    }

    @Test public void nestedVectorAndRasterLayersUseTheirOwnBasePaths() throws Exception {
        String scene = "<svg viewBox='0 0 64 32'><rect width='64' height='32' fill='blue'/>"
                + "<image x='0' y='0' width='32' height='32' href='inner/red.svg'/>"
                + "<image x='32' y='0' width='32' height='32' href='red.png'/></svg>";
        String inner = "<svg viewBox='0 0 32 32'><rect width='32' height='32' fill='green'/>"
                + "<image width='32' height='32' href='../red.png'/></svg>";
        File epub = zip(temp.newFile(), "book.opf", opf(item("x", "text.html"), ref("x")),
                "text.html", "<img src='art/scene.svg'/>", "art/scene.svg", scene,
                "art/inner/red.svg", inner, "art/red.png", raster("png"));
        try (EpubArchive archive = new EpubArchive(epub)) {
            EpubParser.Image art = EpubParser.read(archive).blocks.get(0).image;
            Bitmap bitmap = Illustrations.decode(archive, art, 640, 320);
            assertEquals(Color.RED, bitmap.getPixel(160, 160));
            assertEquals(Color.RED, bitmap.getPixel(480, 160));
        }
    }
}
