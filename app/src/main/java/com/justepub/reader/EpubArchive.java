package com.justepub.reader;

import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.parser.Parser;

import java.io.BufferedInputStream;
import java.io.Closeable;
import java.io.File;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.URLDecoder;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/** All resource names are ZIP keys. Book content never supplies a filesystem path or URL to open. */
final class EpubArchive implements Closeable {
    private static final int PACKAGE_LIMIT = 2 * 1024 * 1024;
    private static final int CHAPTER_LIMIT = 8 * 1024 * 1024;
    private static final Pattern CHARSET = Pattern.compile(
            "(?i)(?:<\\?xml\\s[^>]*?encoding|<meta\\s[^>]*?charset)\\s*=\\s*['\"]?([a-z0-9._-]+)");
    private static final Pattern IMAGE_NAME = Pattern.compile(".*\\.(png|jpe?g|gif|webp|bmp|svg)");
    private static final Pattern SCHEME = Pattern.compile("^[a-zA-Z][a-zA-Z0-9+.-]*:");
    private final ZipFile zip;
    private final Map<String, ZipEntry> files = new LinkedHashMap<>();
    private final Map<String, String> folded = new HashMap<>();
    private final Map<String, String> types = new HashMap<>();
    private String navigation, ncx;
    final List<String> spine = new ArrayList<>();
    String title = "", author = "", cover;

    EpubArchive(File source) throws IOException {
        zip = new ZipFile(source);
        try {
            if (zip.size() > 50000) throw new IOException("This EPUB has too many entries.");
            Enumeration<? extends ZipEntry> entries = zip.entries();
            while (entries.hasMoreElements()) {
                ZipEntry entry = entries.nextElement();
                if (entry.isDirectory()) continue;
                String name = normalize(entry.getName());
                if (name == null || name.isEmpty()) continue;
                files.put(name, entry);
                String key = lower(name);
                folded.put(key, folded.containsKey(key) ? null : name);
            }
            readPackage();
        } catch (IOException | RuntimeException | Error failure) {
            zip.close();
            throw failure;
        }
    }

    private void readPackage() throws IOException {
        String container = find("META-INF/container.xml");
        String opf = null;
        if (container != null) {
            for (Element el : document(container, PACKAGE_LIMIT, true).getAllElements()) {
                if (tag(el).equals("rootfile")) {
                    opf = resolve("", el.attr("full-path"));
                    if (opf != null) break;
                }
            }
        }
        if (opf == null) {
            for (String name : files.keySet()) {
                if (lower(name).endsWith(".opf")) {
                    opf = name;
                    break;
                }
            }
        }
        if (opf == null) throw new IOException("This file has no EPUB package.");
        Map<String, String> manifest = new LinkedHashMap<>();
        List<String> order = new ArrayList<>();
        String coverId = "";
        Document pkg = document(opf, PACKAGE_LIMIT, true);
        boolean isPackage = false;
        for (Element el : pkg.getAllElements()) {
            switch (tag(el)) {
                case "package": isPackage = true; break;
                case "title": if (title.isEmpty()) title = el.text().trim(); break;
                case "creator": if (author.isEmpty()) author = el.text().trim(); break;
                case "meta":
                    if (el.attr("name").equalsIgnoreCase("cover")) coverId = el.attr("content");
                    break;
                case "item":
                    String path = resolve(opf, el.attr("href"));
                    if (path == null) break;
                    manifest.put(el.attr("id"), path);
                    String type = lower(el.attr("media-type"));
                    types.put(path, type);
                    if ("application/x-dtbncx+xml".equals(type)) ncx = path;
                    for (String property : el.attr("properties").split("\\s+")) {
                        if ("cover-image".equals(property)) cover = path;
                        if ("nav".equals(property)) navigation = path;
                    }
                    break;
                case "itemref": order.add(el.attr("idref")); break;
            }
        }
        if (!isPackage) throw new IOException("Invalid EPUB package.");
        if (cover == null) cover = manifest.get(coverId);
        for (String id : order) {
            String name = manifest.get(id);
            if (name != null && (isDocument(name) || isImage(name))) spine.add(name);
        }
        if (spine.isEmpty()) {
            for (String name : manifest.values()) if (isDocument(name)) spine.add(name);
        }
        if (spine.isEmpty()) {
            for (String name : files.keySet()) if (isDocument(name)) spine.add(name);
            Collections.sort(spine);
        }
        if (spine.isEmpty()) throw new IOException("No readable chapters were found in this EPUB.");
    }

    /** Labels are optional. A broken navigation file must not prevent reading the spine. */
    Map<String, String> sectionNames() {
        Map<String, String> names = new HashMap<>();
        for (String path : new String[]{navigation, ncx}) {
            if (path == null) continue;
            try {
                Document doc = document(path, PACKAGE_LIMIT, true);
                for (Element el : doc.getAllElements()) {
                    if (path.equals(navigation) && tag(el).equals("nav")
                            && (Arrays.asList(el.attr("epub:type").split("\\s+")).contains("toc")
                            || "doc-toc".equals(el.attr("role")))) {
                        for (Element link : el.getAllElements()) {
                            if (tag(link).equals("a")) {
                                sectionName(names, resolve(path, link.attr("href")), link.text());
                            }
                        }
                    } else if (tag(el).equals("navpoint")) {
                        Element label = null, target = null;
                        for (Element child : el.children()) {
                            if (tag(child).equals("navlabel")) label = child;
                            if (tag(child).equals("content")) target = child;
                        }
                        if (label != null && target != null) {
                            sectionName(names, resolve(path, target.attr("src")), label.text());
                        }
                    }
                }
            } catch (IOException | RuntimeException ignored) {
                // Use chapter headings and titles instead.
            }
        }
        return names;
    }

    private static void sectionName(Map<String, String> names, String name, String label) {
        if (name != null && !label.isEmpty() && !names.containsKey(name)) names.put(name, label);
    }

    private boolean isDocument(String name) {
        String type = types.get(name);
        String key = lower(name);
        return "application/xhtml+xml".equals(type) || "text/html".equals(type)
                || key.endsWith(".html") || key.endsWith(".xhtml") || key.endsWith(".htm");
    }

    boolean isImage(String name) {
        String type = types.get(name);
        return (type != null && type.startsWith("image/"))
                || IMAGE_NAME.matcher(lower(name)).matches();
    }

    boolean isSvg(String name) {
        return "image/svg+xml".equals(types.get(name)) || lower(name).endsWith(".svg");
    }

    Document chapter(String path) throws IOException {
        return document(path, CHAPTER_LIMIT, false);
    }

    private Document document(String path, int limit, boolean xml) throws IOException {
        try (InputStream input = open(path, limit)) {
            return parse(input, xml);
        }
    }

    // KitKat's ICU decoder can throw in jsoup's ByteBuffer-based SimpleStreamReader.
    // Use the platform Reader and sniff only the prologue, including legacy EPUB 2 encodings.
    static Document parse(InputStream input, boolean xml) throws IOException {
        BufferedInputStream stream = new BufferedInputStream(input);
        stream.mark(1024);
        byte[] prefix = new byte[1024];
        int n = 0;
        while (n < prefix.length) {
            int count = stream.read(prefix, n, prefix.length - n);
            if (count < 0) break;
            n += count;
        }
        stream.reset();
        Charset encoding = StandardCharsets.UTF_8;
        int first = prefix[0] & 255, second = prefix[1] & 255;
        if ((first == 254 && second == 255) || (first == 255 && second == 254)) {
            encoding = StandardCharsets.UTF_16;
        } else if (first == 239 && second == 187 && (prefix[2] & 255) == 191) {
            stream.read();
            stream.read();
            stream.read();
        } else if (first == 0 && second == '<') {
            encoding = StandardCharsets.UTF_16BE;
        } else if (first == '<' && second == 0) {
            encoding = StandardCharsets.UTF_16LE;
        } else {
            Matcher declared = CHARSET.matcher(new String(prefix, 0, n, StandardCharsets.ISO_8859_1));
            if (declared.find()) {
                try { encoding = Charset.forName(declared.group(1)); }
                catch (IllegalArgumentException unknown) { /* Default EPUB encoding is UTF-8. */ }
            }
        }
        Parser parser = xml ? Parser.xmlParser() : Parser.htmlParser();
        return parser.parseInput(new InputStreamReader(stream, encoding), "");
    }

    long size(String path) {
        ZipEntry entry = files.get(path);
        return entry == null ? 0 : entry.getSize();
    }

    InputStream open(String path, int limit) throws IOException {
        ZipEntry entry = files.get(path);
        if (entry == null) throw new IOException("Missing EPUB resource.");
        if (entry.getSize() > limit) throw new IOException("An EPUB resource is too large.");
        return new FilterInputStream(zip.getInputStream(entry)) {
            private int left = limit;

            @Override public long skip(long n) throws IOException {
                long skipped = super.skip(Math.min(n, left));
                left -= (int) skipped;
                return skipped;
            }

            @Override public int read(byte[] b, int off, int len) throws IOException {
                int n = super.read(b, off, Math.min(len, left + 1));
                if (n > 0 && (left -= n) < 0) throw new IOException("Oversized EPUB entry.");
                return n;
            }

            @Override public int read() throws IOException {
                int b = super.read();
                if (b != -1 && --left < 0) throw new IOException("Oversized EPUB entry.");
                return b;
            }
        };
    }

    // Decode the reference only, once. ZIP names may themselves contain literal '+' or '%'.
    String resolve(String referringFile, String href) {
        if (href == null) return null;
        String raw = href.trim().replace('\\', '/');
        int end = raw.length();
        for (int i = 0; i < end; i++) {
            char c = raw.charAt(i);
            if (c == '?' || c == '#') end = i;
        }
        raw = raw.substring(0, end);
        if (raw.isEmpty() || raw.startsWith("//") || SCHEME.matcher(raw).find()) {
            return null;
        }
        String base = raw.startsWith("/") ? ""
                : referringFile.substring(0, referringFile.lastIndexOf('/') + 1);
        String path = null;
        try {
            path = find(normalize(base + URLDecoder.decode(raw.replace("+", "%2B"), "UTF-8")));
        } catch (IllegalArgumentException | IOException ignored) {
            // Some generators store a literal '%' in the resource name.
        }
        return path != null ? path : find(normalize(base + raw));
    }

    private String find(String name) {
        if (name == null) return null;
        return files.containsKey(name) ? name : folded.get(lower(name));
    }

    private static String normalize(String path) {
        List<String> parts = new ArrayList<>();
        for (String part : path.replace('\\', '/').split("/")) {
            if (part.isEmpty() || part.equals(".")) continue;
            if (part.equals("..")) {
                if (parts.isEmpty()) return null;
                parts.remove(parts.size() - 1);
            } else {
                parts.add(part);
            }
        }
        StringBuilder out = new StringBuilder();
        for (String part : parts) {
            if (out.length() != 0) out.append('/');
            out.append(part);
        }
        return out.toString();
    }

    static String tag(Element el) {
        String tag = el.normalName();
        return tag.substring(tag.lastIndexOf(':') + 1);
    }

    static String lower(String value) {
        return value.toLowerCase(Locale.ROOT);
    }

    @Override public void close() throws IOException {
        zip.close();
    }
}
