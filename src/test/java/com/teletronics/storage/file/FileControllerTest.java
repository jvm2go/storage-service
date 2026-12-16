package com.teletronics.storage.file;

import com.teletronics.storage.common.ApiExceptionHandler;
import com.teletronics.storage.common.DuplicateFileException;
import com.teletronics.storage.common.ForbiddenException;
import com.teletronics.storage.common.NotFoundException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class FileControllerTest {

    private FileService fileService;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        fileService = mock(FileService.class);
        mvc = MockMvcBuilders.standaloneSetup(new FileController(fileService))
                .setControllerAdvice(new ApiExceptionHandler())
                .build();
    }

    @Test
    void uploadReturnsCreatedWithRelativeDownloadLink() throws Exception {
        when(fileService.upload(any(), any())).thenReturn(file("f1", "a.txt"));

        mvc.perform(post("/api/files")
                        .header("X-User-Id", "u1")
                        .param("filename", "a.txt")
                        .param("visibility", "PUBLIC")
                        .param("tags", "one", "TWO")
                        .contentType(MediaType.APPLICATION_OCTET_STREAM)
                        .content("hello".getBytes()))
                .andExpect(status().isCreated())
                .andExpect(header().string("Location", "/api/files/download/token-f1"))
                .andExpect(jsonPath("$.id").value("f1"))
                .andExpect(jsonPath("$.downloadUrl").value("/api/files/download/token-f1"));

        ArgumentCaptor<UploadCommand> cmd = ArgumentCaptor.forClass(UploadCommand.class);
        verify(fileService).upload(cmd.capture(), any(InputStream.class));
        assertThat(cmd.getValue().ownerId()).isEqualTo("u1");
        assertThat(cmd.getValue().visibility()).isEqualTo(Visibility.PUBLIC);
        assertThat(cmd.getValue().tags()).containsExactly("one", "TWO");
        assertThat(cmd.getValue().contentType()).isNull(); // octet-stream means "detect it"
    }

    @Test
    void uploadKeepsExplicitContentType() throws Exception {
        when(fileService.upload(any(), any())).thenReturn(file("f1", "a.json"));

        mvc.perform(post("/api/files")
                        .header("X-User-Id", "u1")
                        .param("filename", "a.json")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isCreated());

        ArgumentCaptor<UploadCommand> cmd = ArgumentCaptor.forClass(UploadCommand.class);
        verify(fileService).upload(cmd.capture(), any(InputStream.class));
        assertThat(cmd.getValue().contentType()).isEqualTo("application/json");
    }

    @Test
    void uploadWithFormContentTypeIsRejected() throws Exception {
        // curl --data-binary without -H "Content-Type" sends a form body
        mvc.perform(post("/api/files")
                        .header("X-User-Id", "u1")
                        .param("filename", "a.txt")
                        .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .content("x"))
                .andExpect(status().isUnsupportedMediaType());
        verify(fileService, never()).upload(any(), any());
    }

    @Test
    void malformedRenameBodyIsBadRequest() throws Exception {
        mvc.perform(patch("/api/files/f1")
                        .header("X-User-Id", "u1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{not json"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void uploadWithoutUserIsBadRequest() throws Exception {
        mvc.perform(post("/api/files").param("filename", "a.txt").content("x"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void duplicateUploadIsConflict() throws Exception {
        when(fileService.upload(any(), any()))
                .thenThrow(new DuplicateFileException(DuplicateFileException.Reason.CONTENT));

        mvc.perform(post("/api/files").header("X-User-Id", "u1").param("filename", "a.txt").content("x"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.reason").value("CONTENT"));
    }

    @Test
    void listPublicPassesFilterSortAndPaging() throws Exception {
        Page<StoredFile> page = new PageImpl<>(List.of(file("f1", "a.txt")), PageRequest.of(1, 5), 6);
        when(fileService.listPublic(any())).thenReturn(page);

        mvc.perform(get("/api/files/public")
                        .param("tag", "Docs")
                        .param("sort", "size")
                        .param("direction", "ASC")
                        .param("page", "1")
                        .param("size", "5"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[0].filename").value("a.txt"))
                .andExpect(jsonPath("$.totalElements").value(6))
                .andExpect(jsonPath("$.page").value(1));

        ArgumentCaptor<FileListQuery> query = ArgumentCaptor.forClass(FileListQuery.class);
        verify(fileService).listPublic(query.capture());
        assertThat(query.getValue().tag()).isEqualTo("Docs");
        assertThat(query.getValue().sortField()).isEqualTo(FileSortField.SIZE);
        assertThat(query.getValue().size()).isEqualTo(5);
    }

    @Test
    void unknownSortFieldIsBadRequest() throws Exception {
        mvc.perform(get("/api/files/public").param("sort", "ownerId"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void listOwnUsesUserHeader() throws Exception {
        when(fileService.listOwn(eq("u1"), any())).thenReturn(Page.empty());

        mvc.perform(get("/api/files").header("X-User-Id", "u1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content").isEmpty());
    }

    @Test
    void renameReturnsUpdatedFile() throws Exception {
        when(fileService.rename("u1", "f1", "b.txt")).thenReturn(file("f1", "b.txt"));

        mvc.perform(patch("/api/files/f1")
                        .header("X-User-Id", "u1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"filename\":\"b.txt\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.filename").value("b.txt"));
    }

    @Test
    void concurrentModificationIsConflict() throws Exception {
        when(fileService.rename(any(), any(), any())).thenThrow(new OptimisticLockingFailureException("stale"));

        mvc.perform(patch("/api/files/f1")
                        .header("X-User-Id", "u1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"filename\":\"b.txt\"}"))
                .andExpect(status().isConflict());
    }

    @Test
    void deleteOwnFileIsNoContent() throws Exception {
        mvc.perform(delete("/api/files/f1").header("X-User-Id", "u1"))
                .andExpect(status().isNoContent());
    }

    @Test
    void deleteForeignFileIsForbidden() throws Exception {
        doThrow(new ForbiddenException("not yours")).when(fileService).delete("u2", "f1");

        mvc.perform(delete("/api/files/f1").header("X-User-Id", "u2"))
                .andExpect(status().isForbidden());
    }

    @Test
    void downloadStreamsContent() throws Exception {
        StoredFile f = file("f1", "a.txt");
        f.setSize(5);
        when(fileService.openForDownload("token-f1"))
                .thenReturn(new DownloadableFile(f, new ByteArrayInputStream("hello".getBytes())));

        MvcResult result = mvc.perform(get("/api/files/download/token-f1"))
                .andExpect(request().asyncStarted())
                .andReturn();

        mvc.perform(asyncDispatch(result))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Disposition", org.hamcrest.Matchers.containsString("a.txt")))
                .andExpect(content().contentType("text/plain"))
                .andExpect(content().string("hello"));
    }

    @Test
    void downloadWithUnknownTokenIsNotFound() throws Exception {
        when(fileService.openForDownload("bad")).thenThrow(new NotFoundException("File not found"));

        mvc.perform(get("/api/files/download/bad")).andExpect(status().isNotFound());
    }

    private static StoredFile file(String id, String name) {
        StoredFile f = new StoredFile();
        f.setId(id);
        f.setFilename(name);
        f.setOwnerId("u1");
        f.setVisibility(Visibility.PUBLIC);
        f.setTags(List.of("one", "two"));
        f.setContentType("text/plain");
        f.setDownloadToken("token-" + id);
        f.setStatus(FileStatus.READY);
        f.setUploadDate(Instant.parse("2026-12-01T10:00:00Z"));
        return f;
    }
}
