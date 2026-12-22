package vacademy.io.notification_service.config;

import io.jsonwebtoken.Claims;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.HandlerInterceptor;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.auth.service.JwtService;

import java.util.Collection;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Staff check for the WhatsApp inbox, chatbot flow, message template and e-mail sending screens.
 * <p>
 * The caller must hold a role other than a learner role (STUDENT / PARENT / GUARDIAN) in at
 * least one institute, and, when the request names an {@code instituteId}, in that institute.
 * Institutes are read from the signed token's per-institute roles, so it works whether or not the
 * {@code clientId} header is sent; roles loaded for the {@code clientId} header count too.
 * Platform super admins pass.
 * <p>
 * {@code notification.staff-screens.guard}: {@code enforce} (default) refuses, {@code log} only
 * logs what would be refused, {@code off} skips the check.
 */
@Slf4j
@Component
public class StaffScreenGuard implements HandlerInterceptor {

    static final String[] PATHS = {
            "/notification-service/v1/inbox/**",
            "/notification-service/v1/chatbot-flow/**",
            "/notification-service/v1/templates/**",
            "/notification-service/v1/whatsapp-templates/**",
            "/notification-service/v1/email-sending/**",
            "/notification-service/v1/email-verification/**",
    };

    private static final Set<String> LEARNER_ROLE_NAMES = Set.of("STUDENT", "PARENT", "GUARDIAN");
    private static final String STAFF_INSTITUTES = StaffScreenGuard.class.getName() + ".institutes";

    @Value("${notification.staff-screens.guard:enforce}")
    private String mode = "enforce";

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        if ("OPTIONS".equalsIgnoreCase(request.getMethod()) || "off".equalsIgnoreCase(mode)) {
            return true;
        }
        CustomUserDetails user = currentUser();
        if (user != null && InstituteStaffAccess.isPlatformSuperAdmin(user)) {
            return true;
        }
        Set<String> institutes = user == null ? Set.of()
                : staffInstitutes(user, request.getHeader("clientId"), claimedRoles(request));
        request.setAttribute(STAFF_INSTITUTES, institutes);
        for (String named : namedInstitutes(request)) {
            String reason = refusal(user, institutes, named);
            if (reason != null) {
                refuse(request, user, reason, named);
            }
        }
        return true;
    }

    /**
     * For an institute that arrives in the request body: the caller must be staff of it.
     * Call from the handler, after {@link #preHandle} has run for the request.
     */
    public void requireInstitute(HttpServletRequest request, String instituteId) {
        if ("off".equalsIgnoreCase(mode)) {
            return;
        }
        Object saved = request.getAttribute(STAFF_INSTITUTES);
        if (!(saved instanceof Set<?> institutes)) {
            return; // super admin (or the interceptor did not run for this path)
        }
        if (instituteId != null && !instituteId.isBlank() && !institutes.contains(instituteId.trim())) {
            refuse(request, currentUser(), "NOT_STAFF_OF_INSTITUTE", instituteId);
        }
    }

    /** Platform-wide operations: platform super admins only. */
    public void requirePlatformAdmin(HttpServletRequest request) {
        if ("off".equalsIgnoreCase(mode)) {
            return;
        }
        CustomUserDetails user = currentUser();
        if (user == null || !InstituteStaffAccess.isPlatformSuperAdmin(user)) {
            refuse(request, user, "PLATFORM_ADMIN_REQUIRED", null);
        }
    }

    /** The institute in the query and the one in the path; a single null when neither is there. */
    static java.util.List<String> namedInstitutes(HttpServletRequest request) {
        java.util.List<String> named = new java.util.ArrayList<>();
        named.add(request.getParameter("instituteId"));
        if (request.getAttribute(org.springframework.web.servlet.HandlerMapping.URI_TEMPLATE_VARIABLES_ATTRIBUTE)
                instanceof Map<?, ?> path && path.get("instituteId") != null) {
            named.add(path.get("instituteId").toString());
        }
        return named;
    }

    /** Null when allowed, else the reason. */
    static String refusal(CustomUserDetails user, Set<String> staffInstitutes, String instituteId) {
        if (user == null || user.getUserId() == null) {
            return "UNAUTHENTICATED";
        }
        if (staffInstitutes.isEmpty()) {
            return "STAFF_REQUIRED";
        }
        if (instituteId != null && !instituteId.isBlank() && !staffInstitutes.contains(instituteId.trim())) {
            return "NOT_STAFF_OF_INSTITUTE";
        }
        return null;
    }

    /** Institutes in which the caller holds a role other than a learner role. */
    static Set<String> staffInstitutes(CustomUserDetails user, String clientId, Map<String, Object> claimedRoles) {
        Set<String> institutes = new HashSet<>();
        if (claimedRoles != null) {
            for (Map.Entry<String, Object> entry : claimedRoles.entrySet()) {
                if (entry.getValue() instanceof Map<?, ?> perInstitute
                        && hasStaffRole(perInstitute.get("roles"))) {
                    institutes.add(entry.getKey());
                }
            }
        }
        if (clientId != null && !clientId.isBlank() && InstituteStaffAccess.isStaff(user)) {
            institutes.add(clientId.trim());
        }
        return institutes;
    }

    private static boolean hasStaffRole(Object roles) {
        if (!(roles instanceof Collection<?> names)) {
            return false;
        }
        for (Object name : names) {
            if (name != null && !name.toString().isBlank()
                    && !LEARNER_ROLE_NAMES.contains(name.toString().trim().toUpperCase(Locale.ROOT))) {
                return true;
            }
        }
        return false;
    }

    @SuppressWarnings("unchecked")
    static Map<String, Object> claimedRoles(HttpServletRequest request) {
        String header = request.getHeader("Authorization");
        if (header == null || !header.startsWith("Bearer ")) {
            return null;
        }
        try {
            Claims claims = JwtService.parseSignedClaims(header.substring(7));
            Object roles = claims.get("authorities");
            return roles instanceof Map<?, ?> map ? (Map<String, Object>) map : null;
        } catch (Exception e) {
            return null;
        }
    }

    private static CustomUserDetails currentUser() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        return auth != null && auth.getPrincipal() instanceof CustomUserDetails user ? user : null;
    }

    private void refuse(HttpServletRequest request, CustomUserDetails user, String reason, String instituteId) {
        String userId = user == null ? null : user.getUserId();
        if ("log".equalsIgnoreCase(mode)) {
            log.warn("STAFF_SCREEN_WOULD_REFUSE: reason={} user={} institute={} {} {}",
                    reason, userId, instituteId, request.getMethod(), request.getRequestURI());
            return;
        }
        log.warn("STAFF_SCREEN_REFUSED: reason={} user={} institute={} {} {}",
                reason, userId, instituteId, request.getMethod(), request.getRequestURI());
        throw new ResponseStatusException(
                "UNAUTHENTICATED".equals(reason) ? HttpStatus.UNAUTHORIZED : HttpStatus.FORBIDDEN, reason);
    }
}
