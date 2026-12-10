package com.teletronics.storage.file;

import com.mongodb.client.gridfs.GridFSBucket;
import com.mongodb.client.gridfs.model.GridFSUploadOptions;
import com.teletronics.storage.common.CountingInputStream;
import com.teletronics.storage.common.DuplicateFileException;
import com.teletronics.storage.common.ForbiddenException;
import com.teletronics.storage.common.NotFoundException;
import com.teletronics.storage.common.ValidationException;
import com.teletronics.storage.tag.TagService;
import org.bson.types.ObjectId;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.domain.Page;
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
    private final ContentTypeDetector contentTypeDetector;
    private final Clock clock;

    public FileService(StoredFileRepository repository,
                       GridFSBucket gridFs,
                       TagService tagService,
                       DownloadTokenGenerator tokenGenerator,
                       ContentTypeDetector contentTypeDetector,
                       Clock clock) {
        this.repository = repository;
        this.gridFs = gridFs;
        this.tagService = tagService;
        this.tokenGenerator = tokenGenerator;
        this.contentTypeDetector = contentTypeDetector;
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

            if (file.getContentType() == null) {
                file.setContentType(detectContentType(contentId, file.getFilename()));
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

    /** Type analysis is done after upload, on the stored content (only the first bytes are read). */
    private String detectContentType(ObjectId contentId, String filename) {
        try (InputStream in = gridFs.openDownloadStream(contentId)) {
            return contentTypeDetector.detect(in, filename);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public DownloadableFile openForDownload(String token) {
        StoredFile file = repository.findByDownloadTokenAndStatus(token, FileStatus.READY)
                .orElseThrow(() -> new NotFoundException("File not found"));
        InputStream in = gridFs.openDownloadStream(new ObjectId(file.getContentId()));
        return new DownloadableFile(file, in);
    }

    public Page<StoredFile> listPublic(FileListQuery query) {
        if (query.tag() == null) {
            return repository.findByVisibilityAndStatus(Visibility.PUBLIC, FileStatus.READY, query.toPageable());
        }
        return repository.findByVisibilityAndStatusAndTags(Visibility.PUBLIC, FileStatus.READY,
                TagService.normalize(query.tag()), query.toPageable());
    }

    public Page<StoredFile> listOwn(String ownerId, FileListQuery query) {
        if (query.tag() == null) {
            return repository.findByOwnerIdAndStatus(ownerId, FileStatus.READY, query.toPageable());
        }
        return repository.findByOwnerIdAndStatusAndTags(ownerId, FileStatus.READY,
                TagService.normalize(query.tag()), query.toPageable());
    }

    /** Only metadata changes - the content stays where it is. */
    public StoredFile rename(String ownerId, String fileId, String newFilename) {
        validateFilename(newFilename);
        StoredFile file = findOwned(ownerId, fileId);
        file.setFilename(newFilename.trim());
        try {
            return repository.save(file);
        } catch (DuplicateKeyException e) {
            throw new DuplicateFileException(DuplicateFileException.Reason.FILENAME);
        }
    }

    public void delete(String ownerId, String fileId) {
        StoredFile file = findOwned(ownerId, fileId);
        repository.delete(file);
        gridFs.delete(new ObjectId(file.getContentId()));
    }

    private StoredFile findOwned(String ownerId, String fileId) {
        StoredFile file = repository.findById(fileId)
                .filter(f -> f.getStatus() == FileStatus.READY)
                .orElseThrow(() -> new NotFoundException("File not found"));
        if (!file.getOwnerId().equals(ownerId)) {
            throw new ForbiddenException("File belongs to another user");
        }
        return file;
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
