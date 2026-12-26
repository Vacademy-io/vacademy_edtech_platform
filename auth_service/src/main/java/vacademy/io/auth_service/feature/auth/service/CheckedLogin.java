package vacademy.io.auth_service.feature.auth.service;

import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import vacademy.io.common.auth.entity.User;
import vacademy.io.common.auth.model.CustomUserDetails;

/**
 * Keeps a password check and the session that follows it on the same account.
 *
 * <p>The account loader takes one string, {@code <institute>@<username>}, and cuts it at the first
 * "@". Both parts come from the request, so an institute id may not hold an "@", and the account
 * signed in must be the one whose password was compared.
 */
public final class CheckedLogin {

    /** The same words DaoAuthenticationProvider uses for a wrong password. */
    private static final String BAD_CREDENTIALS = "Bad credentials";

    private CheckedLogin() {
    }

    /** What the authentication manager is asked to check. */
    public static Authentication request(String instituteId, String username, String password) {
        if (instituteId != null && instituteId.indexOf('@') >= 0) {
            throw new BadCredentialsException(BAD_CREDENTIALS);
        }
        return new UsernamePasswordAuthenticationToken(instituteId + "@" + username, password);
    }

    /** Refuses every account but the one whose password was checked. */
    public static void requireSameAccount(Authentication checked, User account) {
        if (!(checked.getPrincipal() instanceof CustomUserDetails details) || details.getUserId() == null
                || !details.getUserId().equals(account.getId())) {
            throw new BadCredentialsException(BAD_CREDENTIALS);
        }
    }
}
