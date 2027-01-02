package vacademy.io.community_service.config;

import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import vacademy.io.common.auth.dto.UserServiceDTO;
import vacademy.io.common.auth.model.CustomUserDetails;

import java.util.List;

/** The people a request of a test comes from. */
public final class Callers {

    private Callers() {
    }

    /** A user with the roles the token filter loads for the institute of the clientId header. */
    public static CustomUserDetails user(String id, String... roles) {
        UserServiceDTO dto = new UserServiceDTO();
        dto.setUserId(id);
        dto.setUsername(id + "@example.com");
        dto.setAuthorities(List.of(roles));
        return new CustomUserDetails(dto);
    }

    /** Signs this user in for the test's thread, as the token filter does for a request. */
    public static CustomUserDetails signIn(String id, String... roles) {
        CustomUserDetails user = user(id, roles);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(user, null, user.getAuthorities()));
        return user;
    }

    public static void signOut() {
        SecurityContextHolder.clearContext();
    }
}
