package com.teletronics.storage.file;

import java.time.Instant;
import java.util.List;

public record FileResponse(
        String id,
        String filename,
        Visibility visibility,
        List<String> tags,
        String contentType,
        long size,
        Instant uploadDate,
        String downloadUrl) {

    public static FileResponse from(StoredFile f) {
        return new FileResponse(
                f.getId(),
                f.getFilename(),
                f.getVisibility(),
                f.getTags(),
                f.getContentType(),
                f.getSize(),
                f.getUploadDate(),
                "/api/files/download/" + f.getDownloadToken());
    }
}
