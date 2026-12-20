package com.justepub.reader;

import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.nodes.Node;
import org.jsoup.nodes.TextNode;

import java.io.IOException;
import java.io.InterruptedIOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static com.justepub.reader.EpubArchive.tag;

/** Turn each chapter into small, independently laid out reading rows in document order. */
final class EpubParser {
    static final int BOLD = 1, ITALIC = 2, UNDERLINE = 4, SUP = 8, SUB = 16, MONO = 32;
    static final int BODY = 0, HEADING = 1, SUBHEAD = 2, CAPTION = 3, QUOTE = 4;
    private static final int MAX_CHARS = 12 * 1024 * 1024;
    private static final int MAX_ROWS = 150000;
    private static final int INLINE_CACHE = 1024 * 1024;
    private static final Pattern HIDDEN = Pattern.compile(
            "(?i)(?:^|;)\\s*(?:display\\s*:\\s*none|visibility\\s*:\\s*hidden)\\b");
    private static final String[] IMAGE_ATTRIBUTES = {
            "data-src", "data-original", "src", "xlink:href", "href", "data"
    };
    private static final Pattern CANDIDATE = Pattern.compile(
            "(?i)(?:^|,)\\s*(data:image/[^\\s]+|[^\\s,]+)(?:\\s+[^,]*)?");

    static final class Image {
        final String path;       // Normalized ZIP name, or null for embedded or unavailable content.
        final String embedded;   // An inline SVG or image data URI.
        final String document;
        final String alt;
        private final int chapterRow;

        Image(String path, String embedded, String document, String alt) {
            this(path, embedded, document, alt, -1);
        }

        private Image(String path, String embedded, String document, String alt, int chapterRow) {
            this.path = path;
            this.embedded = embedded;
            this.document = document;
            this.alt = alt;
            this.chapterRow = chapterRow;
        }

        static Image reference(EpubArchive archive, String document, String src, String alt) {
            src = src.trim();
            if (src.regionMatches(true, 0, "data:image/", 0, 11)) {
                return new Image(null, src, document, alt);
            }
            return new Image(archive.resolve(document, src), null, document, alt);
        }

        boolean available() { return path != null || embedded != null || chapterRow >= 0; }

        Image materialize(EpubArchive archive) throws IOException {
            if (chapterRow < 0) return this;
            // Only re-read this one chapter, on the image worker, when its row comes into view.
            EpubParser page = new EpubParser(archive, true);
            page.readChapter(document);
            if (chapterRow >= page.book.blocks.size()) throw new IOException("Missing illustration.");
            Image image = page.book.blocks.get(chapterRow).image;
            if (image == null) throw new IOException("Missing illustration.");
            return image;
        }
    }

    static final class Run {
        final int start, end, style;
        Run(int start, int end, int style) {
            this.start = start;
            this.end = end;
            this.style = style;
        }
    }

    static final class Block {
        final String text;
        final int kind, offset;
        final Image image;
        final List<Run> runs;

        Block(String text, int kind, int offset, Image image, List<Run> runs) {
            this.text = text;
            this.kind = kind;
            this.offset = offset;
            this.image = image;
            this.runs = runs;
        }
    }

    static final class Chapter {
        final int firstRow;
        final String title;
        Chapter(int firstRow, String title) {
            this.firstRow = firstRow;
            this.title = title;
        }
    }

    static final class Book {
        final List<Block> blocks = new ArrayList<>();
        final List<Chapter> chapters = new ArrayList<>();
        int length;

        int rowAt(int offset) {
            int start = 0, end = blocks.size();
            while (start + 1 < end) {
                int mid = (start + end) / 2;
                if (blocks.get(mid).offset <= offset) start = mid;
                else end = mid;
            }
            return start;
        }
    }

    private final EpubArchive archive;
    private final BackgroundArt backgrounds;
    private final boolean singleChapter;
    private final Map<String, String> sectionNames;
    private final Book book = new Book();
    private final StringBuilder text = new StringBuilder();
    private List<Run> runs;
    private String document, heading;
    private int kind, embeddedChars, chapterStart;
    private boolean space;
    private char initial;

    private EpubParser(EpubArchive archive, boolean singleChapter) {
        this.archive = archive;
        this.backgrounds = new BackgroundArt(archive);
        this.singleChapter = singleChapter;
        this.sectionNames = singleChapter ? Collections.emptyMap() : archive.sectionNames();
    }

    static Book read(EpubArchive archive) throws IOException {
        EpubParser parser = new EpubParser(archive, false);
        long total = 0;
        for (String path : archive.spine) {
            if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException();
            if (!archive.isImage(path)) total += archive.size(path);
            if (total > 96L * 1024 * 1024) throw new IOException("This book contains too much markup.");
            parser.readChapter(path);
        }
        if (parser.book.blocks.isEmpty()) throw new IOException("No readable content was found.");
        return parser.book;
    }

    private void readChapter(String path) throws IOException {
        int start = book.blocks.size();
        chapterStart = start;
        document = path;
        heading = "";
        initial = 0;
        String title = "";
        if (archive.isImage(path)) {
            addImage(new Image(path, null, path, ""));
        } else {
            Document doc = archive.chapter(path);
            doc.outputSettings().prettyPrint(false).syntax(Document.OutputSettings.Syntax.xml);
            title = doc.title();
            backgrounds.beginChapter(path, doc);
            walk(doc.body(), 0, false, 0);
            flush();
        }
        if (book.blocks.size() == start) return;
        if (sectionNames.containsKey(path)) title = sectionNames.get(path);
        else if (!heading.isEmpty()) title = heading;
        else if (title.equalsIgnoreCase(archive.title) || title.isEmpty()) {
            String first = book.blocks.get(start).text.trim();
            title = first.length() > 0 && first.length() <= 80 ? first : "";
        }
        if (title.isEmpty()) title = "Section " + (book.chapters.size() + 1);
        book.chapters.add(new Chapter(start, title.substring(0, Math.min(120, title.length()))));
    }

    private void walk(Node node, int style, boolean pre, int depth) throws IOException {
        if (node instanceof TextNode) {
            append(((TextNode) node).getWholeText(), style, pre);
            return;
        }
        if (!(node instanceof Element)) return;
        if (depth > 128) throw new IOException("This chapter is nested too deeply.");
        Element el = (Element) node;
        String name = tag(el);
        String css = el.attr("style");
        if (el.hasAttr("hidden") || HIDDEN.matcher(css).find()) return;
        int previous = kind;
        boolean block = el.isBlock();
        if (block) flush();
        if (block && heading.isEmpty() && (el.hasClass("chapter") || el.hasClass("chapter-title"))) {
            String candidate = el.ownText();
            if (!candidate.isEmpty() && candidate.length() <= 120) {
                kind = HEADING;
                heading = candidate;
            }
        }
        switch (name) {
            case "head": case "script": case "style": case "iframe": case "audio":
            case "video": case "template": case "noscript": case "canvas": case "title":
                return;
            case "picture":
                Element fallback = el.getElementsByTag("img").first();
                Image picture = fallback == null ? null : source(fallback);
                if (picture == null || !picture.available()) {
                    for (Element candidate : el.getElementsByTag("source")) {
                        Image alternative = source(candidate);
                        if (!alternative.available()) continue;
                        picture = new Image(alternative.path, alternative.embedded, document,
                                picture == null ? alternative.alt : picture.alt);
                        break;
                    }
                }
                if (picture != null) addImage(picture);
                return;
            case "img": case "image": case "object": case "embed":
                Image image = source(el);
                if (image.available() || !name.equals("object") || el.childrenSize() == 0) {
                    addImage(image);
                    // Printed drop caps often carry the only copy of the word's first letter.
                    if (image.alt.length() == 1 && Character.isLetter(image.alt.charAt(0))
                            && (isDropCap(el) || isDropCap(el.parent()))) {
                        initial = image.alt.charAt(0);
                    }
                    return;
                }
                break;
            case "svg":
                addImage(new Image(null, el.outerHtml(), document, el.select("title").text()));
                return;
            case "br": append("\n", style, true); return;
            case "hr": flush(); return;
            case "h1": case "h2": case "h3": case "h4": case "h5": case "h6":
                if (heading.isEmpty()) heading = el.text();
                kind = name.equals("h1") ? HEADING : SUBHEAD;
                break;
            case "figcaption": case "caption": kind = CAPTION; break;
            case "blockquote": kind = QUOTE; break;
            case "li": append("\u2022 ", style, false); break;
            case "pre": pre = true; style |= MONO; break;
            case "code": style |= MONO; break;
            case "b": case "strong": style |= BOLD; break;
            case "i": case "em": case "cite": style |= ITALIC; break;
            case "u": style |= UNDERLINE; break;
            case "sup": style |= SUP; break;
            case "sub": style |= SUB; break;
        }
        Image artwork = backgrounds.image(document, el, css);
        if (artwork != null) addImage(artwork);
        for (int i = 0; i < el.childNodeSize(); i++) walk(el.childNode(i), style, pre, depth + 1);
        if (block) flush();
        kind = previous;
    }

    private static boolean isDropCap(Element el) {
        return el != null && (el.hasClass("dropcap") || el.hasClass("drop-cap")
                || el.hasClass("initial") || el.hasClass("figleft"));
    }

    private Image source(Element el) {
        String alt = el.attr("alt");
        if (alt.isEmpty()) alt = el.attr("title");
        if (alt.isEmpty()) alt = el.attr("aria-label");
        for (String key : IMAGE_ATTRIBUTES) {
            if (!el.hasAttr(key)) continue;
            Image image = Image.reference(archive, document, el.attr(key), alt);
            if (image.available()) return image;
        }
        if (el.hasAttr("srcset") || el.hasAttr("data-srcset")) {
            String sources = el.hasAttr("data-srcset") ? el.attr("data-srcset") : el.attr("srcset");
            Matcher candidate = CANDIDATE.matcher(sources);
            while (candidate.find()) {
                Image image = Image.reference(archive, document, candidate.group(1), alt);
                if (image.available()) return image;
            }
        }
        return new Image(null, null, document, alt);
    }

    private void append(String value, int style, boolean pre) throws IOException {
        int start = text.length();
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (!pre && (c == ' ' || c == '\t' || c == '\n' || c == '\r' || c == '\f')) {
                space = text.length() != 0 && text.charAt(text.length() - 1) != '\n';
                continue;
            }
            if (text.length() >= 1800 && (space || text.length() >= 2400 && !Character.isLowSurrogate(c))) {
                finishRun(start, style);
                flush();
                start = 0;
            }
            if (space && c != '\n') text.append(' ');
            space = false;
            if (initial != 0) {
                if (Character.isLetter(c)) text.append(initial);
                initial = 0;
            }
            text.append(c);
        }
        finishRun(start, style);
    }

    private void finishRun(int start, int style) {
        if (style == 0 || start == text.length()) return;
        if (runs == null) runs = new ArrayList<>();
        runs.add(new Run(start, text.length(), style));
    }

    private void flush() throws IOException {
        space = false;
        if (text.length() == 0) return;
        if (!text.toString().trim().isEmpty()) {
            add(new Block(text.toString(), kind, book.length, null, runs));
        }
        text.setLength(0);
        runs = null;
    }

    private void addImage(Image image) throws IOException {
        flush();
        initial = 0;
        if (!singleChapter && image.embedded != null) {
            // Keep short SVG wrappers cheap without retaining a whole book of base64 pictures.
            int length = image.embedded.length();
            if (length > 96 * 1024 || embeddedChars + length > INLINE_CACHE) {
                image = new Image(null, null, document, image.alt, book.blocks.size() - chapterStart);
            } else {
                embeddedChars += length;
            }
        }
        add(new Block("", BODY, book.length, image, null));
    }

    private void add(Block block) throws IOException {
        book.length += (block.image == null ? block.text.length() : 1) + 2;
        if (book.length > MAX_CHARS || book.blocks.size() >= MAX_ROWS) {
            throw new IOException("This book has too much content to display.");
        }
        book.blocks.add(block);
    }
}
