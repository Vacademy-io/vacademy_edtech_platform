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
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.util.ReflectionTestUtils;
import vacademy.io.auth_service.feature.auth.service.LoginCutoffService;
import vacademy.io.auth_service.feature.user.service.UserSessionService;
import vacademy.io.common.auth.entity.User;
import vacademy.io.common.auth.entity.UserSession;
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

    /** The route with the real session service behind it, so the rows it ends can be seen. */
    private SessionController routeOverRows() {
        UserSessionService service = new UserSessionService();
        ReflectionTestUtils.setField(service, "sessionRepository", sessionRows);
        ReflectionTestUtils.setField(service, "loginCutoffService", mock(LoginCutoffService.class));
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
                verify(sessionRows).findBySessionTokenAndIsActive(name, true);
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
        assertEquals(namingNobody.size(), linesStarting("LOGOUT_CURRENT_UNVERIFIED_TOKEN reason=noUser").size());
    }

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
