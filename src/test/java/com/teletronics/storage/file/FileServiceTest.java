package com.teletronics.storage.file;

import com.teletronics.storage.common.DuplicateFileException;
import com.teletronics.storage.common.ForbiddenException;
import com.teletronics.storage.common.NotFoundException;
import com.teletronics.storage.common.ValidationException;
import com.teletronics.storage.content.ContentStore;
import com.teletronics.storage.tag.TagService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.mongodb.core.MongoTemplate;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class FileServiceTest {

    private static final String OWNER = "user-1";
    private static final String CONTENT_ID = "content-1";

    private StoredFileRepository repository;
    private ContentStore contentStore;
    private ContentTypeDetector detector;
    private FileService service;
    private String contentIdAtReservation;

    @BeforeEach
    void setUp() {
        repository = mock(StoredFileRepository.class);
        contentStore = mock(ContentStore.class);
        detector = mock(ContentTypeDetector.class);
        DownloadTokenGenerator tokens = new DownloadTokenGenerator();
        Clock clock = Clock.fixed(Instant.parse("2026-12-01T10:00:00Z"), ZoneOffset.UTC);
        service = new FileService(repository, contentStore, new TagService(mock(MongoTemplate.class)),
                tokens, detector, clock);

        when(repository.insert(any(StoredFile.class))).thenAnswer(inv -> {
            StoredFile f = inv.getArgument(0);
            f.setId("file-1");
            contentIdAtReservation = f.getContentId();
            return f;
        });
        when(repository.save(any(StoredFile.class))).thenAnswer(inv -> inv.getArgument(0));
        when(contentStore.newContentId()).thenReturn(CONTENT_ID);
        // read the whole stream like the real store does, so digest and size are computed
        doAnswer(inv -> {
            inv.<InputStream>getArgument(1).readAllBytes();
            return null;
        }).when(contentStore).save(anyString(), any(InputStream.class));
        when(detector.detect(any(), anyString())).thenReturn("text/plain");
    }

    @Test
    void uploadStoresSizeHashAndMakesFileReady() {
        StoredFile file = service.upload(command("a.txt", List.of("Docs")), content("hello"));

        assertThat(file.getStatus()).isEqualTo(FileStatus.READY);
        assertThat(file.getSize()).isEqualTo(5);
        assertThat(file.getSha256())
                .isEqualTo("2cf24dba5fb0a30e26e83b2ac5b9e29e1b161e5c1fa7425e73043362938b9824");
        assertThat(file.getTags()).containsExactly("docs");
        assertThat(file.getContentType()).isEqualTo("text/plain");
        assertThat(file.getDownloadToken()).hasSizeGreaterThanOrEqualTo(43);
        assertThat(file.getContentId()).isEqualTo(CONTENT_ID);
    }

    @Test
    void contentIdIsStoredInMetadataBeforeStreamingStarts() {
        service.upload(command("a.txt", List.of()), content("hello"));

        // a crashed upload must be traceable to its content, see StaleUploadCleaner
        assertThat(contentIdAtReservation).isEqualTo(CONTENT_ID);
    }

    @Test
    void providedContentTypeIsKept() {
        UploadCommand cmd = new UploadCommand(OWNER, "a.pdf", Visibility.PUBLIC, List.of(), "application/pdf");
        StoredFile file = service.upload(cmd, content("%PDF"));

        assertThat(file.getContentType()).isEqualTo("application/pdf");
        verify(detector, never()).detect(any(), anyString());
    }

    @Test
    void duplicateFilenameIsRejectedBeforeStreaming() {
        when(repository.insert(any(StoredFile.class))).thenThrow(new DuplicateKeyException("dup"));

        assertThatThrownBy(() -> service.upload(command("a.txt", List.of()), content("x")))
                .isInstanceOf(DuplicateFileException.class)
                .extracting("reason").isEqualTo(DuplicateFileException.Reason.FILENAME);
        verify(contentStore, never()).save(anyString(), any(InputStream.class));
    }

    @Test
    void duplicateContentIsRejectedAndStoredContentRemoved() {
        when(repository.save(any(StoredFile.class))).thenThrow(new DuplicateKeyException("dup"));

        assertThatThrownBy(() -> service.upload(command("b.txt", List.of()), content("x")))
                .isInstanceOf(DuplicateFileException.class)
                .extracting("reason").isEqualTo(DuplicateFileException.Reason.CONTENT);
        verify(contentStore).delete(CONTENT_ID);
        verify(repository).deleteById("file-1");
    }

    @Test
    void blankFilenameIsRejected() {
        assertThatThrownBy(() -> service.upload(command(" ", List.of()), content("x")))
                .isInstanceOf(ValidationException.class);
    }

    @Test
    void cannotDeleteFileOfAnotherUser() {
        when(repository.findById("file-1")).thenReturn(Optional.of(readyFile("someone-else")));

        assertThatThrownBy(() -> service.delete(OWNER, "file-1")).isInstanceOf(ForbiddenException.class);
        verify(repository, never()).delete(any(StoredFile.class));
        verify(contentStore, never()).delete(anyString());
    }

    @Test
    void ownerCanDeleteFile() {
        StoredFile file = readyFile(OWNER);
        when(repository.findById("file-1")).thenReturn(Optional.of(file));

        service.delete(OWNER, "file-1");

        verify(repository).delete(file);
        verify(contentStore).delete(file.getContentId());
    }

    @Test
    void deleteOfUnknownFileGivesNotFound() {
        when(repository.findById("nope")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.delete(OWNER, "nope")).isInstanceOf(NotFoundException.class);
    }

    @Test
    void renameChangesOnlyMetadata() {
        when(repository.findById("file-1")).thenReturn(Optional.of(readyFile(OWNER)));

        StoredFile renamed = service.rename(OWNER, "file-1", "new.txt");

        assertThat(renamed.getFilename()).isEqualTo("new.txt");
        verify(contentStore, never()).save(anyString(), any(InputStream.class));
    }

    @Test
    void renameToExistingNameIsConflict() {
        when(repository.findById("file-1")).thenReturn(Optional.of(readyFile(OWNER)));
        when(repository.save(any(StoredFile.class))).thenThrow(new DuplicateKeyException("dup"));

        assertThatThrownBy(() -> service.rename(OWNER, "file-1", "taken.txt"))
                .isInstanceOf(DuplicateFileException.class);
    }

    private static UploadCommand command(String filename, List<String> tags) {
        return new UploadCommand(OWNER, filename, Visibility.PRIVATE, tags, null);
    }

    private static InputStream content(String s) {
        return new ByteArrayInputStream(s.getBytes(StandardCharsets.UTF_8));
    }

    private static StoredFile readyFile(String owner) {
        StoredFile f = new StoredFile();
        f.setId("file-1");
        f.setOwnerId(owner);
        f.setFilename("a.txt");
        f.setStatus(FileStatus.READY);
        f.setContentId(CONTENT_ID);
        return f;
    }
}
