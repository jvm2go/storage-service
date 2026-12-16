package com.teletronics.storage.content;

import java.io.InputStream;

/**
 * Where the bytes of a file live. File metadata only keeps the content id, so the storage
 * can be replaced (GridFS today, S3-compatible object storage tomorrow) without touching
 * the upload / download logic.
 */
public interface ContentStore {

    /**
     * Reserves an id for content that is about to be stored. The id is saved in the metadata
     * <em>before</em> streaming starts, so content of an upload that crashed half-way can
     * still be found and removed.
     */
    String newContentId();

    /** Streams the content into the store under the given id. Nothing is buffered. */
    void save(String contentId, InputStream content);

    InputStream open(String contentId);

    /** Removes the content. Missing or partially written content is not an error. */
    void delete(String contentId);
}
