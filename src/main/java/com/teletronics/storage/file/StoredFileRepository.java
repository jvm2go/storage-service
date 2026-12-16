package com.teletronics.storage.file;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.mongodb.repository.MongoRepository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface StoredFileRepository extends MongoRepository<StoredFile, String> {

    Optional<StoredFile> findByDownloadTokenAndStatus(String downloadToken, FileStatus status);

    Page<StoredFile> findByVisibilityAndStatus(Visibility visibility, FileStatus status, Pageable pageable);

    Page<StoredFile> findByVisibilityAndStatusAndTags(Visibility visibility, FileStatus status, String tag, Pageable pageable);

    Page<StoredFile> findByOwnerIdAndStatus(String ownerId, FileStatus status, Pageable pageable);

    Page<StoredFile> findByOwnerIdAndStatusAndTags(String ownerId, FileStatus status, String tag, Pageable pageable);

    /** Uploads that started before the given moment and never finished. */
    List<StoredFile> findByStatusAndUploadDateBefore(FileStatus status, Instant before);

    /** Conditional delete: removes the document only while it is still in the given status. */
    long deleteByIdAndStatus(String id, FileStatus status);
}
