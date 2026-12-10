package com.teletronics.storage.file;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.data.domain.Sort;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.List;

@RestController
@RequestMapping("/api/files")
public class FileController {

    public static final String USER_HEADER = "X-User-Id";

    private final FileService fileService;

    public FileController(FileService fileService) {
        this.fileService = fileService;
    }

    /**
     * The body is the raw file content. Multipart is not used on purpose:
     * it would buffer big files on the local disk.
     */
    @PostMapping
    public ResponseEntity<FileResponse> upload(@RequestHeader(USER_HEADER) String userId,
                                               @RequestParam String filename,
                                               @RequestParam(defaultValue = "PRIVATE") Visibility visibility,
                                               @RequestParam(required = false) List<String> tags,
                                               HttpServletRequest request) throws IOException {
        String contentType = request.getContentType();
        if (contentType != null && contentType.startsWith("application/octet-stream")) {
            contentType = null; // generic type - let the service detect the real one
        }
        UploadCommand cmd = new UploadCommand(userId, filename, visibility, tags, contentType);
        StoredFile file = fileService.upload(cmd, request.getInputStream());
        FileResponse body = FileResponse.from(file);
        return ResponseEntity.status(HttpStatus.CREATED)
                .location(URI.create(body.downloadUrl()))
                .body(body);
    }

    /** Works for PUBLIC and PRIVATE files - the token itself is the secret. */
    @GetMapping("/download/{token}")
    public ResponseEntity<StreamingResponseBody> download(@PathVariable String token) {
        DownloadableFile file = fileService.openForDownload(token);
        StoredFile meta = file.metadata();
        StreamingResponseBody body = out -> {
            try (InputStream in = file.content()) {
                in.transferTo(out);
            }
        };
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(meta.getContentType()))
                .contentLength(meta.getSize())
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                        .filename(meta.getFilename(), StandardCharsets.UTF_8)
                        .build()
                        .toString())
                .body(body);
    }

    @GetMapping("/public")
    public PageResponse<FileResponse> listPublic(@RequestParam(required = false) String tag,
                                                 @RequestParam(defaultValue = "uploadDate") String sort,
                                                 @RequestParam(defaultValue = "DESC") Sort.Direction direction,
                                                 @RequestParam(defaultValue = "0") int page,
                                                 @RequestParam(defaultValue = "20") int size) {
        FileListQuery query = new FileListQuery(tag, FileSortField.parse(sort), direction, page, size);
        return PageResponse.from(fileService.listPublic(query).map(FileResponse::from));
    }

    @GetMapping
    public PageResponse<FileResponse> listOwn(@RequestHeader(USER_HEADER) String userId,
                                              @RequestParam(required = false) String tag,
                                              @RequestParam(defaultValue = "uploadDate") String sort,
                                              @RequestParam(defaultValue = "DESC") Sort.Direction direction,
                                              @RequestParam(defaultValue = "0") int page,
                                              @RequestParam(defaultValue = "20") int size) {
        FileListQuery query = new FileListQuery(tag, FileSortField.parse(sort), direction, page, size);
        return PageResponse.from(fileService.listOwn(userId, query).map(FileResponse::from));
    }

    @PatchMapping("/{id}")
    public FileResponse rename(@RequestHeader(USER_HEADER) String userId,
                               @PathVariable String id,
                               @RequestBody RenameRequest request) {
        return FileResponse.from(fileService.rename(userId, id, request.filename()));
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(@RequestHeader(USER_HEADER) String userId, @PathVariable String id) {
        fileService.delete(userId, id);
        return ResponseEntity.noContent().build();
    }
}
