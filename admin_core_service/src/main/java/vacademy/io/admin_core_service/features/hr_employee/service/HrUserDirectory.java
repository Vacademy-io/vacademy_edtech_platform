package vacademy.io.admin_core_service.features.hr_employee.service;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import vacademy.io.admin_core_service.features.auth_service.service.AuthService;
import vacademy.io.common.auth.dto.UserDTO;
import vacademy.io.common.auth.entity.User;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Who an HR employee is (name, email, username), answered by auth_service.
 *
 * The users, user_role and roles tables live only in auth_service's database, so
 * UserRepository queries from admin_core fail at runtime with
 * "relation users does not exist". Inside a transaction that failure also marks
 * it rollback-only, which is why leave applications, loan and claim approvals
 * and payslip generation all failed even where the lookup was wrapped in a
 * try/catch. Every HR lookup goes through here instead.
 *
 * Returns detached {@link User} objects carrying id, username, email, full name
 * and mobile, so existing callers keep their types.
 */
@Component
public class HrUserDirectory {

    @Autowired
    private AuthService authService;

    public List<User> findByIdIn(Collection<String> userIds) {
        if (userIds == null || userIds.isEmpty()) {
            return List.of();
        }
        List<String> ids = new ArrayList<>(new LinkedHashSet<>(userIds));
        ids.removeIf(Objects::isNull);
        if (ids.isEmpty()) {
            return List.of();
        }
        List<User> users = new ArrayList<>();
        for (UserDTO dto : authService.getUsersFromAuthServiceByUserIds(ids)) {
            if (dto != null && dto.getId() != null) {
                users.add(toUser(dto));
            }
        }
        return users;
    }

    /**
     * userId -> display name (full name, else username) for list screens. Never throws:
     * a list must still load when auth_service is slow or down, it just shows codes.
     */
    public Map<String, String> namesByUserId(Collection<String> userIds) {
        Map<String, String> names = new HashMap<>();
        try {
            for (User u : findByIdIn(userIds)) {
                String n = u.getFullName() != null && !u.getFullName().isBlank() ? u.getFullName() : u.getUsername();
                if (n != null) names.put(u.getId(), n);
            }
        } catch (Exception e) {
            org.slf4j.LoggerFactory.getLogger(HrUserDirectory.class)
                    .warn("HR name lookup failed for {} users: {}", userIds == null ? 0 : userIds.size(), e.getMessage());
        }
        return names;
    }

    public Optional<User> findById(String userId) {
        if (userId == null) {
            return Optional.empty();
        }
        return findByIdIn(List.of(userId)).stream().findFirst();
    }

    /** ACTIVE staff of the institute holding any of the roles; empty when auth_service is unreachable. */
    public List<User> findActiveByInstituteAndRoles(String instituteId, List<String> roleNames) {
        List<User> users = new ArrayList<>();
        for (UserDTO dto : authService.getUsersByInstituteAndRoles(instituteId, roleNames)) {
            if (dto != null && dto.getId() != null) {
                users.add(toUser(dto));
            }
        }
        return users;
    }

    private User toUser(UserDTO dto) {
        User user = new User();
        user.setId(dto.getId());
        user.setUsername(dto.getUsername());
        user.setEmail(dto.getEmail());
        user.setFullName(dto.getFullName());
        user.setMobileNumber(dto.getMobileNumber());
        return user;
    }
}
