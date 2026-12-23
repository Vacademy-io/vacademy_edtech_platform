package vacademy.io.auth_service.feature.auth.service;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.cache.CacheManager;
import org.springframework.cache.annotation.EnableCaching;
import org.springframework.cache.concurrent.ConcurrentMapCacheManager;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.util.ReflectionTestUtils;
import vacademy.io.auth_service.feature.admin_core_service.service.InstitutePolicyService;
import vacademy.io.auth_service.feature.user.service.RoleService;
import vacademy.io.auth_service.feature.user.service.UserCredentialUpdateService;
import vacademy.io.auth_service.feature.user.service.UserOperationService;
import vacademy.io.common.auth.entity.Role;
import vacademy.io.common.auth.entity.User;
import vacademy.io.common.auth.entity.UserRole;
import vacademy.io.common.auth.repository.RoleRepository;
import vacademy.io.common.auth.repository.UserRepository;
import vacademy.io.common.auth.repository.UserRoleRepository;
import vacademy.io.common.auth.service.RefreshTokenService;
import vacademy.io.common.auth.service.UserService;

import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * The authUserDetails cache behind Spring's caching proxy: each (username, institute) lookup has an
 * entry of its own, and every place that evicts one names the entry the lookup made.
 */
class UserDetailsCacheKeyTest {

    private static final String A = "inst-a";
    private static final String B = "inst-b";
    /** Usernames with the characters a key is put together with. */
    private static final List<String> USERNAMES = List.of("asha", "asha_v", "asha@example.com", "a_v@example.com", "4:asha");

    @Configuration
    @EnableCaching
    static class Config {
        @Bean
        CacheManager cacheManager() {
            return new ConcurrentMapCacheManager("authUserDetails");
        }

        @Bean
        UserRepository users() {
            return mock(UserRepository.class);
        }

        @Bean
        UserRoleRepository roles() {
            return mock(UserRoleRepository.class);
        }

        @Bean
        UserDetailsCacheService lookup(UserRepository users, UserRoleRepository roles) {
            return new UserDetailsCacheService(users, roles, mock(LoginCutoffService.class));
        }
    }

    private AnnotationConfigApplicationContext context;
    private CacheManager caches;
    private UserRepository users;
    private UserRoleRepository roles;
    private UserDetailsCacheService lookup;

    @BeforeEach
    void setUp() {
        context = new AnnotationConfigApplicationContext(Config.class);
        caches = context.getBean(CacheManager.class);
        users = context.getBean(UserRepository.class);
        roles = context.getBean(UserRoleRepository.class);
        lookup = context.getBean(UserDetailsCacheService.class);
        when(users.findByUsername(any())).thenReturn(Optional.empty());
        when(users.save(any())).thenAnswer(call -> call.getArgument(0));
        when(roles.findDistinctInstituteIdsByUserId(any())).thenReturn(List.of(A, B));
    }

    @AfterEach
    void tearDown() {
        context.close();
    }

    private User person(String username, String... institutes) {
        User user = new User();
        user.setId("id of " + username);
        user.setUsername(username);
        when(users.findByUsername(username)).thenReturn(Optional.of(user));
        when(users.findById(user.getId())).thenReturn(Optional.of(user));
        when(users.findAllById(List.of(user.getId()))).thenReturn(List.of(user));
        when(roles.findByUser(user)).thenReturn(Arrays.stream(institutes).map(institute -> {
            Role role = new Role();
            role.setName("TEACHER");
            UserRole row = new UserRole();
            row.setUser(user);
            row.setRole(role);
            row.setInstituteId(institute);
            return row;
        }).toList());
        return user;
    }

    private Set<Object> entries() {
        return new HashSet<>(((Map<?, ?>) caches.getCache("authUserDetails").getNativeCache()).keySet());
    }

    @Test
    void noTwoPairsShareAKey() {
        List<String> usernames = Arrays.asList(null, "", "-", "_", "a", "a_b", "a_b_c", "1:a", "3:a_b", "a@b_c", "null");
        List<String> institutes = Arrays.asList(null, "", "_", "c", "b_c", "b", "null", "a@b", "1:a");
        Set<String> keys = new HashSet<>();
        Set<String> joined = new HashSet<>();
        for (String username : usernames) {
            for (String institute : institutes) {
                keys.add(UserDetailsCacheService.cacheKey(username, institute));
                joined.add(username + "_" + institute);
            }
        }
        assertEquals(usernames.size() * institutes.size(), keys.size());
        // The pairs are ones that meet when the two parts are only joined.
        assertTrue(joined.size() < keys.size());
    }

    @Test
    void twoPeopleWhosePairsReadTheSameAreAnsweredEachTheirOwn() {
        person("a", "b_c");
        person("a_b", "c");
        for (int asked = 0; asked < 2; asked++) {
            assertEquals("id of a", lookup.getCustomUserDetails("a", "b_c").getUserId());
            assertEquals("id of a_b", lookup.getCustomUserDetails("a_b", "c").getUserId());
        }
        // The second time both came from the cache.
        verify(users, times(1)).findByUsername("a");
        verify(users, times(1)).findByUsername("a_b");
    }

    /** Looks a person of both institutes up in each, so that two entries are there. */
    private User lookedUp(String username) {
        User user = person(username, A, B);
        caches.getCache("authUserDetails").clear();
        for (String institute : List.of(A, B)) {
            assertEquals(user.getId(), lookup.getCustomUserDetails(username, institute).getUserId());
        }
        assertEquals(2, entries().size());
        return user;
    }

    @Test
    void endingSomeonesLoginsDropsAllTheirEntries() {
        LoginCutoffService logins = new LoginCutoffService(mock(JdbcTemplate.class), users, roles,
                mock(RefreshTokenService.class), caches);
        for (String username : USERNAMES) {
            User user = lookedUp(username);
            logins.endLogins(user.getId(), LoginCutoffService.LOGGED_OUT_EVERYWHERE, "admin");
            assertEquals(Set.of(), entries(), username);
        }
    }

    @Test
    void aNewUsernameDropsAllTheEntriesOfTheOldOne() {
        UserCredentialUpdateService credentials = new UserCredentialUpdateService();
        ReflectionTestUtils.setField(credentials, "userRepository", users);
        ReflectionTestUtils.setField(credentials, "userRoleRepository", roles);
        ReflectionTestUtils.setField(credentials, "institutePolicyService", mock(InstitutePolicyService.class));
        ReflectionTestUtils.setField(credentials, "cacheManager", caches);
        ReflectionTestUtils.setField(credentials, "loginCutoffService", mock(LoginCutoffService.class));
        for (String username : USERNAMES) {
            User user = lookedUp(username);
            credentials.updateCredentials(user.getId(), "renamed", null);
            assertEquals(Set.of(), entries(), username);
        }
    }

    @Test
    void aRoleChangeDropsTheEntryOfThatInstitute() {
        RoleService roleService = new RoleService(mock(RoleRepository.class), users, roles, mock(UserService.class),
                mock(UserOperationService.class));
        ReflectionTestUtils.setField(roleService, "cacheManager", caches);
        for (String username : USERNAMES) {
            User user = lookedUp(username);
            roleService.updateUserRoleStatusByInstituteIdAndUserId("DISABLED", A, List.of(user.getId()), null);
            assertEquals(1, entries().size(), username);
            // What is left is the entry of the other institute: asking for it reads nothing.
            clearInvocations(users);
            lookup.getCustomUserDetails(username, B);
            verify(users, never()).findByUsername(username);
            lookup.getCustomUserDetails(username, A);
            verify(users).findByUsername(username);
        }
    }
}
