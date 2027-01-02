package vacademy.io.auth_service.feature.user_resolution.controller;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.util.ReflectionTestUtils;
import vacademy.io.auth_service.feature.user_resolution.dto.UsersByIdsRequest;
import vacademy.io.auth_service.feature.user_resolution.service.UserResolutionService;
import vacademy.io.common.auth.service.ClientAuthenticationService;
import vacademy.io.common.exceptions.VacademyException;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** by-role and by-ids: signed calls always pass; unsigned ones only until require-client is on. */
class UserResolutionControllerTest {

    private final UserResolutionService service = mock(UserResolutionService.class);
    private final ClientAuthenticationService clients = mock(ClientAuthenticationService.class);
    private final UserResolutionController controller = new UserResolutionController(service, clients);

    @BeforeEach
    void setUp() {
        when(clients.validateClient("notification_service", "right")).thenReturn(true);
        when(service.getUsersByInstituteAndRole(anyString(), anyString())).thenReturn(List.of());
        when(service.getUsersByIds(any())).thenReturn(List.of());
    }

    private static MockHttpServletRequest call(String client, String signature) {
        MockHttpServletRequest request = new MockHttpServletRequest();
        if (client != null) {
            request.addHeader("clientName", client);
            request.addHeader("Signature", signature);
        }
        return request;
    }

    private static UsersByIdsRequest ids() {
        UsersByIdsRequest body = new UsersByIdsRequest();
        body.setUserIds(List.of("u-1"));
        return body;
    }

    @Test
    void unsignedCallsStillWorkWhileSendersAreMoving() {
        ReflectionTestUtils.setField(controller, "requireClient", false);
        assertEquals(200, controller.getUsersByRole("inst", "ADMIN", call(null, null)).getStatusCode().value());
        assertEquals(200, controller.getUsersByIds(ids(), call(null, null)).getStatusCode().value());
    }

    @Test
    void onceRequiredOnlySignedCallsAreAnswered() {
        ReflectionTestUtils.setField(controller, "requireClient", true);
        assertEquals(200, controller.getUsersByRole("inst", "ADMIN", call("notification_service", "right")).getStatusCode().value());
        assertEquals(200, controller.getUsersByIds(ids(), call("notification_service", "right")).getStatusCode().value());
    }

    @Test
    void onceRequiredOthersAreRefusedBeforeAnyLookup() {
        ReflectionTestUtils.setField(controller, "requireClient", true);
        assertThrows(VacademyException.class, () -> controller.getUsersByRole("inst", "ADMIN", call(null, null)));
        assertThrows(VacademyException.class, () -> controller.getUsersByIds(ids(), call("notification_service", "wrong")));
        verifyNoInteractions(service);
    }
}
