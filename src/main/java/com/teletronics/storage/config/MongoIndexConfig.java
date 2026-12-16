package com.teletronics.storage.config;

import com.teletronics.storage.file.FileStatus;
import com.teletronics.storage.file.StoredFile;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.event.EventListener;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.index.Index;
import org.springframework.data.mongodb.core.index.IndexOperations;
import org.springframework.data.mongodb.core.index.PartialIndexFilter;
import org.springframework.data.mongodb.core.query.Criteria;

/**
 * Indexes are created explicitly instead of relying on auto-index-creation,
 * because the uniqueness rules are part of the business logic (parallel uploads).
 */
@Configuration
public class MongoIndexConfig {

    private final MongoTemplate mongoTemplate;

    public MongoIndexConfig(MongoTemplate mongoTemplate) {
        this.mongoTemplate = mongoTemplate;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void createIndexes() {
        IndexOperations ops = mongoTemplate.indexOps(StoredFile.class);

        // same filename cannot be uploaded twice by the same user
        ops.ensureIndex(new Index()
                .on("ownerId", Sort.Direction.ASC)
                .on("filename", Sort.Direction.ASC)
                .unique()
                .named("uq_owner_filename"));

        // same content cannot be uploaded twice by the same user;
        // partial because the hash is unknown while the upload is in progress
        ops.ensureIndex(new Index()
                .on("ownerId", Sort.Direction.ASC)
                .on("sha256", Sort.Direction.ASC)
                .unique()
                .partial(PartialIndexFilter.of(Criteria.where("sha256").exists(true)))
                .named("uq_owner_sha256"));

        ops.ensureIndex(new Index()
                .on("downloadToken", Sort.Direction.ASC)
                .unique()
                .named("uq_download_token"));

        ops.ensureIndex(new Index()
                .on("visibility", Sort.Direction.ASC)
                .on("status", Sort.Direction.ASC)
                .on("tags", Sort.Direction.ASC)
                .named("ix_visibility_status_tags"));

        // cleanup of crashed uploads: only documents in UPLOADING state are in this index,
        // so it stays tiny and the periodic query never scans the collection
        ops.ensureIndex(new Index()
                .on("uploadDate", Sort.Direction.ASC)
                .partial(PartialIndexFilter.of(Criteria.where("status").is(FileStatus.UPLOADING.name())))
                .named("ix_uploading_upload_date"));
    }
}
