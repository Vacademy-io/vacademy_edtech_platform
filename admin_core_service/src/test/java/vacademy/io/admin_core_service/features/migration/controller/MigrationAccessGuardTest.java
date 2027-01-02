package vacademy.io.admin_core_service.features.migration.controller;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.servlet.HandlerMapping;
import vacademy.io.admin_core_service.core.security.InstituteAccessValidator;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.exceptions.ForbiddenException;
import vacademy.io.common.exceptions.VacademyException;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class MigrationAccessGuardTest {

    private final InstituteAccessValidator validator = mock(InstituteAccessValidator.class);
    private final CustomUserDetails admin = mock(CustomUserDetails.class);

    private void call(String uri, String instituteId) {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", uri);
        request.setAttribute("user", admin);
        if (instituteId != null) {
            request.setAttribute(HandlerMapping.URI_TEMPLATE_VARIABLES_ATTRIBUTE, Map.of("instituteId", instituteId));
        }
        new MigrationAccessGuard(validator).requireMigrationAccess(request);
    }

    @Test
    void anInstituteImportIsForItsAdminInEveryFormOfThePath() {
        // One character of the route, of the service prefix, of the id; hex digits in either case.
        for (String uri : List.of("/admin-core-service/migration/v2/inst-a/import-users",
                "/admin-core-service/migr%61tion/v2/inst-a/import-users",
                "/%61dmin-core-service/migration/v2/inst-a/import-users",
                "/admin-core-service/migration/v%32/in%73t-a/import-users",
                "/admin-core-service/%6digration/v2/inst-a/import-enrollments",
                "/admin-core-service/%6Digration/v2/inst-a/import-enrollments")) {
            assertDoesNotThrow(() -> call(uri, "inst-a"), uri);
        }
        verify(validator, never()).isPlatformSuperAdmin(any());
        doThrow(new ForbiddenException("no")).when(validator).requireInstituteAdminOrSuperAdmin(admin, "inst-b");
        assertThrows(ForbiddenException.class, () -> call("/admin-core-service/migration/v2/inst-b/import-users", "inst-b"));
        assertThrows(ForbiddenException.class, () -> call("/admin-core-service/migr%61tion/v2/inst-b/import-users", "inst-b"));
    }

    @Test
    void everyOtherMigrationRouteIsForPlatformSuperAdmins() {
        for (String uri : List.of("/admin-core-service/migration/keap/status",
                "/admin-core-service/migration/ke%61p/status", "/admin-core-service/migration/setup/v1/payment",
                // Read once: "%2532" is the text "%32", not "2". A path that cannot be read is no institute import.
                "/admin-core-service/migration/v%2532/inst-a/import-users",
                "/admin-core-service/migration/v2/%zz/import-users")) {
            assertThrows(VacademyException.class, () -> call(uri, "inst-a"), uri);
        }
        verify(validator, never()).requireInstituteAdminOrSuperAdmin(any(), any());
        when(validator.isPlatformSuperAdmin(admin)).thenReturn(true);
        assertDoesNotThrow(() -> call("/admin-core-service/migration/keap/status", null));
        assertDoesNotThrow(() -> call("/admin-core-service/migration/v2/%zz/import-users", "inst-a"));
    }
}
