package com.teletronics.storage.file;

public enum FileStatus {
    /** Metadata reserved, content is being streamed. */
    UPLOADING,
    /** Content stored and verified, file is visible in lists. */
    READY
}
