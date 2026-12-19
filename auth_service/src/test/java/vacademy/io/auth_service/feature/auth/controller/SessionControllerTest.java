package vacademy.io.auth_service.feature.auth.controller;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.test.util.ReflectionTestUtils;
import vacademy.io.auth_service.feature.user.service.UserSessionService;
import vacademy.io.common.auth.entity.User;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.auth.service.JwtService;
import vacademy.io.common.exceptions.VacademyException;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** Nobody reads, makes or ends another person's sessions. */
class SessionControllerTest {

    private final UserSessionService sessions = mock(UserSessionService.class);
    private final SessionController controller = new SessionController();

    SessionControllerTest() {
        ReflectionTestUtils.setField(controller, "userSessionService", sessions);
    }

    private static String tokenOf(String userId) {
        User user = new User();
        user.setId(userId);
        user.setUsername(userId);
        user.setFullName(userId);
        return new JwtService().generateToken(user, List.of(), List.of());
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
}
