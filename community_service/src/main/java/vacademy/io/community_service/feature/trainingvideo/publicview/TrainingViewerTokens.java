package vacademy.io.community_service.feature.trainingvideo.publicview;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.Base64;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * The pass a visitor of the public training page gets after proving their email with a code.
 * It is not a login: it opens only the read-only training video list, for {@link #LIFETIME_DAYS}.
 *
 * <p>Format {@code v1.<email b64url>.<expiry epoch seconds>.<HMAC-SHA256 b64url>}. Stateless, so
 * every pod accepts what any pod issued, as long as they share the key.
 */
public final class TrainingViewerTokens {

    public static final long LIFETIME_DAYS = 30;
    private static final String VERSION = "v1";
    private static final Base64.Encoder ENC = Base64.getUrlEncoder().withoutPadding();
    private static final Base64.Decoder DEC = Base64.getUrlDecoder();

    private final byte[] key;

    /** @param secret any server-side secret; it is hashed with a label so it is never used as-is. */
    public TrainingViewerTokens(String secret) {
        if (secret == null || secret.isBlank()) {
            throw new IllegalArgumentException("A secret is needed to sign training viewer tokens");
        }
        this.key = sha256("training-viewer-token:" + secret);
    }

    public record Issued(String token, Instant expiresAt) {
    }

    public Issued issue(String email, Instant now) {
        Instant expiresAt = now.plusSeconds(LIFETIME_DAYS * 24 * 3600);
        String body = VERSION + "." + ENC.encodeToString(email.getBytes(StandardCharsets.UTF_8)) + "."
                + expiresAt.getEpochSecond();
        return new Issued(body + "." + sign(body), expiresAt);
    }

    /** The email the token was issued to, or null when it is malformed, forged or expired. */
    public String verify(String token, Instant now) {
        if (token == null || token.length() > 1024) {
            return null;
        }
        String[] parts = token.trim().split("\\.");
        if (parts.length != 4 || !VERSION.equals(parts[0])) {
            return null;
        }
        String body = parts[0] + "." + parts[1] + "." + parts[2];
        byte[] expected = sign(body).getBytes(StandardCharsets.US_ASCII);
        if (!MessageDigest.isEqual(expected, parts[3].getBytes(StandardCharsets.US_ASCII))) {
            return null;
        }
        try {
            if (Long.parseLong(parts[2]) < now.getEpochSecond()) {
                return null;
            }
            return new String(DEC.decode(parts[1]), StandardCharsets.UTF_8);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private String sign(String body) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key, "HmacSHA256"));
            return ENC.encodeToString(mac.doFinal(body.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException("HmacSHA256 unavailable", e);
        }
    }

    private static byte[] sha256(String value) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
        } catch (Exception e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }
}
