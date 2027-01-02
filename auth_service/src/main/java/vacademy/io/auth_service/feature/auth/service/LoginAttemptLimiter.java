package vacademy.io.auth_service.feature.auth.service;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import vacademy.io.common.exceptions.VacademyException;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.HexFormat;
import java.util.Locale;
import java.util.function.LongSupplier;

/**
 * Limits repeated failed password sign-ins for one account. After {@code max-failures} wrong
 * passwords inside {@code window}, further password sign-ins for that username are held for
 * {@code lock}. A successful sign-in clears the count.
 *
 * <p>Keyed by the normalised username only (trimmed, lower-case). The institute is deliberately
 * not part of the key: the password check does not depend on it, so including it would let the
 * same account be tried once per institute id.
 *
 * <p>Counts are kept per pod. With several pods behind the load balancer the effective ceiling is
 * the limit times the pod count, which still turns an unbounded loop into a slow one.
 *
 * <p>{@code security.login-throttle.mode}:
 * <ul>
 * <li>{@code log} - count and write {@code LOGIN_THROTTLE_WOULD_REFUSE} when a sign-in
 * would have been held, but let it through;</li>
 * <li>{@code enforce} (default) - refuse held sign-ins with HTTP 429;</li>
 * <li>{@code off} - do nothing.</li>
 * </ul>
 */
@Component
public class LoginAttemptLimiter {

    private static final Logger log = LoggerFactory.getLogger(LoginAttemptLimiter.class);

    public static final String REFUSED_MESSAGE = "Too many attempts, try again in 15 minutes";
    private static final int MAX_TRACKED_KEYS = 200_000;

    public enum Mode { LOG, ENFORCE, OFF }

    private final Mode mode;
    private final int maxFailures;
    private final long windowMs;
    private final long lockMs;
    private final LongSupplier clock;
    private final Cache<String, Attempts> attempts;

    private static final class Attempts {
        private long windowStart;
        private int failures;
        private long lockedUntil;
    }

    @Autowired
    public LoginAttemptLimiter(
            @Value("${security.login-throttle.mode:enforce}") String mode,
            @Value("${security.login-throttle.max-failures:10}") int maxFailures,
            @Value("${security.login-throttle.window-minutes:15}") long windowMinutes,
            @Value("${security.login-throttle.lock-minutes:15}") long lockMinutes) {
        this(parseMode(mode), maxFailures, Duration.ofMinutes(windowMinutes), Duration.ofMinutes(lockMinutes),
                System::currentTimeMillis);
    }

    LoginAttemptLimiter(Mode mode, int maxFailures, Duration window, Duration lock, LongSupplier clock) {
        this.mode = mode;
        this.maxFailures = Math.max(1, maxFailures);
        this.windowMs = window.toMillis();
        this.lockMs = lock.toMillis();
        this.clock = clock;
        long keepMs = Math.max(windowMs, lockMs);
        this.attempts = Caffeine.newBuilder()
                .maximumSize(MAX_TRACKED_KEYS)
                .expireAfterAccess(Duration.ofMillis(keepMs))
                .ticker(() -> clock.getAsLong() * 1_000_000L)
                .build();
    }

    static Mode parseMode(String value) {
        if (value == null) {
            return Mode.LOG;
        }
        return switch (value.trim().toLowerCase(Locale.ROOT)) {
            case "enforce" -> Mode.ENFORCE;
            case "off" -> Mode.OFF;
            default -> Mode.LOG;
        };
    }

    public Mode mode() {
        return mode;
    }

    /**
     * Called before the password is checked.
     *
     * @throws VacademyException HTTP 429 in enforce mode while the username is held.
     */
    public void checkAllowed(String username) {
        if (mode == Mode.OFF) {
            return;
        }
        String key = key(username);
        if (key == null) {
            return;
        }
        Attempts a = attempts.getIfPresent(key);
        if (a == null) {
            return;
        }
        int failures;
        synchronized (a) {
            if (a.lockedUntil <= clock.getAsLong()) {
                return;
            }
            failures = a.failures;
        }
        if (mode == Mode.ENFORCE) {
            log.warn("LOGIN_THROTTLE_REFUSED user={} attempts={}", hash(key), failures);
            throw new VacademyException(HttpStatus.TOO_MANY_REQUESTS, REFUSED_MESSAGE);
        }
        log.warn("LOGIN_THROTTLE_WOULD_REFUSE user={} attempts={}", hash(key), failures);
    }

    /** Called when the password was wrong (or the username unknown). */
    public void recordFailure(String username) {
        if (mode == Mode.OFF) {
            return;
        }
        String key = key(username);
        if (key == null) {
            return;
        }
        long now = clock.getAsLong();
        Attempts a = attempts.get(key, k -> {
            Attempts fresh = new Attempts();
            fresh.windowStart = now;
            return fresh;
        });
        synchronized (a) {
            if (a.lockedUntil > now) {
                // Already held: keep counting for the log line, but do not extend the hold.
                a.failures++;
                return;
            }
            if (a.lockedUntil != 0 || now - a.windowStart >= windowMs) {
                a.windowStart = now;
                a.failures = 0;
                a.lockedUntil = 0;
            }
            a.failures++;
            if (a.failures >= maxFailures) {
                a.lockedUntil = now + lockMs;
            }
        }
    }

    /** Called after a correct password: the account starts with a clean count. */
    public void recordSuccess(String username) {
        if (mode == Mode.OFF) {
            return;
        }
        String key = key(username);
        if (key != null) {
            attempts.invalidate(key);
        }
    }

    static String key(String username) {
        if (!StringUtils.hasText(username)) {
            return null;
        }
        return username.trim().toLowerCase(Locale.ROOT);
    }

    /** A short, stable, non-reversible tag for log lines: never the raw e-mail or phone. */
    static String hash(String key) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(key.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest, 0, 6);
        } catch (NoSuchAlgorithmException e) {
            return "unavailable";
        }
    }
}
