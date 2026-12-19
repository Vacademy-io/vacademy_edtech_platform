package vacademy.io.notification_service.config;

import org.junit.jupiter.api.Test;
import vacademy.io.common.auth.dto.UserServiceDTO;
import vacademy.io.common.auth.model.CustomUserDetails;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class StaffScreenGuardTest {

    private static CustomUserDetails user(String... rolesForHeaderInstitute) {
        UserServiceDTO dto = new UserServiceDTO();
        dto.setUserId("u-1");
        dto.setUsername("u-1@example.com");
        dto.setAuthorities(List.of(rolesForHeaderInstitute));
        return new CustomUserDetails(dto);
    }

    private static Map<String, Object> claim(String institute, String... roles) {
        return Map.of(institute, Map.of("roles", List.of(roles), "permissions", List.of()));
    }

    @Test
    void staffInTheTokenCountWithoutTheHeader() {
        Set<String> staff = StaffScreenGuard.staffInstitutes(user(), null, claim("INST_1", "ADMIN"));
        assertEquals(Set.of("INST_1"), staff);
        assertNull(StaffScreenGuard.refusal(user(), staff, "INST_1"));
        assertNull(StaffScreenGuard.refusal(user(), staff, null));
    }

    @Test
    void learnerOnlyRolesAreNotStaff() {
        Set<String> staff = StaffScreenGuard.staffInstitutes(user("STUDENT"), "INST_1", claim("INST_1", "STUDENT", "PARENT"));
        assertTrue(staff.isEmpty());
        assertEquals("STAFF_REQUIRED", StaffScreenGuard.refusal(user("STUDENT"), staff, "INST_1"));
    }

    @Test
    void anotherInstituteIsRefused() {
        Set<String> staff = StaffScreenGuard.staffInstitutes(user(), null, claim("INST_1", "TEACHER"));
        assertEquals("NOT_STAFF_OF_INSTITUTE", StaffScreenGuard.refusal(user(), staff, "INST_2"));
    }

    @Test
    void customRoleAndHeaderRolesCount() {
        assertEquals(Set.of("INST_1"), StaffScreenGuard.staffInstitutes(user(), null, claim("INST_1", "COUNSELLOR_LEAD")));
        assertEquals(Set.of("INST_9"), StaffScreenGuard.staffInstitutes(user("ADMIN"), "INST_9", null));
    }

    @Test
    void noSignedInUserIsRefused() {
        assertEquals("UNAUTHENTICATED", StaffScreenGuard.refusal(null, Set.of(), "INST_1"));
    }

    @Test
    void theInstituteInThePathIsCheckedToo() {
        var request = new org.springframework.mock.web.MockHttpServletRequest();
        request.setParameter("instituteId", "INST_1");
        request.setAttribute(org.springframework.web.servlet.HandlerMapping.URI_TEMPLATE_VARIABLES_ATTRIBUTE,
                Map.of("instituteId", "INST_2"));
        assertEquals(List.of("INST_1", "INST_2"), StaffScreenGuard.namedInstitutes(request));
    }
}
