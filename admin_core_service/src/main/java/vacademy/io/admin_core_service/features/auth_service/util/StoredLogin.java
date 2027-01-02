package vacademy.io.admin_core_service.features.auth_service.util;

import org.springframework.util.StringUtils;
import vacademy.io.common.auth.dto.UserDTO;

/** The stored login of an account as auth-service answers it for one institute. */
public final class StoredLogin {

    /**
     * What a mail says in place of a password it does not carry: the account was there before and its password
     * stays as it is.
     */
    public static final String PASSWORD_IN_USE = "(the one you already use)";

    private StoredLogin() {
    }

    /** The password for a mail to the account's own address, else {@link #PASSWORD_IN_USE}. */
    public static String passwordForMail(UserDTO stored) {
        return passwordForMail(stored == null ? null : stored.getPassword());
    }

    /** @see #passwordForMail(UserDTO) */
    public static String passwordForMail(String password) {
        return StringUtils.hasText(password) ? password : PASSWORD_IN_USE;
    }
}
