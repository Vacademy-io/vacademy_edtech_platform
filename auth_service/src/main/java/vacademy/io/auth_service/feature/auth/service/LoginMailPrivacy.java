package vacademy.io.auth_service.feature.auth.service;

import org.hibernate.LazyInitializationException;
import vacademy.io.common.auth.entity.User;
import vacademy.io.common.auth.service.UserRoleService;

/**
 * A mail with a staff member's login is for its reader: the message history, which the institute's
 * staff can open, keeps a note instead of its text. A learner's login is handed out by staff, so
 * those mails are kept as they are.
 */
public final class LoginMailPrivacy {

    private LoginMailPrivacy() {
    }

    /** Whether a mail with this account's login is confidential: it holds a staff role somewhere. */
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
