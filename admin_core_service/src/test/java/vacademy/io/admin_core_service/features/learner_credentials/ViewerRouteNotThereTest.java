package vacademy.io.admin_core_service.features.learner_credentials;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.client.HttpClientErrorException;
import vacademy.io.admin_core_service.features.auth_service.constants.AuthServiceRoutes;
import vacademy.io.admin_core_service.features.auth_service.service.AuthService;
import vacademy.io.admin_core_service.features.learner_credentials.controller.LearnerCredentialController;
import vacademy.io.admin_core_service.features.learner_credentials.dto.LearnerCredentialSendResult;
import vacademy.io.admin_core_service.features.learner_credentials.enums.CredentialDeliveryMode;
import vacademy.io.admin_core_service.features.learner_credentials.service.CredentialSendGuard;
import vacademy.io.admin_core_service.features.learner_credentials.service.LearnerCredentialShareService;
import vacademy.io.admin_core_service.features.notification.enums.NotificationTemplateType;
import vacademy.io.admin_core_service.features.notification.service.DynamicNotificationService;
import vacademy.io.admin_core_service.features.notification.service.NotificationTemplateBindingService;
import vacademy.io.common.auth.dto.UserCredentials;
import vacademy.io.common.auth.dto.UserDTO;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.core.internal_api_wrapper.InternalClientUtils;
import vacademy.io.common.exceptions.VacademyException;

import java.util.List;
import java.util.Map;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.startsWith;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static vacademy.io.admin_core_service.features.learner_credentials.CredentialSendFixture.INSTITUTE;
import static vacademy.io.admin_core_service.features.learner_credentials.CredentialSendFixture.failedLine;
import static vacademy.io.admin_core_service.features.learner_credentials.CredentialSendFixture.login;

/**
 * The credential routes over an auth-service that answers 404 on the route that gives logins in a
 * staff member's name, and answers every other route. The real {@link AuthService} runs over a
 * stand-in for the call.
 */
class ViewerRouteNotThereTest {

    private static final String SEND = CredentialSendGuard.LEARNER_CREDENTIALS_SEND;
    private static final String STAFF = "staff-1";
    private static final String LEARNER = "learner-1";
    private static final String GUARDIAN = "guardian-1";

    private CredentialSendFixture fx;
    private InternalClientUtils client;
    private AuthService authService;
    private DynamicNotificationService sender;
    private CustomUserDetails teacher;

    @BeforeEach
    void setUp() throws Exception {
        fx = new CredentialSendFixture();
        teacher = fx.member(STAFF, "TEACHER");
        fx.onRecordIn(LEARNER, INSTITUTE);
        sender = mock(DynamicNotificationService.class);
        when(sender.sendLearnerCredentialsNotification(anyString(), any(), any(), any(), any(), any()))
                .thenReturn(true);

        client = mock(InternalClientUtils.class);
        authService = new AuthService();
        ReflectionTestUtils.setField(authService, "hmacClientUtils", client);
        ReflectionTestUtils.setField(authService, "clientName", "admin_core_service");
        ReflectionTestUtils.setField(authService, "authServerBaseUrl", "http://auth");
        when(client.makeHmacRequestWithEncodedRoute(anyString(), anyString(), anyString(),
                startsWith(AuthServiceRoutes.USERS_CREDENTIALS_FOR_VIEWER), any()))
                .thenThrow(HttpClientErrorException.create(HttpStatus.NOT_FOUND, "Not Found", HttpHeaders.EMPTY,
                        new byte[0], null));
        when(client.makeHmacRequestWithEncodedRoute(anyString(), anyString(), anyString(),
                startsWith(AuthServiceRoutes.USER_ROLE_MEMBERSHIPS), any()))
                .thenReturn(ResponseEntity.ok(new ObjectMapper().writeValueAsString(List.of(
                        Map.of("institute_id", INSTITUTE, "role_name", "STUDENT", "status", "ACTIVE")))));
        answerEach(AuthServiceRoutes.USERS_CREDENTIALS, id -> login(id, "pw-of-" + id));
        answerEach(AuthServiceRoutes.GET_USERS_FROM_AUTH_SERVICE, id -> {
            UserDTO user = new UserDTO();
            user.setId(id);
            user.setEmail(id + "@example.com");
            return user;
        });
        when(client.makeHmacRequest(anyString(), anyString(), anyString(),
                eq(AuthServiceRoutes.SEND_CRED_TO_USERS), any())).thenReturn(ResponseEntity.ok("sent"));
    }

    @AfterEach
    void tearDown() {
        fx.close();
    }

    /** A route that takes a list of ids and answers with one entry for each. */
    private void answerEach(String route, Function<String, ?> entry) {
        when(client.makeHmacRequest(anyString(), anyString(), anyString(), eq(route), any())).thenAnswer(inv -> {
            List<String> ids = inv.getArgument(4);
            return ResponseEntity.ok(new ObjectMapper().writeValueAsString(ids.stream().map(entry).toList()));
        });
    }

    private CredentialSendGuard guard(String mode) {
        return fx.guard(mode, fx.records, authService);
    }

    private LearnerCredentialSendResult send(String mode, CredentialDeliveryMode delivery) {
        CredentialSendGuard guard = guard(mode);
        return new LearnerCredentialController(new LearnerCredentialShareService(authService, sender,
                mock(NotificationTemplateBindingService.class), guard), guard)
                .send(teacher, INSTITUTE, LEARNER, List.of(NotificationTemplateType.EMAIL), delivery, null).getBody();
    }

    /** log: the answer of off and one line. enforce: 503 and the same line. */
    private void assertGoesOnInLogOnly(String route, String target, String owner, Function<String, ?> asked) {
        fx.clearLines();
        Object answer = asked.apply("off");
        assertEquals(List.of(), fx.written());
        assertEquals(answer, asked.apply("log"));
        assertEquals(List.of(failedLine(route, STAFF, target, owner, "NotFound", "log")), fx.written());

        fx.clearLines();
        VacademyException refused = assertThrows(VacademyException.class, () -> asked.apply("enforce"));
        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, refused.getStatus());
        assertEquals("This request could not be checked just now. Please try again.", refused.getMessage());
        assertEquals(List.of(failedLine(route, STAFF, target, owner, "NotFound", "enforce")), fx.written());
    }

    @Test
    @DisplayName("a learner's login on both kinds of mail: log sends as off, enforce answers 503 and sends nothing")
    void sendingALearnersLogin() {
        for (CredentialDeliveryMode delivery : CredentialDeliveryMode.values()) {
            assertGoesOnInLogOnly(SEND, LEARNER, LEARNER, mode -> send(mode, delivery));
        }

        // What log hands to the sender, and what enforce does not.
        clearInvocations(sender, client);
        send("log", CredentialDeliveryMode.TEMPLATE);
        verify(sender).sendLearnerCredentialsNotification(eq(INSTITUTE), eq(NotificationTemplateType.EMAIL),
                argThat(user -> LEARNER.equals(user.getId())), eq("name-" + LEARNER), eq("pw-of-" + LEARNER), any());
        send("log", CredentialDeliveryMode.DEFAULT);
        verify(client).makeHmacRequest(anyString(), anyString(), anyString(),
                eq(AuthServiceRoutes.SEND_CRED_TO_USERS), eq(List.of(LEARNER)));

        clearInvocations(sender, client);
        for (CredentialDeliveryMode delivery : CredentialDeliveryMode.values()) {
            assertThrows(VacademyException.class, () -> send("enforce", delivery));
        }
        verify(sender, never()).sendLearnerCredentialsNotification(any(), any(), any(), any(), any(), any());
        verify(client, never()).makeHmacRequest(anyString(), anyString(), anyString(),
                eq(AuthServiceRoutes.SEND_CRED_TO_USERS), any());
        verify(client, never()).makeHmacRequest(anyString(), anyString(), anyString(),
                eq(AuthServiceRoutes.USERS_CREDENTIALS), any());
    }

    @Test
    @DisplayName("a guardian's login and the file: log gives what off gives, enforce answers 503")
    void aGuardiansLoginAndTheFile() {
        assertGoesOnInLogOnly(CredentialSendGuard.GUARDIAN_SHARE_CREDENTIALS, LEARNER, GUARDIAN,
                mode -> guard(mode).guardianLoginToSend(CredentialSendGuard.GUARDIAN_SHARE_CREDENTIALS, teacher,
                        INSTITUTE, LEARNER, GUARDIAN));
        assertGoesOnInLogOnly(CredentialSendGuard.GUARDIAN_EXPORT_CREDENTIALS, "-", "-",
                mode -> guard(mode).loginsToExport(CredentialSendGuard.GUARDIAN_EXPORT_CREDENTIALS, teacher,
                        INSTITUTE, List.of(GUARDIAN, "guardian-2")));

        UserCredentials given = guard("log").guardianLoginToSend(CredentialSendGuard.GUARDIAN_SHARE_CREDENTIALS,
                teacher, INSTITUTE, LEARNER, GUARDIAN);
        assertEquals("pw-of-" + GUARDIAN, given.getPassword());
        verifyNoInteractions(sender);
    }
}
