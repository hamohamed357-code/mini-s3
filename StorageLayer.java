import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

/**
 * File storage layer: keeps object bytes on disk as
 *   <root>/<bucket>/<objectId>
 * Metadata lives separately in MetadataDB.
 */
public class StorageLayer {

    /** Result of saving an object. */
    public static class Saved {
        public final long size;
        public final String etag;

        Saved(long size, String etag) {
            this.size = size;
            this.etag = etag;
        }
    }

    private final Path root;

    public StorageLayer(Path root) throws IOException {
        this.root = root.toAbsolutePath().normalize();
        Files.createDirectories(this.root);
    }

    private Path bucketDir(String bucket) {
        Path p = root.resolve(bucket).normalize();
        if (!p.startsWith(root)) throw new IllegalArgumentException("Invalid bucket name");
        return p;
    }

    /** Streams the input to disk, computing size and MD5 on the way. */
    public Saved save(String bucket, String id, InputStream in, long maxBytes) throws IOException {
        Path dir = bucketDir(bucket);
        Files.createDirectories(dir);
        Path tmp = Files.createTempFile(dir, "upload-", ".tmp");
        try {
            MessageDigest md = MessageDigest.getInstance("MD5");
            long total = 0;
            byte[] buf = new byte[8192];
            int n;
            try (OutputStream out = Files.newOutputStream(tmp)) {
                while ((n = in.read(buf)) != -1) {
                    total += n;
                    if (total > maxBytes) {
                        throw new ApiException(413, "Object too large (max " + maxBytes + " bytes)");
                    }
                    md.update(buf, 0, n);
                    out.write(buf, 0, n);
                }
            }
            Files.move(tmp, dir.resolve(id), StandardCopyOption.REPLACE_EXISTING);
            return new Saved(total, hex(md.digest()));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        } finally {
            Files.deleteIfExists(tmp);
        }
    }

    public InputStream open(String bucket, String id) throws IOException {
        return Files.newInputStream(bucketDir(bucket).resolve(id));
    }

    public void delete(String bucket, String id) {
        try {
            Files.deleteIfExists(bucketDir(bucket).resolve(id));
        } catch (IOException e) {
            System.err.println("Could not delete file " + bucket + "/" + id + ": " + e.getMessage());
        }
    }

    /** Removes the (empty) bucket directory. */
    public void deleteBucket(String bucket) {
        try {
            Files.deleteIfExists(bucketDir(bucket));
        } catch (IOException e) {
            System.err.println("Could not delete bucket directory " + bucket + ": " + e.getMessage());
        }
    }

    private static String hex(byte[] bytes) {
        StringBuilder sb = new StringBuilder();
        for (byte b : bytes) sb.append(String.format("%02x", b));
        return sb.toString();
    }
}
