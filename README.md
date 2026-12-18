# Mini S3 — Java Object Storage Service

A lightweight, S3-inspired object storage service implemented in pure Java (JDK 11+) with zero external dependencies, featuring a REST API server, persistent disk storage and metadata store, salted PBKDF2 authentication, bucket/object ACLs, and a Swing desktop client.

![Mini S3 Swing Desktop Client](screenshots/gui-login.png)

## Overview

`mini-s3` models the core concepts of an object storage service (buckets, keys, UUID object IDs, metadata, MD5 `ETag`s, and `private` / `public-read` access control) on top of the standard JDK `com.sun.net.httpserver.HttpServer`.

It includes:
- A standalone HTTP REST server (`Main` / `RestServer`)
- A Java Swing desktop client (`Gui` + `S3Client`) that automatically starts an embedded server on port `8080` if none is running
- An automated end-to-end verification suite (`Demo`) executing 38 checks against a live server instance

## Key Features

- **Bucket Management:** Create, list (owner-scoped), and delete empty buckets (`409 Conflict` if a bucket still contains objects), with S3-style bucket name validation (`3–63` lowercase alphanumeric characters and internal `-`).
- **Object Operations:** Upload via `PUT` (explicit key, overwrites existing content) or `POST` (server-generated UUID key), download by key or object UUID, inspect object metadata, and delete objects.
- **Object Metadata & Integrity:** Tracks `id` (UUID), `bucket`, `key`, `filename`, `size`, `contentType`, `etag` (MD5 hex digest), `owner`, `acl`, and `uploadedAt`.
- **Authentication:** User registration and login with **PBKDF2WithHmacSHA256** (`20,000` iterations + 16-byte random salt per user), issuing 24-hour Bearer tokens or accepting HTTP Basic authentication.
- **Access Control Lists (ACL):** Supports `private` and `public-read` at both bucket and object levels:
  - Bucket owners have full read/write/ACL/delete control.
  - Non-owners cannot upload, delete, or modify ACLs (`403 Forbidden`).
  - `public-read` buckets allow anonymous and non-owner listing and downloading.
  - `public-read` objects can be downloaded publicly even inside a `private` bucket.
  - Unauthenticated requests to protected resources return `401 Unauthorized`.
- **Disk Persistence:** Persists raw object bytes under `data/storage/<bucket>/<id>` and serialized state in `data/metadata.db` across server restarts.

## Technology Stack

- **Language:** Java 11+ (pure JDK standard library; zero third-party JARs)
- **HTTP Server:** `com.sun.net.httpserver.HttpServer`
- **Security:** `javax.crypto.SecretKeyFactory` (`PBKDF2WithHmacSHA256`), `SecureRandom`, `MessageDigest` (constant-time verification + MD5 `ETag`)
- **Desktop Client:** Java Swing (`JFrame`, `JPanel`, `CardLayout`, `JTable`, `SwingWorker`)

## Architecture

```text
mini-s3/
├── Main.java               # Server entry point (default port 8080, data dir ./data)
├── RestServer.java         # HTTP routing, request parsing, bucket & object endpoints
├── StorageLayer.java       # Binary file storage (data/storage/<bucket>/<id>) & MD5 ETag
├── MetadataDB.java         # Persistent metadata store (data/metadata.db) for users/buckets/objects
├── Models.java             # Domain models: User, Bucket, ObjectMeta, Acl
├── AuthService.java        # Registration, PBKDF2 password hashing, Bearer tokens & Basic auth
├── PermissionManager.java  # ACL enforcement (private vs. public-read, 401/403 mapping)
├── Json.java               # Lightweight custom JSON parser and serializer
├── ApiException.java       # Typed HTTP status exceptions
├── S3Client.java           # Reusable Java HTTP client for the REST API
├── Gui.java                # Swing desktop client (sign in, buckets, upload/download, ACL toggle)
├── Demo.java               # Automated end-to-end verification script (38 assertions)
├── run.bat / run.sh        # Cross-platform compile & launch scripts
└── screenshots/            # Captured Swing GUI screenshot
```

## REST API Reference

Authentication header for protected routes: `Authorization: Bearer <token>` or `Authorization: Basic <base64>`.

| Method | Path | Description |
| --- | --- | --- |
| `POST` | `/auth/register` | Register a user (`{"username","password"}`) |
| `POST` | `/auth/login` | Authenticate and receive a 24h Bearer `token` |
| `GET` | `/buckets` | List buckets owned by the authenticated user |
| `PUT` | `/buckets/{bucket}` | Create a bucket (optional `?acl=public-read`) |
| `DELETE` | `/buckets/{bucket}` | Delete an empty bucket |
| `PUT` | `/buckets/{bucket}/acl?value=...` | Update bucket ACL (`private` or `public-read`) |
| `GET` | `/buckets/{bucket}/objects` | List objects in a bucket (optional `?prefix=`) |
| `POST` | `/buckets/{bucket}/objects` | Upload raw body with server-generated key |
| `PUT` | `/buckets/{bucket}/objects/{key}` | Upload or overwrite raw body at `{key}` (max 100 MB) |
| `GET` | `/buckets/{bucket}/objects/{keyOrId}` | Download object bytes by key or UUID |
| `GET` | `/buckets/{bucket}/objects/{keyOrId}/metadata` | Retrieve object metadata JSON |
| `PUT` | `/buckets/{bucket}/objects/{keyOrId}/acl?value=...` | Update object ACL (`private` or `public-read`) |
| `DELETE` | `/buckets/{bucket}/objects/{keyOrId}` | Delete an object |

Upload headers/query options: `Content-Type`, `X-Filename` (or `?filename=`), and `X-Acl` (or `?acl=`).

## Prerequisites

- **Java Development Kit (JDK) 11 or newer** (`javac` and `java` on `PATH`)

## Installation and Usage

### Using the Launch Scripts

**Windows (`run.bat`):**
```bat
run.bat gui      :: Compile and launch the Swing desktop client (starts server on 8080 if needed)
run.bat          :: Compile and start only the REST server on port 8080
run.bat demo     :: Compile and run the 38-check automated verification demo
```

**Linux / macOS (`run.sh`):**
```bash
chmod +x run.sh
./run.sh gui     # Launch Swing GUI
./run.sh         # Start REST server on port 8080
./run.sh demo    # Run automated 38-check verification
```

### Manual Compile & Run

```bash
mkdir out
javac -d out *.java
java -cp out Main        # Start REST server (optional args: <port> <dataDir>)
java -cp out Gui         # Launch Swing GUI (optional arg: http://<host>:<port>)
java -cp out Demo        # Run automated verification checks
```

## API Usage Examples (`curl`)

```bash
BASE_URL=http://localhost:8080

# 1. Register and log in
curl -X POST $BASE_URL/auth/register -d '{"username":"alice","password":"secret1"}'
TOKEN=$(curl -s -X POST $BASE_URL/auth/login -d '{"username":"alice","password":"secret1"}' | sed 's/.*"token":"\([^"]*\)".*/\1/')

# 2. Create and list buckets
curl -X PUT $BASE_URL/buckets/my-bucket -H "Authorization: Bearer $TOKEN"
curl $BASE_URL/buckets -H "Authorization: Bearer $TOKEN"

# 3. Upload an object
curl -T report.pdf $BASE_URL/buckets/my-bucket/objects/report.pdf \
  -H "Authorization: Bearer $TOKEN" \
  -H "Content-Type: application/pdf" \
  -H "X-Filename: report.pdf"

# 4. Inspect metadata and download
curl $BASE_URL/buckets/my-bucket/objects/report.pdf/metadata -H "Authorization: Bearer $TOKEN"
curl -o downloaded.pdf $BASE_URL/buckets/my-bucket/objects/report.pdf -H "Authorization: Bearer $TOKEN"

# 5. Make an object publicly readable and download anonymously
curl -X PUT "$BASE_URL/buckets/my-bucket/objects/report.pdf/acl?value=public-read" -H "Authorization: Bearer $TOKEN"
curl -O $BASE_URL/buckets/my-bucket/objects/report.pdf

# 6. Delete object and bucket
curl -X DELETE $BASE_URL/buckets/my-bucket/objects/report.pdf -H "Authorization: Bearer $TOKEN"
curl -X DELETE $BASE_URL/buckets/my-bucket -H "Authorization: Bearer $TOKEN"
```

## Verification

Run `Demo` to verify authentication, bucket validation, uploads, metadata/ETag generation, downloads by key and UUID, `401`/`403` ACL isolation, overwrites, and deletions across 38 automated checks:

```bash
java -cp out Demo
```
