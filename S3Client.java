import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Client library for the Mini S3 REST API (used by the Swing GUI).
 * Every method throws ApiException on failure (status 0 = server not reachable).
 */
public class S3Client {
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    private final String baseUrl;
    private String token;
    private String username;

    public S3Client(String baseUrl) {
        String u = baseUrl.trim();
        if (!u.matches("(?i)^https?://.*")) u = "http://" + u;
        this.baseUrl = u.replaceAll("/+$", "");
    }

    public String baseUrl() {
        return baseUrl;
    }

    public String username() {
        return username;
    }

    public boolean isLoggedIn() {
        return token != null;
    }

    // ------------------------------------------------------------------- auth

    public void register(String user, String password) {
        send("POST", "/auth/register", HttpRequest.BodyPublishers.ofString(credentials(user, password)), "application/json");
    }

    public void login(String user, String password) {
        HttpResponse<String> r = send("POST", "/auth/login",
                HttpRequest.BodyPublishers.ofString(credentials(user, password)), "application/json");
        Map<String, Object> body = asMap(r.body());
        this.token = String.valueOf(body.get("token"));
        this.username = user;
    }

    public void logout() {
        token = null;
        username = null;
    }

    private static String credentials(String user, String password) {
        return Json.obj("username", user, "password", password);
    }

    // ---------------------------------------------------------------- buckets

    public List<Map<String, Object>> listBuckets() {
        Map<String, Object> body = asMap(send("GET", "/buckets", null, null).body());
        return asList(body.get("buckets"));
    }

    public void createBucket(String name, String acl) {
        send("PUT", "/buckets/" + enc(name) + "?acl=" + enc(acl), null, null);
    }

    public void deleteBucket(String name) {
        send("DELETE", "/buckets/" + enc(name), null, null);
    }

    public void setBucketAcl(String name, String acl) {
        send("PUT", "/buckets/" + enc(name) + "/acl?value=" + enc(acl), null, null);
    }

    // ---------------------------------------------------------------- objects

    public List<Map<String, Object>> listObjects(String bucket) {
        Map<String, Object> body = asMap(send("GET", "/buckets/" + enc(bucket) + "/objects", null, null).body());
        return asList(body.get("objects"));
    }

    public Map<String, Object> upload(String bucket, String key, Path file, String acl) {
        String type = "application/octet-stream";
        HttpRequest.BodyPublisher publisher;
        try {
            String probed = Files.probeContentType(file);
            if (probed != null) type = probed;
            publisher = HttpRequest.BodyPublishers.ofFile(file);
        } catch (IOException e) {
            throw new ApiException(0, "Cannot read file " + file + ": " + e.getMessage());
        }
        String path = objectPath(bucket, key) + "?filename=" + enc(file.getFileName().toString()) + "&acl=" + enc(acl);
        return asMap(send("PUT", path, publisher, type).body());
    }

    /** Downloads to a temporary file first, so a failed download never leaves a broken file behind. */
    public void download(String bucket, String key, Path target) {
        Path tmp;
        try {
            tmp = Files.createTempFile(target.toAbsolutePath().getParent(), "download-", ".part");
        } catch (IOException e) {
            throw new ApiException(0, "Cannot write to " + target + ": " + e.getMessage());
        }
        try {
            HttpRequest req = request("GET", objectPath(bucket, key), null, null).build();
            HttpResponse<Path> r = http.send(req, HttpResponse.BodyHandlers.ofFile(tmp));
            if (r.statusCode() != 200) {
                String body = new String(Files.readAllBytes(tmp), StandardCharsets.UTF_8);
                throw new ApiException(r.statusCode(), errorMessage(body, r.statusCode()));
            }
            Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            throw new ApiException(0, "Download failed: " + e.getMessage());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ApiException(0, "Download interrupted");
        } finally {
            try {
                Files.deleteIfExists(tmp);
            } catch (IOException ignored) {
                // nothing to do
            }
        }
    }

    public void deleteObject(String bucket, String key) {
        send("DELETE", objectPath(bucket, key), null, null);
    }

    public void setObjectAcl(String bucket, String key, String acl) {
        send("PUT", objectPath(bucket, key) + "/acl?value=" + enc(acl), null, null);
    }

    public String objectUrl(String bucket, String key) {
        return baseUrl + objectPath(bucket, key);
    }

    // ---------------------------------------------------------------- helpers

    private static String objectPath(String bucket, String key) {
        return "/buckets/" + enc(bucket) + "/objects/" + enc(key);
    }

    private static String enc(String s) {
        return URLEncoder.encode(s, StandardCharsets.UTF_8).replace("+", "%20");
    }

    private HttpRequest.Builder request(String method, String path, HttpRequest.BodyPublisher body, String contentType) {
        HttpRequest.Builder b;
        try {
            b = HttpRequest.newBuilder(URI.create(baseUrl + path));
        } catch (IllegalArgumentException e) {
            throw new ApiException(0, "Invalid server address: " + baseUrl);
        }
        if (token != null) b.header("Authorization", "Bearer " + token);
        if (contentType != null) b.header("Content-Type", contentType);
        return b.method(method, body == null ? HttpRequest.BodyPublishers.noBody() : body);
    }

    private HttpResponse<String> send(String method, String path, HttpRequest.BodyPublisher body, String contentType) {
        try {
            HttpResponse<String> r = http.send(request(method, path, body, contentType).build(),
                    HttpResponse.BodyHandlers.ofString());
            if (r.statusCode() >= 300) {
                throw new ApiException(r.statusCode(), errorMessage(r.body(), r.statusCode()));
            }
            return r;
        } catch (IOException e) {
            throw new ApiException(0, "Cannot reach the server at " + baseUrl
                    + ". Is it running? (" + e.getClass().getSimpleName() + ")");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ApiException(0, "Request interrupted");
        }
    }

    private static String errorMessage(String body, int status) {
        try {
            Object parsed = Json.parse(body);
            if (parsed instanceof Map) {
                Object err = ((Map<?, ?>) parsed).get("error");
                if (err != null) return err.toString();
            }
        } catch (RuntimeException ignored) {
            // not JSON, fall through
        }
        String text = body == null ? "" : body.trim();
        if (text.isEmpty()) return "HTTP " + status;
        return text.length() > 200 ? text.substring(0, 200) : text;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> asMap(String json) {
        try {
            return (Map<String, Object>) Json.parse(json);
        } catch (RuntimeException e) {
            throw new ApiException(0, "Unexpected response from the server");
        }
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> asList(Object value) {
        List<Map<String, Object>> result = new ArrayList<>();
        if (value instanceof List) {
            for (Object o : (List<Object>) value) result.add((Map<String, Object>) o);
        }
        return result;
    }
}
