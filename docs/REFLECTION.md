# Points of consideration

### 1. What did you find most interesting?

Duplicate detection under concurrency. Checking "does this file exist?" and then inserting is a
race, so I moved the rules into unique indexes: `(ownerId, filename)` is claimed before the
upload starts, `(ownerId, sha256)` is claimed when the stream ends. The database decides who
wins, and the parallel tests prove it.

### 2. What did you find most cumbersome?

Big files. Multipart upload in Spring writes the part to a temp directory, which does not fit a
200 MB disk and 2 GB+ files. I switched to a raw `application/octet-stream` body and pass the
request stream through a digest and a counter straight into GridFS. Testing it needed a generated
stream so the 2 GB test does not allocate 2 GB.

### 3. What would you do better with more time?

- A scheduled cleanup for uploads that crashed in `UPLOADING` state
  (done later, see `StaleUploadCleaner`; a progress heartbeat is the next step).
- Validation of `X-User-Id` and rate limiting at the gateway.
- OpenAPI description (springdoc) and contract tests.
- Resumable / chunked upload (see 9).
- Report test coverage (JaCoCo) in CI.

### 4. Bigger loads and more data

- The app is stateless, so it scales horizontally behind a load balancer.
- Move content from GridFS to object storage (S3, MinIO, GCS); upload directly with pre-signed
  URLs so bytes do not go through the service at all.
- Shard metadata by `ownerId`; keep indexes that match the list queries.
- Content-addressed storage: one physical object per hash, metadata documents point to it.
- Cache public listings, use keyset pagination instead of offset for deep pages.

### 5. Monitoring health and usage

Spring Boot Actuator (`/actuator/health` with the Mongo indicator, liveness/readiness for
Kubernetes) and Micrometer metrics exported to Prometheus/Grafana: upload/download count,
bytes, latency, 409 rate, storage size per user. Structured logs with a request id to a central
log store, alerts on error rate and free storage.

### 6. "Copy file" with limited storage

Do not copy bytes. Separate *content* from *file*: the content object has a reference counter
(or is found by hash), and a copy is a new metadata document with its own id, name and new download
token, pointing to the same content. Deleting the source removes only its metadata and decrements
the counter; the content is removed when the counter reaches zero.

### 7. Improving persistence of the file storage

MongoDB replica set (or managed Atlas) with write concern `majority`; backups and point-in-time
restore; for content, object storage with versioning and cross-region replication; periodic
checksum verification against the stored SHA-256.

### 8. File versioning

Keep the file document as the stable identity and add a `versions` collection
(`fileId, version, contentId, sha256, size, createdAt`). Upload of a new version adds a row and
moves the `currentVersion` pointer; download link can address the latest or a specific version;
a retention policy limits the number of kept versions. With shared content (see 6) unchanged
versions cost nothing.

### 9. Resumable upload

Split the upload into a session: `POST /uploads` creates a session and returns its id,
`PUT /uploads/{id}` with `Content-Range` appends chunks, `HEAD /uploads/{id}` returns the
offset already stored, and a final call completes it (hash check, metadata becomes `READY`).
GridFS chunks or S3 multipart upload map naturally to this; the tus protocol is a ready-made spec.
