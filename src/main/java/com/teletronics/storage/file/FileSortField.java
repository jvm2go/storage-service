package com.teletronics.storage.file;

import com.teletronics.storage.common.ValidationException;

import java.util.Arrays;
import java.util.Locale;

/** Fields a file list can be sorted by (API name -> document field). */
public enum FileSortField {
    FILENAME("filename"),
    UPLOAD_DATE("uploadDate"),
    TAG("tags"),
    CONTENT_TYPE("contentType"),
    SIZE("size");

    private final String property;

    FileSortField(String property) {
        this.property = property;
    }

    public String property() {
        return property;
    }

    /** Accepts "uploadDate", "upload_date", "UPLOAD_DATE" ... */
    public static FileSortField parse(String value) {
        String normalized = value.replace("_", "").toLowerCase(Locale.ROOT);
        return Arrays.stream(values())
                .filter(f -> f.name().replace("_", "").toLowerCase(Locale.ROOT).equals(normalized))
                .findFirst()
                .orElseThrow(() -> new ValidationException("Unsupported sort field: " + value));
    }
}
