import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.IOException;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.io.Serializable;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Metadata database: users, buckets and object metadata.
 * Everything is kept in memory and saved to a single file after every change,
 * so the data survives server restarts. All methods are synchronized.
 */
public class MetadataDB {

    private static class State implements Serializable {
        private static final long serialVersionUID = 1L;
        final Map<String, Models.User> users = new LinkedHashMap<>();
        final Map<String, Models.Bucket> buckets = new LinkedHashMap<>();
        // bucket name -> (object key -> metadata)
        final Map<String, Map<String, Models.ObjectMeta>> objects = new HashMap<>();
    }

    private final Path file;
    private State state;

    public MetadataDB(Path file) throws IOException {
        this.file = file.toAbsolutePath();
        Files.createDirectories(this.file.getParent());
        load();
    }

    private void load() throws IOException {
        if (!Files.exists(file)) {
            state = new State();
            return;
        }
        try (ObjectInputStream in = new ObjectInputStream(new BufferedInputStream(Files.newInputStream(file)))) {
            state = (State) in.readObject();
        } catch (ClassNotFoundException e) {
            throw new IOException("Corrupted metadata file", e);
        }
    }

    private void save() {
        Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
        try {
            try (ObjectOutputStream out = new ObjectOutputStream(new BufferedOutputStream(Files.newOutputStream(tmp)))) {
                out.writeObject(state);
            }
            Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    // ------------------------------------------------------------------ users

    /** Returns false if the username already exists. */
    public synchronized boolean addUser(Models.User user) {
        if (state.users.containsKey(user.username)) return false;
        state.users.put(user.username, user);
        save();
        return true;
    }

    public synchronized Models.User getUser(String username) {
        return state.users.get(username);
    }

    // ---------------------------------------------------------------- buckets

    /** Returns false if the bucket name is already taken. */
    public synchronized boolean addBucket(Models.Bucket bucket) {
        if (state.buckets.containsKey(bucket.name)) return false;
        state.buckets.put(bucket.name, bucket);
        state.objects.put(bucket.name, new LinkedHashMap<>());
        save();
        return true;
    }

    public synchronized Models.Bucket getBucket(String name) {
        return state.buckets.get(name);
    }

    public synchronized List<Models.Bucket> listBuckets(String owner) {
        List<Models.Bucket> result = new ArrayList<>();
        for (Models.Bucket b : state.buckets.values()) {
            if (b.owner.equals(owner)) result.add(b);
        }
        return result;
    }

    public synchronized void setBucketAcl(Models.Bucket bucket, Models.Acl acl) {
        bucket.acl = acl;
        save();
    }

    /** Deletes an empty bucket; throws 409 if it still contains objects. */
    public synchronized void deleteBucket(String name) {
        Map<String, Models.ObjectMeta> objs = state.objects.get(name);
        if (objs != null && !objs.isEmpty()) {
            throw new ApiException(409, "Bucket is not empty");
        }
        state.buckets.remove(name);
        state.objects.remove(name);
        save();
    }

    // ---------------------------------------------------------------- objects

    /** Stores metadata; returns the metadata it replaced (same key), or null. */
    public synchronized Models.ObjectMeta putObject(Models.ObjectMeta meta) {
        Map<String, Models.ObjectMeta> objs = state.objects.get(meta.bucket);
        if (objs == null) throw new ApiException(404, "Bucket not found");
        Models.ObjectMeta old = objs.put(meta.key, meta);
        save();
        return old;
    }

    /** Finds an object by its key, or else by its unique id. */
    public synchronized Models.ObjectMeta findObject(String bucket, String keyOrId) {
        Map<String, Models.ObjectMeta> objs = state.objects.get(bucket);
        if (objs == null) return null;
        Models.ObjectMeta m = objs.get(keyOrId);
        if (m != null) return m;
        for (Models.ObjectMeta o : objs.values()) {
            if (o.id.equals(keyOrId)) return o;
        }
        return null;
    }

    public synchronized List<Models.ObjectMeta> listObjects(String bucket, String prefix) {
        List<Models.ObjectMeta> result = new ArrayList<>();
        Map<String, Models.ObjectMeta> objs = state.objects.get(bucket);
        if (objs == null) return result;
        for (Models.ObjectMeta o : objs.values()) {
            if (prefix == null || o.key.startsWith(prefix)) result.add(o);
        }
        return result;
    }

    public synchronized void setObjectAcl(Models.ObjectMeta meta, Models.Acl acl) {
        meta.acl = acl;
        save();
    }

    public synchronized void deleteObject(Models.ObjectMeta meta) {
        Map<String, Models.ObjectMeta> objs = state.objects.get(meta.bucket);
        if (objs != null) {
            objs.remove(meta.key);
            save();
        }
    }
}
