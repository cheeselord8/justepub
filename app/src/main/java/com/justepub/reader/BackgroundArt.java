package com.justepub.reader;

import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;

import java.io.IOException;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Some picture books put the only illustration on a page in a CSS background. */
final class BackgroundArt {
    private static final int SHEET_LIMIT = 512 * 1024;
    private static final Pattern BACKGROUND = Pattern.compile(
            "(?i)(?:^|;)\\s*background(?:-image)?\\s*:[^;]*?url\\(\\s*['\"]?([^)'\"\\r\\n]+)");
    private static final Pattern SELECTOR = Pattern.compile("(?:[a-zA-Z][\\w-]*)?[.#][\\w-]+");
    private static final Pattern COMMENT = Pattern.compile("(?s)/\\*.*?\\*/");
    private final Map<String, Map<String, EpubParser.Image>> sheets = new HashMap<>();
    private final Map<String, EpubParser.Image> rules = new HashMap<>();
    private final EpubArchive archive;

    BackgroundArt(EpubArchive archive) {
        this.archive = archive;
    }

    void beginChapter(String document, Document doc) {
        rules.clear();
        int remaining = 2 * 1024 * 1024;
        for (Element el : doc.select("link[rel=stylesheet], style")) {
            if (rules.size() >= 2048 || remaining <= 0) break;
            if (EpubArchive.tag(el).equals("style")) {
                String css = el.data();
                remaining -= css.length();
                if (css.length() <= SHEET_LIMIT) parse(document, css, rules);
                continue;
            }
            String path = archive.resolve(document, el.attr("href"));
            if (path == null || archive.size(path) > Math.min(SHEET_LIMIT, remaining)) continue;
            remaining -= (int) archive.size(path);
            Map<String, EpubParser.Image> sheet = sheets.get(path);
            if (sheet == null) {
                sheet = read(path);
                if (sheets.size() < 32) sheets.put(path, sheet);
            }
            rules.putAll(sheet);
        }
    }

    private Map<String, EpubParser.Image> read(String path) {
        try (Reader in = new InputStreamReader(archive.open(path, SHEET_LIMIT), StandardCharsets.UTF_8)) {
            StringBuilder css = new StringBuilder();
            char[] chars = new char[4096];
            int count;
            while ((count = in.read(chars)) != -1) css.append(chars, 0, count);
            Map<String, EpubParser.Image> sheet = new HashMap<>();
            parse(path, css.toString(), sheet);
            return sheet;
        } catch (IOException | RuntimeException ignored) {
            return Collections.emptyMap();
        }
    }

    private void parse(String path, String css, Map<String, EpubParser.Image> sheet) {
        css = COMMENT.matcher(css).replaceAll("");
        int start = 0;
        while (start < css.length() && sheet.size() < 2048) {
            int open = css.indexOf('{', start);
            if (open < 0) break;
            int close = css.indexOf('}', open);
            if (close < 0) break;
            String selectors = css.substring(start, open);
            selectors = selectors.substring(selectors.lastIndexOf(';') + 1);
            EpubParser.Image image = background(path, css.substring(open + 1, close));
            start = close + 1;
            if (image == null || selectors.length() > 1024) continue;
            // Deliberately support only simple ID and class selectors. Never execute arbitrary CSS.
            for (String part : selectors.split(",")) {
                String key = part.trim();
                if (SELECTOR.matcher(key).matches()) sheet.put(key, image);
            }
        }
    }

    private EpubParser.Image background(String base, String style) {
        Matcher url = BACKGROUND.matcher(style);
        if (!url.find()) return null;
        EpubParser.Image image = EpubParser.Image.reference(archive, base, url.group(1), "");
        return image.available() ? image : null;
    }

    private EpubParser.Image match(String tag, String selector) {
        EpubParser.Image image = rules.get(tag + selector);
        return image == null ? rules.get(selector) : image;
    }

    EpubParser.Image image(String document, Element element, String style) {
        EpubParser.Image image = style.isEmpty() ? null : background(document, style);
        if (image == null && !rules.isEmpty()) {
            String tag = EpubArchive.tag(element);
            if (element.hasAttr("id")) image = match(tag, "#" + element.id());
            if (image == null && element.hasAttr("class")) {
                for (String name : element.classNames()) {
                    image = match(tag, "." + name);
                    if (image != null) break;
                }
            }
        }
        return image == null ? null : new EpubParser.Image(image.path, image.embedded,
                image.document, element.attr("aria-label"));
    }
}
