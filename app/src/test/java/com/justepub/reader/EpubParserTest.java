package com.justepub.reader;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

import static com.justepub.reader.Books.*;
import static org.junit.Assert.*;

public class EpubParserTest {
    @Rule public TemporaryFolder temp = new TemporaryFolder();

    @Test public void containerWinsEvenWhenAnotherPackageAppearsFirst() throws Exception {
        File file = zip(temp.newFile(),
                "other.opf", "<package/>",
                "OPS/book.opf", opf(item("a", "Chapters/1%20A#top") + item("b", "end.html")
                        + "<item id='painting' media-type='image/png' href='a%2Bb.png'/>", ref("b") + ref("a")),
                "OPS/Chapters/1 A", "<p>second</p>",
                "OPS/a+b.png", "",
                "OPS/end.html", "<p>first</p>",
                "META-INF/container.xml", "<container><rootfiles><rootfile full-path='OPS/book.opf'/></rootfiles></container>");
        try (EpubArchive archive = new EpubArchive(file)) {
            assertEquals("The Test & The Book", archive.title);
            assertEquals("Author", archive.author);
            assertEquals("OPS/a+b.png", archive.cover);
            List<EpubParser.Block> rows = EpubParser.read(archive).blocks;
            assertEquals(2, rows.size());
            assertEquals("first", rows.get(0).text);
            assertEquals("second", rows.get(1).text);
        }
    }

    @Test public void localReferencesDecodeOnceAndRejectOutsideResources() throws Exception {
        File file = zip(temp.newFile(), "book.opf", opf("", ""),
                "A/doc.xhtml", "<p/>", "A/Ice + Fire&Sun.jpg", "", "Pics/100%25.png", "",
                "Pics/鳥.png", "", "Pic.Jpg", "", "pic.jpg", "");
        try (EpubArchive archive = new EpubArchive(file)) {
            String base = "A/doc.xhtml";
            assertEquals("A/Ice + Fire&Sun.jpg", archive.resolve(base, "./Ice%20+%20Fire&Sun.jpg?x#1"));
            assertEquals("Pics/100%25.png", archive.resolve(base, "../Pics/100%2525.png"));
            assertEquals("Pics/鳥.png", archive.resolve(base, "/pics/%E9%B3%A5.PNG"));
            assertEquals("Pics/鳥.png", archive.resolve(base, "..\\Pics\\鳥.png"));
            assertEquals("Pic.Jpg", archive.resolve(base, "../Pic.Jpg"));
            for (String bad : new String[]{"../../Pic.Jpg", "%2e%2e/%2e%2e/Pic.Jpg",
                    "https://example.com/pic.jpg", "//example.com/pic.jpg", "file:///pic.jpg",
                    "content://anything", "javascript:void(0)", "/PIC.JPG", "#top"}) {
                assertNull(bad, archive.resolve(base, bad));
            }
        }
    }

    @Test public void imagesStayBetweenTheirParagraphsAndAloneInAChapter() throws Exception {
        String html = "<head><style>.hide{}</style></head><body><h1>Title</h1>"
                + "<p>Start <b>here</b> &amp; read.&nbsp;</p>"
                + "<img alt='map' src='../a&amp;b#frag'/><p>End</p>"
                + "<script>no</script><div hidden>no</div><div style='display:none'>no</div>"
                + "<object data='../art.svg'><img src='../a&amp;b'/></object>"
                + "<img src='http://example.org/pixel' alt='offline'/>"
                + "<img src=missing data-src='../a&amp;b'/>"
                + "<img srcset='../a&amp;b 1x, ../2 2x'/>"
                + "<div style='background-image:url(../art.svg)'></div></body>";
        File file = zip(temp.newFile(), "book.opf",
                opf(item("text", "t/body.xhtml") + item("pic", "solo.html")
                        + "<item id='vector' href='art.svg' media-type='image/svg+xml'/>",
                        ref("text") + ref("pic") + ref("vector")),
                "t/body.xhtml", html, "a&b", "", "art.svg", "<svg/>",
                "solo.html", "<img src='data:image/png;base64,QQ=='/>");
        try (EpubArchive archive = new EpubArchive(file)) {
            EpubParser.Book book = EpubParser.read(archive);
            List<EpubParser.Block> rows = book.blocks;
            assertEquals(3, book.chapters.size());
            assertEquals("Title", book.chapters.get(0).title);
            assertEquals("Start here & read.\u00a0", rows.get(1).text);
            assertEquals(EpubParser.BOLD, rows.get(1).runs.get(0).style);
            assertEquals("a&b", rows.get(2).image.path);
            assertEquals("map", rows.get(2).image.alt);
            assertEquals("End", rows.get(3).text);
            assertEquals("art.svg", rows.get(4).image.path);
            assertFalse(rows.get(5).image.available());
            assertEquals("offline", rows.get(5).image.alt);
            assertEquals("a&b", rows.get(6).image.path);
            assertEquals("a&b", rows.get(7).image.path);
            assertEquals("art.svg", rows.get(8).image.path);
            assertTrue(rows.get(9).image.embedded.startsWith("data:image/"));
            assertEquals("art.svg", rows.get(10).image.path);
            assertEquals(11, rows.size());
        }
    }

    @Test public void largeChapterCollectionsAndLongParagraphsRetainTextAnchors() throws Exception {
        List<Object> entries = new ArrayList<>();
        StringBuilder items = new StringBuilder(), spine = new StringBuilder();
        for (int i = 0; i < 1200; i++) {
            String id = "part" + i;
            items.append(item(id, id + ".xhtml"));
            spine.append(ref(id));
            entries.add(id + ".xhtml");
            entries.add(i == 432 ? "<p><em>" + "Testing ".repeat(1200) + "</em></p>" : "<p>" + i + "</p>");
        }
        entries.add("package.opf");
        entries.add(opf(items.toString(), spine.toString()));
        try (EpubArchive archive = new EpubArchive(zip(temp.newFile(), entries.toArray()))) {
            EpubParser.Book book = EpubParser.read(archive);
            assertEquals(1200, book.chapters.size());
            assertTrue(book.blocks.size() > 1200);
            for (int i = 0; i < book.blocks.size(); i++) {
                EpubParser.Block row = book.blocks.get(i);
                assertTrue(row.text.length() <= 2400);
                assertEquals(i, book.rowAt(row.offset));
                assertEquals(i, book.rowAt(row.offset + row.text.length()));
            }
            assertEquals("1199", book.blocks.get(book.rowAt(Integer.MAX_VALUE)).text);
        }
    }

    @Test public void navigationNamesUseTheCorrectBaseAndBrokenTargetsFallBackToHeadings() throws Exception {
        String items = item("a", "Ch/part%201.xhtml") + item("b", "Ch/part2.xhtml")
                + item("c", "Ch/part3.xhtml") + item("d", "Ch/part4.xhtml")
                + "<item id='toc' href='Nav/toc.html' properties='nav' media-type='application/xhtml+xml'/>"
                + "<item id='classic' href='toc.ncx' media-type='application/x-dtbncx+xml'/>";
        String page = "<title>The Test &amp; The Book</title><p>Text</p>";
        File epub = zip(temp.newFile(),
                "OPS/content.opf", opf(items, ref("a") + ref("b") + ref("c") + ref("d")),
                "OPS/Ch/part 1.xhtml", page, "OPS/Ch/part2.xhtml", page,
                "OPS/Ch/part3.xhtml", page + "<div class='chapter'>Chapter III</div>",
                "OPS/Ch/part4.xhtml", "<h2>The fourth</h2>",
                "OPS/Nav/toc.html", "<html><nav epub:type='page-list'><a href='../Ch/part2.xhtml'>21</a></nav>"
                        + "<h:nav epub:type='toc custom'><h:a href='../Ch/part%201.xhtml#one'>An <b>introduction</b></h:a>"
                        + "<h:a href='../Ch/bad.xhtml'>Missing</h:a></h:nav></html>",
                "OPS/toc.ncx", "<ncx><navMap><navPoint><navLabel><text>Old label</text></navLabel>"
                        + "<content src='Ch/part%201.xhtml'/><navPoint><navLabel><text>The second</text></navLabel>"
                        + "<content src='Ch/part2.xhtml#chapter'/></navPoint></navPoint></navMap></ncx>");
        try (EpubArchive archive = new EpubArchive(epub)) {
            List<EpubParser.Chapter> chapters = EpubParser.read(archive).chapters;
            assertEquals(4, chapters.size());
            assertEquals("An introduction", chapters.get(0).title);
            assertEquals("The second", chapters.get(1).title);
            assertEquals("Chapter III", chapters.get(2).title);
            assertEquals("The fourth", chapters.get(3).title);
        }
    }

    @Test public void pictureFallbackAndMissingArtPreserveTextOrder() throws Exception {
        File file = zip(temp.newFile(), "package.opf", opf(item("x", "test.html"), ref("x")),
                "page 1.png", "", "test.html", "<p>Before</p><picture>"
                        + "<source srcset='missing.png 1x, page%201.png 2x'/>"
                        + "<img alt='Diagram' src='absent.png'/></picture>"
                        + "<img aria-label='Chart' src='missing.jpg'><p>After</p>");
        try (EpubArchive archive = new EpubArchive(file)) {
            List<EpubParser.Block> rows = EpubParser.read(archive).blocks;
            assertEquals(4, rows.size());
            assertEquals("Before", rows.get(0).text);
            assertEquals("page 1.png", rows.get(1).image.path);
            assertEquals("Diagram", rows.get(1).image.alt);
            assertFalse(rows.get(2).image.available());
            assertEquals("Chart", rows.get(2).image.alt);
            assertEquals("After", rows.get(3).text);
        }
    }

    @Test public void legacyTextAndUnicodeArchivesRespectTheirEncoding() throws Exception {
        File file = zip(temp.newFile(), "package.opf",
                opf(item("a", "one.htm") + item("b", "two.html") + item("c", "three.xhtml"),
                        ref("a") + ref("b") + ref("c")).getBytes("UTF-16"),
                "one.htm", "<meta charset='windows-1252'><p>café – £5</p>".getBytes("windows-1252"),
                "two.html", "<html><p>雪の夜</p></html>".getBytes("UTF-16LE"),
                "three.xhtml", "\ufeff<p>Україна</p>");
        try (EpubArchive archive = new EpubArchive(file)) {
            List<EpubParser.Block> rows = EpubParser.read(archive).blocks;
            assertEquals(3, rows.size());
            assertEquals("café – £5", rows.get(0).text);
            assertEquals("雪の夜", rows.get(1).text);
            assertEquals("Україна", rows.get(2).text);
        }
    }

    @Test public void backgroundArtUsesTheStylesheetBaseAndDoesNotLeakIntoTheNextPage() throws Exception {
        String link = "<link rel='stylesheet' href='../Styles/book.css'/>";
        String css = "@charset \"UTF-8\"; /* .illustration{background-image:url(../Art/wrong.png)} */ "
                + "div.illustration, #also { background: white url('../Art/a%20b.png') no-repeat center; }"
                + ".remote { background-image: url(https://example.org/a.png) }";
        String markup = "<div class='other illustration' aria-label='A bay'></div>";
        File epub = zip(temp.newFile(), "book.opf", opf(item("a", "Ch/1.htm") + item("b", "Ch/2.htm"),
                ref("a") + ref("b")), "Ch/1.htm", link + "<style>#local {background-image:url(near.jpg)}</style>"
                + "<p>First</p>" + markup + "<span id='local'></span><div class='remote'></div><p>Then</p>",
                "Ch/2.htm", markup + "<p>Last</p>", "Styles/book.css", css, "Ch/near.jpg", "",
                "Art/a b.png", "", "Art/wrong.png", "");
        try (EpubArchive archive = new EpubArchive(epub)) {
            List<EpubParser.Block> rows = EpubParser.read(archive).blocks;
            assertEquals(5, rows.size());
            assertEquals("First", rows.get(0).text);
            assertEquals("Art/a b.png", rows.get(1).image.path);
            assertEquals("A bay", rows.get(1).image.alt);
            assertEquals("Ch/near.jpg", rows.get(2).image.path);
            assertEquals("Then", rows.get(3).text);
            assertEquals("Last", rows.get(4).text);
        }
    }

    @Test public void decorativeInitialStillLeavesReadableWordsAndKeepsTheArtwork() throws Exception {
        String text = "<div class='figleft'><img alt='A' src='a.png'/></div>\n"
                + "<p>LICE was beginning</p><p><img alt='B' src='b.png'/>Caption</p>";
        File epub = zip(temp.newFile(), "book.opf", opf(item("x", "text.html"), ref("x")),
                "text.html", text, "a.png", "", "b.png", "");
        try (EpubArchive archive = new EpubArchive(epub)) {
            List<EpubParser.Block> rows = EpubParser.read(archive).blocks;
            assertEquals("a.png", rows.get(0).image.path);
            assertEquals("ALICE was beginning", rows.get(1).text);
            assertEquals("Caption", rows.get(3).text);
        }
    }

    @Test public void badFilesAreRejected() throws Exception {
        File invalid = zip(temp.newFile(), "page.xhtml", "<p>Not a book</p>");
        assertThrows(IOException.class, () -> new EpubArchive(invalid));
        File empty = zip(temp.newFile(), "p.opf", opf("", ""), "empty.html", "<script>script</script>");
        try (EpubArchive archive = new EpubArchive(empty)) {
            assertThrows(IOException.class, () -> EpubParser.read(archive));
        }
    }
}
