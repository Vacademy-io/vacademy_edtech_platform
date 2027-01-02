package vacademy.io.auth_service.feature.admin_core_service.service;

import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;
import org.springframework.test.util.ReflectionTestUtils;
import vacademy.io.common.core.internal_api_wrapper.InternalClientUtils;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class UserInstituteLinkClientTest {

    private static final String ROUTE = "/admin-core-service/internal/user/u-1/institutes?instituteIds=a,b";

    private final InternalClientUtils http = mock(InternalClientUtils.class);
    private final UserInstituteLinkClient client = new UserInstituteLinkClient(http);

    UserInstituteLinkClientTest() {
        ReflectionTestUtils.setField(client, "applicationName", "auth_service");
        ReflectionTestUtils.setField(client, "adminCoreServiceBaseUrl", "http://admin");
    }

    @Test
    void heldOnlyWhenAnAskedInstituteIsInTheAnswer() {
        when(http.makeHmacRequest("auth_service", "GET", "http://admin", ROUTE, null))
                .thenReturn(ResponseEntity.ok("[\"b\"]"), ResponseEntity.ok("[]"), ResponseEntity.ok("[\"c\"]"));
        assertTrue(client.isHeldByAny("u-1", List.of("a", "b")));
        assertFalse(client.isHeldByAny("u-1", List.of("a", "b")));
        assertFalse(client.isHeldByAny("u-1", List.of("a", "b")));
    }

    @Test
    void noAnswerIsNotALink() {
        when(http.makeHmacRequest(any(), any(), any(), any(), any())).thenThrow(new RuntimeException("down"));
        assertFalse(client.isHeldByAny("u-1", List.of("a")));
    }

    @Test
    void idsThatCouldChangeTheRouteAreNotSent() {
        assertFalse(client.isHeldByAny("u/../x", List.of("a")));
        assertFalse(client.isHeldByAny("u-1", List.of("a&b=c")));
        verifyNoInteractions(http);
    }
}
