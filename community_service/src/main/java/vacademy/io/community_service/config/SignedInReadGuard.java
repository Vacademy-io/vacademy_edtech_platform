package vacademy.io.community_service.config;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * Routes that are open in the security config but only called by signed-in staff screens: the
 * content-structure reads, a deck by id, and starting a live session. The audience routes
 * ({@code /engage/learner/**}) are not here: the audience joins without an account.
 * <p>
 * {@code security.community-reads.mode}: {@code log} writes
 * {@code COMMUNITY_READ_WOULD_REFUSE} for a caller who is not signed in, {@code enforce} (default)
 * answers 401, {@code off} skips the check.
 */
@Slf4j
@Component
public class SignedInReadGuard implements HandlerInterceptor, WebMvcConfigurer {

    static final String[] PATHS = {
            "/community-service/subject/**",
            "/community-service/chapter/**",
            "/community-service/presentation/get-presentation",
            "/community-service/engage/admin/create",
            "/community-service/engage/admin/v2/create"
    };

    private final String mode;

    public SignedInReadGuard(@Value("${security.community-reads.mode:enforce}") String mode) {
        this.mode = mode == null ? "enforce" : mode.trim();
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(this).addPathPatterns(PATHS);
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        if ("off".equalsIgnoreCase(mode) || "OPTIONS".equalsIgnoreCase(request.getMethod()) || signedIn()) {
            return true;
        }
        boolean enforce = "enforce".equalsIgnoreCase(mode);
        log.warn("{}: reason=anonymous {} {}",
                enforce ? "COMMUNITY_READ_REFUSED" : "COMMUNITY_READ_WOULD_REFUSE",
                request.getMethod(), request.getRequestURI());
        if (enforce) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "UNAUTHENTICATED");
        }
        return true;
    }

    private static boolean signedIn() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        return auth != null && auth.isAuthenticated() && !(auth instanceof AnonymousAuthenticationToken);
    }
}
