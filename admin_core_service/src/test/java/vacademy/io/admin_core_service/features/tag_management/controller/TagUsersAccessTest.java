package vacademy.io.admin_core_service.features.tag_management.controller;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import vacademy.io.admin_core_service.core.security.OpenRouteGuard;
import vacademy.io.admin_core_service.features.tag_management.service.TagService;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.exceptions.VacademyException;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.*;

class TagUsersAccessTest {

    private final TagService tags = mock(TagService.class);
    private final OpenRouteGuard guard = spy(new OpenRouteGuard("enforce"));
    private final TagController controller = new TagController(tags, null, guard);
    private final MockHttpServletRequest request = new MockHttpServletRequest();

    @Test
    void neitherSignedInNorOurOwnServiceIsRefused() {
        assertThrows(VacademyException.class, () -> controller.getUsersByTags("a", List.of("t"), request));
        verifyNoInteractions(tags);
    }

    @Test
    void theDashboardAndOurOwnServicesPass() {
        doReturn(true).when(guard).isInternalClient(request);
        assertDoesNotThrow(() -> controller.getUsersByTags("a", List.of("t"), request));
        doReturn(false).when(guard).isInternalClient(request);
        doReturn(mock(CustomUserDetails.class)).when(guard).signedInUser();
        assertDoesNotThrow(() -> controller.getUsersByTags("a", List.of("t"), request));
    }
}
