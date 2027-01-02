package vacademy.io.assessment_service.core.filter;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.SignatureAlgorithm;
import io.jsonwebtoken.io.Decoders;
import io.jsonwebtoken.security.Keys;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.core.env.MapPropertySource;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockServletContext;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.web.FilterChainProxy;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.context.support.AnnotationConfigWebApplicationContext;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;
import vacademy.io.assessment_service.core.config.ApplicationSecurityConfig;
import vacademy.io.assessment_service.core.config.AssessmentInternalUserDetailsService;
import vacademy.io.assessment_service.features.open_evaluation.auth.AssessmentApiKeyVerifier;
import vacademy.io.assessment_service.features.open_evaluation.config.OpenApiProperties;
import vacademy.io.common.auth.apikey.ApiKeyAuthentication;
import vacademy.io.common.auth.apikey.ApiKeyPrincipal;
import vacademy.io.common.auth.config.JsonAuthEntryPoint;
import vacademy.io.common.auth.dto.UserServiceDTO;
import vacademy.io.common.auth.entity.RefreshToken;
import vacademy.io.common.auth.entity.Role;
import vacademy.io.common.auth.entity.User;
import vacademy.io.common.auth.entity.UserRole;
import vacademy.io.common.auth.filter.InternalAuthFilter;
import vacademy.io.common.auth.filter.JwtAuthFilter;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.auth.repository.RefreshTokenRepository;
import vacademy.io.common.auth.repository.UserActivityRepository;
import vacademy.io.common.auth.repository.UserRepository;
import vacademy.io.common.auth.service.ClientAuthenticationService;
import vacademy.io.common.auth.service.JwtService;
import vacademy.io.common.auth.service.RefreshTokenService;
import vacademy.io.common.auth.service.UserActivityTrackingService;
import vacademy.io.common.exceptions.InvalidTokenException;

import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.AdditionalAnswers.returnsFirstArg;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Requests through this service's own security chain with an access token and with a refresh token,
 * while {@code security.jwt.token-kind.mode} is log and while it is enforce. Saving, submitting and
 * restarting an attempt take their user from this service's own registrations and follow the same
 * rule as every other route.
 */
class AssessmentJwtAuthFilterTokenKindTest {

    private static final String SUBJECT = "amy";
    private static final String INSTITUTE = "inst-1";
    private static final String START = "/assessment-service/assessment/learner/assessment-start-assessment";
    private static final List<String> ATTEMPT = List.of(
            "/assessment-service/assessment/learner/status/update",
            "/assessment-service/assessment/learner/status/submit",
            "/assessment-service/assessment/learner/status/restart");
    private static final String OPEN = "/assessment-service/health/ping";
    private static final String OTHER_KEY = "00112233445566778899aabbccddeeff00112233445566778899aabbccddeeff";
    private static final String LOGIN = "s0123456789abcde";

    private final Logger logger = (Logger) LoggerFactory.getLogger(JwtService.class);
    private final Level levelBefore = logger.getLevel();
    private final ListAppender<ILoggingEvent> logs = new ListAppender<>();

    private final UserDetailsService accounts = mock(UserDetailsService.class);
    private final AssessmentInternalUserDetailsService registrations = mock(AssessmentInternalUserDetailsService.class);
    private final UserActivityTrackingService activity = mock(UserActivityTrackingService.class);

    // The line is written once an hour for a user, so every test has a user of its own.
    private final User user = User.builder().id(UUID.randomUUID().toString()).username(SUBJECT).build();
    private final CustomUserDetails account = found();
    private final CustomUserDetails registration = found();
    private AnnotationConfigWebApplicationContext service;

    @BeforeEach
    void capture() {
        when(accounts.loadUserByUsername(INSTITUTE + "@" + SUBJECT)).thenReturn(account);
        when(registrations.loadUserByUsername(INSTITUTE + "@" + SUBJECT)).thenReturn(registration);
        clearInvocations(accounts, registrations);
        // Set here: a test that starts the whole service may have changed it for this process.
        logger.setLevel(Level.INFO);
        logs.start();
        logger.addAppender(logs);
    }

    @AfterEach
    void stop() {
        logger.detachAppender(logs);
        logger.setLevel(levelBefore);
        SecurityContextHolder.clearContext();
        if (service != null) {
            service.close();
        }
        // The mode is kept by the library: back to that of a service that sets nothing.
        try (AnnotationConfigApplicationContext plain = new AnnotationConfigApplicationContext()) {
            plain.getEnvironment().getPropertySources()
                    .addFirst(new MapPropertySource("test", Map.of("security.jwt.allow-ephemeral-key", "true")));
            plain.register(JwtService.class);
            plain.refresh();
        }
    }

    private CustomUserDetails found() {
        UserServiceDTO dto = new UserServiceDTO();
        dto.setUsername(SUBJECT);
        dto.setUserId(user.getId());
        dto.setAuthorities(List.of("STUDENT"));
        return new CustomUserDetails(dto);
    }

    /** Spring Boot switches web security on for the service; the rules are the service's own. */
    @EnableWebSecurity
    static class WebSecurity {
    }

    /** Starts the service's security chain with this setting. */
    private void start(String mode) {
        if (service != null) {
            service.close();
        }
        service = new AnnotationConfigWebApplicationContext();
        service.setServletContext(new MockServletContext());
        service.getEnvironment().getPropertySources().addFirst(new MapPropertySource("test", Map.of(
                "security.jwt.token-kind.mode", mode,
                "security.jwt.allow-ephemeral-key", "true",
                "spring.application.name", "assessment_service")));
        service.addBeanFactoryPostProcessor(beans -> {
            beans.registerSingleton("accounts", accounts);
            beans.registerSingleton("registrations", registrations);
            beans.registerSingleton("activity", activity);
            beans.registerSingleton("activities", mock(UserActivityRepository.class));
            beans.registerSingleton("clients", mock(ClientAuthenticationService.class));
            beans.registerSingleton("apiKeys", mock(AssessmentApiKeyVerifier.class));
            beans.registerSingleton("cors", (CorsConfigurationSource) new UrlBasedCorsConfigurationSource());
        });
        service.register(WebSecurity.class, ApplicationSecurityConfig.class, AssessmentJwtAuthFilter.class,
                JwtService.class, JsonAuthEntryPoint.class, InternalAuthFilter.class, OpenApiProperties.class);
        service.refresh();
        logs.list.clear();
    }

    private String accessToken() {
        Role role = new Role();
        role.setName("STUDENT");
        UserRole held = new UserRole();
        held.setRole(role);
        held.setInstituteId(INSTITUTE);
        return new JwtService().generateLearnerPortalToken(user, List.of(held), null, LOGIN);
    }

    /** A refresh token from the service that issues them, for a login that may go unused this many days. */
    private String refreshToken(int idleDays) {
        UserRepository users = mock(UserRepository.class);
        when(users.findByUsername(SUBJECT)).thenReturn(Optional.of(user));
        RefreshTokenRepository rows = mock(RefreshTokenRepository.class);
        when(rows.save(any(RefreshToken.class))).then(returnsFirstArg());
        RefreshTokenService logins = new RefreshTokenService();
        ReflectionTestUtils.setField(logins, "userRepository", users);
        ReflectionTestUtils.setField(logins, "refreshTokenRepository", rows);
        ReflectionTestUtils.setField(logins, "jwtService", new JwtService());
        ReflectionTestUtils.setField(logins, "perDevice", true);
        ReflectionTestUtils.setField(logins, "idleDays", idleDays);
        return logins.createRefreshToken(SUBJECT, "web").getToken();
    }

    private String refreshToken() {
        return refreshToken(60);
    }

    /** One request and what became of it. */
    private static final class Call {
        final MockHttpServletRequest request;
        final MockHttpServletResponse response = new MockHttpServletResponse();
        int served;
        Authentication caller;

        Call(String uri, String bearer) {
            request = new MockHttpServletRequest(uri.equals(OPEN) ? "GET" : "POST", uri);
            request.setServletPath(uri);
            request.addHeader("Authorization", "Bearer " + bearer);
            request.addHeader("clientId", INSTITUTE);
        }
    }

    private Call send(String uri, String bearer) throws Exception {
        Call call = new Call(uri, bearer);
        pass(call);
        return call;
    }

    private void pass(Call call) throws Exception {
        service.getBean(FilterChainProxy.class).doFilter(call.request, call.response, (request, response) -> {
            call.served++;
            call.caller = SecurityContextHolder.getContext().getAuthentication();
        });
    }

    /** Signed in as {@code expected}, found in the one place this route looks, and recorded once. */
    private void assertSignedIn(Call call, CustomUserDetails expected) {
        String uri = call.request.getRequestURI();
        assertEquals(200, call.response.getStatus(), uri);
        assertEquals(1, call.served, uri);
        assertSame(expected, call.caller.getPrincipal(), uri);
        assertSame(expected, call.request.getAttribute("user"), uri);
        assertNull(call.request.getAttribute(JwtAuthFilter.AUTH_FAILURE_REASON), uri);
        if (expected == registration) {
            verify(registrations).loadUserByUsername(INSTITUTE + "@" + SUBJECT);
            verifyNoInteractions(accounts);
        } else {
            verify(accounts).loadUserByUsername(INSTITUTE + "@" + SUBJECT);
            verifyNoInteractions(registrations);
        }
        verify(activity).logUserActivity(eq(user.getId()), eq(INSTITUTE), any(), eq(uri), any(), any(), any(), any(),
                any(), any());
        verify(activity).createOrUpdateSession(eq(user.getId()), eq(INSTITUTE), any(), any(), any());
        clearInvocations(accounts, registrations, activity);
    }

    /** Refused with the answer of a token that is not valid; nobody was looked up and nothing recorded. */
    private void assertRefused(Call call) throws Exception {
        String uri = call.request.getRequestURI();
        assertEquals(403, call.response.getStatus(), uri);
        assertEquals("{\"error\":\"TOKEN_INVALID\",\"message\":\"The sign-in token is not valid. Please sign in again.\","
                + "\"path\":\"" + uri + "\"}", call.response.getContentAsString(), uri);
        assertEquals(0, call.served, uri);
        assertNull(call.request.getAttribute("user"), uri);
        verifyNoInteractions(accounts, registrations, activity);
    }

    private List<String> lines() {
        return logs.list.stream().map(ILoggingEvent::getFormattedMessage).toList();
    }

    private String line(String mode) {
        return "TOKEN_KIND_NOT_ACCESS service=assessment_service kind=refresh user=" + user.getId() + " mode=" + mode;
    }

    @Test
    void anAccessTokenSignsInOnEveryRouteInEitherMode() throws Exception {
        String token = accessToken();
        for (String mode : List.of("log", "enforce")) {
            start(mode);
            assertSignedIn(send(START, token), account);
            for (String uri : ATTEMPT) {
                assertSignedIn(send(uri, token), registration);
            }
            assertSignedIn(send(OPEN, token), account);
            assertEquals(List.of(), lines());
        }
    }

    @Test
    void inLogModeARefreshTokenSignsInOnEveryRoute() throws Exception {
        start("log");
        String token = refreshToken();
        assertSignedIn(send(START, token), account);
        for (String uri : ATTEMPT) {
            assertSignedIn(send(uri, token), registration);
        }
        assertSignedIn(send(OPEN, token), account);
    }

    @Test
    void inLogModeARefreshTokenWritesOneLineAnHour() throws Exception {
        start("log");
        String token = refreshToken();
        for (String uri : ATTEMPT) {
            assertSignedIn(send(uri, token), registration);
        }
        assertSignedIn(send(START, token), account);
        assertEquals(List.of(line("log")), lines());
    }

    @Test
    void inEnforceModeARefreshTokenIsRefusedOnEveryRouteThatNeedsASignIn() throws Exception {
        start("enforce");
        String token = refreshToken();
        assertRefused(send(START, token));
        for (String uri : ATTEMPT) {
            assertRefused(send(uri, token));
        }
        // Nor does it matter which institute the request names, or that it names none.
        for (String uri : List.of(START, ATTEMPT.get(0))) {
            Call elsewhere = new Call(uri, token);
            elsewhere.request.removeHeader("clientId");
            pass(elsewhere);
            assertRefused(elsewhere);
            elsewhere = new Call(uri, token);
            elsewhere.request.removeHeader("clientId");
            elsewhere.request.addHeader("clientId", "inst-2");
            pass(elsewhere);
            assertRefused(elsewhere);
        }
        assertEquals(List.of(line("enforce")), lines());
    }

    @Test
    void inEnforceModeAnOpenRouteServesTheRequestAsItServesAnyone() throws Exception {
        start("enforce");
        Call call = send(OPEN, refreshToken());
        assertEquals(200, call.response.getStatus());
        assertEquals(1, call.served);
        assertInstanceOf(AnonymousAuthenticationToken.class, call.caller);
        assertNull(call.request.getAttribute("user"));
        verifyNoInteractions(accounts, registrations, activity);
    }

    @Test
    void theAnswerIsThatOfALoginThatWasEnded() throws Exception {
        start("enforce");
        // A password change ten minutes from now has ended every login there is.
        account.setLoginCutoff(System.currentTimeMillis() + 600_000, null);
        Call ended = send(START, accessToken());
        assertEquals(403, ended.response.getStatus());
        assertEquals(0, ended.served);
        clearInvocations(accounts);

        Call refresh = send(START, refreshToken());
        assertRefused(refresh);
        assertEquals(ended.response.getContentAsString(), refresh.response.getContentAsString());
        for (String header : ended.response.getHeaderNames()) {
            assertEquals(ended.response.getHeaders(header), refresh.response.getHeaders(header), header);
        }
        assertEquals(ended.response.getHeaderNames(), refresh.response.getHeaderNames());
    }

    @Test
    void afterALogOutTheRefreshTokenOfThatLoginIsRefusedInEnforceMode() throws Exception {
        String access = accessToken();
        String refresh = refreshToken();
        account.setEndedLogins(List.of(LOGIN));

        start("log");
        assertEquals(460, send(START, access).response.getStatus());
        clearInvocations(accounts);
        assertSignedIn(send(START, refresh), account);

        start("enforce");
        assertEquals(460, send(START, access).response.getStatus());
        clearInvocations(accounts);
        assertRefused(send(START, refresh));

        // An attempt in progress can still be handed in with the access token, in either mode: the
        // registrations of this service do not know which logins were ended.
        for (String uri : ATTEMPT) {
            assertSignedIn(send(uri, access), registration);
            assertRefused(send(uri, refresh));
        }
    }

    @Test
    void aTokenThatDoesNotVerifyOrHasRunOutHasTheSameAnswerInEitherMode() throws Exception {
        long now = System.currentTimeMillis();
        String anotherIssuer = Jwts.builder().setClaims(new HashMap<>(Map.of("user", user.getId()))).setSubject(SUBJECT)
                .setExpiration(new Date(now + 600_000))
                .signWith(Keys.hmacShaKeyFor(Decoders.BASE64.decode(OTHER_KEY)), SignatureAlgorithm.HS256).compact();
        for (String mode : List.of("log", "enforce")) {
            start(mode);
            for (String token : List.of(refreshToken(-1), anotherIssuer, "undefined")) {
                Call call = new Call(START, token);
                InvalidTokenException thrown = assertThrows(InvalidTokenException.class, () -> pass(call), mode);
                assertEquals("Invalid Token", thrown.getMessage());
                assertEquals(401, thrown.getStatus().value());
                assertEquals(0, call.served);
                assertNull(call.request.getAttribute(JwtAuthFilter.AUTH_FAILURE_REASON));
            }
            assertEquals(List.of(), lines());
        }
        verifyNoInteractions(accounts, registrations, activity);
    }

    @Test
    void aRequestMadeWithAnApiKeyKeepsItsCaller() throws Exception {
        start("enforce");
        ApiKeyAuthentication key = new ApiKeyAuthentication(ApiKeyPrincipal.builder().keyId("key-1")
                .instituteId(INSTITUTE).build());
        SecurityContextHolder.getContext().setAuthentication(key);
        Call call = new Call(START, refreshToken());

        service.getBean(AssessmentJwtAuthFilter.class).doFilterInternal(call.request, call.response,
                (request, response) -> call.served++);

        assertEquals(1, call.served);
        assertSame(key, SecurityContextHolder.getContext().getAuthentication());
        assertNull(call.request.getAttribute(JwtAuthFilter.AUTH_FAILURE_REASON));
        assertEquals(List.of(), lines());
    }

    @Test
    void theTwoTokensAreDifferentKindsOfTheSameUser() {
        String access = accessToken();
        String refresh = refreshToken();
        assertNotEquals(access, refresh);
        for (String token : List.of(access, refresh)) {
            assertEquals(user.getId(), JwtService.parseSignedClaims(token).get("user"));
            assertEquals(SUBJECT, JwtService.parseSignedClaims(token).getSubject());
        }
        assertTrue(JwtService.parseSignedClaims(access).get("authorities") instanceof Map<?, ?>);
        assertNull(JwtService.parseSignedClaims(refresh).get("authorities"));
    }
}
