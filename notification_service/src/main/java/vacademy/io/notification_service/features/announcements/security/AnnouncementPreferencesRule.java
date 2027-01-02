package vacademy.io.notification_service.features.announcements.security;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import vacademy.io.common.auth.entity.User;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.notification_service.config.InstituteStaffAccess;
import vacademy.io.notification_service.features.announcements.client.AuthServiceClient;

import static vacademy.io.notification_service.config.OpenStaffAddresses.logId;

/**
 * Who may read and change the message preferences of a person
 * ({@code /public/v1/user-announcement-preferences/{username}}): the person themself, signed in with
 * the account the username stands for in the institute of the request, and staff of that institute
 * ({@link InstituteStaffAccess}, platform super admins included).
 *
 * <p>The route needs no sign-in in WebSecurityConfig. The token filter runs on it as on every route,
 * so a caller who sends a token is known here, with the roles of the {@code clientId} header.
 *
 * <p>{@code announcement.preferences.mode} (env ANNOUNCEMENT_PREFERENCES_MODE), read at startup:
 * {@code off} checks nothing, {@code log} (default) writes a line for any other request,
 * {@code enforce} writes the line and answers 403. Any other value is {@code log}. The line is
 * {@code ANNOUNCEMENT_PREFERENCES_WOULD_REFUSE action=<read|change> institute= signed_in=<yes|no> mode=}.
 * With {@code log}, a check that fails writes {@code ANNOUNCEMENT_PREFERENCES_NOT_CHECKED} and the
 * request goes on.
 */
@Slf4j
@Component
public class AnnouncementPreferencesRule {

    public static final String PROPERTY = "announcement.preferences.mode";
    public static final String READ = "read";
    public static final String CHANGE = "change";

    private final AnnouncementRuleMode mode;
    private final AuthServiceClient authServiceClient;

    public AnnouncementPreferencesRule(@Value("${announcement.preferences.mode:log}") String mode,
                                       AuthServiceClient authServiceClient) {
        this.mode = AnnouncementRuleMode.parse(mode);
        this.authServiceClient = authServiceClient;
        log.info("Message preferences of a person, for the person and staff: {}={}.", PROPERTY, this.mode.word());
    }

    /** Before the preferences of {@code username} are read or changed; {@code caller} is null without a sign-in. */
    public void check(String action, CustomUserDetails caller, String clientId, String username, String instituteId) {
        if (mode == AnnouncementRuleMode.OFF) {
            return;
        }
        try {
            if (caller != null && (isStaff(caller, clientId, instituteId) || isThemself(caller, username, instituteId))) {
                return;
            }
            log.warn("ANNOUNCEMENT_PREFERENCES_WOULD_REFUSE action={} institute={} signed_in={} mode={}",
                    action, logId(instituteId), caller == null ? "no" : "yes", mode.word());
            if (mode == AnnouncementRuleMode.ENFORCE) {
                throw new ResponseStatusException(HttpStatus.FORBIDDEN, "SELF_OR_STAFF_REQUIRED");
            }
        } catch (RuntimeException e) {
            if (mode == AnnouncementRuleMode.ENFORCE) {
                throw e;
            }
            log.warn("ANNOUNCEMENT_PREFERENCES_NOT_CHECKED action={} institute={} error={} mode={}",
                    action, logId(instituteId), e.getClass().getSimpleName(), mode.word());
        }
    }

    private static boolean isStaff(CustomUserDetails caller, String clientId, String instituteId) {
        try {
            InstituteStaffAccess.requireStaff(caller, clientId, instituteId);
            return true;
        } catch (ResponseStatusException notStaff) {
            return false;
        }
    }

    private boolean isThemself(CustomUserDetails caller, String username, String instituteId) {
        User account = authServiceClient.getUserByUsername(username, instituteId);
        return account != null && account.getId().equals(caller.getUserId());
    }
}
