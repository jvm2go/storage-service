# storage-service

[![CI](https://github.com/jvm2go/storage-service/actions/workflows/ci.yml/badge.svg)](https://github.com/jvm2go/storage-service/actions/workflows/ci.yml)
![Java 21](https://img.shields.io/badge/Java-21-blue)
![Spring Boot 3.3](https://img.shields.io/badge/Spring%20Boot-3.3-6db33f)
![MongoDB GridFS](https://img.shields.io/badge/MongoDB-GridFS-47a248)

REST service for storing and sharing files: upload with visibility and tags, rename, delete,
list public / own files with tag filter, sorting and paging, download by a unique link.

Design notes and decisions: [docs/SPECIFICATION.md](docs/SPECIFICATION.md).
Answers to the "points of consideration": [docs/REFLECTION.md](docs/REFLECTION.md).

## Stack

Java 21, Spring Boot 3.3, MongoDB 7 (metadata + GridFS for content), Apache Tika (type detection),
Maven, JUnit 5, Testcontainers, Docker, GitHub Actions.

## Quick start

The only thing you need is **Docker** with Compose v2 (Docker Desktop on Windows / macOS,
Docker Engine on Linux). JDK and Maven are not needed: the image is built inside Docker.

```bash
git clone https://github.com/jvm2go/storage-service.git
cd storage-service
docker compose up --build -d --wait
```

The first build downloads Maven dependencies and takes a few minutes. `--wait` returns when
MongoDB and the service report healthy. The service listens on `http://localhost:8080`
(port taken? `STORAGE_PORT=9090 docker compose up --build -d --wait`).

Try it (Linux / macOS / Git Bash):

```bash
# upload a file as user "alice"
curl -X POST "http://localhost:8080/api/files?filename=readme.md&visibility=PUBLIC&tags=docs" \
     -H "X-User-Id: alice" -H "Content-Type: application/octet-stream" --data-binary @README.md
# list public files with tag "docs"
curl "http://localhost:8080/api/files/public?tag=docs"
# download: use "downloadUrl" from the upload response
curl -OJ "http://localhost:8080/api/files/download/<token>"
```

Windows PowerShell: the same commands with `curl.exe` instead of `curl`, `@README.md` in quotes
(`--data-binary "@README.md"`) and the line breaks removed.

Stop: `docker compose down` (add `-v` to delete the stored files as well).

The `storage` container runs with `mem_limit: 1g`, a read-only root file system and a 200 MB
`/tmp` tmpfs, as required.

## Build and test

Needs JDK 21. Maven is not needed — the project has the Maven Wrapper.
Integration tests start MongoDB with Testcontainers, so Docker must be running.

```bash
./mvnw verify        # unit + integration tests   (Windows: mvnw.cmd verify)
./mvnw test          # unit tests only
```

Run the service from the IDE / Maven against a local MongoDB:

```bash
docker run -d -p 27017:27017 mongo:7.0
./mvnw spring-boot:run
```

The integration tests (`FileStorageIT`) cover the checklist from the task:
parallel upload with the same filename, parallel upload with the same content,
upload of a 2 GB file, deleting a file of another user, listing public files.
The 2 GB body is generated on the fly and never held in memory.

## Configuration

| Property / environment variable | Default | Meaning |
|---|---|---|
| `MONGODB_URI` | `mongodb://localhost:27017/storage` | MongoDB connection string |
| `storage.upload.stale-after` / `STORAGE_UPLOAD_STALE_AFTER` | `PT24H` | an upload still unfinished after this time is treated as crashed: its chunks and metadata are removed and the filename is free again. Must be longer than the longest expected upload |
| `storage.upload.cleanup-interval` / `STORAGE_UPLOAD_CLEANUP_INTERVAL` | `PT15M` | how often the cleanup job runs |

## CI/CD

GitHub Actions ([`.github/workflows/ci.yml`](.github/workflows/ci.yml)) on every push and pull request:

1. **Build & test** – `./mvnw verify` on JDK 21: unit tests and Testcontainers integration tests
   (MongoDB 7, including the 2 GB upload); test reports are kept as run artifacts.
2. **Docker image** – multi-stage build with layer cache, smoke test with exactly the quick-start
   command (`docker compose up --wait`) under the same limits (1 GB RAM, read-only FS, 200 MB tmpfs):
   upload, download by link, list public files by tag.
3. **Publish** – on `main` the image is pushed to GHCR:
   `ghcr.io/jvm2go/storage-service:latest` and `:sha-<commit>`.

## API

There is no user management. Every call that acts on behalf of a user takes the
`X-User-Id` header.

### Upload

```
POST /api/files?filename={name}&visibility={PUBLIC|PRIVATE}&tags={t1,t2}
X-User-Id: {user}
Content-Type: {optional, application/octet-stream = detect}
<raw file bytes>
```

- The body is the raw file, not multipart, so files of any size are streamed straight to storage.
- `visibility` defaults to `PRIVATE`; up to 5 tags; tags are case-insensitive and created on first use.
- If `Content-Type` is missing or `application/octet-stream`, the type is detected after upload.
- Form bodies (`application/x-www-form-urlencoded`, `multipart/form-data`) are rejected with `415`:
  the servlet container would parse them and the stored bytes would not be the file.
  Note that `curl --data-binary` sends a form content type unless `-H "Content-Type: ..."` is given.

`201 Created`, `Location` = download link:

```json
{
  "id": "6758a0c2e4b0a1b2c3d4e5f6",
  "filename": "report.pdf",
  "visibility": "PUBLIC",
  "tags": ["work", "2026"],
  "contentType": "application/pdf",
  "size": 182734,
  "uploadDate": "2026-12-11T10:15:30Z",
  "downloadUrl": "/api/files/download/3Jx...Q"
}
```

`409 Conflict` when the user already has a file with the same name or the same content
(`"reason": "FILENAME" | "CONTENT"`).

```bash
curl -X POST "http://localhost:8080/api/files?filename=report.pdf&visibility=PUBLIC&tags=work,2026" \
     -H "X-User-Id: alice" -H "Content-Type: application/octet-stream" --data-binary @report.pdf
```

### Rename

```
PATCH /api/files/{id}
X-User-Id: {user}
{"filename": "new-name.pdf"}
```

Only the owner can rename (`403` otherwise). The content is not re-uploaded.

### Delete

```
DELETE /api/files/{id}
X-User-Id: {user}
```

`204` on success, `403` if the file belongs to someone else, `404` if it does not exist.

### List

```
GET /api/files/public            # all public files
GET /api/files                   # files of X-User-Id (public and private)
```

| Parameter   | Default      | Values |
|-------------|--------------|--------|
| `tag`       | –            | exact tag, case-insensitive |
| `sort`      | `uploadDate` | `filename`, `uploadDate`, `tag`, `contentType`, `size` |
| `direction` | `DESC`       | `ASC`, `DESC` |
| `page`      | `0`          | 0-based |
| `size`      | `20`         | 1..100 |

```json
{ "content": [ ... ], "page": 0, "size": 20, "totalElements": 42, "totalPages": 3 }
```

### Download

```
GET /api/files/download/{token}
```

Works for public and private files; the 256-bit random token is the only way to reach the
content. The link is relative to the service.

### Errors

Errors are returned as RFC 7807 `application/problem+json`:
`400` validation, `403` not the owner, `404` not found, `409` duplicate, `415` form body on upload.

## Project layout

```
config/   Mongo indexes, GridFS bucket, scheduling, web config
content/  ContentStore port and its GridFS implementation (the place to plug in S3 / MinIO)
file/     REST controller, service, model, DTOs, cleanup of crashed uploads
tag/      tag normalization and dictionary
common/   exceptions, error handler, utilities
```
