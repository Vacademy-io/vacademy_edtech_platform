package vacademy.io.auth_service.core.config;

import vacademy.io.auth_service.feature.util.LogMask;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Lazy;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.stereotype.Component;
import vacademy.io.auth_service.feature.auth.service.LoginCutoffService;
import vacademy.io.common.auth.entity.User;
import vacademy.io.common.auth.entity.UserRole;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.auth.repository.UserRepository;
import vacademy.io.common.auth.repository.UserRoleRepository;

import java.util.List;
import java.util.Optional;


@Slf4j
@Component
public class UserDetailsServiceImpl implements UserDetailsService {


    @Autowired
    private UserRepository userRepository;

    @Autowired
    private UserRoleRepository userRoleRepository;

    @Autowired
    @Lazy
    private LoginCutoffService loginCutoffService;

    @Override
    public UserDetails loadUserByUsername(String username) throws UsernameNotFoundException {
        String usernameWithoutInstitute = username;
        String instituteId = null;
        String[] stringUsernameSplit = username.split("@",2);

        if (stringUsernameSplit.length > 1) {
            instituteId = stringUsernameSplit[0];
            usernameWithoutInstitute = stringUsernameSplit[1];
        }

        Optional<User> user = userRepository.findByUsername(usernameWithoutInstitute);

        if (user.isEmpty()) {
            // A mistyped username, not a failure -- warn (error logs become Sentry issues).
            log.warn("Username not found: {}", LogMask.identifier(usernameWithoutInstitute));
            throw new UsernameNotFoundException("could not found user..!!");
        }

        List<UserRole> userRoles = userRoleRepository.findByUser(user.get());
        log.info("User Authenticated Successfully..!!!");

        if (instituteId == null && !userRoles.isEmpty()) {
            instituteId = userRoles.get(0).getInstituteId();
        }
        CustomUserDetails details = new CustomUserDetails(user.get(), instituteId, userRoles);
        loginCutoffService.apply(details);
        return details;
    }

}
