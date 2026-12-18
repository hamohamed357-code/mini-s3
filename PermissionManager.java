/**
 * Authorization rules (user == null means an anonymous request).
 *
 *  - The owner of a bucket can do everything in it.
 *  - Nobody else can create, change or delete anything in someone else's bucket.
 *  - bucket "public-read": anyone can list the bucket and download all its objects.
 *  - object "public-read": anyone can download that object (even in a private bucket).
 *  - "private": owner only.
 */
public class PermissionManager {

    public boolean isOwner(Models.Bucket bucket, String user) {
        return user != null && bucket.owner.equals(user);
    }

    /** Create/delete objects, change ACLs, delete the bucket. */
    public boolean canWrite(Models.Bucket bucket, String user) {
        return isOwner(bucket, user);
    }

    public boolean canList(Models.Bucket bucket, String user) {
        return isOwner(bucket, user) || bucket.acl == Models.Acl.PUBLIC_READ;
    }

    public boolean canRead(Models.Bucket bucket, Models.ObjectMeta object, String user) {
        return isOwner(bucket, user)
                || bucket.acl == Models.Acl.PUBLIC_READ
                || object.acl == Models.Acl.PUBLIC_READ;
    }
}
