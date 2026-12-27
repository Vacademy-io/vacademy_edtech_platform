package vacademy.io.admin_core_service.features.domain_routing.controller;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import vacademy.io.admin_core_service.core.security.InstituteStaffCheck;
import vacademy.io.admin_core_service.core.security.SignedInCaller;
import vacademy.io.admin_core_service.core.security.ValidatorWithRoleLookup;
import vacademy.io.admin_core_service.features.audience.service.AudienceRoleAccessService;
import vacademy.io.admin_core_service.features.counselor_pool.repository.CounselorPoolRepository;
import vacademy.io.admin_core_service.features.domain_routing.dto.DomainRoutingUpsertRequest;
import vacademy.io.admin_core_service.features.domain_routing.entity.InstituteDomainRouting;
import vacademy.io.admin_core_service.features.domain_routing.repository.InstituteDomainRoutingRepository;
import vacademy.io.admin_core_service.features.domain_routing.service.DomainRoutingAdminService;
import vacademy.io.admin_core_service.features.domain_routing.service.PortalAddressRule;
import vacademy.io.admin_core_service.features.institute.service.setting.InstituteSettingService;
import vacademy.io.common.exceptions.ForbiddenException;
import vacademy.io.common.exceptions.VacademyException;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Who may read, make, change and remove a routing row. Row "of-a" is institute a's learn.school.example. */
class DomainRoutingAdminControllerTest {

    private static final SignedInCaller ADMIN = SignedInCaller.of("admin-a").with("a", "ADMIN").selecting("a");
    private static final SignedInCaller TEACHER = SignedInCaller.of("teacher-a").with("a", "TEACHER").selecting("a");
    private static final SignedInCaller ADMIN_OF_B = SignedInCaller.of("admin-b").with("b", "ADMIN").selecting("b");
    private static final SignedInCaller LEARNER_WITH_OWN_INSTITUTE =
            SignedInCaller.of("learner").with("a", "STUDENT").with("b", "ADMIN").selecting("b");
    private static final SignedInCaller ADMIN_OF_BOTH =
            SignedInCaller.of("group").with("a", "ADMIN").with("b", "ADMIN").selecting("b");

    private final InstituteDomainRoutingRepository rows = mock(InstituteDomainRoutingRepository.class);
    private final DomainRoutingAdminService service = mock(DomainRoutingAdminService.class);
    private final ValidatorWithRoleLookup validator = new ValidatorWithRoleLookup();
    private final InstituteStaffCheck staff = new InstituteStaffCheck(validator,
            new AudienceRoleAccessService(mock(InstituteSettingService.class), mock(CounselorPoolRepository.class)));
    private final DomainRoutingAdminController routes = new DomainRoutingAdminController(service, rows, staff,
            new PortalAddressRule(rows, staff, "platform.example", "dash"));

    @BeforeEach
    void setUp() {
        InstituteDomainRouting row = InstituteDomainRouting.builder().id("of-a").instituteId("a")
                .subdomain("learn").domain("school.example").role("LEARNER").build();
        when(service.get("of-a")).thenReturn(Optional.of(row));
        when(service.get("gone")).thenReturn(Optional.empty());
        when(service.update(any(), any())).thenReturn(Optional.of(row));
        when(rows.findByDomain("school.example")).thenReturn(List.of(row));
    }

    @AfterEach
    void tearDown() {
        RequestContextHolder.resetRequestAttributes();
    }

    private static DomainRoutingUpsertRequest asks(String instituteId, String subdomain, String domain) {
        DomainRoutingUpsertRequest request = new DomainRoutingUpsertRequest();
        request.setInstituteId(instituteId);
        request.setSubdomain(subdomain);
        request.setDomain(domain);
        request.setRole("LEARNER");
        return request;
    }

    private void as(SignedInCaller caller) {
        validator.knows(caller);
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(caller.request()));
    }

    private void refused(SignedInCaller caller, Executable call) {
        as(caller);
        assertThrows(ForbiddenException.class, call, caller.toString());
    }

    @Test
    @DisplayName("an admin of the institute changes, moves and removes its rows and makes new ones")
    void admin() {
        as(ADMIN);
        assertEquals(200, routes.get("of-a", ADMIN.principal()).getStatusCode().value());
        assertEquals(200, routes.update("of-a", asks("a", "learn", "school.example"), ADMIN.principal()).getStatusCode().value());
        assertEquals(200, routes.update("of-a", asks("a", "study", "school.example"), ADMIN.principal()).getStatusCode().value());
        assertEquals(200, routes.create(asks("a", "new", "school.example"), ADMIN.principal()).getStatusCode().value());
        assertEquals(204, routes.delete("of-a", ADMIN.principal()).getStatusCode().value());
        assertEquals(404, routes.get("gone", ADMIN.principal()).getStatusCode().value());
        verify(service).delete("of-a");
    }

    @Test
    @DisplayName("everybody else is refused, and nothing is stored")
    void others() {
        for (SignedInCaller caller : List.of(ADMIN_OF_B, LEARNER_WITH_OWN_INSTITUTE)) {
            refused(caller, () -> routes.get("of-a", caller.principal()));
        }
        for (SignedInCaller caller : List.of(TEACHER, ADMIN_OF_B, LEARNER_WITH_OWN_INSTITUTE)) {
            refused(caller, () -> routes.delete("of-a", caller.principal()));
            refused(caller, () -> routes.update("of-a", asks("a", "learn", "school.example"), caller.principal()));
            refused(caller, () -> routes.update("of-a", asks("b", "learn", "school.example"), caller.principal()));
            refused(caller, () -> routes.create(asks("a", "new", "school.example"), caller.principal()));
        }
        refused(ADMIN, () -> routes.update("of-a", asks("b", "learn", "school.example"), ADMIN.principal()));
        verify(service, never()).delete(any());
        verify(service, never()).update(any(), any());
        verify(service, never()).create(any());
    }

    @Test
    @DisplayName("an address in use is refused for a new row and for a move, but not to an admin of both institutes")
    void addressInUse() {
        as(ADMIN_OF_B);
        assertThrows(VacademyException.class, () -> routes.create(asks("b", "learn", "school.example"), ADMIN_OF_B.principal()));
        assertThrows(VacademyException.class, () -> routes.create(asks("b", "*", "school.example"), ADMIN_OF_B.principal()));
        assertThrows(VacademyException.class, () -> routes.create(asks("b", "*", "platform.example"), ADMIN_OF_B.principal()));
        assertThrows(VacademyException.class, () -> routes.create(asks("b", "dash", "platform.example"), ADMIN_OF_B.principal()));
        verify(service, never()).create(any());

        as(ADMIN_OF_BOTH);
        assertDoesNotThrow(() -> routes.update("of-a", asks("b", "learn", "school.example"), ADMIN_OF_BOTH.principal()));
        assertDoesNotThrow(() -> routes.create(asks("b", "branch", "school.example"), ADMIN_OF_BOTH.principal()));
    }
}
