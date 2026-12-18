import java.io.Serializable;

/**
 * Data models stored in the metadata database.
 */
public final class Models {
    private Models() {}

    /** Access-control level for buckets and objects. */
    public enum Acl {
        PRIVATE("private"),
        PUBLIC_READ("public-read");

        private final String label;

        Acl(String label) {
            this.label = label;
        }

        public String label() {
            return label;
        }

        /** Parses "private" / "public-read" (case-insensitive). Returns null if invalid. */
        public static Acl parse(String s) {
            if (s == null) return null;
            String v = s.trim().toLowerCase().replace('_', '-');
            for (Acl a : values()) {
                if (a.label.equals(v)) return a;
            }
            return null;
        }
    }

    public static class User implements Serializable {
        private static final long serialVersionUID = 1L;
        public final String username;
        public final byte[] salt;
        public final byte[] hash;
        public final String createdAt;

        public User(String username, byte[] salt, byte[] hash, String createdAt) {
            this.username = username;
            this.salt = salt;
            this.hash = hash;
            this.createdAt = createdAt;
        }
    }

    public static class Bucket implements Serializable {
        private static final long serialVersionUID = 1L;
        public final String name;
        public final String owner;
        public volatile Acl acl;
        public final String createdAt;

        public Bucket(String name, String owner, Acl acl, String createdAt) {
            this.name = name;
            this.owner = owner;
            this.acl = acl;
            this.createdAt = createdAt;
        }
    }

    public static class ObjectMeta implements Serializable {
        private static final long serialVersionUID = 1L;
        public final String id;          // unique generated identifier (UUID)
        public final String bucket;
        public final String key;         // user-visible key (or the id if none supplied)
        public final String filename;
        public final long size;
        public final String contentType;
        public final String etag;        // MD5 of the content
        public final String uploadDate;  // ISO-8601
        public final String owner;
        public volatile Acl acl;

        public ObjectMeta(String id, String bucket, String key, String filename, long size,
                          String contentType, String etag, String uploadDate, String owner, Acl acl) {
            this.id = id;
            this.bucket = bucket;
            this.key = key;
            this.filename = filename;
            this.size = size;
            this.contentType = contentType;
            this.etag = etag;
            this.uploadDate = uploadDate;
            this.owner = owner;
            this.acl = acl;
        }
    }
}
