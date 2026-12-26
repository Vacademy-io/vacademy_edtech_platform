package vacademy.io.auth_service.feature.auth.oauth_handoff;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Optional;

/**
 * One-time codes that stand in for the tokens on a social login's return URL. The tokens are
 * kept in Redis (shared by every auth-service replica) for {@link #TTL} under the SHA-256 of
 * the code, and handed out once: the first redeem deletes the entry, so a code read from a log,
 * a history entry or a Referer afterwards is worth nothing.
 */
@Component
public class OAuthHandoffCodeStore {

    private static final Logger log = LoggerFactory.getLogger(OAuthHandoffCodeStore.class);

    static final Duration TTL = Duration.ofSeconds(90);
    private static final String KEY_PREFIX = "auth:oauth-handoff:";
    private static final int CODE_BYTES = 32;
    private static final int MAX_CODE_LENGTH = 128;
    private static final char SEPARATOR = '\n';

    public record Tokens(String accessToken, String refreshToken) {
    }

    private final SecureRandom random = new SecureRandom();
    private final ObjectProvider<StringRedisTemplate> redis;

    public OAuthHandoffCodeStore(ObjectProvider<StringRedisTemplate> redis) {
        this.redis = redis;
    }

    /** A new code for these tokens, or empty when they could not be stored (the caller falls back). */
    public Optional<String> issue(String accessToken, String refreshToken) {
        if (accessToken == null || refreshToken == null) {
            return Optional.empty();
        }
        byte[] bytes = new byte[CODE_BYTES];
        random.nextBytes(bytes);
        String code = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        try {
            StringRedisTemplate template = redis.getIfAvailable();
            if (template == null) {
                return Optional.empty();
            }
            template.opsForValue().set(key(code), accessToken + SEPARATOR + refreshToken, TTL);
            return Optional.of(code);
        } catch (RuntimeException e) {
            log.warn("OAUTH_HANDOFF_STORE_FAILED {}", e.getClass().getSimpleName());
            return Optional.empty();
        }
    }

    /** The tokens for this code, once; empty for an unknown, expired or already used code. */
    public Optional<Tokens> redeem(String code) {
        if (code == null || code.isBlank() || code.length() > MAX_CODE_LENGTH) {
            return Optional.empty();
        }
        StringRedisTemplate template = redis.getIfAvailable();
        if (template == null) {
            return Optional.empty();
        }
        String key = key(code.trim());
        String value = template.opsForValue().get(key);
        // Only the caller whose delete removed the entry gets the tokens: two redeems of one
        // code at the same moment cannot both succeed.
        if (value == null || !Boolean.TRUE.equals(template.delete(key))) {
            return Optional.empty();
        }
        int split = value.indexOf(SEPARATOR);
        if (split <= 0) {
            return Optional.empty();
        }
        return Optional.of(new Tokens(value.substring(0, split), value.substring(split + 1)));
    }

    static String key(String code) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(code.getBytes(StandardCharsets.UTF_8));
            return KEY_PREFIX + HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
