package vacademy.io.common.auth.filter;

import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.SignatureAlgorithm;
import io.jsonwebtoken.io.Decoders;
import io.jsonwebtoken.security.Keys;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.context.SecurityContextHolder;
import vacademy.io.common.auth.dto.UserServiceDTO;
import vacademy.io.common.auth.entity.Role;
import vacademy.io.common.auth.entity.User;
import vacademy.io.common.auth.entity.UserRole;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.auth.repository.UserSessionRepository;
import vacademy.io.common.auth.service.JwtService;
import vacademy.io.common.auth.service.UserActivityTrackingService;
import vacademy.io.common.testsupport.ServletFakes.FakeRequest;
import vacademy.io.common.testsupport.ServletFakes.FakeResponse;
import vacademy.io.common.testsupport.ServletFakes.RecordingChain;

import java.lang.reflect.Field;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The concurrent session limit applies to learners only. */
class JwtAuthFilterSessionLimitTest {

    private static final String SUBJECT = "someone@example.com";

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    /**
     * Calls auth_service as a user of a limited institute whose token has no registered session.
     *
     * @param tokenRoles   role names the token was issued with
     * @param currentRoles authorities loaded now (role and permission names together)
     */
    private static void assertStatus(int expected, List<String> tokenRoles, List<String> currentRoles)
            throws Exception {
        // The filter caches per institute and per token, so each case uses its own.
        String institute = "inst-" + UUID.randomUUID();
        long now = System.currentTimeMillis();
        String token = Jwts.builder()
                .setClaims(Map.of("authorities",
                        Map.of(institute, Map.of("roles", tokenRoles, "permissions", List.of()))))
                .setSubject(SUBJECT)
                .setId(institute)
                .setIssuedAt(new Date(now))
                .setExpiration(new Date(now + 60_000))
                .signWith(Keys.hmacShaKeyFor(Decoders.BASE64.decode(JwtService.secretKey)), SignatureAlgorithm.HS256)
                .compact();

        UserServiceDTO dto = new UserServiceDTO();
        dto.setUsername(SUBJECT);
        dto.setUserId("u-1");
        dto.setAuthorities(new ArrayList<>(currentRoles));
        assertFilterStatus(expected, institute, token, new CustomUserDetails(dto));
    }

    private static void assertFilterStatus(int expected, String institute, String token,
            CustomUserDetails loaded) throws Exception {
        assertFilterStatus(expected, institute, token, loaded, 0L);
    }

    /** Returns whether the request was recorded as a session. */
    private static boolean assertFilterStatus(int expected, String institute, String token,
            CustomUserDetails loaded, long activeSessionsForToken) throws Exception {
        AtomicBoolean recorded = new AtomicBoolean();
        JwtAuthFilter filter = new JwtAuthFilter();
        filter.userDetailsService = username -> loaded;
        set(filter, "jwtService", new JwtService());
        set(filter, "serviceName", "auth_service");
        set(filter, "userSessionRepository", Proxy.newProxyInstance(
                UserSessionRepository.class.getClassLoader(),
                new Class<?>[] { UserSessionRepository.class },
                (proxy, method, args) -> switch (method.getName()) {
                    case "countSessionLimitConfigured" -> 1L;
                    case "countActiveSession" -> activeSessionsForToken;
                    default -> throw new UnsupportedOperationException(method.getName());
                }));

        set(filter, "userActivityTrackingService", new UserActivityTrackingService() {
            @Override
            public void logUserActivity(String userId, String instituteId, String serviceName, String endpoint,
                    String actionType, String sessionId, String ipAddress, String userAgent, Integer responseStatus,
                    Long responseTimeMs) {
                // not under test
            }

            @Override
            public void createOrUpdateSession(String userId, String instituteId, String sessionToken,
                    String ipAddress, String userAgent) {
                recorded.set(true);
            }
        });

        FakeRequest request = new FakeRequest("GET", "/auth-service/v1/user-details/get")
                .header("Authorization", "Bearer " + token)
                .header("clientId", institute);
        FakeResponse response = new FakeResponse();
        RecordingChain chain = new RecordingChain();
        filter.doFilterInternal(request.proxy(), response.proxy(), chain);

        assertEquals(expected, response.status);
        if (expected == 460) {
            assertFalse(chain.called);
        } else {
            assertTrue(chain.called);
        }
        return recorded.get();
    }

    /** One user with these roles in one institute, signed in on one of the two portals. */
    private static boolean call(int expected, boolean learnerPortal, long activeSessionsForToken, String... names)
            throws Exception {
        String institute = "inst-" + UUID.randomUUID();
        List<UserRole> roles = new ArrayList<>();
        for (String name : names) {
            Role role = new Role();
            role.setName(name);
            UserRole userRole = new UserRole();
            userRole.setRole(role);
            userRole.setInstituteId(institute);
            userRole.setStatus("ACTIVE");
            roles.add(userRole);
        }
        User user = new User();
        user.setId("u-1");
        user.setUsername(SUBJECT);
        JwtService jwt = new JwtService();
        String token = learnerPortal
                ? jwt.generateLearnerPortalToken(user, roles, List.of(institute))
                : jwt.generateToken(user, roles, List.of(institute));
        try {
            return assertFilterStatus(expected, institute, token,
                    new CustomUserDetails(user, institute, roles), activeSessionsForToken);
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    @Test
    void someoneBothStaffAndLearnerIsCheckedOnTheLearnerPortalOnly() throws Exception {
        // learner portal, signed out from another device: ended
        call(460, true, 0, "STUDENT", "TEACHER");
        // learner portal, session still open: served and kept alive
        assertTrue(call(200, true, 1, "STUDENT", "TEACHER"));
        // admin side: served, and takes no learner slot
        assertFalse(call(200, false, 0, "STUDENT", "TEACHER"));
        assertFalse(call(200, false, 0, "STUDENT", "ADMIN", "EVALUATOR"));
    }

    @Test
    void singleRoleUsersAreRecordedAsBefore() throws Exception {
        assertTrue(call(200, false, 0, "ADMIN"));
        assertTrue(call(200, false, 0, "ADMIN", "TEACHER"));
        assertTrue(call(200, true, 1, "STUDENT"));
        assertTrue(call(200, false, 1, "STUDENT", "PARENT"));
        call(460, true, 0, "STUDENT");
    }

    private static void set(JwtAuthFilter filter, String name, Object value) throws Exception {
        Field field = JwtAuthFilter.class.getDeclaredField(name);
        field.setAccessible(true);
        field.set(filter, value);
    }

    @Test
    void learnerWithoutASessionIsStillRejected() throws Exception {
        assertStatus(460, List.of("STUDENT"), List.of("STUDENT"));
        assertStatus(460, List.of("PARENT"), List.of("PARENT"));
    }

    @Test
    void permissionNamesDoNotMakeALearnerStaff() throws Exception {
        assertStatus(460, List.of("STUDENT"), List.of("VIEW_COURSE", "STUDENT"));
    }

    @Test
    void staffAreNotChecked() throws Exception {
        assertStatus(200, List.of("ADMIN"), List.of("ADMIN"));
        assertStatus(200, List.of("TEACHER"), List.of("TEACHER"));
        assertStatus(200, List.of("Counsellor"), List.of("COUNSELLOR"));
        assertStatus(200, List.of("STUDENT", "ADMIN"), List.of("STUDENT", "ADMIN"));
    }

    /** The token and the loaded user built the way sign-in and auth_service build them. */
    @Test
    void tokensAsSignInIssuesThemAreReadCorrectly() throws Exception {
        for (String name : List.of("STUDENT", "PARENT", "ADMIN", "ASSESSMENT CREATOR", "Custom_Role")) {
            String institute = "inst-" + UUID.randomUUID();
            Role role = new Role();
            role.setName(name);
            UserRole userRole = new UserRole();
            userRole.setRole(role);
            userRole.setInstituteId(institute);
            userRole.setStatus("ACTIVE");
            User user = new User();
            user.setId("u-1");
            user.setUsername(SUBJECT);

            String token = new JwtService().generateToken(user, List.of(userRole), List.of());
            int expected = name.equals("STUDENT") || name.equals("PARENT") ? 460 : 200;
            assertFilterStatus(expected, institute, token,
                    new CustomUserDetails(user, institute, List.of(userRole)));
            SecurityContextHolder.clearContext();
        }
    }

    @Test
    void aStaffRoleRevokedAfterSignInNoLongerSkipsTheCheck() throws Exception {
        assertStatus(460, List.of("STUDENT", "TEACHER"), List.of("STUDENT"));
    }
}
