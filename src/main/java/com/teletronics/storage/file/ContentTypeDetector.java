package com.teletronics.storage.file;

import org.apache.tika.Tika;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;

/**
 * Detects the media type from magic bytes and the file name.
 * Tika only reads the beginning of the stream, so it is cheap even for huge files.
 */
@Component
public class ContentTypeDetector {

    private static final String FALLBACK = "application/octet-stream";

    private final Tika tika = new Tika();

    public String detect(InputStream content, String filename) {
        try {
            String type = tika.detect(content, filename);
            return type == null ? FALLBACK : type;
        } catch (IOException e) {
            return FALLBACK;
        }
    }
}
