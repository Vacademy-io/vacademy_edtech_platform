package vacademy.io.community_service.feature.presentation.controller;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.auth.util.SuperAdminAuthUtil;
import vacademy.io.community_service.feature.presentation.entity.Presentation;
import vacademy.io.community_service.feature.presentation.repository.PresentationRepository;

import java.util.Locale;
import java.util.Set;

/**
 * Presentations are made and listed by an institute's staff, for that institute. The caller's
 * roles are those of the institute in the {@code clientId} header.
 *
 * <p>{@code security.presentations.mode}: {@code log} writes
 * {@code PRESENTATION_WOULD_REFUSE}, {@code enforce} (default) answers 403, {@code off} skips the check.
 */
@Slf4j
@Component
public class PresentationAccess {

    private static final Set<String> LEARNER_ROLES = Set.of("STUDENT", "PARENT", "GUARDIAN");

    private final PresentationRepository presentations;
    private final String mode;

    public PresentationAccess(PresentationRepository presentations,
                              @Value("${security.presentations.mode:enforce}") String mode) {
        this.presentations = presentations;
        this.mode = mode == null ? "log" : mode.trim().toLowerCase(Locale.ROOT);
    }

    void toPresentation(String presentationId, String clientId) {
        if (!"off".equals(mode) && presentationId != null) {
            check(presentations.findById(presentationId).map(Presentation::getInstituteId).orElse(null), clientId);
        }
    }

    void toInstitute(String instituteId, String clientId) {
        if (!"off".equals(mode)) {
            check(instituteId, clientId);
        }
    }

    private void check(String instituteId, String clientId) {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        CustomUserDetails user = auth != null && auth.getPrincipal() instanceof CustomUserDetails details ? details : null;
        String reason = reason(user, instituteId, clientId);
        if (reason == null) {
            return;
        }
        boolean enforce = "enforce".equals(mode);
        log.warn("{} reason={} user={}", enforce ? "PRESENTATION_REFUSED" : "PRESENTATION_WOULD_REFUSE", reason,
                user == null ? null : user.getUserId());
        if (enforce) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Only staff of this institute can do this");
        }
    }

    /** Null when the caller may go on. */
    static String reason(CustomUserDetails user, String instituteId, String clientId) {
        if (user == null) {
            return "not_signed_in";
        }
        if (SuperAdminAuthUtil.isSuperAdminUserId(user.getUserId())) {
            return null;
        }
        boolean staff = user.getAuthorities() != null && user.getAuthorities().stream()
                .anyMatch(a -> a.getAuthority() != null
                        && !LEARNER_ROLES.contains(a.getAuthority().trim().toUpperCase(Locale.ROOT)));
        if (!staff) {
            return "not_staff";
        }
        return instituteId != null && !instituteId.equals(clientId) ? "another_institute" : null;
    }
}
