package com.teletronics.storage.content;

import com.mongodb.MongoGridFSException;
import com.mongodb.client.gridfs.GridFSBucket;
import org.bson.BsonObjectId;
import org.bson.types.ObjectId;
import org.springframework.stereotype.Component;

import java.io.InputStream;

/** Keeps content in MongoDB GridFS: the stream is written in 255 KB chunks. */
@Component
public class GridFsContentStore implements ContentStore {

    private final GridFSBucket bucket;

    public GridFsContentStore(GridFSBucket bucket) {
        this.bucket = bucket;
    }

    @Override
    public String newContentId() {
        return new ObjectId().toHexString();
    }

    @Override
    public void save(String contentId, InputStream content) {
        bucket.uploadFromStream(new BsonObjectId(new ObjectId(contentId)), contentId, content);
    }

    @Override
    public InputStream open(String contentId) {
        return bucket.openDownloadStream(new ObjectId(contentId));
    }

    @Override
    public void delete(String contentId) {
        try {
            bucket.delete(new ObjectId(contentId));
        } catch (MongoGridFSException e) {
            // No complete file under this id. The driver removes the chunks before it reports
            // the missing file document, so chunks of an interrupted upload are gone as well.
        }
    }
}
