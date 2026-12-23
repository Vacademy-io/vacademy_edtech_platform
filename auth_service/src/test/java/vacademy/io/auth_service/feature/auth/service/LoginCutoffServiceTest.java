package vacademy.io.auth_service.feature.auth.service;

import jakarta.servlet.FilterChain;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.cache.concurrent.ConcurrentMapCacheManager;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import vacademy.io.common.auth.entity.User;
import vacademy.io.common.auth.filter.JwtAuthFilter;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.auth.repository.UserRepository;
import vacademy.io.common.auth.repository.UserRoleRepository;
import vacademy.io.common.auth.service.JwtService;
import vacademy.io.common.auth.service.RefreshTokenService;
import vacademy.io.common.auth.util.LoginCutoff;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** Ending a user's logins, and what the request filter then does with a token that was ended. */
class LoginCutoffServiceTest {

    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final UserRepository users = mock(UserRepository.class);
    private final UserRoleRepository roles = mock(UserRoleRepository.class);
    private final RefreshTokenService refreshTokens = mock(RefreshTokenService.class);
    private final ConcurrentMapCacheManager caches = new ConcurrentMapCacheManager("authUserDetails");
    private final LoginCutoffService service = new LoginCutoffService(jdbc, users, roles, refreshTokens, caches);
    private final JwtService jwtService = new JwtService();
    private final User user = new User();

    @BeforeEach
    void setUp() {
        user.setId("u-1");
        user.setUsername("priya");
        user.setFullName("Priya");
        when(users.findById("u-1")).thenReturn(Optional.of(user));
        when(roles.findDistinctInstituteIdsByUserId("u-1")).thenReturn(List.of("inst-a"));
    }

    @AfterEach
    void tearDown() {
        RequestContextHolder.resetRequestAttributes();
        SecurityContextHolder.clearContext();
    }

    private String token(User who) {
        return jwtService.generateToken(who, List.of(), List.of());
    }

    private static void requestWith(String jwt) {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("Authorization", "Bearer " + jwt);
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
    }

    private String keptLogin() {
        ArgumentCaptor<Object> args = ArgumentCaptor.forClass(Object.class);
        verify(jdbc).update(contains("user_login_cutoff"), args.capture(), args.capture(), args.capture(),
                args.capture(), args.capture());
        assertEquals("u-1", args.getAllValues().get(0));
        assertNotNull(args.getAllValues().get(1));
        return (String) args.getAllValues().get(2);
    }

    @Test
    void theUsersOwnDeviceIsKeptAndNothingCanBeRenewed() {
        String mine = token(user);
        requestWith(mine);
        String cached = UserDetailsCacheService.cacheKey("priya", "inst-a");
        caches.getCache("authUserDetails").put(cached, "cached");
        service.passwordChanged("u-1");
        assertEquals(LoginCutoff.fingerprint(mine), keptLogin());
        verify(refreshTokens).deleteAllRefreshToken(user);
        assertNull(caches.getCache("authUserDetails").get(cached));
    }

    @Test
    void whenSomeoneElseDoesItNoLoginIsKept() {
        User admin = new User();
        admin.setId("admin");
        admin.setUsername("admin");
        requestWith(token(admin));
        service.endLogins("u-1", LoginCutoffService.LOGGED_OUT_EVERYWHERE, "admin");
        assertNull(keptLogin());
    }

    @Test
    void endedLoginsLeaveTheDeviceListToo() {
        User admin = new User();
        admin.setId("admin");
        admin.setUsername("admin");
        requestWith(token(admin));
        service.endLogins("u-1", LoginCutoffService.LOGGED_OUT_EVERYWHERE, "admin");
        verify(jdbc).update(contains("UPDATE user_session SET is_active = false"), eq("u-1"), isNull(), isNull());
    }

    @Test
    void theOwnDeviceStaysOnTheDeviceList() {
        String jwt = token(user);
        requestWith(jwt);
        service.endLogins("u-1", LoginCutoffService.LOGGED_OUT_EVERYWHERE, "u-1");
        verify(jdbc).update(contains("UPDATE user_session SET is_active = false"), eq("u-1"),
                eq("jwt_session_" + LoginCutoff.key(jwt)), eq("jwt_session_" + LoginCutoff.key(jwt)));
    }

    @Test
    void theSwitchOnlyCoversPasswordChanges() {
        ReflectionTestUtils.setField(service, "endOnPasswordChange", false);
        service.passwordChanged("u-1");
        verifyNoInteractions(jdbc, refreshTokens);
        service.endLogins("u-1", LoginCutoffService.LOGGED_OUT_EVERYWHERE, "admin");
        verify(refreshTokens).deleteAllRefreshToken(user);
    }

    @Test
    void anUnknownUserChangesNothing() {
        service.endLogins("nobody", LoginCutoffService.LOGGED_OUT_EVERYWHERE, "admin");
        verify(jdbc, never()).update(any(String.class), any(Object[].class));
    }

    private MockHttpServletRequest filtered(String jwt, Long validAfter, String kept) throws Exception {
        CustomUserDetails details = new CustomUserDetails(user, "inst-a", List.of());
        details.setLoginCutoff(validAfter, kept);
        UserDetailsService lookup = mock(UserDetailsService.class);
        when(lookup.loadUserByUsername(any())).thenReturn(details);
        JwtAuthFilter filter = new JwtAuthFilter();
        ReflectionTestUtils.setField(filter, "userDetailsService", lookup);
        ReflectionTestUtils.setField(filter, "jwtService", jwtService);
        ReflectionTestUtils.setField(filter, "serviceName", "test");
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/auth-service/v1/anything");
        request.addHeader("Authorization", "Bearer " + jwt);
        request.addHeader("clientId", "inst-a");
        FilterChain chain = mock(FilterChain.class);
        filter.doFilter(request, new MockHttpServletResponse(), chain);
        verify(chain).doFilter(eq(request), any());
        return request;
    }

    @Test
    void anEndedLoginIsNotSignedInAndTheClientIsToldToRenew() throws Exception {
        MockHttpServletRequest request = filtered(token(user), System.currentTimeMillis() + 5_000, null);
        assertNull(SecurityContextHolder.getContext().getAuthentication());
        assertNull(request.getAttribute("user"));
        assertEquals(JwtAuthFilter.TOKEN_INVALID, request.getAttribute(JwtAuthFilter.AUTH_FAILURE_REASON));
    }

    @Test
    void theKeptLoginAndNewerLoginsStaySignedIn() throws Exception {
        String mine = token(user);
        filtered(mine, System.currentTimeMillis() + 5_000, LoginCutoff.fingerprint(mine));
        assertNotNull(SecurityContextHolder.getContext().getAuthentication());
        SecurityContextHolder.clearContext();
        filtered(token(user), System.currentTimeMillis() - 5_000, null);
        assertNotNull(SecurityContextHolder.getContext().getAuthentication());
    }

    @Test
    void loggingOutEndsOnlyThatLoginAndItsRefreshToken() {
        String jwt = token(user);
        service.logOut(jwt);
        verify(jdbc).update(contains("INSERT INTO user_ended_login"), eq("u-1"), eq(LoginCutoff.key(jwt)),
                eq(LoginCutoffService.LOGGED_OUT), any());
        verify(refreshTokens).deleteIfIssuedBy(eq(user), any());
        verify(refreshTokens, never()).deleteAllRefreshToken(any());
    }

    @Test
    void aTokenThatIsNotOursEndsNothing() {
        service.logOut("a.b.c");
        service.logOut("");
        verifyNoInteractions(jdbc, refreshTokens);
    }

    @Test
    void aLoggedOutLoginIsAnsweredWith460AndOthersGoThrough() throws Exception {
        String jwt = token(user);
        CustomUserDetails details = new CustomUserDetails(user, "inst-a", List.of());
        details.setEndedLogins(List.of(LoginCutoff.key(jwt)));
        assertEquals(460, statusOf(jwt, details));
        assertNull(SecurityContextHolder.getContext().getAuthentication());
        details.setEndedLogins(List.of("another"));
        assertEquals(200, statusOf(jwt, details));
        assertNotNull(SecurityContextHolder.getContext().getAuthentication());
    }

    private int statusOf(String jwt, CustomUserDetails details) throws Exception {
        UserDetailsService lookup = mock(UserDetailsService.class);
        when(lookup.loadUserByUsername(any())).thenReturn(details);
        JwtAuthFilter filter = new JwtAuthFilter();
        ReflectionTestUtils.setField(filter, "userDetailsService", lookup);
        ReflectionTestUtils.setField(filter, "jwtService", jwtService);
        ReflectionTestUtils.setField(filter, "serviceName", "test");
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/auth-service/v1/anything");
        request.addHeader("Authorization", "Bearer " + jwt);
        request.addHeader("clientId", "inst-a");
        MockHttpServletResponse response = new MockHttpServletResponse();
        filter.doFilter(request, response, mock(FilterChain.class));
        return response.getStatus();
    }
}
