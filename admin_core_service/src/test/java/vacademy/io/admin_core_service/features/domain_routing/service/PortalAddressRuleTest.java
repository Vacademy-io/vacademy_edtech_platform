package vacademy.io.admin_core_service.features.domain_routing.service;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import vacademy.io.admin_core_service.core.security.InstituteStaffCheck;
import vacademy.io.admin_core_service.features.domain_routing.entity.InstituteDomainRouting;
import vacademy.io.admin_core_service.features.domain_routing.repository.InstituteDomainRoutingRepository;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.exceptions.VacademyException;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** Which address an institute may have for a portal, with the rows of institutes "a" and "b" on file. */
class PortalAddressRuleTest {

    private final List<InstituteDomainRouting> stored = new ArrayList<>();
    private final InstituteDomainRoutingRepository rows = mock(InstituteDomainRoutingRepository.class);
    private final InstituteStaffCheck staff = mock(InstituteStaffCheck.class);
    private final CustomUserDetails user = new CustomUserDetails();
    private final PortalAddressRule rule = new PortalAddressRule(rows, staff, "platform.example", "www, Dash,learner");

    PortalAddressRuleTest() {
        ReflectionTestUtils.setField(user, "userId", "admin-of-a");
        when(rows.findByDomain(anyString())).thenAnswer(call -> stored.stream()
                .filter(row -> row.getDomain().equalsIgnoreCase(call.getArgument(0))).toList());
        when(staff.isAdminIn(user, "a")).thenReturn(true);
    }

    private void onFile(String id, String instituteId, String subdomain, String domain) {
        stored.add(InstituteDomainRouting.builder().id(id).instituteId(instituteId).subdomain(subdomain).domain(domain).build());
    }

    private void free(String subdomain, String domain) {
        assertDoesNotThrow(() -> rule.requireFree(user, null, "a", domain, subdomain), subdomain + " on " + domain);
    }

    private void refused(String subdomain, String domain) {
        VacademyException answer = assertThrows(VacademyException.class,
                () -> rule.requireFree(user, null, "a", domain, subdomain), subdomain + " on " + domain);
        assertEquals("This address is already in use. Please choose another one.", answer.getMessage());
    }

    @Test
    @DisplayName("an address nobody has is free, and so is one the institute has itself")
    void free() {
        onFile("1", "a", "learn", "school.example");
        onFile("2", "b", "learn", "college.example");

        free("learn", "school.example");
        free("*", "school.example");
        free("admin", "school.example");
        free("school", "platform.example");
        free("school", "co.in");
        free("other", "college.example");
    }

    @Test
    @DisplayName("an address another institute has is refused, whatever its spelling and however its row is split")
    void ofAnotherInstitute() {
        onFile("1", "b", "learn", "college.example");
        onFile("2", "b", "college", "platform.example");
        onFile("3", "b", "*", "college.co.in");
        onFile("4", "b", "academy", "co.in");

        refused("learn", "college.example");
        refused(" Learn ", "College.Example ");
        refused("college", "platform.example");
        refused("college", "co.in");
        refused("*", "academy.co.in");
        free("college", "org.in");
    }

    @Test
    @DisplayName("a whole domain is refused with an address of another institute on it, and an address on another institute's whole domain")
    void wholeDomains() {
        onFile("1", "b", "learn", "college.example");
        onFile("2", "b", "*", "university.example");

        refused("*", "college.example");
        refused("learn", "university.example");
        refused("deep.learn", "university.example");
        refused("*", "learn.university.example");
        free("university", "example.org");
    }

    @Test
    @DisplayName("an admin of the other institute may do it: a group of institutes on its own domain")
    void adminOfBoth() {
        onFile("1", "b", "*", "group.example");
        refused("branch", "group.example");

        when(staff.isAdminIn(user, "b")).thenReturn(true);
        free("branch", "group.example");
        free("*", "group.example");
    }

    @Test
    @DisplayName("the platform's names and its whole domain are left to its super admins")
    void platformNames() {
        refused("dash", "platform.example");
        refused("Learner", "Platform.Example");
        refused("*", "platform.example");
        refused("platform", "example");
        free("dash", "school.example");
        free("dashing", "platform.example");

        when(staff.isPlatformSuperAdmin(user)).thenReturn(true);
        free("dash", "platform.example");
        free("*", "platform.example");
    }

    @Test
    @DisplayName("nobody gets a domain as a whole on which anybody can have a name")
    void sharedSuffixes() {
        refused("*", "co.in");
        refused("*", "com");
        refused("*", "pages.dev");
        free("*", "school.in");
    }

    @Test
    @DisplayName("the row that is being changed is not in its own way, and localhost is not looked at")
    void ownRowAndLocalhost() {
        onFile("1", "b", "learn", "college.example");
        assertDoesNotThrow(() -> rule.requireFree(user, "1", "a", "college.example", "learn"));

        InstituteDomainRoutingRepository untouched = mock(InstituteDomainRoutingRepository.class);
        PortalAddressRule quiet = new PortalAddressRule(untouched, staff, "platform.example", "www");
        quiet.requireFree(user, null, "a", "localhost", "*");
        quiet.requireFree(user, null, "a", "school.localhost", "learn");
        quiet.requireFree(user, null, "a", " ", "learn");
        quiet.requireFree(user, null, "a", "school.example", null);
        verifyNoInteractions(untouched);
    }

    @Test
    @DisplayName("a row keeps its address while neither the address nor the institute changes")
    void keepsAddress() {
        InstituteDomainRouting row = InstituteDomainRouting.builder().instituteId("a ").subdomain("Learn").domain("school.example").build();
        assertTrue(PortalAddressRule.keepsAddress(row, "a", "School.example", " learn"));
        assertFalse(PortalAddressRule.keepsAddress(row, "b", "school.example", "learn"));
        assertFalse(PortalAddressRule.keepsAddress(row, "a", "school.example", "*"));
        assertFalse(PortalAddressRule.keepsAddress(row, "a", "college.example", "learn"));
    }
}
