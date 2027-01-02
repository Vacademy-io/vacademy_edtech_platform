package vacademy.io.auth_service.feature.auth.service;

import org.springframework.util.StringUtils;
import vacademy.io.common.auth.entity.User;
import vacademy.io.common.auth.entity.UserRole;
import vacademy.io.common.auth.service.UserRoleService;

import java.util.List;

/**
 * An institute can send codes through its own WhatsApp account, where it can also read them. So a
 * code opens an account only when it came through the platform's account or through that of an
 * institute the person belongs to.
 */
public final class LoginCodeCarriers {

    /** Only the platform's own WhatsApp account: for proof of a phone number before an account exists. */
    public static final List<String> PLATFORM_ONLY = List.of();

    private LoginCodeCarriers() {
    }

    /** The institutes the account has access to. Null (any) when it has none, or there is no account. */
    public static List<String> of(User user) {
        if (user == null || user.getRoles() == null) {
            return null;
        }
        List<String> institutes = user.getRoles().stream().filter(UserRoleService::grantsAccess)
                .map(UserRole::getInstituteId).filter(StringUtils::hasText).distinct().toList();
        return institutes.isEmpty() ? null : institutes;
    }
}
