import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

/**
 * Automatic walkthrough: starts a temporary server, calls every feature through the
 * REST API and prints each request/response with PASS/FAIL checks.
 *
 *   java Demo
 */
public class Demo {
    private static final HttpClient CLIENT = HttpClient.newHttpClient();
    private static String base;
    private static int passed = 0;
    private static int failed = 0;

    public static void main(String[] args) throws Exception {
        Path tmp = Files.createTempDirectory("mini-s3-demo");
        RestServer server = new RestServer(0, tmp);
        server.start();
        base = "http://localhost:" + server.port();
        System.out.println("Demo server started on " + base + " (data: " + tmp + ")\n");

        try {
            run();
        } finally {
            server.stop();
        }
        System.out.println("\n==== Result: " + passed + " passed, " + failed + " failed ====");
        System.exit(failed == 0 ? 0 : 1);
    }

    private static void run() throws Exception {
        String json = "application/json";

        step("1. Authentication");
        check("register alice", call("POST", "/auth/register", null, json,
                "{\"username\":\"alice\",\"password\":\"secret1\"}").statusCode() == 201);
        check("register bob", call("POST", "/auth/register", null, json,
                "{\"username\":\"bob\",\"password\":\"secret2\"}").statusCode() == 201);
        check("duplicate username rejected", call("POST", "/auth/register", null, json,
                "{\"username\":\"alice\",\"password\":\"secret1\"}").statusCode() == 409);
        check("wrong password rejected", call("POST", "/auth/login", null, json,
                "{\"username\":\"alice\",\"password\":\"nope\"}").statusCode() == 401);
        String alice = token("alice", "secret1");
        String bob = token("bob", "secret2");

        step("2. Buckets");
        check("alice creates private bucket", call("PUT", "/buckets/photos", alice, null, null).statusCode() == 201);
        check("alice creates public bucket", call("PUT", "/buckets/website?acl=public-read", alice, null, null).statusCode() == 201);
        check("duplicate bucket rejected", call("PUT", "/buckets/photos", bob, null, null).statusCode() == 409);
        check("bad bucket name rejected", call("PUT", "/buckets/Bad_Name", alice, null, null).statusCode() == 400);
        check("alice lists her buckets", call("GET", "/buckets", alice, null, null).statusCode() == 200);
        check("anonymous cannot list buckets", call("GET", "/buckets", null, null, null).statusCode() == 401);

        step("3. Upload objects");
        HttpResponse<String> up = call("PUT", "/buckets/photos/objects/hello.txt", alice, "text/plain",
                "Hello Mini S3!", "X-Filename", "hello.txt");
        check("upload with chosen key", up.statusCode() == 201);
        HttpResponse<String> auto = call("POST", "/buckets/photos/objects?filename=notes.txt", alice, "text/plain",
                "auto generated key");
        check("upload with generated key", auto.statusCode() == 201);
        String autoId = Json.parseFlat(auto.body()).get("id");
        check("unique id returned", autoId != null && autoId.length() == 36);

        step("4. List objects and metadata");
        check("list objects", call("GET", "/buckets/photos/objects", alice, null, null).statusCode() == 200);
        HttpResponse<String> meta = call("GET", "/buckets/photos/objects/hello.txt/metadata", alice, null, null);
        Map<String, String> m = Json.parseFlat(meta.body());
        check("metadata: filename/size/type", "hello.txt".equals(m.get("filename"))
                && "14".equals(m.get("size")) && "text/plain".equals(m.get("contentType"))
                && m.get("uploadDate") != null);

        step("5. Download");
        HttpResponse<String> dl = call("GET", "/buckets/photos/objects/hello.txt", alice, null, null);
        check("owner downloads by key", dl.statusCode() == 200 && "Hello Mini S3!".equals(dl.body()));
        HttpResponse<String> dlId = call("GET", "/buckets/photos/objects/" + autoId, alice, null, null);
        check("owner downloads by id", dlId.statusCode() == 200 && "auto generated key".equals(dlId.body()));

        step("6. Permissions");
        check("bob denied on private bucket", call("GET", "/buckets/photos/objects/hello.txt", bob, null, null).statusCode() == 403);
        check("anonymous asked to log in", call("GET", "/buckets/photos/objects/hello.txt", null, null, null).statusCode() == 401);
        check("bob cannot upload to alice's bucket", call("PUT", "/buckets/photos/objects/x.txt", bob, "text/plain", "x").statusCode() == 403);
        check("bob cannot delete alice's object", call("DELETE", "/buckets/photos/objects/hello.txt", bob, null, null).statusCode() == 403);
        check("alice makes object public-read", call("PUT", "/buckets/photos/objects/hello.txt/acl?value=public-read",
                alice, null, null).statusCode() == 200);
        check("bob can now download it", call("GET", "/buckets/photos/objects/hello.txt", bob, null, null).statusCode() == 200);
        check("anonymous can download it", call("GET", "/buckets/photos/objects/hello.txt", null, null, null).statusCode() == 200);
        check("other object still private", call("GET", "/buckets/photos/objects/" + autoId, bob, null, null).statusCode() == 403);
        call("PUT", "/buckets/website/objects/index.html", alice, "text/html", "<h1>Hi</h1>");
        check("public bucket: anonymous downloads", call("GET", "/buckets/website/objects/index.html", null, null, null).statusCode() == 200);
        check("public bucket: anonymous lists", call("GET", "/buckets/website/objects", null, null, null).statusCode() == 200);
        check("alice makes photos bucket public", call("PUT", "/buckets/photos/acl?value=public-read", alice, null, null).statusCode() == 200);
        check("bob can list public bucket", call("GET", "/buckets/photos/objects", bob, null, null).statusCode() == 200);

        step("7. Overwrite, delete");
        call("PUT", "/buckets/photos/objects/hello.txt", alice, "text/plain", "v2");
        check("overwrite keeps key, new content", "v2".equals(call("GET", "/buckets/photos/objects/hello.txt", alice, null, null).body()));
        check("delete bucket with objects blocked", call("DELETE", "/buckets/photos", alice, null, null).statusCode() == 409);
        check("delete object", call("DELETE", "/buckets/photos/objects/hello.txt", alice, null, null).statusCode() == 200);
        check("deleted object gone", call("GET", "/buckets/photos/objects/hello.txt", alice, null, null).statusCode() == 404);
        check("delete 2nd object", call("DELETE", "/buckets/photos/objects/" + autoId, alice, null, null).statusCode() == 200);
        check("delete empty bucket", call("DELETE", "/buckets/photos", alice, null, null).statusCode() == 200);
        check("deleted bucket gone", call("GET", "/buckets/photos/objects", alice, null, null).statusCode() == 404);
    }

    // ------------------------------------------------------------------ helpers

    private static String token(String user, String pass) throws Exception {
        HttpResponse<String> r = call("POST", "/auth/login", null, "application/json",
                "{\"username\":\"" + user + "\",\"password\":\"" + pass + "\"}");
        check("login " + user, r.statusCode() == 200);
        return Json.parseFlat(r.body()).get("token");
    }

    private static HttpResponse<String> call(String method, String path, String token, String contentType,
                                             String body, String... extraHeaders) throws Exception {
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(base + path));
        if (token != null) b.header("Authorization", "Bearer " + token);
        if (contentType != null) b.header("Content-Type", contentType);
        for (int i = 0; i + 1 < extraHeaders.length; i += 2) b.header(extraHeaders[i], extraHeaders[i + 1]);
        b.method(method, body == null ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8));
        HttpResponse<String> r = CLIENT.send(b.build(), HttpResponse.BodyHandlers.ofString());
        String text = r.body().length() > 160 ? r.body().substring(0, 160) + "..." : r.body();
        System.out.println("   " + method + " " + path + "  ->  " + r.statusCode() + "  " + text);
        return r;
    }

    private static void step(String title) {
        System.out.println("\n--- " + title + " ---");
    }

    private static void check(String name, boolean ok) {
        if (ok) passed++;
        else failed++;
        System.out.println("   [" + (ok ? "PASS" : "FAIL") + "] " + name);
    }
}
