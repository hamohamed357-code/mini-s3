import com.sun.net.httpserver.HttpExchange;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.Base64;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;

/**
 * Authentication: user registration, login (Bearer tokens) and HTTP Basic auth.
 * Passwords are never stored in plain text (PBKDF2 + random salt).
 */
public class AuthService {
    public static final long TOKEN_TTL_SECONDS = 24 * 3600;
    private static final int ITERATIONS = 20000;

    private static class Token {
        final String username;
        final long expiresAt;

        Token(String username, long expiresAt) {
            this.username = username;
            this.expiresAt = expiresAt;
        }
    }

    private final MetadataDB db;
    private final SecureRandom random = new SecureRandom();
    private final Map<String, Token> tokens = new ConcurrentHashMap<>();

    public AuthService(MetadataDB db) {
        this.db = db;
    }

    public void register(String username, String password) {
        if (!username.matches("[A-Za-z0-9_.-]{3,32}")) {
            throw new ApiException(400, "Username must be 3-32 characters: letters, digits, '_', '.', '-'");
        }
        if (password.length() < 6) {
            throw new ApiException(400, "Password must be at least 6 characters");
        }
        byte[] salt = new byte[16];
        random.nextBytes(salt);
        Models.User user = new Models.User(username, salt, hash(password, salt), Instant.now().toString());
        if (!db.addUser(user)) {
            throw new ApiException(409, "Username already exists");
        }
    }

    /** Verifies credentials and returns a new Bearer token. */
    public String login(String username, String password) {
        verify(username, password);
        byte[] raw = new byte[32];
        random.nextBytes(raw);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(raw);
        tokens.put(token, new Token(username, System.currentTimeMillis() + TOKEN_TTL_SECONDS * 1000));
        return token;
    }

    /**
     * Reads the Authorization header.
     * Returns the username, or null if the request has no credentials (anonymous).
     * Throws 401 if credentials are present but invalid.
     */
    public String authenticate(HttpExchange ex) {
        String header = ex.getRequestHeaders().getFirst("Authorization");
        if (header == null || header.trim().isEmpty()) return null;

        if (header.regionMatches(true, 0, "Bearer ", 0, 7)) {
            String t = header.substring(7).trim();
            Token token = tokens.get(t);
            if (token == null || token.expiresAt < System.currentTimeMillis()) {
                tokens.remove(t);
                throw new ApiException(401, "Invalid or expired token");
            }
            return token.username;
        }

        if (header.regionMatches(true, 0, "Basic ", 0, 6)) {
            String decoded;
            try {
                decoded = new String(Base64.getDecoder().decode(header.substring(6).trim()), StandardCharsets.UTF_8);
            } catch (IllegalArgumentException e) {
                throw new ApiException(401, "Invalid Basic credentials");
            }
            int idx = decoded.indexOf(':');
            if (idx < 0) throw new ApiException(401, "Invalid Basic credentials");
            String username = decoded.substring(0, idx);
            verify(username, decoded.substring(idx + 1));
            return username;
        }

        throw new ApiException(401, "Unsupported Authorization scheme (use Bearer or Basic)");
    }

    private void verify(String username, String password) {
        Models.User user = db.getUser(username);
        byte[] computed = hash(password, user != null ? user.salt : new byte[16]);
        if (user == null || !MessageDigest.isEqual(computed, user.hash)) {
            throw new ApiException(401, "Invalid username or password");
        }
    }

    private static byte[] hash(String password, byte[] salt) {
        try {
            PBEKeySpec spec = new PBEKeySpec(password.toCharArray(), salt, ITERATIONS, 256);
            return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded();
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }
}
