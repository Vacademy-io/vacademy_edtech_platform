package vacademy.io.auth_service.feature.login_link.service;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import vacademy.io.auth_service.feature.panel.service.PanelIps;
import vacademy.io.common.exceptions.VacademyException;

import java.time.Duration;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * How many emailed codes may be asked for per username and per network in 10 minutes, counted per
 * pod and before the username is looked up, so the answer says nothing about the account.
 * Modes: off, log, enforce (default); see security.link-otp.limit.* in application.properties.
 */
@Slf4j
@Component
public class LinkOtpLimiter {

    private static final Duration WINDOW = Duration.ofMinutes(10);

    private final String mode;
    private final int perUsername;
    private final int perIp;
    // Written once per key, so a window ends 10 minutes after its first request.
    private final Cache<String, AtomicInteger> counts =
            Caffeine.newBuilder().expireAfterWrite(WINDOW).maximumSize(100_000).build();

    public LinkOtpLimiter(@Value("${security.link-otp.limit.mode:enforce}") String mode,
                          @Value("${security.link-otp.limit.per-username:5}") int perUsername,
                          @Value("${security.link-otp.limit.per-ip:200}") int perIp) {
        this.mode = mode == null ? "" : mode.trim().toLowerCase(Locale.ROOT);
        this.perUsername = perUsername;
        this.perIp = perIp;
    }

    public void check(String username, String ip) {
        if ("off".equals(mode)) {
            return;
        }
        count("ip", PanelIps.limitKey(ip), perIp);
        String name = username.trim().toLowerCase(Locale.ROOT);
        // No account has a longer username; a cut key keeps the counts small in memory.
        count("username", name.length() > 255 ? name.substring(0, 255) : name, perUsername);
    }

    private void count(String kind, String key, int limit) {
        int count = counts.get(kind + ":" + key, k -> new AtomicInteger()).incrementAndGet();
        if (count <= limit) {
            return;
        }
        boolean refuse = "enforce".equals(mode);
        log.warn("{} kind={} count={} limit={}", refuse ? "LINK_OTP_LIMIT_REFUSED" : "LINK_OTP_LIMIT_WOULD_REFUSE",
                kind, count, limit);
        if (refuse) {
            throw new VacademyException(HttpStatus.TOO_MANY_REQUESTS,
                    "Too many codes requested. Please try again in a few minutes.");
        }
    }
}
