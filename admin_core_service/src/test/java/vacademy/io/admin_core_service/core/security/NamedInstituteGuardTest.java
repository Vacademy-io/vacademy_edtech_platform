package vacademy.io.admin_core_service.core.security;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import org.springframework.web.servlet.HandlerMapping;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.exceptions.ForbiddenException;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class NamedInstituteGuardTest {

    record Named(String instituteId) { }

    public static class Dto {
        public String getInstituteId() {
            return "inst-b";
        }
    }

    private final InstituteAccessValidator validator = mock(InstituteAccessValidator.class);
    private final MockHttpServletRequest request = new MockHttpServletRequest("GET", "/admin-core-service/v1/things");

    NamedInstituteGuardTest() {
        CustomUserDetails user = mock(CustomUserDetails.class);
        when(user.getUserId()).thenReturn("u-1");
        request.setAttribute("user", user);
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
        doThrow(new ForbiddenException("no")).when(validator).requireInstituteMemberOrSuperAdmin(any(),
                org.mockito.ArgumentMatchers.eq("inst-b"));
    }

    @AfterEach
    void clear() {
        RequestContextHolder.resetRequestAttributes();
    }

    private NamedInstituteGuard guard(String mode) {
        return new NamedInstituteGuard(validator, mode);
    }

    private void address(String mode) {
        guard(mode).preHandle(request, new MockHttpServletResponse(), new Object());
    }

    private void body(String mode, Object body) {
        guard(mode).afterBodyRead(body, null, null, null, null);
    }

    @Test
    void theirOwnInstitutePasses() {
        request.setParameter("instituteId", "inst-a");
        assertDoesNotThrow(() -> address("enforce"));
        assertDoesNotThrow(() -> body("enforce", new Named("inst-a")));
        assertDoesNotThrow(() -> body("enforce", new Named(null)));
        assertDoesNotThrow(() -> body("enforce", "text"));
    }

    @Test
    void anotherInstituteIsRefusedWhereverItIsNamed() {
        for (Object named : List.of(new Named("inst-b"), new Dto(), Map.of("institute_id", "inst-b"),
                List.of(new Named("inst-a"), new Named("inst-b")))) {
            assertThrows(ForbiddenException.class, () -> body("enforce", named));
        }
        request.setAttribute(HandlerMapping.URI_TEMPLATE_VARIABLES_ATTRIBUTE, Map.of("instituteId", "inst-b"));
        assertThrows(ForbiddenException.class, () -> address("enforce"));
        request.removeAttribute(HandlerMapping.URI_TEMPLATE_VARIABLES_ATTRIBUTE);
        request.setParameter("institute_id", "inst-a", "inst-b");
        assertThrows(ForbiddenException.class, () -> address("enforce"));
    }

    @Test
    void logModeRefusesNothing() {
        request.setParameter("instituteId", "inst-b");
        assertDoesNotThrow(() -> address("log"));
        assertDoesNotThrow(() -> address("anything else"));
        assertDoesNotThrow(() -> body("log", new Named("inst-b")));
    }

    @Test
    void openAndServiceRoutesAndAnonymousCallersAreLeftOut() {
        request.setParameter("instituteId", "inst-b");
        request.setRequestURI("/admin-core-service/open/v1/things");
        assertDoesNotThrow(() -> address("enforce"));
        request.setRequestURI("/admin-core-service/internal/v1/things");
        assertDoesNotThrow(() -> address("enforce"));
        request.setRequestURI("/admin-core-service/v1/things");
        request.removeAttribute("user");
        assertDoesNotThrow(() -> address("enforce"));
        assertDoesNotThrow(() -> body("enforce", new Named("inst-b")));
        verifyNoInteractions(validator);
    }
}
