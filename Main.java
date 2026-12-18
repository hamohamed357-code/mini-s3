import java.nio.file.Path;
import java.nio.file.Paths;

/**
 * Starts the Mini S3 server.
 *
 *   java Main [port] [dataDirectory]
 *
 * Defaults: port 8080, data directory ./data
 */
public class Main {
    public static void main(String[] args) throws Exception {
        int port = args.length > 0 ? Integer.parseInt(args[0]) : 8080;
        Path dataDir = Paths.get(args.length > 1 ? args[1] : "data");

        RestServer server = new RestServer(port, dataDir);
        server.start();
        Runtime.getRuntime().addShutdownHook(new Thread(server::stop));

        System.out.println("==============================================");
        System.out.println(" Mini S3 is running on http://localhost:" + port);
        System.out.println(" Data directory: " + dataDir.toAbsolutePath());
        System.out.println(" Press Ctrl+C to stop");
        System.out.println("==============================================");
        System.out.println("Quick start (Linux/macOS/Git Bash):");
        System.out.println("  curl -X POST localhost:" + port + "/auth/register -d '{\"username\":\"alice\",\"password\":\"secret1\"}'");
        System.out.println("  curl -X POST localhost:" + port + "/auth/login    -d '{\"username\":\"alice\",\"password\":\"secret1\"}'");
        System.out.println("  curl -X PUT  localhost:" + port + "/buckets/my-bucket -H \"Authorization: Bearer <token>\"");
        System.out.println("See README.md for the full list of endpoints, or run the Demo class for an automatic walkthrough.");
    }
}
