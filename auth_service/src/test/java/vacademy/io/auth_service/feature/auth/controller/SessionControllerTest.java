package vacademy.io.auth_service.feature.auth.controller;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import io.jsonwebtoken.JwtBuilder;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.SignatureAlgorithm;
import io.jsonwebtoken.security.Keys;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.util.ReflectionTestUtils;
import vacademy.io.auth_service.feature.auth.service.LoginCutoffService;
import vacademy.io.auth_service.feature.auth.dto.ActiveSessionDTO;
import vacademy.io.auth_service.feature.user.service.UserSessionService;
import vacademy.io.common.auth.entity.Role;
import vacademy.io.common.auth.entity.User;
import vacademy.io.common.auth.entity.UserSession;
import vacademy.io.common.auth.entity.UserRole;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.auth.repository.UserSessionRepository;
import vacademy.io.common.auth.service.JwtService;
import vacademy.io.common.auth.util.LoginCutoff;
import vacademy.io.common.exceptions.VacademyException;

import java.security.Key;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** Nobody reads, makes or ends another person's sessions. */
class SessionControllerTest {

    private static final long MINUTE = 60_000L;

    private final UserSessionService sessions = mock(UserSessionService.class);
    private final SessionController controller = new SessionController();

    private final Logger controllerLog = (Logger) LoggerFactory.getLogger(SessionController.class);
    private final ListAppender<ILoggingEvent> logs = new ListAppender<>();

    SessionControllerTest() {
        ReflectionTestUtils.setField(controller, "userSessionService", sessions);
    }

    @BeforeEach
    void listen() {
        logs.start();
        controllerLog.addAppender(logs);
    }

    @AfterEach
    void stopListening() {
        controllerLog.detachAppender(logs);
    }

    private static String tokenOf(String userId) {
        User user = new User();
        user.setId(userId);
        user.setUsername(userId);
        user.setFullName(userId);
        return new JwtService().generateToken(user, List.of(), List.of());
    }

    /** What a token of one login says, before it is signed; a negative {@code endsInMillis} is one that ran out. */
    private static JwtBuilder tokenOfLogin(String loginKey, long endsInMillis) {
        long now = System.currentTimeMillis();
        return Jwts.builder().setClaims(Map.of("user", "me", LoginCutoff.LOGIN_CLAIM, loginKey)).setSubject("me")
                .setIssuedAt(new Date(now - 60 * MINUTE)).setExpiration(new Date(now + endsInMillis));
    }

    private static String signedHere(JwtBuilder token) {
        return token.signWith(JwtService.signingKey(), SignatureAlgorithm.HS256).compact();
    }

    /** The first token, saying what the second one says. */
    private static String sayingWhat(String token, String other) {
        String[] parts = token.split("\\.");
        return parts[0] + "." + other.split("\\.")[1] + "." + parts[2];
    }

    private ResponseEntity<String> logOutWith(String authorization) {
        MockHttpServletRequest request = new MockHttpServletRequest();
        if (authorization != null) {
            request.addHeader("Authorization", authorization);
        }
        return controller.logoutCurrentSession(request);
    }

    private List<String> linesStarting(String marker) {
        return logs.list.stream().map(ILoggingEvent::getFormattedMessage).filter(m -> m.startsWith(marker)).toList();
    }

    private static Map<String, String> select(String userId, String token) {
        Map<String, String> body = new HashMap<>();
        body.put("user_id", userId);
        body.put("institute_id", "inst-a");
        body.put("access_token", token);
        return body;
    }

    private static UserRole roleIn(String instituteId, String roleName, String status) {
        Role role = new Role();
        role.setName(roleName);
        UserRole userRole = new UserRole();
        userRole.setRole(role);
        userRole.setInstituteId(instituteId);
        userRole.setStatus(status);
        return userRole;
    }

    private static User me() {
        User user = new User();
        user.setId("me");
        user.setUsername("me");
        user.setFullName("me");
        return user;
    }

    /** The token sign-in writes for an account with these roles. */
    private static String tokenWithRoles(UserRole... roles) {
        return new JwtService().generateToken(me(), List.of(roles), List.of());
    }

    /** Tokens of accounts that do not belong to inst-a. */
    private static List<String> tokensOfOthers() {
        return List.of(
                // belongs to another institute only
                tokenWithRoles(roleIn("inst-b", "STUDENT", "ACTIVE")),
                // the role here was taken away
                tokenWithRoles(roleIn("inst-a", "STUDENT", "DISABLED"), roleIn("inst-c", "STUDENT", "ACTIVE")),
                tokenWithRoles(roleIn("inst-a", "TEACHER", "DELETED"), roleIn("inst-b", "TEACHER", "ACTIVE"),
                        roleIn("inst-c", "STUDENT", "ACTIVE")),
                // an account with no role anywhere
                tokenWithRoles());
    }

    /** The lines written for {@link #tokensOfOthers()} choosing inst-a, in order. */
    private static List<String> linesForOthers(boolean enforced) {
        String line = "SESSION_INSTITUTE_NOT_MEMBER enforced=" + enforced + " user=me institute=inst-a listed=";
        return List.of(line + 1, line + 1, line + 2, line + 0);
    }

    private void sessionInstituteMode(String mode) {
        ReflectionTestUtils.setField(controller, "sessionInstituteMode", mode);
    }

    /** The tokens a session was opened with under inst-a, in order. */
    private List<String> tokensOfSessionsOpened(int count) {
        ArgumentCaptor<String> tokens = ArgumentCaptor.forClass(String.class);
        verify(sessions, times(count)).createSession(eq("me"), eq("inst-a"), tokens.capture(), eq("WEB"));
        return tokens.getAllValues();
    }

    @Test
    void choosingAnInstituteNeedsThatUsersOwnToken() {
        for (Map<String, String> body : List.of(select("victim", tokenOf("me")), select("victim", "a.b.c"),
                select("victim", null), select(null, tokenOf("me")))) {
            assertEquals(HttpStatus.UNAUTHORIZED,
                    assertThrows(VacademyException.class, () -> controller.selectInstitute(body)).getStatus());
        }
        verifyNoInteractions(sessions);

        String mine = tokenOf("me");
        when(sessions.checkSessionLimit("me", "inst-a")).thenReturn(Optional.empty());
        assertEquals(false, controller.selectInstitute(select("me", mine)).getBody().get("session_limit_exceeded"));
        verify(sessions).createSession("me", "inst-a", mine, "WEB");
    }

    @Test
    void endingASessionNeedsTheIdThePopupWasGiven() {
        when(sessions.terminateSession("ours")).thenReturn(true);
        assertEquals(HttpStatus.OK, controller.logoutSession("ours").getStatusCode());
        assertEquals(HttpStatus.FORBIDDEN,
                assertThrows(VacademyException.class, () -> controller.logoutSession("guessed")).getStatus());
    }

    @Test
    void onlyASignedInCallerIsActive() {
        assertEquals(HttpStatus.UNAUTHORIZED, controller.validateSession(null).getStatusCode());
        assertEquals(HttpStatus.OK, controller.validateSession(new CustomUserDetails()).getStatusCode());
    }

    @Test
    void loggingOutEndsTheSessionOfATokenSignedHere() {
        String live = tokenOf("me");
        String liveWithLoginKey = signedHere(tokenOfLogin("s0123456789abcde", MINUTE));
        String ranOut = signedHere(tokenOfLogin("s0123456789abcde", -MINUTE));
        String ranOutLongAgo = signedHere(tokenOfLogin("sfedcba987654321", -60L * 24 * 60 * MINUTE));

        for (String token : List.of(live, liveWithLoginKey, ranOut, ranOutLongAgo)) {
            ResponseEntity<String> answer = logOutWith("Bearer " + token);
            assertEquals(HttpStatus.OK, answer.getStatusCode());
            assertEquals("Session terminated.", answer.getBody());
            verify(sessions).terminateSessionByToken(token, "me");
        }
        assertTrue(linesStarting("LOGOUT_CURRENT_UNVERIFIED_TOKEN").isEmpty());
    }

    // ------------------------------------------------------------------ which session is ended

    private static final String SESSION = "jwt_session_";

    private final UserSessionRepository sessionRows = mock(UserSessionRepository.class);

    private final LoginCutoffService cutoff = mock(LoginCutoffService.class);

    /** The route with the real session service behind it, so the rows it ends can be seen. */
    private SessionController routeOverRows() {
        UserSessionService service = new UserSessionService();
        ReflectionTestUtils.setField(service, "sessionRepository", sessionRows);
        ReflectionTestUtils.setField(service, "loginCutoffService", cutoff);
        SessionController route = new SessionController();
        ReflectionTestUtils.setField(route, "userSessionService", service);
        return route;
    }

    private static UserSession row(String id, String userId, String name) {
        return UserSession.builder().id(id).userId(userId).sessionToken(name).isActive(true).build();
    }

    private static ResponseEntity<String> logOut(SessionController route, String token) {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("Authorization", "Bearer " + token);
        return route.logoutCurrentSession(request);
    }

    private static boolean signatureAccepted(String token) {
        try {
            JwtService.parseSignedClaims(token);
            return true;
        } catch (RuntimeException e) {
            return false;
        }
    }

    @Test
    void loggingOutEndsTheSessionOfThePersonTheTokenWasIssuedTo() {
        String mine = signedHere(tokenOfLogin("s0123456789abcde", MINUTE));
        String name = SESSION + "s0123456789abcde";
        when(sessionRows.findBySessionTokenAndIsActive(name, true))
                .thenReturn(List.of(row("mine", "me", name), row("theirs", "someone-else", name)));

        assertEquals(HttpStatus.OK, logOut(routeOverRows(), mine).getStatusCode());

        verify(sessionRows).endSessionById(eq("mine"), any());
        verify(sessionRows, never()).endSessionById(eq("theirs"), any());
        verify(sessionRows, never()).endSession(anyString(), any());
        verify(cutoff).logOut(mine);
    }

    @Test
    void aTokenWrittenAnotherWayEndsNoSessionOfAnotherPerson() {
        String mine = tokenOf("me");
        String[] parts = mine.split("\\.");
        List<String> writtenAnotherWay = List.of(
                parts[0] + ". " + parts[1] + "." + parts[2],
                parts[0] + "." + parts[1] + " ." + parts[2],
                parts[0] + ".\t" + parts[1] + "." + parts[2] + "~!~!~!~!",
                mine + "~!~!~!~!");

        int accepted = 0;
        for (String token : writtenAnotherWay) {
            // Whatever row the text names, here it is somebody else's.
            String name = SESSION + LoginCutoff.key(token);
            when(sessionRows.findBySessionTokenAndIsActive(name, true))
                    .thenReturn(List.of(row("theirs", "someone-else", name)));

            assertEquals(HttpStatus.OK, logOut(routeOverRows(), token).getStatusCode());

            if (signatureAccepted(token)) {
                accepted++;
                verify(sessionRows, times(accepted)).findBySessionTokenAndIsActive(name, true);
            }
        }
        assertTrue(accepted > 0, "at least one of these spellings passes the signature check, so the rule is exercised");
        verify(sessionRows, never()).endSessionById(anyString(), any());
        verify(sessionRows, never()).endSession(anyString(), any());
    }

    @Test
    void aSignedTokenThatNamesNobodyEndsNothing() {
        long now = System.currentTimeMillis();
        List<String> namingNobody = List.of(
                // signed here, but not a login token: no user in it
                signedHere(Jwts.builder().setSubject("someone@example.com")
                        .setIssuedAt(new Date(now)).setExpiration(new Date(now + MINUTE))),
                signedHere(Jwts.builder().setClaims(Map.of("user", " ")).setSubject("x")
                        .setIssuedAt(new Date(now)).setExpiration(new Date(now + MINUTE))),
                signedHere(Jwts.builder().setClaims(Map.of("user", 42)).setSubject("x")
                        .setIssuedAt(new Date(now)).setExpiration(new Date(now + MINUTE))),
                signedHere(Jwts.builder().setSubject("someone@example.com")
                        .setIssuedAt(new Date(now - 2 * MINUTE)).setExpiration(new Date(now - MINUTE))));

        SessionController route = routeOverRows();
        for (String token : namingNobody) {
            assertEquals(HttpStatus.OK, logOut(route, token).getStatusCode());
        }

        verifyNoInteractions(sessionRows);
        verifyNoInteractions(cutoff);
        assertEquals(namingNobody.size(), linesStarting("LOGOUT_CURRENT_UNVERIFIED_TOKEN reason=noUser").size());
    }

    /** Called directly: in the service the request filter answers a token that ran out before this route. */
    @Test
    void aTokenThatRanOutStillEndsOnlyItsOwnPersonsSession() {
        String ranOut = signedHere(tokenOfLogin("s0123456789abcde", -MINUTE));
        String name = SESSION + "s0123456789abcde";
        when(sessionRows.findBySessionTokenAndIsActive(name, true))
                .thenReturn(List.of(row("theirs", "someone-else", name), row("mine", "me", name)));

        assertEquals(HttpStatus.OK, logOut(routeOverRows(), ranOut).getStatusCode());

        verify(sessionRows, times(1)).endSessionById(anyString(), any());
        verify(sessionRows).endSessionById(eq("mine"), any());
    }

    @Test
    void loggingOutWithATokenNotSignedHereEndsNothing() {
        Key anotherKey = Keys.secretKeyFor(SignatureAlgorithm.HS256);
        String mine = signedHere(tokenOfLogin("s0123456789abcde", MINUTE));
        String mineRanOut = signedHere(tokenOfLogin("s0123456789abcde", -MINUTE));
        List<String> notSignedHere = List.of(
                tokenOfLogin("s0123456789abcde", MINUTE).signWith(anotherKey, SignatureAlgorithm.HS256).compact(),
                tokenOfLogin("s0123456789abcde", -MINUTE).signWith(anotherKey, SignatureAlgorithm.HS256).compact(),
                // no signature at all
                tokenOfLogin("s0123456789abcde", MINUTE).compact(),
                tokenOfLogin("s0123456789abcde", -MINUTE).compact(),
                // our signature, on a token that names another login
                sayingWhat(mine, tokenOfLogin("sfedcba987654321", MINUTE).compact()),
                sayingWhat(mine, tokenOfLogin("sfedcba987654321", -MINUTE).compact()),
                // our token with the signature cut off
                mine.substring(0, mine.lastIndexOf('.') + 1),
                mineRanOut.substring(0, mineRanOut.lastIndexOf('.') + 1),
                "a.b.c",
                "undefined",
                "");

        for (String token : notSignedHere) {
            ResponseEntity<String> answer = logOutWith("Bearer " + token);
            assertEquals(HttpStatus.OK, answer.getStatusCode());
            assertEquals("Session terminated.", answer.getBody());
        }

        verifyNoInteractions(sessions);
        List<String> lines = linesStarting("LOGOUT_CURRENT_UNVERIFIED_TOKEN");
        assertEquals(notSignedHere.size(), lines.size(), "one line for each");
        for (String line : lines) {
            assertTrue(line.matches("LOGOUT_CURRENT_UNVERIFIED_TOKEN reason=[A-Za-z]+"), line);
            for (String token : notSignedHere) {
                for (String part : token.split("\\.")) {
                    assertFalse(part.length() > 1 && line.contains(part), "nothing of the token is written");
                }
            }
        }
    }

    @Test
    void anInstituteThePersonBelongsToOpensASession() {
        when(sessions.checkSessionLimit("me", "inst-a")).thenReturn(Optional.empty());
        List<String> members = List.of(
                // what the learner app sends: a learner of two institutes picks one of them
                tokenWithRoles(roleIn("inst-a", "STUDENT", "ACTIVE"), roleIn("inst-b", "STUDENT", "ACTIVE")),
                new JwtService().generateLearnerPortalToken(me(),
                        List.of(roleIn("inst-b", "STUDENT", "ACTIVE"), roleIn("inst-a", "PARENT", "ACTIVE")), List.of()),
                // invited, first sign-in still to come
                tokenWithRoles(roleIn("inst-a", "STUDENT", "INVITED"), roleIn("inst-c", "STUDENT", "ACTIVE")),
                // staff here, learner elsewhere
                tokenWithRoles(roleIn("inst-a", "TEACHER", "ACTIVE"), roleIn("inst-b", "STUDENT", "ACTIVE")),
                // one role here taken away, another still held
                tokenWithRoles(roleIn("inst-a", "TEACHER", "DISABLED"), roleIn("inst-a", "STUDENT", "ACTIVE")));

        List<String> asked = new java.util.ArrayList<>();
        for (String mode : new String[] {"log", "enforce"}) {
            sessionInstituteMode(mode);
            for (String token : members) {
                assertEquals(false,
                        controller.selectInstitute(select("me", token)).getBody().get("session_limit_exceeded"));
                asked.add(token);
            }
        }

        assertEquals(asked, tokensOfSessionsOpened(2 * members.size()));

        // and the other of the two
        when(sessions.checkSessionLimit("me", "inst-b")).thenReturn(Optional.empty());
        Map<String, String> other = select("me", members.get(0));
        other.put("institute_id", "inst-b");
        assertEquals(false, controller.selectInstitute(other).getBody().get("session_limit_exceeded"));
        verify(sessions).createSession("me", "inst-b", members.get(0), "WEB");

        assertTrue(linesStarting("SESSION_INSTITUTE_NOT_MEMBER").isEmpty());
    }

    @Test
    void byDefaultAnotherInstituteOpensASessionAndIsNoted() {
        when(sessions.checkSessionLimit("me", "inst-a")).thenReturn(Optional.empty());
        List<String> others = tokensOfOthers();

        for (String token : others) {
            assertEquals(false,
                    controller.selectInstitute(select("me", token)).getBody().get("session_limit_exceeded"));
        }

        assertEquals(others, tokensOfSessionsOpened(others.size()));
        assertEquals(linesForOthers(false), linesStarting("SESSION_INSTITUTE_NOT_MEMBER"));
    }

    @Test
    void anotherInstituteIsRefusedWhenEnforced() {
        sessionInstituteMode("enforce");
        List<String> others = tokensOfOthers();

        for (String token : others) {
            VacademyException refused =
                    assertThrows(VacademyException.class, () -> controller.selectInstitute(select("me", token)));
            assertEquals(HttpStatus.FORBIDDEN, refused.getStatus());
            assertEquals("This account is not registered with this institute.", refused.getMessage());
        }

        verifyNoInteractions(sessions);
        assertEquals(linesForOthers(true), linesStarting("SESSION_INSTITUTE_NOT_MEMBER"));
    }

    @Test
    void theDeviceLimitAnswerIsTheSameInBothModes() {
        List<ActiveSessionDTO> open = List.of(ActiveSessionDTO.builder().sessionId("ticket").build());
        when(sessions.checkSessionLimit("me", "inst-a")).thenReturn(Optional.of(open));
        String member = tokenWithRoles(roleIn("inst-a", "STUDENT", "ACTIVE"), roleIn("inst-b", "STUDENT", "ACTIVE"));

        for (String mode : new String[] {"log", "enforce"}) {
            sessionInstituteMode(mode);
            Map<String, Object> answer = controller.selectInstitute(select("me", member)).getBody();
            assertEquals(true, answer.get("session_limit_exceeded"));
            assertEquals(open, answer.get("active_sessions"));
        }

        // in log mode another institute gets the same answer
        sessionInstituteMode("log");
        Map<String, Object> answer = controller.selectInstitute(select("me", tokensOfOthers().get(0))).getBody();
        assertEquals(true, answer.get("session_limit_exceeded"));
        assertEquals(open, answer.get("active_sessions"));
        verify(sessions, never()).createSession(any(), any(), any(), any());
    }

    @Test
    void theSwitchIsLogUnlessTheEnvironmentSaysOtherwise() throws Exception {
        java.lang.reflect.Field mode = SessionController.class.getDeclaredField("sessionInstituteMode");
        assertEquals("${security.session-institute.mode:log}",
                mode.getAnnotation(org.springframework.beans.factory.annotation.Value.class).value());
        assertEquals("log", ReflectionTestUtils.getField(new SessionController(), "sessionInstituteMode"));
        java.util.Properties properties = new java.util.Properties();
        try (java.io.InputStream in = SessionController.class.getResourceAsStream("/application.properties")) {
            properties.load(in);
        }
        assertEquals("${SECURITY_SESSION_INSTITUTE_MODE:log}", properties.getProperty("security.session-institute.mode"));
    }

    @Test
    void onlyTheWordEnforceRefuses() {
        when(sessions.checkSessionLimit("me", "inst-a")).thenReturn(Optional.empty());
        String other = tokensOfOthers().get(0);
        for (String served : new String[] {"log", " LOG ", "", null, "on", "true", "enforced"}) {
            sessionInstituteMode(served);
            assertEquals(false,
                    controller.selectInstitute(select("me", other)).getBody().get("session_limit_exceeded"));
        }
        for (String refusing : new String[] {"enforce", " ENFORCE ", "Enforce"}) {
            sessionInstituteMode(refusing);
            assertEquals(HttpStatus.FORBIDDEN,
                    assertThrows(VacademyException.class, () -> controller.selectInstitute(select("me", other)))
                            .getStatus());
        }
        assertEquals(java.util.Collections.nCopies(7, other), tokensOfSessionsOpened(7));
    }

    @Test
    void anInstituteIdThatIsNotOneIsNeverWritten() {
        when(sessions.checkSessionLimit(any(), any())).thenReturn(Optional.empty());
        String member = tokenWithRoles(roleIn("inst-a", "STUDENT", "ACTIVE"), roleIn("inst-b", "STUDENT", "ACTIVE"));
        String[] notIds = {null, "", " ", "someone@example.com", "inst-a\nSESSION_INSTITUTE_NOT_MEMBER", member,
                "0123456789012345678901234567890123456"};

        for (String mode : new String[] {"log", "enforce"}) {
            sessionInstituteMode(mode);
            for (String instituteId : notIds) {
                Map<String, String> body = select("me", member);
                body.put("institute_id", instituteId);
                if ("enforce".equals(mode)) {
                    assertEquals(HttpStatus.FORBIDDEN,
                            assertThrows(VacademyException.class, () -> controller.selectInstitute(body)).getStatus());
                } else {
                    assertEquals(false, controller.selectInstitute(body).getBody().get("session_limit_exceeded"));
                }
            }
        }

        List<String> lines = linesStarting("SESSION_INSTITUTE_NOT_MEMBER");
        assertEquals(2 * notIds.length, lines.size());
        for (String line : lines) {
            assertTrue(line.matches("SESSION_INSTITUTE_NOT_MEMBER enforced=(true|false) user=me institute=- listed=2"),
                    line);
        }
    }

    @Test
    void choosingAnInstituteNeedsThatUsersOwnTokenWhenEnforcedToo() {
        sessionInstituteMode("enforce");
        String theirs = new JwtService().generateToken(
                User.builder().id("them").username("them").fullName("them").build(),
                List.of(roleIn("inst-a", "STUDENT", "ACTIVE")), List.of());
        String ranOut = signedHere(tokenOfLogin("s0123456789abcde", -MINUTE));

        for (Map<String, String> body : List.of(select("me", theirs), select("me", ranOut), select("me", "a.b.c"),
                select("me", null))) {
            assertEquals(HttpStatus.UNAUTHORIZED,
                    assertThrows(VacademyException.class, () -> controller.selectInstitute(body)).getStatus());
        }
        verifyNoInteractions(sessions);
        assertTrue(linesStarting("SESSION_INSTITUTE_NOT_MEMBER").isEmpty());
    }

    @Test
    void loggingOutWithoutATokenEndsNothing() {
        for (String authorization : new String[] {null, "", "Basic abc"}) {
            ResponseEntity<String> answer = logOutWith(authorization);
            assertEquals(HttpStatus.OK, answer.getStatusCode());
            assertEquals("Session terminated.", answer.getBody());
        }
        verifyNoInteractions(sessions);
        assertTrue(logs.list.isEmpty());
    }
}
