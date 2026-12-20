package com.justepub.reader;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.RectF;
import android.util.Base64;

import com.caverock.androidsvg.SVG;
import com.caverock.androidsvg.SVGExternalFileResolver;
import com.caverock.androidsvg.SVGParseException;

import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import static com.justepub.reader.EpubArchive.lower;
import static com.justepub.reader.EpubArchive.tag;

/** Called only on an image worker. Decode at display resolution, even for an SVG-wrapped scan. */
final class Illustrations {
    private static final int MAX_BYTES = 64 * 1024 * 1024;
    private static final int MAX_SVG = 4 * 1024 * 1024;
    private static final int PIXEL_BUDGET = (int) Math.min(3000000L,
            Runtime.getRuntime().maxMemory() / 48);

    private Illustrations() { }

    static Bitmap decode(EpubArchive archive, EpubParser.Image image, int width, int height)
            throws IOException, SVGParseException {
        return decode(archive, image.materialize(archive), Math.max(1, width), Math.max(1, height),
                0, new LayerBudget());
    }

    private static final class LayerBudget {
        int remaining = 64;
    }

    private static Bitmap decode(EpubArchive archive, EpubParser.Image image, int width, int height,
                                 int depth, LayerBudget layers) throws IOException, SVGParseException {
        if (depth > 4 || --layers.remaining < 0 || !image.available()) return null;
        byte[] data = image.embedded == null ? null : embeddedBytes(image.embedded);
        boolean svg = image.path != null ? archive.isSvg(image.path)
                : image.embedded.startsWith("<") || image.embedded.regionMatches(true, 0,
                        "data:image/svg", 0, 14);
        if (!svg) {
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            try (InputStream stream = open(archive, image, data, MAX_BYTES)) {
                BitmapFactory.decodeStream(stream, null, bounds);
            }
            if (bounds.outWidth > 0 && bounds.outHeight > 0) {
                BitmapFactory.Options options = new BitmapFactory.Options();
                options.inSampleSize = sample(bounds.outWidth, bounds.outHeight, width, height);
                try (InputStream stream = open(archive, image, data, MAX_BYTES)) {
                    return BitmapFactory.decodeStream(stream, null, options);
                }
            }
            // An untyped or extensionless SVG may still be a valid EPUB illustration.
        }
        try (InputStream stream = open(archive, image, data, MAX_SVG)) {
            return vector(archive, stream, image.path != null ? image.path : image.document,
                    width, height, depth, layers);
        }
    }

    private static InputStream open(EpubArchive archive, EpubParser.Image image,
                                    byte[] data, int max) throws IOException {
        if (data == null) return archive.open(image.path, max);
        if (data.length > max) throw new IOException("Illustration is too large.");
        return new ByteArrayInputStream(data);
    }

    private static byte[] embeddedBytes(String source) throws IOException {
        if (source.startsWith("<")) return source.getBytes(StandardCharsets.UTF_8);
        int comma = source.indexOf(',');
        if (comma < 0) throw new IOException("Invalid image data.");
        String data = source.substring(comma + 1);
        if (data.indexOf('%') >= 0) data = URLDecoder.decode(data.replace("+", "%2B"), "UTF-8");
        if (lower(source.substring(0, comma)).contains(";base64")) {
            return Base64.decode(data, Base64.DEFAULT);
        }
        return data.getBytes(StandardCharsets.UTF_8);
    }

    static int sample(int w, int h, int maxWidth, int maxHeight) {
        int sample = 1;
        while (sample < (1 << 29)) {
            long pixels = (long) Math.max(1, w / sample) * Math.max(1, h / sample);
            if (pixels <= PIXEL_BUDGET && w / sample < 2 * maxWidth
                    && h / sample < 2 * maxHeight && Math.max(w, h) / sample <= 4096) break;
            sample *= 2;
        }
        return sample;
    }

    private static Bitmap vector(EpubArchive archive, InputStream input, String base,
                                 int width, int height, int depth, LayerBudget layers)
            throws IOException, SVGParseException {
        Document doc = EpubArchive.parse(input, true);
        doc.outputSettings().prettyPrint(false).syntax(Document.OutputSettings.Syntax.xml);
        Element root = doc.children().first();
        if (root == null || !tag(root).equals("svg")) return null;
        root.attr("xmlns", "http://www.w3.org/2000/svg");
        root.attr("xmlns:xlink", "http://www.w3.org/1999/xlink");
        List<EpubParser.Image> resources = new ArrayList<>();
        boolean hasDrawing = false;
        int count = 0;
        for (Element el : root.getAllElements()) {
            if (++count > 30000) throw new IOException("SVG is too complex.");
            if (el.tagName().startsWith("svg:")) el.tagName(el.tagName().substring(4));
            if (el.hasAttr("href")) el.attr("xlink:href", el.attr("href")).removeAttr("href");
            switch (tag(el)) {
                case "image":
                    if (resources.size() >= 32) throw new IOException("Too many SVG layers.");
                    resources.add(EpubParser.Image.reference(archive, base, el.attr("xlink:href"), ""));
                    // Route even data URIs through our sampled decoder.
                    el.attr("xlink:href", "layer-" + resources.size());
                    break;
                case "rect": case "circle": case "ellipse": case "line": case "polyline":
                case "polygon": case "path": case "use": case "text":
                    hasDrawing = true;
                    break;
            }
        }
        if (!hasDrawing && resources.size() == 1) {
            return decode(archive, resources.get(0), width, height, depth + 1, layers);
        }
        if (!hasDrawing && resources.isEmpty()) return null;

        // AndroidSVG's resolver is process-wide. Scope it to the current document and draw.
        synchronized (SVG.class) {
            SVG.setInternalEntitiesEnabled(false);
            SVG svg = SVG.getFromString(root.outerHtml());
            float ratio = svg.getDocumentAspectRatio();
            if (!(ratio > 0) || Float.isInfinite(ratio)) ratio = 1;
            int w = Math.max(1, Math.min(width, Math.round(height * ratio)));
            int h = Math.max(1, Math.min(height, Math.round(w / ratio)));
            double scale = Math.min(1, Math.sqrt(PIXEL_BUDGET / ((double) w * h)));
            w = Math.max(1, (int) (w * scale));
            h = Math.max(1, (int) (h * scale));
            if (svg.getDocumentViewBox() == null && svg.getDocumentWidth() > 0
                    && svg.getDocumentHeight() > 0) {
                svg.setDocumentViewBox(0, 0, svg.getDocumentWidth(), svg.getDocumentHeight());
            }
            svg.setDocumentWidth("100%");
            svg.setDocumentHeight("100%");
            Bitmap result = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
            SVG.registerExternalFileResolver(new SVGExternalFileResolver() {
                @Override public Bitmap resolveImage(String name) {
                    if (!name.startsWith("layer-")) return null;
                    try {
                        EpubParser.Image layer = resources.get(Integer.parseInt(name.substring(6)) - 1);
                        return decode(archive, layer, width, height, depth + 1, layers);
                    } catch (Exception unavailable) {
                        return null;
                    } finally {
                        // Rendering a nested SVG temporarily replaces this process-wide resolver.
                        SVG.registerExternalFileResolver(this);
                    }
                }
            });
            try {
                svg.renderToCanvas(new Canvas(result), new RectF(0, 0, w, h));
            } finally {
                SVG.deregisterExternalFileResolver();
            }
            return result;
        }
    }
}
