package vacademy.io.notification_service.config;

import jakarta.servlet.http.HttpServletRequest;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import vacademy.io.common.auth.model.CustomUserDetails;

import java.util.Set;

/**
 * Who may read or change which WhatsApp channel belongs to which institute, and register webhooks:
 * staff of that institute (any role there other than a learner role), or a platform super admin.
 * Institutes come from the signed token's per-institute roles and from the roles loaded for the
 * {@code clientId} header.
 * <p>
 * {@code notification.channel-setup.mode}: {@code log} only logs what would be refused
 * ({@code CHANNEL_SETUP_WOULD_REFUSE}), {@code enforce} (default) refuses, {@code off} skips the check.
 */
@Slf4j
@Component
public class ChannelSetupGuard {

    private final String mode;

    public ChannelSetupGuard(@Value("${notification.channel-setup.mode:enforce}") String mode) {
        this.mode = mode == null ? "enforce" : mode.trim();
    }

    /** The caller must be staff of {@code instituteId}; a missing institute is refused as well. */
    public void requireStaffOf(HttpServletRequest request, CustomUserDetails user, String instituteId) {
        if ("off".equalsIgnoreCase(mode)) {
            return;
        }
        String reason = refusal(request, user, instituteId);
        if (reason == null) {
            return;
        }
        boolean enforce = "enforce".equalsIgnoreCase(mode);
        log.warn("{}: reason={} user={} institute={} {} {}",
                enforce ? "CHANNEL_SETUP_REFUSED" : "CHANNEL_SETUP_WOULD_REFUSE", reason,
                user == null ? null : user.getUserId(), clean(instituteId),
                request.getMethod(), request.getRequestURI());
        if (enforce) {
            throw new ResponseStatusException(
                    "UNAUTHENTICATED".equals(reason) ? HttpStatus.UNAUTHORIZED : HttpStatus.FORBIDDEN, reason);
        }
    }

    private static String refusal(HttpServletRequest request, CustomUserDetails user, String instituteId) {
        if (user == null || user.getUserId() == null) {
            return "UNAUTHENTICATED";
        }
        if (InstituteStaffAccess.isPlatformSuperAdmin(user)) {
            return null;
        }
        if (instituteId == null || instituteId.isBlank()) {
            return "INSTITUTE_REQUIRED";
        }
        Set<String> institutes = StaffScreenGuard.staffInstitutes(
                user, request.getHeader("clientId"), StaffScreenGuard.claimedRoles(request));
        return StaffScreenGuard.refusal(user, institutes, instituteId);
    }

    /** Request values go to the log on one line. */
    private static String clean(String value) {
        return value == null ? null : value.replaceAll("[^A-Za-z0-9_.-]", "?");
    }
}
