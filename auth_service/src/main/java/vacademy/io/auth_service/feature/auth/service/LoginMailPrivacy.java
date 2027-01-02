package vacademy.io.auth_service.feature.auth.service;

import lombok.extern.slf4j.Slf4j;
import org.hibernate.LazyInitializationException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import vacademy.io.auth_service.feature.notification.dto.unified.UnifiedSendRequest;
import vacademy.io.common.auth.entity.User;
import vacademy.io.common.auth.service.UserRoleService;

import java.util.Locale;

/**
 * What the message history, which the institute's staff can open, keeps of a mail with a person's
 * login. A staff member's login is for its reader, so the history keeps a note instead of the text.
 * For a learner's, {@code credential-mails.text} (env CREDENTIAL_MAILS_TEXT) says it:
 * <ul>
 *   <li>{@code keep} (default, and any other value): the text;</li>
 *   <li>{@code drop}: the note. Everything else about the mail is as with {@code keep}, the sender's
 *       daily limit included.</li>
 * </ul>
 */
@Slf4j
@Component
public class LoginMailPrivacy {

    private final boolean drop;

    @Autowired
    public LoginMailPrivacy(@Value("${credential-mails.text:keep}") String value) {
        this("drop".equals(value == null ? "" : value.trim().toLowerCase(Locale.ROOT)));
        log.info("credential-mails.text={}", drop ? "drop" : "keep");
    }

    private LoginMailPrivacy(boolean drop) {
        this.drop = drop;
    }

    /** For a service built without the switch. */
    public static LoginMailPrivacy keeping() {
        return new LoginMailPrivacy(false);
    }

    /**
     * Tells notification-service what to keep of a mail with a person's login.
     *
     * @param ofStaff whether the login is a staff member's, see {@link #appliesTo}
     */
    public void mark(UnifiedSendRequest.SendOptions mail, boolean ofStaff) {
        if (ofStaff) {
            mail.setConfidential(true);
        } else if (drop) {
            mail.setConfidential(true);
            mail.setConfidentialTextOnly(true);
        }
    }

    /** Whether a mail with this account's login is a staff member's: it holds a staff role somewhere. */
    public static boolean appliesTo(User user) {
        if (user == null || user.getRoles() == null) {
            return false;
        }
        try {
            return PasswordOnlyAccounts.includes(user)
                    || user.getRoles().stream().anyMatch(UserRoleService::isLiveStaffRole);
        } catch (LazyInitializationException e) {
            return true; // roles cannot be read here: the mail still goes out, only its text is not kept
        }
    }
}
