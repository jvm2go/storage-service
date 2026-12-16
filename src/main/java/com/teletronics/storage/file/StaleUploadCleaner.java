package com.teletronics.storage.file;

import com.teletronics.storage.content.ContentStore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;

/**
 * Removes uploads that never finished. If the service dies in the middle of an upload, no
 * rollback code runs: the metadata stays in {@code UPLOADING} state, keeps the filename
 * reserved (unique index) and the chunks written so far stay in the content store.
 * <p>
 * Limitation: "stale" is decided by the start time of the upload, so
 * {@code storage.upload.stale-after} must be longer than the longest expected upload.
 * A progress heartbeat on the metadata would remove this limitation.
 */
@Component
public class StaleUploadCleaner {

    private static final Logger log = LoggerFactory.getLogger(StaleUploadCleaner.class);

    private final StoredFileRepository repository;
    private final ContentStore contentStore;
    private final Clock clock;
    private final Duration staleAfter;

    public StaleUploadCleaner(StoredFileRepository repository,
                              ContentStore contentStore,
                              Clock clock,
                              @Value("${storage.upload.stale-after:PT24H}") Duration staleAfter) {
        this.repository = repository;
        this.contentStore = contentStore;
        this.clock = clock;
        this.staleAfter = staleAfter;
    }

    @Scheduled(fixedDelayString = "${storage.upload.cleanup-interval:PT15M}")
    public void run() {
        int removed = removeStaleUploads();
        if (removed > 0) {
            log.info("Removed {} stale upload(s)", removed);
        }
    }

    /** @return number of removed uploads */
    public int removeStaleUploads() {
        Instant threshold = Instant.now(clock).minus(staleAfter);
        List<StoredFile> stale = repository.findByStatusAndUploadDateBefore(FileStatus.UPLOADING, threshold);
        int removed = 0;
        for (StoredFile file : stale) {
            try {
                // Content first: if we crash here the metadata is still there and the next run
                // repeats the step. The other order could leave content nobody points to.
                if (file.getContentId() != null) {
                    contentStore.delete(file.getContentId());
                }
                // Conditional delete, so several instances can run the job at the same time
                // and a file that became READY in the meantime is never removed.
                removed += (int) repository.deleteByIdAndStatus(file.getId(), FileStatus.UPLOADING);
            } catch (RuntimeException e) {
                log.warn("Could not remove stale upload {}", file.getId(), e);
            }
        }
        return removed;
    }
}
