package vacademy.io.admin_core_service.features.health.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import vacademy.io.admin_core_service.core.security.DecodedRequestPath;

import java.io.IOException;

/**
 * The diagnostics under /admin-core-service/health (database pools, slow queries, the service
 * mesh) are for the cluster: probes use /actuator/health and the community-service diagnostics
 * call these routes pod-to-pod. A request that came in through the ingress (it carries
 * X-Forwarded-For / X-Real-IP, which the ingress always sets) is an outside caller.
 *
 * <p>{@code security.health-diagnostics.mode} (env SECURITY_HEALTH_DIAGNOSTICS_MODE):
 * {@code log} answers as before and logs HEALTH_DIAGNOSTICS_WOULD_REFUSE path=...;
 * {@code enforce} (default) answers outside callers 404. /health/ping stays open either way.
 */
@Component
public class HealthDiagnosticsAccessFilter extends OncePerRequestFilter {

    private static final Logger log = LoggerFactory.getLogger(HealthDiagnosticsAccessFilter.class);
    static final String PREFIX = "/admin-core-service/health/";

    private final boolean enforce;

    public HealthDiagnosticsAccessFilter(@Value("${security.health-diagnostics.mode:enforce}") String mode) {
        this.enforce = "enforce".equalsIgnoreCase(mode == null ? "" : mode.trim());
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        // The path is read in its decoded form, the form the handler mapping uses. One that cannot
        // be read is not left out.
        String path = DecodedRequestPath.of(request);
        return path != null && (!path.startsWith(PREFIX) || path.equals(PREFIX + "ping"));
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        boolean outside = request.getHeader("X-Forwarded-For") != null || request.getHeader("X-Real-IP") != null;
        if (!outside) {
            chain.doFilter(request, response);
            return;
        }
        String path = request.getRequestURI().replaceAll("[\\p{Cntrl}\\s]+", "_");
        if (!enforce) {
            log.warn("HEALTH_DIAGNOSTICS_WOULD_REFUSE path={}", path);
            chain.doFilter(request, response);
            return;
        }
        log.info("HEALTH_DIAGNOSTICS_REFUSED path={}", path);
        response.sendError(HttpServletResponse.SC_NOT_FOUND);
    }
}
