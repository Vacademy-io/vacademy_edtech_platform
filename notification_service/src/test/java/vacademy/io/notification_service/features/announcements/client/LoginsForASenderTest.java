package vacademy.io.notification_service.features.announcements.client;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestTemplate;
import vacademy.io.common.auth.dto.UserCredentials;
import vacademy.io.common.core.internal_api_wrapper.InternalClientUtils;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** The logins of a mail are asked for in its sender's name, and a failed call is not an answer. */
class LoginsForASenderTest {

    private final InternalClientUtils calls = mock(InternalClientUtils.class);
    private final AuthServiceClient client = new AuthServiceClient(mock(RestTemplate.class), calls);

    @BeforeEach
    void setUp() {
        ReflectionTestUtils.setField(client, "authServiceBaseUrl", "http://auth");
        ReflectionTestUtils.setField(client, "clientName", "notification_service");
    }

    @Test
    void theSenderIsNamedAndThePeopleAreInTheBody() throws Exception {
        String answer = new ObjectMapper().writeValueAsString(
                List.of(new UserCredentials("learner-1-name", "stored-1", "learner-1", null)));
        when(calls.makeHmacRequestWithEncodedRoute(anyString(), anyString(), anyString(), anyString(), any()))
                .thenReturn(ResponseEntity.ok(answer));

        List<UserCredentials> logins = client.getUsersCredentialsForViewer(List.of("learner-1", "person-2"), "sender 1&x");

        assertThat(logins).singleElement().satisfies(login -> {
            assertThat(login.getUserId()).isEqualTo("learner-1");
            assertThat(login.getPassword()).isEqualTo("stored-1");
        });
        verify(calls).makeHmacRequestWithEncodedRoute("notification_service", "POST", "http://auth",
                "/auth-service/v1/user/internal/users-credential/for-viewer?viewerUserId=sender+1%26x",
                "[\"learner-1\",\"person-2\"]");
    }

    @Test
    void withoutASenderOrPeopleNobodyIsAsked() {
        assertThat(client.getUsersCredentialsForViewer(List.of("learner-1"), null)).isEmpty();
        assertThat(client.getUsersCredentialsForViewer(List.of("learner-1"), " ")).isEmpty();
        assertThat(client.getUsersCredentialsForViewer(List.of(), "sender-1")).isEmpty();
        assertThat(client.getUsersCredentialsForViewer(null, "sender-1")).isEmpty();
        verifyNoInteractions(calls);
    }

    @Test
    void aFailedCallIsThrown() {
        when(calls.makeHmacRequestWithEncodedRoute(anyString(), anyString(), anyString(), anyString(), any()))
                .thenThrow(new ResourceAccessException("no connection"))
                .thenReturn(ResponseEntity.ok().build())
                .thenReturn(ResponseEntity.ok("<html>"));
        List<String> people = List.of("learner-1");
        assertThatThrownBy(() -> client.getUsersCredentialsForViewer(people, "sender-1"))
                .isInstanceOf(ResourceAccessException.class);
        assertThatThrownBy(() -> client.getUsersCredentialsForViewer(people, "sender-1"))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> client.getUsersCredentialsForViewer(people, "sender-1"))
                .isInstanceOf(IllegalStateException.class);
    }
}
