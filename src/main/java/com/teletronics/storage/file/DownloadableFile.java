package com.teletronics.storage.file;

import java.io.InputStream;

public record DownloadableFile(StoredFile metadata, InputStream content) {
}
