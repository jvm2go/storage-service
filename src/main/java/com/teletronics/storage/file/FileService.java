package com.teletronics.storage.file;

import com.mongodb.client.gridfs.GridFSBucket;
import com.mongodb.client.gridfs.model.GridFSUploadOptions;
import com.teletronics.storage.common.CountingInputStream;
import com.teletronics.storage.common.DuplicateFileException;
import com.teletronics.storage.common.ValidationException;
import com.teletronics.storage.tag.TagService;
import org.bson.types.ObjectId;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;

@Service
public class FileService {

    private static final Logger log = LoggerFactory.getLogger(FileService.class);

    private final StoredFileRepository repository;
    private final GridFSBucket gridFs;
    private final TagService tagService;
    private final DownloadTokenGenerator tokenGenerator;
    private final Clock clock;

    public FileService(StoredFileRepository repository,
                       GridFSBucket gridFs,
                       TagService tagService,
                       DownloadTokenGenerator tokenGenerator,
                       Clock clock) {
        this.repository = repository;
        this.gridFs = gridFs;
        this.tagService = tagService;
        this.tokenGenerator = tokenGenerator;
        this.clock = clock;
    }

    /**
     * Streams the content into GridFS. Steps:
     * <ol>
     *   <li>reserve the metadata (unique filename per owner) - parallel upload with the same name fails here;</li>
     *   <li>stream the body into GridFS, computing SHA-256 and size on the fly;</li>
     *   <li>store the hash (unique content per owner) - parallel upload with the same content fails here.</li>
     * </ol>
     */
    public StoredFile upload(UploadCommand cmd, InputStream content) {
        validateFilename(cmd.filename());
        List<String> tags = tagService.normalizeAll(cmd.tags());

        StoredFile file = new StoredFile();
        file.setOwnerId(cmd.ownerId());
        file.setFilename(cmd.filename().trim());
        file.setVisibility(cmd.visibility() == null ? Visibility.PRIVATE : cmd.visibility());
        file.setTags(tags);
        file.setContentType(cmd.contentType());
        file.setDownloadToken(tokenGenerator.next());
        file.setStatus(FileStatus.UPLOADING);
        file.setUploadDate(Instant.now(clock));

        try {
            file = repository.insert(file);
        } catch (DuplicateKeyException e) {
            throw new DuplicateFileException(DuplicateFileException.Reason.FILENAME);
        }

        ObjectId contentId = null;
        try {
            MessageDigest digest = sha256();
            CountingInputStream counting = new CountingInputStream(content);
            try (DigestInputStream in = new DigestInputStream(counting, digest)) {
                contentId = gridFs.uploadFromStream(
                        file.getId(), in, new GridFSUploadOptions());
            }
            file.setContentId(contentId.toHexString());
            file.setSize(counting.getCount());
            file.setSha256(HexFormat.of().formatHex(digest.digest()));

            try {
                file = repository.save(file);
            } catch (DuplicateKeyException e) {
                throw new DuplicateFileException(DuplicateFileException.Reason.CONTENT);
            }

            tagService.ensureExist(tags);
            file.setStatus(FileStatus.READY);
            return repository.save(file);
        } catch (IOException e) {
            rollback(file, contentId);
            throw new UncheckedIOException("Upload failed", e);
        } catch (RuntimeException e) {
            rollback(file, contentId);
            throw e;
        }
    }

    private void rollback(StoredFile file, ObjectId contentId) {
        try {
            if (contentId != null) {
                gridFs.delete(contentId);
            }
            repository.deleteById(file.getId());
        } catch (RuntimeException e) {
            log.warn("Could not clean up failed upload {}", file.getId(), e);
        }
    }

    private static void validateFilename(String filename) {
        if (filename == null || filename.isBlank()) {
            throw new ValidationException("filename is required");
        }
        if (filename.length() > 255) {
            throw new ValidationException("filename is too long");
        }
    }

    private static MessageDigest sha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
