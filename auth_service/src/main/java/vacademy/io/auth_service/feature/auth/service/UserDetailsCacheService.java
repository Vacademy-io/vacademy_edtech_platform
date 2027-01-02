package vacademy.io.auth_service.feature.auth.service;

import lombok.RequiredArgsConstructor;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vacademy.io.common.auth.entity.User;
import vacademy.io.common.auth.entity.UserRole;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.auth.repository.UserRepository;
import vacademy.io.common.auth.repository.UserRoleRepository;
import vacademy.io.common.auth.service.UserRoleService;
import vacademy.io.common.exceptions.AccessRevokedException;

import java.util.List;
import java.util.Optional;

@Service
@RequiredArgsConstructor
public class UserDetailsCacheService {

    private final UserRepository userRepository;
    private final UserRoleRepository userRoleRepository;
    private final LoginCutoffService loginCutoffService;

    /**
     * The key of one lookup in the {@code authUserDetails} cache, for the lookup itself and for
     * everything that evicts it. The username's length in front marks where it ends, so no two pairs
     * share a key whatever characters they hold; without an institute nothing follows the username.
     */
    public static String cacheKey(String username, String instituteId) {
        String name = username == null ? "-" : username.length() + ":" + username;
        return instituteId == null ? name : name + "_" + instituteId;
    }

    /**
     * Resolve CustomUserDetails for the given username (without institute) and instituteId.
     * Cached for 5 minutes via Redis per CacheConfig.
     */
    @Cacheable(value = "authUserDetails", key = "#root.target.cacheKey(#usernameWithoutInstitute, #instituteId)")
    @Transactional(readOnly = true)
    public CustomUserDetails getCustomUserDetails(String usernameWithoutInstitute, String instituteId) {
        Optional<User> user = userRepository.findByUsername(usernameWithoutInstitute);
        if (user.isEmpty()) {
            throw new UsernameNotFoundException("could not found user..!!");
        }

        List<UserRole> userRoles = userRoleRepository.findByUser(user.get());
        // Every other service resolves the caller through here on each request, so this is
        // where a disabled or removed team member is stopped — including sessions that are
        // still holding a token issued before access was taken away. Nothing is cached on
        // the throw, so re-enabling takes effect on the next request.
        if (UserRoleService.isStaffAccessRevoked(userRoles, instituteId)) {
            throw new AccessRevokedException("access to this institute has been disabled for this user");
        }
        CustomUserDetails customUserDetails = new CustomUserDetails(user.get(), instituteId, userRoles);
        // Do not expose user password in payload
        customUserDetails.setPassword(null);
        loginCutoffService.apply(customUserDetails);
        return customUserDetails;
    }
}


