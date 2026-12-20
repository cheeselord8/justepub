package com.justepub.reader;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

final class Books {
    static final File SAMPLE = new File("../samples/Night-Watch.epub");

    /** Alternate entry name and content. No access to the network or device storage is needed. */
    static File zip(File file, Object... pairs) throws IOException {
        try (ZipOutputStream zip = new ZipOutputStream(new FileOutputStream(file))) {
            for (int i = 0; i < pairs.length; i += 2) {
                zip.putNextEntry(new ZipEntry((String) pairs[i]));
                Object data = pairs[i + 1];
                zip.write(data instanceof byte[] ? (byte[]) data : data.toString().getBytes(StandardCharsets.UTF_8));
                zip.closeEntry();
            }
        }
        return file;
    }

    static String opf(String items, String order) {
        return "<package xmlns='http://www.idpf.org/2007/opf' version='2.0'>"
                + "<metadata xmlns:dc='http://purl.org/dc/elements/1.1/'>"
                + "<dc:title>The Test &amp; The Book</dc:title><dc:creator>Author</dc:creator>"
                + "<meta name='cover' content='painting'/></metadata><manifest>"
                + items + "</manifest><spine>" + order + "</spine></package>";
    }

    static String item(String id, String path) {
        return "<item id='" + id + "' href='" + path + "' media-type='application/xhtml+xml'/>";
    }

    static String ref(String id) { return "<itemref idref='" + id + "'/>"; }
}
