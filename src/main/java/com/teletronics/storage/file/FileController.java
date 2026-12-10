package com.teletronics.storage.file;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.net.URI;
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
}
