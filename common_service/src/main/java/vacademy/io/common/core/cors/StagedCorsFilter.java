package vacademy.io.common.core.cors;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.cors.CorsUtils;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Sits in front of a service's own CORS handling and checks the Origin of cross-origin requests
 * against {@link PlatformOriginPolicy}. Staged by CORS_STRICT_MODE:
 * <ul>
 *   <li>{@code log} (default): nothing changes; an origin that enforce mode would refuse is
 *       logged as CORS_WOULD_REFUSE, at most once per origin per hour. Hosts that still need the
 *       institute-domain lookup are looked up in the background, so no request waits.</li>
 *   <li>{@code enforce}: such a request is answered 403 before it reaches the service, as
 *       Spring answers a CORS request its configuration does not allow.</li>
 * </ul>
 * Same-origin requests and requests without an Origin header are never touched.
 */
public class StagedCorsFilter extends OncePerRequestFilter {

    private static final Logger log = LoggerFactory.getLogger(StagedCorsFilter.class);

    private static final long LOG_INTERVAL_MS = 60 * 60 * 1000L;
    private static final int LOG_MAX_ENTRIES = 10_000;
    private static final int MAX_LOGGED_LENGTH = 200;

    private final PlatformOriginPolicy policy;
    private final boolean enforce;
    private final Map<String, Long> loggedAt = new ConcurrentHashMap<>();

    public StagedCorsFilter(PlatformOriginPolicy policy, String mode) {
        this.policy = policy;
        this.enforce = "enforce".equalsIgnoreCase(mode == null ? "" : mode.trim());
        log.info("CORS origin check in {} mode", this.enforce ? "enforce" : "log");
    }

    public boolean isEnforcing() {
        return enforce;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String origin = request.getHeader("Origin");
        if (origin == null || !isCrossOrigin(request)) {
            chain.doFilter(request, response);
            return;
        }
        if (!enforce) {
            Optional<Boolean> quick = policy.quickDecision(origin);
            if (quick.isEmpty()) {
                policy.lookUpLater(origin);
            } else if (!quick.get()) {
                logOnce("CORS_WOULD_REFUSE", origin, request.getRequestURI());
            }
            chain.doFilter(request, response);
            return;
        }
        if (policy.isAllowed(origin)) {
            chain.doFilter(request, response);
            return;
        }
        logOnce("CORS_REFUSED", origin, request.getRequestURI());
        response.setStatus(HttpServletResponse.SC_FORBIDDEN);
        response.addHeader("Vary", "Origin");
        response.getWriter().write("Invalid CORS request");
    }

    private static boolean isCrossOrigin(HttpServletRequest request) {
        try {
            return CorsUtils.isCorsRequest(request);
        } catch (RuntimeException unparsableOrigin) {
            return true;
        }
    }

    private void logOnce(String event, String origin, String path) {
        String key = origin.trim().toLowerCase(Locale.ROOT);
        long now = System.currentTimeMillis();
        Long last = loggedAt.get(key);
        if (last != null && now - last < LOG_INTERVAL_MS) {
            return;
        }
        if (loggedAt.size() >= LOG_MAX_ENTRIES) {
            loggedAt.clear();
        }
        loggedAt.put(key, now);
        log.info("{} origin={} path={}", event, clean(origin), clean(path));
    }

    /** One line, bounded, no control characters: the values come from the request. */
    static String clean(String value) {
        if (value == null) {
            return "-";
        }
        String oneLine = value.replaceAll("[\\p{Cntrl}\\s]+", "_");
        return oneLine.length() > MAX_LOGGED_LENGTH ? oneLine.substring(0, MAX_LOGGED_LENGTH) : oneLine;
    }
}
