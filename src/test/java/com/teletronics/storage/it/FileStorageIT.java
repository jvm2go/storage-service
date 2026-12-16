package com.teletronics.storage.it;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.teletronics.storage.file.FileStatus;
import com.teletronics.storage.file.StaleUploadCleaner;
import com.teletronics.storage.file.StoredFile;
import com.teletronics.storage.file.Visibility;
import org.bson.Document;
import org.bson.types.Binary;
import org.bson.types.ObjectId;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.testcontainers.containers.MongoDBContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.io.InputStream;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        // the cleanup job is called explicitly in the test; keep the scheduled run out of the way
        properties = "storage.upload.cleanup-interval=PT24H")
@Testcontainers
class FileStorageIT {

    @Container
    @ServiceConnection
    static MongoDBContainer mongo = new MongoDBContainer("mongo:7.0");

    @LocalServerPort
    int port;

    @Autowired
    MongoTemplate mongoTemplate;

    @Autowired
    StaleUploadCleaner staleUploadCleaner;

    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
    private final ObjectMapper json = new ObjectMapper();
    private String user;

    @BeforeEach
    void newUser() {
        // every test works with its own user, so tests do not see each other's files
        user = "user-" + UUID.randomUUID();
    }

    @Test
    void parallelUploadsWithSameFilenameStoreOnlyOne() throws Exception {
        int threads = 8;
        List<Integer> statuses = runInParallel(threads, i ->
                upload(user, "same-name.bin", "PRIVATE", List.of(), () -> new GeneratedInputStream(64 * 1024, i)).statusCode());

        assertThat(statuses).filteredOn(s -> s == 201).hasSize(1);
        assertThat(statuses).filteredOn(s -> s == 409).hasSize(threads - 1);
        assertThat(listOwn(user).get("totalElements").asLong()).isEqualTo(1);
    }

    @Test
    void parallelUploadsWithSameContentStoreOnlyOne() throws Exception {
        int threads = 8;
        List<Integer> statuses = runInParallel(threads, i ->
                upload(user, "copy-" + i + ".bin", "PRIVATE", List.of(), () -> new GeneratedInputStream(256 * 1024, 42)).statusCode());

        assertThat(statuses).filteredOn(s -> s == 201).hasSize(1);
        assertThat(statuses).filteredOn(s -> s == 409).hasSize(threads - 1);
        assertThat(listOwn(user).get("totalElements").asLong()).isEqualTo(1);
        // rejected uploads must not leave their chunks behind
        assertThat(mongoTemplate.getCollection("contents.files").countDocuments())
                .isEqualTo(mongoTemplate.getCollection("files").countDocuments());
    }

    @Test
    void crashedUploadIsCleanedUpAndFilenameBecomesAvailableAgain() throws Exception {
        // state left behind when the service is killed in the middle of an upload:
        // metadata in UPLOADING state and chunks without a GridFS file document
        ObjectId orphanContent = new ObjectId();
        mongoTemplate.getCollection("contents.chunks").insertOne(new Document("files_id", orphanContent)
                .append("n", 0).append("data", new Binary(new byte[]{1, 2, 3})));
        StoredFile crashed = mongoTemplate.insert(
                uploading("stuck.bin", orphanContent, Instant.now().minus(Duration.ofDays(2))));
        StoredFile inProgress = mongoTemplate.insert(
                uploading("in-progress.bin", new ObjectId(), Instant.now()));

        // the name is still reserved by the crashed upload
        assertThat(upload(user, "stuck.bin", "PRIVATE", List.of(), text("second try")).statusCode()).isEqualTo(409);

        assertThat(staleUploadCleaner.removeStaleUploads()).isEqualTo(1);

        assertThat(mongoTemplate.findById(crashed.getId(), StoredFile.class)).isNull();
        assertThat(mongoTemplate.getCollection("contents.chunks")
                .countDocuments(new Document("files_id", orphanContent))).isZero();
        // an upload that has just started is not touched
        assertThat(mongoTemplate.findById(inProgress.getId(), StoredFile.class)).isNotNull();
        assertThat(upload(user, "stuck.bin", "PRIVATE", List.of(), text("second try")).statusCode()).isEqualTo(201);

        mongoTemplate.remove(inProgress);
    }

    private StoredFile uploading(String filename, ObjectId contentId, Instant startedAt) {
        StoredFile file = new StoredFile();
        file.setOwnerId(user);
        file.setFilename(filename);
        file.setVisibility(Visibility.PRIVATE);
        file.setTags(List.of());
        file.setContentId(contentId.toHexString());
        file.setDownloadToken("token-" + UUID.randomUUID());
        file.setStatus(FileStatus.UPLOADING);
        file.setUploadDate(startedAt);
        return file;
    }

    @Test
    void sameContentIsAllowedForDifferentUsers() throws Exception {
        String other = "user-" + UUID.randomUUID();
        assertThat(upload(user, "a.bin", "PRIVATE", List.of(), () -> new GeneratedInputStream(1024, 7)).statusCode()).isEqualTo(201);
        assertThat(upload(other, "a.bin", "PRIVATE", List.of(), () -> new GeneratedInputStream(1024, 7)).statusCode()).isEqualTo(201);
    }

    @Test
    void uploadOfTwoGigabyteFile() throws Exception {
        long size = 2L * 1024 * 1024 * 1024;

        HttpResponse<String> response = upload(user, "big.bin", "PRIVATE", List.of("big"),
                () -> new GeneratedInputStream(size, 2026));

        assertThat(response.statusCode()).isEqualTo(201);
        JsonNode body = json.readTree(response.body());
        assertThat(body.get("size").asLong()).isEqualTo(size);

        // download the beginning only - enough to prove the link works for the big file
        HttpResponse<InputStream> download = http.send(
                HttpRequest.newBuilder(uri(body.get("downloadUrl").asText())).GET().build(),
                HttpResponse.BodyHandlers.ofInputStream());
        assertThat(download.statusCode()).isEqualTo(200);
        assertThat(download.headers().firstValueAsLong("Content-Length").orElse(-1)).isEqualTo(size);
        try (InputStream in = download.body()) {
            assertThat(in.readNBytes(1024)).hasSize(1024);
        }
    }

    @Test
    void cannotDeleteFileOfAnotherUser() throws Exception {
        JsonNode file = json.readTree(upload(user, "mine.txt", "PUBLIC", List.of(), text("mine")).body());
        String intruder = "user-" + UUID.randomUUID();

        HttpResponse<String> response = http.send(HttpRequest.newBuilder(uri("/api/files/" + file.get("id").asText()))
                .header("X-User-Id", intruder).DELETE().build(), HttpResponse.BodyHandlers.ofString());

        assertThat(response.statusCode()).isEqualTo(403);
        assertThat(listOwn(user).get("totalElements").asLong()).isEqualTo(1);
    }

    @Test
    void listAllPublicFiles() throws Exception {
        String tag = "pub-" + UUID.randomUUID();
        upload(user, "public-1.txt", "PUBLIC", List.of(tag), text("p1"));
        upload(user, "public-2.txt", "PUBLIC", List.of(tag.toUpperCase()), text("p2"));
        upload(user, "private.txt", "PRIVATE", List.of(tag), text("p3"));

        JsonNode page = getJson("/api/files/public?tag=" + tag + "&sort=filename&direction=ASC", null);

        assertThat(page.get("totalElements").asLong()).isEqualTo(2);
        assertThat(page.get("content").get(0).get("filename").asText()).isEqualTo("public-1.txt");
        assertThat(page.get("content").get(1).get("filename").asText()).isEqualTo("public-2.txt");
    }

    @Test
    void ownListIsPagedAndSorted() throws Exception {
        for (int i = 1; i <= 5; i++) {
            upload(user, "f" + i + ".txt", "PRIVATE", List.of(), text("x".repeat(i)));
        }

        JsonNode page = getJson("/api/files?sort=size&direction=DESC&page=0&size=2", user);

        assertThat(page.get("totalElements").asLong()).isEqualTo(5);
        assertThat(page.get("totalPages").asInt()).isEqualTo(3);
        assertThat(page.get("content").get(0).get("filename").asText()).isEqualTo("f5.txt");
    }

    @Test
    void renameDoesNotChangeContentAndPrivateFileIsDownloadableByLink() throws Exception {
        JsonNode file = json.readTree(upload(user, "old.txt", "PRIVATE", List.of(), text("secret")).body());
        assertThat(file.get("contentType").asText()).isEqualTo("text/plain");

        HttpResponse<String> renamed = http.send(HttpRequest.newBuilder(uri("/api/files/" + file.get("id").asText()))
                        .header("X-User-Id", user)
                        .header("Content-Type", "application/json")
                        .method("PATCH", HttpRequest.BodyPublishers.ofString("{\"filename\":\"new.txt\"}"))
                        .build(),
                HttpResponse.BodyHandlers.ofString());
        assertThat(renamed.statusCode()).isEqualTo(200);

        HttpResponse<String> download = http.send(
                HttpRequest.newBuilder(uri(file.get("downloadUrl").asText())).GET().build(),
                HttpResponse.BodyHandlers.ofString());
        assertThat(download.statusCode()).isEqualTo(200);
        assertThat(download.body()).isEqualTo("secret");
        assertThat(download.headers().firstValue("Content-Disposition").orElse("")).contains("new.txt");
    }

    @Test
    void unknownDownloadTokenIsNotFound() throws Exception {
        HttpResponse<String> response = http.send(
                HttpRequest.newBuilder(uri("/api/files/download/not-a-real-token")).GET().build(),
                HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).isEqualTo(404);
    }

    // ---- helpers ----

    private HttpResponse<String> upload(String userId, String filename, String visibility, List<String> tags,
                                        Supplier<InputStream> content) throws Exception {
        StringBuilder query = new StringBuilder("/api/files?filename=")
                .append(URLEncoder.encode(filename, StandardCharsets.UTF_8))
                .append("&visibility=").append(visibility);
        if (!tags.isEmpty()) {
            query.append("&tags=").append(URLEncoder.encode(String.join(",", tags), StandardCharsets.UTF_8));
        }
        HttpRequest request = HttpRequest.newBuilder(uri(query.toString()))
                .header("X-User-Id", userId)
                .header("Content-Type", "application/octet-stream")
                .POST(HttpRequest.BodyPublishers.ofInputStream(content))
                .build();
        return http.send(request, HttpResponse.BodyHandlers.ofString());
    }

    private static Supplier<InputStream> text(String s) {
        return () -> new java.io.ByteArrayInputStream(s.getBytes(StandardCharsets.UTF_8));
    }

    private JsonNode listOwn(String userId) throws Exception {
        return getJson("/api/files", userId);
    }

    private JsonNode getJson(String path, String userId) throws Exception {
        HttpRequest.Builder builder = HttpRequest.newBuilder(uri(path)).GET();
        if (userId != null) {
            builder.header("X-User-Id", userId);
        }
        HttpResponse<String> response = http.send(builder.build(), HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).isEqualTo(200);
        return json.readTree(response.body());
    }

    private URI uri(String path) {
        return URI.create("http://localhost:" + port + path);
    }

    private interface IndexedCall {
        int call(int index) throws Exception;
    }

    /** Starts all calls at the same moment to maximize the race. */
    private static List<Integer> runInParallel(int threads, IndexedCall call) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch start = new CountDownLatch(1);
        try {
            List<Future<Integer>> futures = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                int index = i;
                Callable<Integer> task = () -> {
                    start.await();
                    return call.call(index);
                };
                futures.add(pool.submit(task));
            }
            start.countDown();
            List<Integer> result = new ArrayList<>();
            for (Future<Integer> f : futures) {
                result.add(f.get());
            }
            return result;
        } finally {
            pool.shutdownNow();
        }
    }
}
