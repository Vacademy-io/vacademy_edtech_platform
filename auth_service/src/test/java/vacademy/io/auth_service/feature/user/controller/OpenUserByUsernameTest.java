package vacademy.io.auth_service.feature.user.controller;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.util.ReflectionTestUtils;
import vacademy.io.auth_service.feature.user.service.UserOperationService;
import vacademy.io.common.auth.dto.UserDTO;
import vacademy.io.common.auth.service.ClientAuthenticationService;

import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Who gets the account's details from the open by-username lookup. */
class OpenUserByUsernameTest {

    private final UserOperationService users = mock(UserOperationService.class);
    private final ClientAuthenticationService clients = mock(ClientAuthenticationService.class);
    private final OpenUserController controller = new OpenUserController();
    private final UserDTO asha = new UserDTO();

    @BeforeEach
    void setUp() {
        asha.setId("acc-1");
        asha.setUsername("asha");
        asha.setEmail("asha@example.com");
        when(users.findByUserName("asha", "inst-1", "LEARNER")).thenReturn(Optional.of(asha));
        when(users.findByUserName("nobody", "inst-1", "LEARNER")).thenReturn(Optional.empty());
        when(clients.validateClient("notification_service", "right")).thenReturn(true);
        ReflectionTestUtils.setField(controller, "userOperationService", users);
        ReflectionTestUtils.setField(controller, "clientAuthenticationService", clients);
    }

    private ResponseEntity<?> lookup(String mode, String username, String signature) {
        ReflectionTestUtils.setField(controller, "detailsMode", mode);
        MockHttpServletRequest request = new MockHttpServletRequest();
        if (signature != null) {
            request.addHeader("clientName", "notification_service");
            request.addHeader("Signature", signature);
        }
        return controller.findUserByUsername(username, "LEARNER", "inst-1", request);
    }

    @Test
    void enforcedAnUnsignedCallerGetsOnlyTheUsername() {
        assertEquals(Map.of("username", "asha"), lookup("enforce", "asha", null).getBody());
        assertEquals(Map.of("username", "asha"), lookup(" ENFORCE ", "asha", "wrong").getBody());
    }

    @Test
    void ourOwnServicesKeepTheDetails() {
        assertSame(asha, lookup("enforce", "asha", "right").getBody());
    }

    @Test
    void untilEnforcedEveryoneKeepsTheDetails() {
        for (String mode : new String[]{"log", "", null}) {
            assertSame(asha, lookup(mode, "asha", null).getBody());
        }
    }

    @Test
    void anUnknownUsernameIsStillNotFound() {
        for (String mode : new String[]{"log", "enforce"}) {
            ResponseEntity<?> answer = lookup(mode, "nobody", null);
            assertEquals(404, answer.getStatusCode().value());
            assertNull(answer.getBody());
        }
    }
}
