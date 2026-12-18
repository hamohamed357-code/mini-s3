import com.sun.net.httpserver.Headers;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Executors;

/**
 * REST API (built on the JDK's built-in HTTP server, no external libraries).
 *
 *  POST   /auth/register                         {"username","password"}
 *  POST   /auth/login                            {"username","password"} -> token
 *  GET    /buckets                               list my buckets
 *  PUT    /buckets/{bucket}                      create bucket   (?acl=private|public-read)
 *  DELETE /buckets/{bucket}                      delete bucket (must be empty)
 *  PUT    /buckets/{bucket}/acl?value=...        change bucket permission
 *  GET    /buckets/{bucket}/objects              list objects    (?prefix=...)
 *  POST   /buckets/{bucket}/objects              upload, key auto-generated
 *  PUT    /buckets/{bucket}/objects/{key}        upload with a chosen key
 *  GET    /buckets/{bucket}/objects/{keyOrId}    download
 *  GET    /buckets/{bucket}/objects/{keyOrId}/metadata
 *  PUT    /buckets/{bucket}/objects/{keyOrId}/acl?value=...
 *  DELETE /buckets/{bucket}/objects/{keyOrId}    delete object
 */
public class RestServer {
    private static final long MAX_UPLOAD_BYTES = 100L * 1024 * 1024; // 100 MB
    private static final int MAX_JSON_BODY = 64 * 1024;

    private final HttpServer server;
    private final MetadataDB db;
    private final StorageLayer storage;
    private final AuthService auth;
    private final PermissionManager perms = new PermissionManager();

    public RestServer(int port, Path dataDir) throws IOException {
        this.db = new MetadataDB(dataDir.resolve("metadata.db"));
        this.storage = new StorageLayer(dataDir.resolve("storage"));
        this.auth = new AuthService(db);
        this.server = HttpServer.create(new InetSocketAddress(port), 0);
        this.server.createContext("/", this::dispatch);
        this.server.setExecutor(Executors.newFixedThreadPool(16));
    }

    public void start() {
        server.start();
    }

    public void stop() {
        server.stop(0);
    }

    public int port() {
        return server.getAddress().getPort();
    }

    // =================================================================== core

    private void dispatch(HttpExchange ex) throws IOException {
        try {
            route(ex);
        } catch (ApiException e) {
            sendJson(ex, e.status, Json.obj("error", e.getMessage()));
        } catch (Exception e) {
            e.printStackTrace();
            sendJson(ex, 500, Json.obj("error", "Internal server error"));
        } finally {
            ex.close();
        }
    }

    private void route(HttpExchange ex) throws IOException {
        String method = ex.getRequestMethod().toUpperCase(Locale.ROOT);
        String[] seg = segments(ex.getRequestURI().getRawPath());
        Map<String, String> query = parseQuery(ex.getRequestURI().getRawQuery());

        if (seg.length == 0) {
            requireMethod(method, "GET");
            sendJson(ex, 200, Json.obj("service", "Mini S3", "status", "running", "time", Instant.now().toString()));
            return;
        }
        switch (seg[0]) {
            case "auth":
                authRoutes(ex, method, seg);
                return;
            case "buckets":
                bucketRoutes(ex, method, seg, query);
                return;
            default:
                throw new ApiException(404, "Not found");
        }
    }

    // ================================================================== /auth

    private void authRoutes(HttpExchange ex, String method, String[] seg) throws IOException {
        if (seg.length != 2) throw new ApiException(404, "Not found");
        requireMethod(method, "POST");
        Map<String, String> body = readJson(ex);
        String username = body.get("username");
        String password = body.get("password");
        if (username == null || password == null) {
            throw new ApiException(400, "Both 'username' and 'password' are required");
        }
        switch (seg[1]) {
            case "register":
                auth.register(username, password);
                sendJson(ex, 201, Json.obj("message", "User registered", "username", username));
                return;
            case "login":
                String token = auth.login(username, password);
                sendJson(ex, 200, Json.obj("token", token, "tokenType", "Bearer",
                        "expiresInSeconds", AuthService.TOKEN_TTL_SECONDS));
                return;
            default:
                throw new ApiException(404, "Not found");
        }
    }

    // ============================================================== /buckets

    private void bucketRoutes(HttpExchange ex, String method, String[] seg, Map<String, String> query)
            throws IOException {
        String user = auth.authenticate(ex); // null = anonymous

        // /buckets
        if (seg.length == 1) {
            requireMethod(method, "GET");
            requireUser(user);
            List<String> items = new ArrayList<>();
            for (Models.Bucket b : db.listBuckets(user)) items.add(bucketJson(b));
            sendJson(ex, 200, Json.obj("buckets", new Json.Raw(Json.arr(items))));
            return;
        }

        String bucketName = decode(seg[1]);

        // /buckets/{bucket}
        if (seg.length == 2) {
            switch (method) {
                case "PUT":
                    createBucket(ex, user, bucketName, query);
                    return;
                case "DELETE":
                    deleteBucket(ex, user, bucketName);
                    return;
                case "GET":
                    listObjects(ex, user, bucketName, query);
                    return;
                default:
                    throw new ApiException(405, "Method not allowed");
            }
        }

        switch (seg[2]) {
            case "acl":
                if (seg.length != 3) throw new ApiException(404, "Not found");
                requireMethod(method, "PUT");
                setBucketAcl(ex, user, bucketName, query);
                return;
            case "objects":
                objectRoutes(ex, method, seg, query, user, bucketName);
                return;
            default:
                throw new ApiException(404, "Not found");
        }
    }

    private void objectRoutes(HttpExchange ex, String method, String[] seg, Map<String, String> query,
                              String user, String bucketName) throws IOException {
        // /buckets/{bucket}/objects
        if (seg.length == 3) {
            switch (method) {
                case "GET":
                    listObjects(ex, user, bucketName, query);
                    return;
                case "POST":
                    upload(ex, user, bucketName, null, query);
                    return;
                default:
                    throw new ApiException(405, "Method not allowed");
            }
        }

        String key = decode(seg[3]);

        // /buckets/{bucket}/objects/{key}
        if (seg.length == 4) {
            switch (method) {
                case "PUT":
                    upload(ex, user, bucketName, key, query);
                    return;
                case "GET":
                    download(ex, user, bucketName, key);
                    return;
                case "DELETE":
                    deleteObject(ex, user, bucketName, key);
                    return;
                default:
                    throw new ApiException(405, "Method not allowed");
            }
        }

        // /buckets/{bucket}/objects/{key}/metadata  and  /acl
        if (seg.length == 5) {
            switch (seg[4]) {
                case "metadata":
                    requireMethod(method, "GET");
                    objectMetadata(ex, user, bucketName, key);
                    return;
                case "acl":
                    requireMethod(method, "PUT");
                    setObjectAcl(ex, user, bucketName, key, query);
                    return;
                default:
                    throw new ApiException(404, "Not found");
            }
        }
        throw new ApiException(404, "Not found");
    }

    // ========================================================= bucket actions

    private void createBucket(HttpExchange ex, String user, String name, Map<String, String> query)
            throws IOException {
        requireUser(user);
        if (!name.matches("[a-z0-9][a-z0-9-]{1,61}[a-z0-9]")) {
            throw new ApiException(400,
                    "Bucket name must be 3-63 characters: lowercase letters, digits and '-' (not at the start/end)");
        }
        String aclText = firstNonNull(ex.getRequestHeaders().getFirst("X-Acl"), query.get("acl"));
        Models.Acl acl = Models.Acl.PRIVATE;
        if (aclText != null) {
            acl = Models.Acl.parse(aclText);
            if (acl == null) throw new ApiException(400, "acl must be 'private' or 'public-read'");
        }
        Models.Bucket bucket = new Models.Bucket(name, user, acl, Instant.now().toString());
        if (!db.addBucket(bucket)) {
            throw new ApiException(409, "Bucket name already exists");
        }
        sendJson(ex, 201, bucketJson(bucket));
    }

    private void deleteBucket(HttpExchange ex, String user, String name) throws IOException {
        Models.Bucket bucket = requireBucket(name);
        if (!perms.canWrite(bucket, user)) deny(user);
        db.deleteBucket(name); // throws 409 if not empty
        storage.deleteBucket(name);
        sendJson(ex, 200, Json.obj("message", "Bucket deleted", "bucket", name));
    }

    private void setBucketAcl(HttpExchange ex, String user, String name, Map<String, String> query)
            throws IOException {
        Models.Bucket bucket = requireBucket(name);
        if (!perms.canWrite(bucket, user)) deny(user);
        Models.Acl acl = readAclValue(ex, query);
        db.setBucketAcl(bucket, acl);
        sendJson(ex, 200, bucketJson(bucket));
    }

    private void listObjects(HttpExchange ex, String user, String bucketName, Map<String, String> query)
            throws IOException {
        Models.Bucket bucket = requireBucket(bucketName);
        if (!perms.canList(bucket, user)) deny(user);
        List<String> items = new ArrayList<>();
        for (Models.ObjectMeta m : db.listObjects(bucketName, query.get("prefix"))) items.add(metaJson(m));
        sendJson(ex, 200, Json.obj("bucket", bucketName, "count", items.size(),
                "objects", new Json.Raw(Json.arr(items))));
    }

    // ========================================================= object actions

    private void upload(HttpExchange ex, String user, String bucketName, String key, Map<String, String> query)
            throws IOException {
        Models.Bucket bucket = requireBucket(bucketName);
        if (!perms.canWrite(bucket, user)) deny(user);

        Headers h = ex.getRequestHeaders();
        String id = UUID.randomUUID().toString();
        if (key == null) key = id; // auto-generated unique key
        if (key.isEmpty() || key.length() > 255 || hasControlChars(key)) {
            throw new ApiException(400, "Object key must be 1-255 characters with no control characters");
        }

        String aclText = firstNonNull(h.getFirst("X-Acl"), query.get("acl"));
        Models.Acl acl = Models.Acl.PRIVATE;
        if (aclText != null) {
            acl = Models.Acl.parse(aclText);
            if (acl == null) throw new ApiException(400, "acl must be 'private' or 'public-read'");
        }

        String contentType = h.getFirst("Content-Type");
        if (contentType == null || contentType.trim().isEmpty()) contentType = "application/octet-stream";
        String filename = sanitizeFilename(firstNonNull(h.getFirst("X-Filename"), query.get("filename")), key);

        StorageLayer.Saved saved = storage.save(bucketName, id, ex.getRequestBody(), MAX_UPLOAD_BYTES);
        Models.ObjectMeta meta = new Models.ObjectMeta(id, bucketName, key, filename, saved.size,
                contentType, saved.etag, Instant.now().toString(), user, acl);
        Models.ObjectMeta replaced = db.putObject(meta);
        if (replaced != null) storage.delete(bucketName, replaced.id);

        sendJson(ex, 201, metaJson(meta));
    }

    private void download(HttpExchange ex, String user, String bucketName, String keyOrId) throws IOException {
        Models.Bucket bucket = requireBucket(bucketName);
        Models.ObjectMeta meta = findObjectOrDeny(bucket, user, keyOrId);
        if (!perms.canRead(bucket, meta, user)) deny(user);

        Headers out = ex.getResponseHeaders();
        out.set("Content-Type", meta.contentType);
        out.set("ETag", "\"" + meta.etag + "\"");
        out.set("X-Object-Id", meta.id);
        out.set("Content-Disposition", "attachment; filename=\"" + asciiFallback(meta.filename)
                + "\"; filename*=UTF-8''" + URLEncoder.encode(meta.filename, StandardCharsets.UTF_8).replace("+", "%20"));

        try (InputStream in = storage.open(bucketName, meta.id)) {
            if (meta.size == 0) {
                ex.sendResponseHeaders(200, -1);
                return;
            }
            ex.sendResponseHeaders(200, meta.size);
            try (OutputStream os = ex.getResponseBody()) {
                in.transferTo(os);
            }
        } catch (NoSuchFileException e) {
            throw new ApiException(500, "Object data is missing from storage");
        }
    }

    private void objectMetadata(HttpExchange ex, String user, String bucketName, String keyOrId)
            throws IOException {
        Models.Bucket bucket = requireBucket(bucketName);
        Models.ObjectMeta meta = findObjectOrDeny(bucket, user, keyOrId);
        if (!perms.canRead(bucket, meta, user)) deny(user);
        sendJson(ex, 200, metaJson(meta));
    }

    private void setObjectAcl(HttpExchange ex, String user, String bucketName, String keyOrId,
                              Map<String, String> query) throws IOException {
        Models.Bucket bucket = requireBucket(bucketName);
        if (!perms.canWrite(bucket, user)) deny(user);
        Models.ObjectMeta meta = db.findObject(bucketName, keyOrId);
        if (meta == null) throw new ApiException(404, "Object not found");
        db.setObjectAcl(meta, readAclValue(ex, query));
        sendJson(ex, 200, metaJson(meta));
    }

    private void deleteObject(HttpExchange ex, String user, String bucketName, String keyOrId)
            throws IOException {
        Models.Bucket bucket = requireBucket(bucketName);
        if (!perms.canWrite(bucket, user)) deny(user);
        Models.ObjectMeta meta = db.findObject(bucketName, keyOrId);
        if (meta == null) throw new ApiException(404, "Object not found");
        db.deleteObject(meta);
        storage.delete(bucketName, meta.id);
        sendJson(ex, 200, Json.obj("message", "Object deleted", "bucket", bucketName, "key", meta.key));
    }

    /** 404 for a missing object, but only reveal that to people allowed to list the bucket. */
    private Models.ObjectMeta findObjectOrDeny(Models.Bucket bucket, String user, String keyOrId) {
        Models.ObjectMeta meta = db.findObject(bucket.name, keyOrId);
        if (meta == null) {
            if (perms.canList(bucket, user)) throw new ApiException(404, "Object not found");
            deny(user);
        }
        return meta;
    }

    // ================================================================ helpers

    private Models.Bucket requireBucket(String name) {
        Models.Bucket b = db.getBucket(name);
        if (b == null) throw new ApiException(404, "Bucket not found");
        return b;
    }

    private static void requireUser(String user) {
        if (user == null) throw new ApiException(401, "Authentication required");
    }

    /** Anonymous -> 401, logged-in but not allowed -> 403. */
    private static void deny(String user) {
        if (user == null) throw new ApiException(401, "Authentication required");
        throw new ApiException(403, "Access denied");
    }

    private static void requireMethod(String actual, String expected) {
        if (!actual.equals(expected)) throw new ApiException(405, "Method not allowed");
    }

    private Models.Acl readAclValue(HttpExchange ex, Map<String, String> query) throws IOException {
        String value = query.get("value");
        if (value == null) value = readJson(ex).get("acl");
        Models.Acl acl = Models.Acl.parse(value);
        if (acl == null) {
            throw new ApiException(400, "Provide ?value=private or ?value=public-read (or JSON {\"acl\":\"...\"})");
        }
        return acl;
    }

    private Map<String, String> readJson(HttpExchange ex) throws IOException {
        byte[] bytes = ex.getRequestBody().readNBytes(MAX_JSON_BODY + 1);
        if (bytes.length > MAX_JSON_BODY) throw new ApiException(413, "Request body too large");
        try {
            return Json.parseFlat(new String(bytes, StandardCharsets.UTF_8));
        } catch (IllegalArgumentException e) {
            throw new ApiException(400, "Invalid JSON body: " + e.getMessage());
        }
    }

    private static String bucketJson(Models.Bucket b) {
        return Json.obj("name", b.name, "owner", b.owner, "acl", b.acl.label(), "createdAt", b.createdAt);
    }

    private static String metaJson(Models.ObjectMeta m) {
        return Json.obj(
                "id", m.id,
                "bucket", m.bucket,
                "key", m.key,
                "filename", m.filename,
                "size", m.size,
                "contentType", m.contentType,
                "etag", m.etag,
                "uploadDate", m.uploadDate,
                "owner", m.owner,
                "acl", m.acl.label());
    }

    private static void sendJson(HttpExchange ex, int status, String json) throws IOException {
        byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        ex.sendResponseHeaders(status, bytes.length);
        try (OutputStream os = ex.getResponseBody()) {
            os.write(bytes);
        }
    }

    private static String[] segments(String rawPath) {
        List<String> parts = new ArrayList<>();
        for (String s : rawPath.split("/")) {
            if (!s.isEmpty()) parts.add(s);
        }
        return parts.toArray(new String[0]);
    }

    /** Decodes %XX in a path segment ('+' stays a plus sign). */
    private static String decode(String segment) {
        return URLDecoder.decode(segment.replace("+", "%2B"), StandardCharsets.UTF_8);
    }

    private static Map<String, String> parseQuery(String rawQuery) {
        Map<String, String> map = new LinkedHashMap<>();
        if (rawQuery == null || rawQuery.isEmpty()) return map;
        for (String pair : rawQuery.split("&")) {
            if (pair.isEmpty()) continue;
            int i = pair.indexOf('=');
            String k = i < 0 ? pair : pair.substring(0, i);
            String v = i < 0 ? "" : pair.substring(i + 1);
            map.put(URLDecoder.decode(k, StandardCharsets.UTF_8), URLDecoder.decode(v, StandardCharsets.UTF_8));
        }
        return map;
    }

    private static String firstNonNull(String a, String b) {
        return a != null ? a : b;
    }

    private static boolean hasControlChars(String s) {
        for (int i = 0; i < s.length(); i++) {
            if (s.charAt(i) < 0x20 || s.charAt(i) == 0x7f) return true;
        }
        return false;
    }

    /** Keeps only the file-name part and removes control characters / quotes. */
    private static String sanitizeFilename(String name, String fallback) {
        if (name == null || name.trim().isEmpty()) name = fallback;
        name = name.replace('\\', '/');
        name = name.substring(name.lastIndexOf('/') + 1);
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < name.length(); i++) {
            char c = name.charAt(i);
            if (c >= 0x20 && c != 0x7f && c != '"') sb.append(c);
        }
        String result = sb.toString().trim();
        if (result.length() > 255) result = result.substring(0, 255);
        return result.isEmpty() ? "file" : result;
    }

    private static String asciiFallback(String name) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < name.length(); i++) {
            char c = name.charAt(i);
            sb.append(c < 0x20 || c > 0x7e || c == '"' || c == '\\' ? '_' : c);
        }
        return sb.toString();
    }
}
