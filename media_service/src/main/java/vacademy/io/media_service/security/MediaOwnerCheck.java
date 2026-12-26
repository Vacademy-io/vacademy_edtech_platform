package vacademy.io.media_service.security;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.auth.util.SuperAdminAuthUtil;
import vacademy.io.common.exceptions.VacademyException;

import java.util.Locale;
import java.util.Objects;
import java.util.function.Predicate;

/**
 * A signed-in user's file library belongs to that user. The user-file routes
 * take the owner's id from the path, so this checks it against the caller.
 *
 * <p>Allowed: the owner themself, or a platform super admin (server-side
 * allowlist, see {@link SuperAdminAuthUtil}). Service-to-service calls use the
 * HMAC-authenticated {@code /internal/} routes and never reach this check.
 *
 * <p>Mode {@code security.media.owner-check.mode}: {@code log} only
 * logs {@code MEDIA_OWNER_WOULD_REFUSE} and lets the request through;
 * {@code enforce} (default) answers 403.
 */
@Slf4j
@Component
public class MediaOwnerCheck {

    private final boolean enforce;
    private final Predicate<String> isPlatformAdmin;

    @org.springframework.beans.factory.annotation.Autowired
    public MediaOwnerCheck(@Value("${security.media.owner-check.mode:enforce}") String mode) {
        this(mode, SuperAdminAuthUtil::isSuperAdminUserId);
    }

    MediaOwnerCheck(String mode, Predicate<String> isPlatformAdmin) {
        this.enforce = "enforce".equals(mode == null ? "" : mode.trim().toLowerCase(Locale.ROOT));
        this.isPlatformAdmin = isPlatformAdmin;
    }

    public boolean isEnforcing() {
        return enforce;
    }

    /**
     * Returns normally when the caller may act on {@code targetUserId}'s files
     * (or when only logging); throws 403 when enforcing and they may not.
     */
    public void check(String route, CustomUserDetails caller, String targetUserId) {
        String callerId = caller == null ? null : caller.getUserId();
        if (callerId != null && !callerId.isEmpty()
                && (Objects.equals(callerId, targetUserId) || isPlatformAdmin.test(callerId))) {
            return;
        }
        if (enforce) {
            log.warn("MEDIA_OWNER_REFUSED route={} caller={} target={}", route, callerId, targetUserId);
            throw new VacademyException(HttpStatus.FORBIDDEN, "You can only access your own files");
        }
        log.warn("MEDIA_OWNER_WOULD_REFUSE route={} caller={} target={}", route, callerId, targetUserId);
    }
}
