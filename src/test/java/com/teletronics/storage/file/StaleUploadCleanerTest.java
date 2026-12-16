package com.teletronics.storage.file;

import com.teletronics.storage.content.ContentStore;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class StaleUploadCleanerTest {

    private static final Instant NOW = Instant.parse("2026-12-01T10:00:00Z");
    private static final Duration STALE_AFTER = Duration.ofHours(24);

    private StoredFileRepository repository;
    private ContentStore contentStore;
    private StaleUploadCleaner cleaner;

    @BeforeEach
    void setUp() {
        repository = mock(StoredFileRepository.class);
        contentStore = mock(ContentStore.class);
        cleaner = new StaleUploadCleaner(repository, contentStore,
                Clock.fixed(NOW, ZoneOffset.UTC), STALE_AFTER);
    }

    @Test
    void removesContentFirstAndThenMetadataOfUploadsOlderThanThreshold() {
        when(repository.findByStatusAndUploadDateBefore(FileStatus.UPLOADING, NOW.minus(STALE_AFTER)))
                .thenReturn(List.of(uploading("file-1", "content-1")));
        when(repository.deleteByIdAndStatus("file-1", FileStatus.UPLOADING)).thenReturn(1L);

        assertThat(cleaner.removeStaleUploads()).isEqualTo(1);

        InOrder order = inOrder(contentStore, repository);
        order.verify(contentStore).delete("content-1");
        order.verify(repository).deleteByIdAndStatus("file-1", FileStatus.UPLOADING);
    }

    @Test
    void uploadAlreadyHandledByAnotherInstanceIsNotCounted() {
        when(repository.findByStatusAndUploadDateBefore(any(), any()))
                .thenReturn(List.of(uploading("file-1", "content-1")));
        when(repository.deleteByIdAndStatus("file-1", FileStatus.UPLOADING)).thenReturn(0L);

        assertThat(cleaner.removeStaleUploads()).isZero();
    }

    @Test
    void failureOnOneUploadDoesNotStopTheOthers() {
        when(repository.findByStatusAndUploadDateBefore(any(), any()))
                .thenReturn(List.of(uploading("file-1", "content-1"), uploading("file-2", "content-2")));
        doThrow(new IllegalStateException("store is down")).when(contentStore).delete("content-1");
        when(repository.deleteByIdAndStatus("file-2", FileStatus.UPLOADING)).thenReturn(1L);

        assertThat(cleaner.removeStaleUploads()).isEqualTo(1);

        // metadata of the failed one stays, so the next run tries again
        verify(repository, never()).deleteByIdAndStatus("file-1", FileStatus.UPLOADING);
    }

    @Test
    void nothingToDoWhenThereAreNoStaleUploads() {
        when(repository.findByStatusAndUploadDateBefore(any(), any())).thenReturn(List.of());

        assertThat(cleaner.removeStaleUploads()).isZero();
        verify(contentStore, never()).delete(anyString());
    }

    private static StoredFile uploading(String id, String contentId) {
        StoredFile file = new StoredFile();
        file.setId(id);
        file.setContentId(contentId);
        file.setStatus(FileStatus.UPLOADING);
        return file;
    }
}
