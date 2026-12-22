package vacademy.io.media_service.security;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;
import org.springframework.web.util.UrlPathHelper;
import vacademy.io.common.auth.service.ClientAuthenticationService;
import vacademy.io.common.exceptions.VacademyException;

import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Uploads and file conversions on routes that are open in {@code WebSecurityConfig}.
 *
 * <ul>
 *   <li>Sign-in routes: {@code PUT /public/upload-file}, {@code /convert/doc-to-html},
 *       {@code /convert/ppt-to-pdf}, {@code /convert-presentations/**}. Every app that calls
 *       them is signed in; an anonymous caller (no bearer token, no signed internal client)
 *       is logged as {@code MEDIA_OPEN_ROUTE_WOULD_REFUSE route=... reason=anonymous} and,
 *       when enforcing, answered 401.</li>
 *   <li>{@code POST /public/get-signed-url} stays open (signed-out registration and sign-up
 *       forms upload through it), but an anonymous caller is limited per client address to
 *       {@code security.media.open-uploads.anonymous-per-hour} signed URLs an hour: logged as
 *       {@code reason=rate_limited}, answered 429 when enforcing.</li>
 * </ul>
 * Mode {@code security.media.open-uploads.mode}: {@code log} or {@code enforce} (default).
 */
@Slf4j
@Configuration
public class MediaOpenRouteGuard implements WebMvcConfigurer, HandlerInterceptor {

    static final String[] SIGN_IN_ROUTES = {
            "/media-service/public/upload-file",
            "/media-service/convert/doc-to-html",
            "/media-service/convert/ppt-to-pdf",
            "/media-service/convert/ppt-to-pdf/**",
            "/media-service/convert-presentations/**",
    };
    static final String SIGNED_URL_ROUTE = "/media-service/public/get-signed-url";

    private static final long WINDOW_MS = 60L * 60 * 1000;
    private static final int MAX_TRACKED_ADDRESSES = 50_000;

    private final boolean enforce;
    private final int anonymousPerHour;
    private final Map<String, long[]> windows = new ConcurrentHashMap<>();

    @Autowired(required = false)
    private ClientAuthenticationService clientAuthenticationService;

    @Autowired
    public MediaOpenRouteGuard(@Value("${security.media.open-uploads.mode:enforce}") String mode,
                               @Value("${security.media.open-uploads.anonymous-per-hour:120}") int anonymousPerHour) {
        this.enforce = "enforce".equals(mode == null ? "" : mode.trim().toLowerCase(Locale.ROOT));
        this.anonymousPerHour = anonymousPerHour;
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(this).addPathPatterns(SIGN_IN_ROUTES).addPathPatterns(SIGNED_URL_ROUTE);
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        if (HttpMethod.OPTIONS.matches(request.getMethod())) {
            return true;
        }
        if (signedIn() || isInternalClient(request)) {
            return true;
        }
        String route = routeName(request.getRequestURI());
        // The path is compared in its decoded form, the form the handler mapping uses.
        String path = decodedPath(request);
        if (path != null && path.startsWith(SIGNED_URL_ROUTE)) {
            if (!withinLimit(clientAddress(request), System.currentTimeMillis())) {
                log.warn("MEDIA_OPEN_ROUTE_WOULD_REFUSE route={} reason=rate_limited", route);
                if (enforce) {
                    throw new VacademyException(HttpStatus.TOO_MANY_REQUESTS,
                            "Too many uploads from this network. Please try again later.");
                }
            }
            return true;
        }
        log.warn("MEDIA_OPEN_ROUTE_WOULD_REFUSE route={} reason=anonymous", route);
        if (enforce) {
            throw new VacademyException(HttpStatus.UNAUTHORIZED, "Please sign in to upload or convert files");
        }
        return true;
    }

    /** Fixed one-hour window per address. Package-private for tests. */
    boolean withinLimit(String address, long now) {
        if (anonymousPerHour <= 0) {
            return true;
        }
        if (windows.size() > MAX_TRACKED_ADDRESSES) {
            windows.entrySet().removeIf(e -> now - e.getValue()[0] >= WINDOW_MS);
        }
        long[] w = windows.compute(address == null ? "-" : address, (k, v) -> {
            if (v == null || now - v[0] >= WINDOW_MS) {
                return new long[]{now, 1};
            }
            v[1]++;
            return v;
        });
        return w[1] <= anonymousPerHour;
    }

    private static boolean signedIn() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        return auth != null && auth.isAuthenticated() && !(auth instanceof AnonymousAuthenticationToken);
    }

    private boolean isInternalClient(HttpServletRequest request) {
        if (clientAuthenticationService == null) {
            return false;
        }
        try {
            return clientAuthenticationService.validateClient(
                    request.getHeader("clientName"), request.getHeader("Signature"));
        } catch (Exception e) {
            return false;
        }
    }

    /**
     * The address the ingress saw. X-Real-IP is set by the ingress from the connection; the
     * first X-Forwarded-For entry is whatever the client wrote, so it is not used here.
     */
    static String clientAddress(HttpServletRequest request) {
        String real = request.getHeader("X-Real-IP");
        if (real != null && !real.isBlank()) {
            return real.trim();
        }
        return request.getRemoteAddr();
    }

    /**
     * The request path within the application in its decoded form, the form the handler mapping
     * uses. Null when the path cannot be decoded.
     */
    static String decodedPath(HttpServletRequest request) {
        try {
            return UrlPathHelper.defaultInstance.getPathWithinApplication(request);
        } catch (IllegalArgumentException undecodable) {
            return null;
        }
    }

    static String routeName(String path) {
        if (path == null) {
            return "-";
        }
        String p = path.startsWith("/media-service/") ? path.substring("/media-service/".length()) : path;
        if (p.length() > 80) {
            p = p.substring(0, 80);
        }
        return p.matches("[A-Za-z0-9/_.-]+") ? p : "other";
    }
}
