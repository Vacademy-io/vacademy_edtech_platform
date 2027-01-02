package vacademy.io.admin_core_service.features.auth_service.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.HttpServerErrorException;
import vacademy.io.admin_core_service.features.auth_service.util.StoredLogin;
import vacademy.io.common.auth.dto.UserDTO;
import vacademy.io.common.core.internal_api_wrapper.InternalClientUtils;
import vacademy.io.common.exceptions.VacademyException;

import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

/** The stored login and the learner session name whom they are for: the institute, and the person who asks. */
class AuthServiceLoginForInstituteTest {

    private static final String LOGIN = "/auth-service/internal/user/user-by-id-with-password?userId=u1";
    private static final String SESSION =
            "/auth-service/v1/internal/generate-token-for-learner?userId=u1&instituteId=inst-1";

    private final InternalClientUtils client = mock(InternalClientUtils.class);
    private AuthService authService;

    @BeforeEach
    void setUp() {
        authService = new AuthService();
        ReflectionTestUtils.setField(authService, "hmacClientUtils", client);
        ReflectionTestUtils.setField(authService, "clientName", "admin_core_service");
        ReflectionTestUtils.setField(authService, "authServerBaseUrl", "http://auth");
    }

    private void answer(String body) {
        when(client.makeHmacRequest(anyString(), anyString(), anyString(), anyString(), any()))
                .thenReturn(ResponseEntity.ok(body));
    }

    private void refuse(RuntimeException refusal) {
        when(client.makeHmacRequest(anyString(), anyString(), anyString(), anyString(), any())).thenThrow(refusal);
    }

    private void assertAsked(String route) {
        verify(client).makeHmacRequest(org.mockito.ArgumentMatchers.eq("admin_core_service"),
                org.mockito.ArgumentMatchers.eq("GET"), org.mockito.ArgumentMatchers.eq("http://auth"),
                org.mockito.ArgumentMatchers.eq(route), isNull());
        verifyNoMoreInteractions(client);
    }

    @Test
    @DisplayName("the stored login is asked for in the name of the institute it is used for")
    void theInstituteIsNamed() {
        answer("{\"id\":\"u1\",\"username\":\"asha\",\"password\":\"asha-pw\"}");
        UserDTO learner = authService.getUsersFromAuthServiceWithPasswordByUserId("u1", "inst-1");
        assertAsked(LOGIN + "&instituteId=inst-1");
        assertEquals("asha-pw", learner.getPassword());
        assertEquals("asha-pw", StoredLogin.passwordForMail(learner));
    }

    @Test
    @DisplayName("a login the institute is not given: the person, without the password")
    void aLoginThatIsNotGiven() {
        answer("{\"id\":\"u1\",\"username\":\"asha\",\"password\":null}");
        UserDTO learner = authService.getUsersFromAuthServiceWithPasswordByUserId("u1", "inst-1");
        assertEquals("asha", learner.getUsername());
        assertNull(learner.getPassword());
        assertEquals("(the one you already use)", StoredLogin.passwordForMail(learner));
        assertEquals("(the one you already use)", StoredLogin.passwordForMail((UserDTO) null));
        assertEquals("(the one you already use)", StoredLogin.passwordForMail(" "));
    }

    @Test
    @DisplayName("without an institute none is named, and nobody is not asked for")
    void withoutAnInstitute() {
        answer("{\"id\":\"u1\"}");
        authService.getUsersFromAuthServiceWithPasswordByUserId("u1", " ");
        assertAsked(LOGIN);
        InternalClientUtils unused = mock(InternalClientUtils.class);
        ReflectionTestUtils.setField(authService, "hmacClientUtils", unused);
        assertNull(authService.getUsersFromAuthServiceWithPasswordByUserId(null, "inst-1"));
        verifyNoInteractions(unused);
    }

    @Test
    @DisplayName("a session for somebody else names who opens it")
    void theViewerIsNamed() {
        answer("{\"access_token\":\"t\"}");
        assertEquals("t", authService.generateJwtTokensForViewer("u1", "inst-1", "staff-1").getAccessToken());
        assertAsked(SESSION + "&viewerUserId=staff-1");
    }

    @Test
    @DisplayName("the person's own session names nobody")
    void theirOwnSession() {
        answer("{\"access_token\":\"t\"}");
        authService.generateJwtTokensWithUser("u1", "inst-1");
        assertAsked(SESSION);
    }

    @Test
    @DisplayName("a session that is not started for the viewer is a 403 with the reason")
    void theReasonComesBack() {
        refuse(HttpClientErrorException.create(HttpStatus.FORBIDDEN, "Forbidden", HttpHeaders.EMPTY,
                "{\"ex\":\"They sign in themselves\"}".getBytes(StandardCharsets.UTF_8), StandardCharsets.UTF_8));
        VacademyException refused = assertThrows(VacademyException.class,
                () -> authService.generateJwtTokensForViewer("u1", "inst-1", "staff-1"));
        assertEquals(HttpStatus.FORBIDDEN, refused.getStatus());
        assertEquals("They sign in themselves", refused.getMessage());
    }

    @Test
    @DisplayName("any other failure is told as before")
    void anotherFailure() {
        refuse(HttpServerErrorException.create(HttpStatus.NOT_EXTENDED, "Not Extended", HttpHeaders.EMPTY,
                "{\"ex\":\"User not found\"}".getBytes(StandardCharsets.UTF_8), StandardCharsets.UTF_8));
        VacademyException failed = assertThrows(VacademyException.class,
                () -> authService.generateJwtTokensForViewer("u1", "inst-1", "staff-1"));
        assertEquals(HttpStatus.NOT_EXTENDED, failed.getStatus());
        assertEquals(true, failed.getMessage().startsWith("Failed to generate JWT tokens: "));
    }
}
