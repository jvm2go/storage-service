package com.teletronics.storage.config;

import com.mongodb.client.gridfs.GridFSBucket;
import com.mongodb.client.gridfs.GridFSBuckets;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.mongodb.MongoDatabaseFactory;

@Configuration
public class GridFsConfig {

    /** Plain driver bucket: gives streaming upload/download without Spring's resource abstraction. */
    @Bean
    public GridFSBucket gridFSBucket(MongoDatabaseFactory factory) {
        return GridFSBuckets.create(factory.getMongoDatabase(), "contents");
    }
}
