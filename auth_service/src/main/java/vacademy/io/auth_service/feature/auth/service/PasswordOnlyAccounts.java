package vacademy.io.auth_service.feature.auth.service;

import org.springframework.http.HttpStatus;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import vacademy.io.common.auth.entity.User;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.auth.util.SuperAdminAuthUtil;
import vacademy.io.common.exceptions.VacademyException;

import java.util.Optional;

/**
 * Accounts that open only with their own password (and the second step, where it is on): the
 * platform super-admins on the {@link SuperAdminAuthUtil} allowlist.
 *
 * <p>For everyone else a mailbox is a way in: an e-mailed code or a Google sign-in is full proof,
 * and "forgot password" mails the password. These accounts reach every institute, so a mailbox or
 * a phone alone must not open one. No code or outside identity signs them in, and no mail carries
 * their password.
 */
public final class PasswordOnlyAccounts {

    static final String NOT_MAILED = "(not sent by email)";
    /** Instead of the password, in a mail of an institute that does not get this person's login. */
    static final String IN_USE_ALREADY = "(the one you already use)";

    private PasswordOnlyAccounts() {
    }

    public static boolean includes(User user) {
        return user != null && SuperAdminAuthUtil.isSuperAdminUserId(user.getId());
    }

    /** The account a lookup found, or none for such an account: it is answered like an unknown one. */
    public static Optional<User> exclude(Optional<User> found) {
        return found.filter(user -> !includes(user));
    }

    /** For a route that takes a code or an outside identity as full proof. Call it before the account is touched. */
    public static void refuse(User user) {
        if (includes(user)) {
            throw new UsernameNotFoundException("invalid user request..!!");
        }
    }

    /**
     * For the find-or-create of sign-up, enrolment and import: such an account is never taken over
     * as "the same person", because the caller would then add roles, details or a parent to it.
     */
    public static void refuseReuse(User user) {
        if (includes(user)) {
            throw new VacademyException(HttpStatus.CONFLICT,
                    "This account can't be used here. Please use another email or phone number.");
        }
    }

    /** The password as a mail may show it. */
    public static String passwordForMail(User user) {
        return includes(user) ? NOT_MAILED : user.getPassword();
    }

    /** The password as another service may read it: null for such an account. */
    public static String passwordForServices(User user) {
        return includes(user) ? null : user.getPassword();
    }

    /** Whether {@code viewer} is not told the username, email and phone of this account. */
    public static boolean hidesLoginFrom(CustomUserDetails viewer, String userId) {
        return SuperAdminAuthUtil.isSuperAdminUserId(userId)
                && (viewer == null || !SuperAdminAuthUtil.isSuperAdminUserId(viewer.getUserId()));
    }
}
