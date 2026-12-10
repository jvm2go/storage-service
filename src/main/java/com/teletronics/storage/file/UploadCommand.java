package com.teletronics.storage.file;

import java.util.List;

public record UploadCommand(
        String ownerId,
        String filename,
        Visibility visibility,
        List<String> tags,
        String contentType) {
}
