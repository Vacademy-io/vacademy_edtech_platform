package vacademy.io.auth_service.feature.user.controller;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.util.ReflectionTestUtils;
import vacademy.io.auth_service.feature.user.service.UserOperationService;
import vacademy.io.common.auth.dto.UserDTO;
import vacademy.io.common.auth.service.ClientAuthenticationService;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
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
    void enforcedAnUnsignedCallerGetsTheUsernameBackKnownOrNot() {
        for (String username : new String[]{"asha", "nobody", " Asha "}) {
            for (String signature : new String[]{null, "wrong"}) {
                ResponseEntity<?> answer = lookup(" ENFORCE ", username, signature);
                assertEquals(200, answer.getStatusCode().value());
                assertEquals(Map.of("username", username), answer.getBody());
            }
        }
        assertEquals(Map.of("username", "x".repeat(255)), lookup("enforce", "x".repeat(5000), null).getBody());
        // No lookup, so no difference in time either.
        verifyNoInteractions(users);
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
    void anUnknownUsernameIsNotFoundInLogModeAndForOurOwnServices() {
        for (ResponseEntity<?> answer : List.of(lookup("log", "nobody", null), lookup("enforce", "nobody", "right"))) {
            assertEquals(404, answer.getStatusCode().value());
            assertNull(answer.getBody());
        }
    }
}
