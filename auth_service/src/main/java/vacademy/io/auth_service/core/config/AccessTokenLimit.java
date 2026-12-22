package vacademy.io.auth_service.core.config;

import jakarta.annotation.PostConstruct;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import vacademy.io.common.auth.service.JwtService;

import java.net.URI;
import java.util.Arrays;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Keeps access tokens short for clients that renew them on their own.
 *
 * <p>{@code auth.logins.short-access-hours}: 0 (default) = no limit beyond the usual lifetime.
 * {@code auth.logins.short-access-origins}: comma-separated hosts it applies to, or {@code *} for
 * everyone except an installed app that does not say it can renew ({@code X-Client-Renews: 1}).
 * Such an app runs on a local origin and older versions send the user back to sign-in when the
 * access token runs out, so they keep the long one until they are updated.
 */
@Component
public class AccessTokenLimit {

    public static final String RENEWS_HEADER = "X-Client-Renews";
    /** Set on the return of a sign-in with Google and the like, from the portal's state: that redirect carries no origin. */
    public static final String RENEWS_ATTRIBUTE = "auth.client.renews";

    private final long hours;
    private final Set<String> hosts;

    public AccessTokenLimit(@Value("${auth.logins.short-access-hours:0}") long hours,
                            @Value("${auth.logins.short-access-origins:}") String origins) {
        this.hours = hours;
        this.hosts = Arrays.stream((origins == null ? "" : origins).split(","))
                .map(h -> h.trim().toLowerCase(Locale.ROOT)).filter(h -> !h.isEmpty()).collect(Collectors.toSet());
    }

    @PostConstruct
    void install() {
        JwtService.limitAccessTokens(this::limitMillis);
    }

    long limitMillis() {
        if (hours <= 0) {
            return Long.MAX_VALUE;
        }
        HttpServletRequest request = RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes a
                ? a.getRequest() : null;
        return appliesTo(request) ? hours * 3_600_000L : Long.MAX_VALUE;
    }

    private boolean appliesTo(HttpServletRequest request) {
        String origin = request == null ? null : request.getHeader("Origin");
        String host = hostOf(origin);
        if (!hosts.contains("*")) {
            return host != null && hosts.contains(host);
        }
        if (request == null) {
            return true;
        }
        if (routedPath(request).startsWith("/login/oauth2")) {
            return Boolean.TRUE.equals(request.getAttribute(RENEWS_ATTRIBUTE));
        }
        if (!StringUtils.hasText(origin) || "1".equals(request.getHeader(RENEWS_HEADER))) {
            return true;
        }
        return host != null && !isInstalledApp(origin, host);
    }

    /** The path in its decoded form, as the container gives it: the form the return of a sign-in is matched in. */
    private static String routedPath(HttpServletRequest request) {
        String servletPath = request.getServletPath() == null ? "" : request.getServletPath();
        String pathInfo = request.getPathInfo();
        return pathInfo == null ? servletPath : servletPath + pathInfo;
    }

    private static boolean isInstalledApp(String origin, String host) {
        return host.equals("localhost") || !origin.toLowerCase(Locale.ROOT).startsWith("https://");
    }

    private static String hostOf(String origin) {
        try {
            String host = StringUtils.hasText(origin) ? URI.create(origin.trim()).getHost() : null;
            return host == null ? null : host.toLowerCase(Locale.ROOT);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
