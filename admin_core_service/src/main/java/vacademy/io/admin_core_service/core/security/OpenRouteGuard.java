package vacademy.io.admin_core_service.core.security;

import jakarta.servlet.http.HttpServletRequest;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.auth.service.ClientAuthenticationService;
import vacademy.io.common.exceptions.VacademyException;

import java.util.Locale;

/**
 * Staged restrictions for routes that are open (permitAll) in ApplicationSecurityConfig.
 *
 * <p>{@code security.open-routes.mode}: {@code log} writes
 * {@code OPEN_ROUTE_WOULD_REFUSE route=... reason=... institute=...} and lets the request
 * through; {@code enforce} (default) applies the restriction. Only ids are logged, never emails
 * or phones.
 */
@Slf4j
@Component
public class OpenRouteGuard {

    private final boolean enforce;

    @Autowired(required = false)
    private ClientAuthenticationService clientAuthenticationService;

    @Autowired
    public OpenRouteGuard(@Value("${security.open-routes.mode:enforce}") String mode) {
        this.enforce = "enforce".equals(mode == null ? "" : mode.trim().toLowerCase(Locale.ROOT));
    }

    public boolean isEnforcing() {
        return enforce;
    }

    /**
     * Records a request the restriction would refuse. Returns true when the caller must
     * apply the restriction (enforce mode), false while only logging.
     */
    public boolean wouldRefuse(String route, String reason, String instituteId) {
        log.warn("OPEN_ROUTE_WOULD_REFUSE route={} reason={} institute={}", route, reason, safe(instituteId));
        return enforce;
    }

    /** {@link #wouldRefuse}, answering 403 when enforcing. */
    public void refuseOrLog(String route, String reason, String instituteId) {
        if (wouldRefuse(route, reason, instituteId)) {
            throw new VacademyException(HttpStatus.FORBIDDEN, "Not allowed");
        }
    }

    /** The signed-in user on this request (a bearer token sent to an open route), or null. */
    public CustomUserDetails signedInUser() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth != null && auth.isAuthenticated() && auth.getPrincipal() instanceof CustomUserDetails user) {
            return user;
        }
        return null;
    }

    /** A service-to-service call carrying valid client credentials. */
    public boolean isInternalClient(HttpServletRequest request) {
        if (request == null || clientAuthenticationService == null) {
            return false;
        }
        try {
            return clientAuthenticationService.validateClient(
                    request.getHeader("clientName"), request.getHeader("Signature"));
        } catch (Exception e) {
            return false;
        }
    }

    private static String safe(String id) {
        if (id == null || id.isBlank()) {
            return "-";
        }
        return id.matches("[A-Za-z0-9_-]{1,64}") ? id : "invalid";
    }
}
