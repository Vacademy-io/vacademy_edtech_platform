package vacademy.io.admin_core_service.core.security;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class SignedIntakeGuardTest {

    private final OpenRouteGuard clients = mock(OpenRouteGuard.class);
    private final MockHttpServletRequest signed = new MockHttpServletRequest();
    private final MockHttpServletRequest unsigned = new MockHttpServletRequest();

    SignedIntakeGuardTest() {
        when(clients.isInternalClient(signed)).thenReturn(true);
    }

    @Test
    void aSignedCallPassesInEveryMode() {
        for (String mode : new String[] {"off", "log", "enforce"}) {
            assertTrue(new SignedIntakeGuard(mode, clients).allows(signed));
        }
    }

    @Test
    void anUnsignedCallIsRefusedOnlyWhenEnforced() {
        assertTrue(new SignedIntakeGuard("off", clients).allows(unsigned));
        assertTrue(new SignedIntakeGuard("log", clients).allows(unsigned));
        assertTrue(new SignedIntakeGuard(null, clients).allows(unsigned));
        assertFalse(new SignedIntakeGuard(" Enforce ", clients).allows(unsigned));
    }
}
