package vacademy.io.common.auth.service;

import vacademy.io.common.auth.entity.Permissions;
import vacademy.io.common.auth.entity.RefreshToken;
import vacademy.io.common.auth.entity.Role;
import vacademy.io.common.auth.entity.User;
import vacademy.io.common.auth.entity.UserRole;
import vacademy.io.common.auth.repository.RefreshTokenRepository;
import vacademy.io.common.auth.repository.UserRepository;

import java.lang.reflect.Field;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * For tests that take their tokens from the methods that issue them: users and roles for
 * JwtService, and the service that issues refresh tokens, with its rows kept in memory.
 */
public final class IssuedTokens {

    private IssuedTokens() {
    }

    public static User user(String id, String username) {
        return User.builder().id(id).username(username).email("someone@example.com").fullName("Some One").build();
    }

    /** A role held in this institute. */
    public static UserRole role(String institute, String name, String status, String... permissions) {
        Role role = new Role();
        role.setName(name);
        for (String permission : permissions) {
            Permissions one = new Permissions();
            one.setName(permission);
            role.getAuthorities().add(one);
        }
        UserRole held = new UserRole();
        held.setRole(role);
        held.setInstituteId(institute);
        held.setStatus(status);
        return held;
    }

    /**
     * The service that issues refresh tokens, for this one user.
     *
     * @param perDevice as {@code auth.logins.per-device}
     */
    public static RefreshTokenService refreshTokens(User user, boolean perDevice) {
        RefreshTokenService service = new RefreshTokenService();
        service.jwtService = new JwtService();
        service.userRepository = users(user);
        service.refreshTokenRepository = rows();
        set(service, "perDevice", perDevice);
        return service;
    }

    /** As {@link #refreshTokens}, with tokens that have run out by a day when they are issued. */
    public static RefreshTokenService refreshTokensThatHaveRunOut(User user) {
        RefreshTokenService service = refreshTokens(user, true);
        set(service, "idleDays", -1);
        return service;
    }

    private static UserRepository users(User user) {
        return (UserRepository) Proxy.newProxyInstance(UserRepository.class.getClassLoader(),
                new Class<?>[] { UserRepository.class },
                (proxy, method, args) -> switch (method.getName()) {
                    case "findByUsername" -> user.getUsername().equals(args[0]) ? Optional.of(user) : Optional.empty();
                    case "updateLastLoginTime" -> 1;
                    default -> throw new UnsupportedOperationException(method.getName());
                });
    }

    private static RefreshTokenRepository rows() {
        List<RefreshToken> rows = new ArrayList<>();
        return (RefreshTokenRepository) Proxy.newProxyInstance(RefreshTokenRepository.class.getClassLoader(),
                new Class<?>[] { RefreshTokenRepository.class },
                (proxy, method, args) -> switch (method.getName()) {
                    case "findAllByUserInfo" -> new ArrayList<>(rows);
                    case "save" -> {
                        RefreshToken row = (RefreshToken) args[0];
                        if (row.getId() == null) {
                            row.setId(UUID.randomUUID().toString());
                            rows.add(row);
                        }
                        yield row;
                    }
                    case "delete" -> {
                        rows.removeIf(row -> row == args[0]);
                        yield null;
                    }
                    // The caller changes the row it holds, which is this one.
                    case "rotate" -> rows.stream()
                            .anyMatch(row -> row.getId().equals(args[0]) && row.getToken().equals(args[1])) ? 1 : 0;
                    default -> throw new UnsupportedOperationException(method.getName());
                });
    }

    private static void set(RefreshTokenService service, String name, Object value) {
        try {
            Field field = RefreshTokenService.class.getDeclaredField(name);
            field.setAccessible(true);
            field.set(service, value);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }
}
