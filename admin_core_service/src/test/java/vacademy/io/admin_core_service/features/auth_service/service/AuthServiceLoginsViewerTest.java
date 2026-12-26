package vacademy.io.admin_core_service.features.auth_service.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.core.NestedExceptionUtils;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.client.HttpClientErrorException;
import vacademy.io.common.auth.dto.UserCredentials;
import vacademy.io.common.core.internal_api_wrapper.InternalClientUtils;
import vacademy.io.common.exceptions.VacademyException;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

/**
 * {@link AuthService#getUsersCredentialsForViewer}: logins asked for in the name of the signed-in
 * person they are fetched for, on a route of their own.
 */
class AuthServiceLoginsViewerTest {

    private static final String ROUTE = "/auth-service/v1/user/internal/users-credential/for-viewer";
    /** The answer for u1, u2 and u3: u2 has no stored password, u3 is not the viewer's to see. */
    private static final String TWO_OF_THREE = """
            [{"username":"asha","password":"asha-pw","user_id":"u1","face_file_id":null},
             {"username":"ravi","password":null,"user_id":"u2","face_file_id":null}]""";

    private final InternalClientUtils client = mock(InternalClientUtils.class);
    private AuthService authService;

    @BeforeEach
    void setUp() {
        authService = new AuthService();
        ReflectionTestUtils.setField(authService, "hmacClientUtils", client);
        ReflectionTestUtils.setField(authService, "clientName", "admin_core_service");
        ReflectionTestUtils.setField(authService, "authServerBaseUrl", "http://auth");
        answer(ResponseEntity.ok(TWO_OF_THREE));
    }

    private void answer(ResponseEntity<String> response) {
        when(client.makeHmacRequestWithEncodedRoute(anyString(), anyString(), anyString(), anyString(), any()))
                .thenReturn(response);
    }

    @Test
    @DisplayName("the viewer is named in the route, and the answer is given as it is")
    void theLoginsAreAskedForInTheNameOfTheViewer() {
        List<UserCredentials> logins = authService.getUsersCredentialsForViewer(List.of("u1", "u2", "u3"), "u-teacher");

        verify(client).makeHmacRequestWithEncodedRoute("admin_core_service", "POST", "http://auth",
                ROUTE + "?viewerUserId=u-teacher", List.of("u1", "u2", "u3"));
        verifyNoMoreInteractions(client);
        // An empty password keeps its entry; the person left out has none.
        assertEquals(List.of("u1", "u2"), logins.stream().map(UserCredentials::getUserId).toList());
        assertEquals(List.of("asha", "ravi"), logins.stream().map(UserCredentials::getUsername).toList());
        assertEquals(Arrays.asList("asha-pw", null), logins.stream().map(UserCredentials::getPassword).toList());
    }

    @Test
    @DisplayName("the viewer's id is one value of the route, whatever characters it holds")
    void theViewersIdIsEncoded() {
        authService.getUsersCredentialsForViewer(List.of("u1"), "a b&viewerUserId=c");
        verify(client).makeHmacRequestWithEncodedRoute("admin_core_service", "POST", "http://auth",
                ROUTE + "?viewerUserId=a+b%26viewerUserId%3Dc", List.of("u1"));
    }

    @Test
    @DisplayName("a list of nobody is not asked for")
    void noIdsAskNothing() {
        assertEquals(List.of(), authService.getUsersCredentialsForViewer(List.of(), "u-teacher"));
        assertEquals(List.of(), authService.getUsersCredentialsForViewer(null, "u-teacher"));
        verifyNoInteractions(client);
    }

    @Test
    @DisplayName("an answer that is no list is an error, not a list with everybody left out")
    void anAnswerThatIsNoListIsAnError() {
        for (String body : Arrays.asList(null, "", "null", "{\"password\":\"asha-pw\"}", "asha-pw")) {
            answer(ResponseEntity.ok(body));
            VacademyException error = assertThrows(VacademyException.class,
                    () -> authService.getUsersCredentialsForViewer(List.of("u1"), "u-teacher"), "body: " + body);
            // The sentence carries nothing of the answer.
            assertEquals("Failed to fetch user credentials for a viewer", error.getMessage());
        }
        // An empty list is an answer: everybody is left out.
        answer(ResponseEntity.ok("[]"));
        assertEquals(List.of(), authService.getUsersCredentialsForViewer(List.of("u1"), "u-teacher"));
    }

    @Test
    @DisplayName("a refusal of the call is an error that keeps its cause")
    void aCallThatIsNotAnswered() {
        when(client.makeHmacRequestWithEncodedRoute(anyString(), anyString(), anyString(), anyString(), any()))
                .thenThrow(HttpClientErrorException.create(HttpStatus.NOT_FOUND, "Not Found", HttpHeaders.EMPTY,
                        "no such route".getBytes(StandardCharsets.UTF_8), StandardCharsets.UTF_8));

        VacademyException error = assertThrows(VacademyException.class,
                () -> authService.getUsersCredentialsForViewer(List.of("u1"), "u-teacher"));
        assertEquals("Failed to fetch user credentials for a viewer", error.getMessage());
        assertInstanceOf(HttpClientErrorException.NotFound.class, NestedExceptionUtils.getMostSpecificCause(error));
    }

    @Test
    @DisplayName("the lookup that names no viewer uses its own route")
    void theLookupWithoutAViewer() {
        when(client.makeHmacRequest(anyString(), anyString(), anyString(), anyString(), any()))
                .thenReturn(ResponseEntity.ok(TWO_OF_THREE));

        assertEquals(2, authService.getUsersCredentials(List.of("u1", "u2")).size());
        verify(client).makeHmacRequest("admin_core_service", "POST", "http://auth",
                "/auth-service/v1/user/internal/users-credential", List.of("u1", "u2"));
        verifyNoMoreInteractions(client);

        // An answer that is no list: one sentence, with nothing of the answer in it.
        when(client.makeHmacRequest(anyString(), anyString(), anyString(), anyString(), any()))
                .thenReturn(ResponseEntity.ok("{\"password\":\"asha-pw\"}"));
        VacademyException error = assertThrows(VacademyException.class,
                () -> authService.getUsersCredentials(List.of("u1")));
        assertEquals("Failed to fetch user credentials", error.getMessage());
        assertNotNull(error.getCause());
    }
}
