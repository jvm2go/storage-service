package com.teletronics.storage.file;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.mongodb.repository.MongoRepository;

import java.util.Optional;

public interface StoredFileRepository extends MongoRepository<StoredFile, String> {

    Optional<StoredFile> findByDownloadTokenAndStatus(String downloadToken, FileStatus status);

    Page<StoredFile> findByVisibilityAndStatus(Visibility visibility, FileStatus status, Pageable pageable);

    Page<StoredFile> findByVisibilityAndStatusAndTags(Visibility visibility, FileStatus status, String tag, Pageable pageable);

    Page<StoredFile> findByOwnerIdAndStatus(String ownerId, FileStatus status, Pageable pageable);

    Page<StoredFile> findByOwnerIdAndStatusAndTags(String ownerId, FileStatus status, String tag, Pageable pageable);
}
