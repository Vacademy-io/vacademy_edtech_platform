package vacademy.io.admin_core_service.features.suborg.service;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import vacademy.io.admin_core_service.core.LogLines;
import vacademy.io.admin_core_service.features.enroll_invite.service.InviteRoleNamesGuard;
import vacademy.io.admin_core_service.features.institute.entity.InstituteSubOrg;
import vacademy.io.admin_core_service.features.institute.repository.InstituteRepository;
import vacademy.io.admin_core_service.features.institute.repository.InstituteSubOrgRepository;
import vacademy.io.admin_core_service.features.institute.service.setting.InstituteSettingService;
import vacademy.io.admin_core_service.features.live_session.client.InstituteRoleUserClient;
import vacademy.io.admin_core_service.features.suborg.registration.controller.SubOrgRegistrationAdminController;
import vacademy.io.admin_core_service.features.suborg.registration.service.SubOrgRegistrationTemplateService;
import vacademy.io.common.auth.dto.UserServiceDTO;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.exceptions.VacademyException;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static vacademy.io.admin_core_service.features.suborg.service.SubOrgAccessScopeService.PERM_CREATE;
import static vacademy.io.admin_core_service.features.suborg.service.SubOrgAccessScopeService.PERM_EDIT_CONFIG;
import static vacademy.io.admin_core_service.features.suborg.service.SubOrgAccessScopeService.PERM_MANAGE_TEAM;

/**
 * A sub-org's own admin holds what head office holds: the root flag and the parent's ADMIN role.
 * They must still only reach their own sub-org. Head office, and head-office staff who were
 * assigned a sub-org to look after, keep what they had.
 */
class SubOrgMemberIsolationTest {

    private static final String PARENT = "inst-parent";
    private static final String OWN = "branch-1";
    private static final String OTHER = "branch-2";
    private static final String PARTNER = "partner-1";
    private static final String HEAD = "head-1";
    private static final String ASSIGNED = "assigned-1";
    private static final String LINE = "SUB_ORG_OWN_CONFIG_WOULD_REFUSE";

    private final SubOrgLeadScopeService leadScope = mock(SubOrgLeadScopeService.class);
    private final InstituteRoleUserClient roles = mock(InstituteRoleUserClient.class);
    private final InstituteSubOrgRepository links = mock(InstituteSubOrgRepository.class);
    private final InstituteSettingService settings = mock(InstituteSettingService.class);
    private final SubOrgAccessScopeService service = new SubOrgAccessScopeService(leadScope, roles, links, settings);
    private final LogLines lines = LogLines.of(SubOrgAccessScopeService.class);

    @BeforeEach
    void setUp() {
        when(leadScope.callerSubOrgIds(PARTNER)).thenReturn(List.of(OWN));
        when(leadScope.callerSubOrgIds(ASSIGNED)).thenReturn(List.of(OWN));
        when(leadScope.isSubOrgAdmin(PARTNER)).thenReturn(true);
        when(leadScope.subOrgMemberInstituteIds(PARTNER)).thenReturn(Set.of(PARENT, OWN));
        when(roles.findRolesOfUser(eq(PARENT), anyString())).thenReturn(Optional.of(Set.of("ADMIN")));
        when(roles.findRoleIdsOfUser(eq(PARENT), anyString())).thenReturn(Optional.of(Set.of("role-admin")));
        for (String subOrg : List.of(OWN, OTHER)) {
            when(links.findBySuborgId(subOrg)).thenReturn(List.of(link(subOrg)));
        }
        when(links.findByInstituteIdAndSuborgIdIn(PARENT, List.of(OWN))).thenReturn(List.of(link(OWN)));
        lines.clear();
    }

    @AfterEach
    void tearDown() {
        lines.close();
    }

    private static InstituteSubOrg link(String subOrg) {
        return InstituteSubOrg.builder().instituteId(PARENT).suborgId(subOrg).build();
    }

    private static CustomUserDetails root(String id) {
        UserServiceDTO dto = new UserServiceDTO();
        dto.setUserId(id);
        dto.setUsername(id);
        dto.setRootUser(true);
        dto.setAuthorities(List.of("ADMIN"));
        return new CustomUserDetails(dto);
    }

    private static void assertForbidden(org.junit.jupiter.api.function.Executable call) {
        assertEquals(HttpStatus.FORBIDDEN, assertThrows(VacademyException.class, call).getStatus());
    }

    @Test
    @DisplayName("a sub-org's own admin sees and opens only their own sub-org, root flag or not")
    void partnerIsKeptToTheirOwn() {
        assertEquals(List.of(OWN), service.resolveVisibleSubOrgIds(root(PARTNER), PARENT));
        assertDoesNotThrow(() -> service.assertCanAccessSubOrg(root(PARTNER), OWN, PARENT));
        assertDoesNotThrow(() -> service.assertNotCrossSubOrg(root(PARTNER), OWN));
        for (String named : new String[]{PARENT, null, OWN, "inst-elsewhere"}) {
            assertForbidden(() -> service.assertCanAccessSubOrg(root(PARTNER), OTHER, named));
        }
        assertForbidden(() -> service.assertNotCrossSubOrg(root(PARTNER), OTHER));
    }

    @Test
    @DisplayName("head office and staff assigned a sub-org keep every sub-org, as before")
    void headOfficeIsUntouched() {
        for (String user : List.of(HEAD, ASSIGNED)) {
            assertNull(service.resolveVisibleSubOrgIds(root(user), PARENT), user);
            assertDoesNotThrow(() -> service.assertCanAccessSubOrg(root(user), OTHER, PARENT), user);
            assertDoesNotThrow(() -> service.assertNotCrossSubOrg(root(user), OTHER), user);
            service.setSubOrgConfigMode("enforce");
            assertDoesNotThrow(() -> service.assertRolePermission(root(user), PARENT, PERM_EDIT_CONFIG), user);
        }
        assertEquals(List.of(), lines.with(LINE));
    }

    @Test
    @DisplayName("a sub-org's own admin cannot switch a sub-org off or on, root flag or not")
    void partnerCannotChangeStatus() {
        SubOrgStatusService status = new SubOrgStatusService(links, service, leadScope,
                mock(SubOrgRoleAccessService.class));
        for (String subOrg : List.of(OWN, OTHER)) {
            assertForbidden(() -> status.deactivate(subOrg, PARENT, root(PARTNER)));
        }
    }

    @Test
    @DisplayName("own configuration: log lets it through and writes a line, enforce refuses, off does neither")
    void ownConfiguration() {
        for (String permission : List.of(PERM_CREATE, PERM_EDIT_CONFIG)) {
            service.setSubOrgConfigMode("off");
            lines.clear();
            assertDoesNotThrow(() -> service.assertRolePermission(root(PARTNER), PARENT, permission));
            assertEquals(0, lines.with(LINE).size());

            service.setSubOrgConfigMode("log");
            assertDoesNotThrow(() -> service.assertRolePermission(root(PARTNER), PARENT, permission));
            assertEquals(1, lines.with(LINE).size());

            service.setSubOrgConfigMode("enforce");
            assertForbidden(() -> service.assertRolePermission(root(PARTNER), PARENT, permission));
        }
        assertDoesNotThrow(() -> service.assertRolePermission(root(PARTNER), PARENT, PERM_MANAGE_TEAM));
    }

    @Test
    @DisplayName("own configuration: a role card that grants the permission passes in enforce")
    void ownConfiguration_grantedByRoleCard() {
        when(settings.getSettingByInstituteIdAndKey(PARENT, "ROLE_DISPLAY_SETTINGS")).thenReturn(Map.of("role-admin",
                Map.of("subOrganizations", Map.of("permissions", Map.of(PERM_EDIT_CONFIG, true)))));
        service.setSubOrgConfigMode("enforce");
        assertDoesNotThrow(() -> service.assertRolePermission(root(PARTNER), PARENT, PERM_EDIT_CONFIG));
        assertForbidden(() -> service.assertRolePermission(root(PARTNER), PARENT, PERM_CREATE));
    }

    @Test
    @DisplayName("the parent's registrations and links are not for a sub-org's own admin")
    void registrationsAreHeadOffices() {
        SubOrgRegistrationTemplateService templates = mock(SubOrgRegistrationTemplateService.class);
        SubOrgRegistrationAdminController controller = new SubOrgRegistrationAdminController(templates, roles,
                mock(InstituteRepository.class), mock(InviteRoleNamesGuard.class), service);
        assertForbidden(() -> controller.listTemplates(PARENT, root(PARTNER)));
        verifyNoInteractions(templates);
        assertDoesNotThrow(() -> controller.listTemplates(PARENT, root(HEAD)));
    }
}
