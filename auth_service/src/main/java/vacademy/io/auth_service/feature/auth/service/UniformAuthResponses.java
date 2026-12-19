package vacademy.io.auth_service.feature.auth.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Whether the sign-in, code and forgot-password routes answer the same way for an unknown
 * account as for a known one.
 *
 * <p>Off by default ({@code security.auth.uniform-responses=false}, env
 * {@code SECURITY_AUTH_UNIFORM_RESPONSES}): every route keeps its current answers. On, a code or
 * password mail request gets {@link #CODE_SENT} / {@link #PASSWORD_MAIL_SENT} with HTTP 200 whether
 * or not the account exists, and is only sent when it does.
 *
 * <p>Either way, every unknown account asked for is logged as {@code AUTH_UNKNOWN_ACCOUNT route=...}
 * (never the username, email or phone), so real users hitting the generic answer can be counted
 * before the switch is turned on.
 */
@Component
public class UniformAuthResponses {

    private static final Logger log = LoggerFactory.getLogger(UniformAuthResponses.class);

    /** Frontends recognise the uniform answers by this opening; keep it in step with them. */
    public static final String PREFIX = "If an account exists for these details, ";
    public static final String CODE_SENT = PREFIX + "we've sent a code.";
    public static final String PASSWORD_MAIL_SENT = PREFIX + "we've sent an email with the sign-in details.";

    private final boolean enabled;
    private final long minMillis;

    public UniformAuthResponses(
            @Value("${security.auth.uniform-responses:false}") boolean enabled,
            @Value("${security.auth.uniform-responses-min-millis:600}") long minMillis) {
        this.enabled = enabled;
        this.minMillis = Math.max(0, minMillis);
    }

    public boolean enabled() {
        return enabled;
    }

    /** Null-safe: a caller built without this bean (unit tests) behaves as switched off. */
    public static boolean isOn(UniformAuthResponses responses) {
        return responses != null && responses.enabled();
    }

    /** One line per unknown account asked for. Route names only: no identifiers. */
    public static void logUnknownAccount(String route) {
        log.info("AUTH_UNKNOWN_ACCOUNT route={}", route);
    }

    /**
     * With the switch on, holds the answer until at least the configured floor has passed since
     * {@code startNanos}, so "nothing to send" does not come back visibly faster than a real send.
     * Does nothing with the switch off.
     */
    public void padSince(long startNanos) {
        if (!enabled || minMillis == 0) return;
        long elapsedMillis = (System.nanoTime() - startNanos) / 1_000_000L;
        long wait = minMillis - elapsedMillis;
        if (wait <= 0) return;
        try {
            Thread.sleep(wait);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
