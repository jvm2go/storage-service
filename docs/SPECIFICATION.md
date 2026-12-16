# STORAGE service — specification

Working notes written before implementation. They capture how I read the
requirements, the decisions taken and the open points.

## 1. Scope

A REST-only service (no UI, no user management) for storing and sharing files.
The caller identifies itself with the `X-User-Id` header; the service trusts it.

## 2. Domain

| Field          | Notes                                                             |
|----------------|-------------------------------------------------------------------|
| `id`           | internal id (Mongo ObjectId)                                      |
| `ownerId`      | value of `X-User-Id` at upload time                               |
| `filename`     | unique per owner                                                  |
| `visibility`   | `PUBLIC` / `PRIVATE`                                              |
| `tags`         | 0..5, stored lower-cased (`TAG` == `tAg`)                         |
| `contentType`  | taken from the request, otherwise detected after upload           |
| `size`         | bytes, known after the upload stream is consumed                  |
| `sha256`       | content hash, unique per owner                                    |
| `downloadToken`| 256-bit random, URL-safe; the only way to download                |
| `status`       | `UPLOADING` → `READY`                                             |
| `uploadDate`   | server time                                                       |

Tags also live in their own `tags` collection; a tag is created the first time
it is used (no endpoint to list them — not required).

## 3. Requirements → decisions

| Requirement | Decision |
|---|---|
| File size from KB to hundreds of GB | No multipart. The body is streamed (`application/octet-stream`) straight into GridFS; nothing is buffered in memory or written to local disk. This also fits the 1 GB RAM / 200 MB disk container limits. |
| No duplicates by filename (per user) | Metadata document is inserted **before** streaming with status `UPLOADING`. Unique index `(ownerId, filename)` makes a parallel upload with the same name fail fast with `409`. |
| No duplicates by content (per user) | SHA-256 is calculated while streaming. After the stream ends the hash is written to the metadata; unique partial index `(ownerId, sha256)` rejects the second one (`409`) and its chunks are removed. Content can only be compared after the bytes arrive, so a duplicate is detected at the end of the upload. |
| No global uniqueness | Both indexes are scoped by `ownerId`. |
| Detect type if not provided | Apache Tika on the stored content (first bytes + filename) after upload. |
| Unique, non-guessable download link | `downloadToken` from `SecureRandom` (32 bytes, base64url). Link is relative: `/api/files/download/{token}`. Works for PUBLIC and PRIVATE files. |
| Rename without re-upload | Only the metadata document changes. |
| Delete only own files | Owner check in the service, `403` otherwise. |
| Lists | `GET /api/files/public` and `GET /api/files` (own files). Filter by one tag, sort by `filename`, `uploadDate`, `tag`, `contentType`, `size`, pagination with `page`/`size`. |
| Unknown tag in filter | Returns an empty page (no "guessing" — tag must match exactly after lower-casing). |

## 4. API (draft)

| Method | Path | Description |
|---|---|---|
| `POST` | `/api/files?filename=&visibility=&tags=a,b` | upload, body = raw bytes, optional `Content-Type` |
| `PATCH` | `/api/files/{id}` | rename, body `{"filename": "..."}` |
| `DELETE` | `/api/files/{id}` | delete own file |
| `GET` | `/api/files` | own files |
| `GET` | `/api/files/public` | all public files |
| `GET` | `/api/files/download/{token}` | download |

Errors: `400` validation, `403` not owner, `404` not found, `409` duplicate.

## 5. Non-functional

- Spring Boot 3, Java 21, Maven, MongoDB (GridFS for content).
- Docker image; `docker-compose.yml` sets `mem_limit: 1g`, read-only root FS and a 200 MB tmpfs for the app.
- GitHub Actions: build, test, build Docker image.
- Tests: controller (MockMvc), service (unit), integration with Testcontainers (parallel uploads, 2 GB upload, delete foreign file, list public).

## 6. Open points / risks

- A crashed upload leaves an `UPLOADING` document that keeps the filename reserved. Solved after the first version: the content id is stored before streaming and `StaleUploadCleaner` removes uploads older than `storage.upload.stale-after`. Still open: a progress heartbeat, so the threshold does not depend on the longest upload.
- Hashing a hundreds-of-GB file takes as long as the upload itself; acceptable since we read the stream anyway.
- `X-User-Id` is trusted blindly — an API gateway would normally provide it.
