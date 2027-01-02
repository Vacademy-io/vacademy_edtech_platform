package vacademy.io.admin_core_service.features.suborg.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import vacademy.io.admin_core_service.features.institute.repository.InstituteSubOrgRepository;
import vacademy.io.admin_core_service.features.institute.service.setting.InstituteSettingService;
import vacademy.io.admin_core_service.features.live_session.client.InstituteRoleUserClient;
import vacademy.io.common.auth.dto.UserServiceDTO;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.exceptions.VacademyException;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

/** BRANCH_ACCESS_SETTING: with it on, the root flag no longer shows staff every branch. */
class SubOrgBranchAccessSettingTest {

    private static final String INST = "inst-1";

    private SubOrgLeadScopeService leadScope;
    private InstituteRoleUserClient roles;
    private InstituteSettingService settings;
    private SubOrgAccessScopeService service;

    @BeforeEach
    void setUp() {
        leadScope = mock(SubOrgLeadScopeService.class);
        roles = mock(InstituteRoleUserClient.class);
        settings = mock(InstituteSettingService.class);
        service = new SubOrgAccessScopeService(leadScope, roles, mock(InstituteSubOrgRepository.class), settings);
        when(leadScope.callerSubOrgIds(anyString())).thenReturn(List.of());
        when(roles.findRoleIdsOfUser(anyString(), anyString())).thenReturn(Optional.of(Set.of()));
    }

    private static CustomUserDetails rootUser(String id) {
        UserServiceDTO dto = new UserServiceDTO();
        dto.setUserId(id);
        dto.setUsername(id);
        dto.setRootUser(true);
        dto.setAuthorities(List.of("TEACHER"));
        return new CustomUserDetails(dto);
    }

    private void settingOn(boolean on) {
        when(settings.getSettingByInstituteIdAndKey(INST, SubOrgAccessScopeService.BRANCH_ACCESS_SETTING_KEY))
                .thenReturn(on ? Map.of(SubOrgAccessScopeService.STAFF_SEE_ONLY_ASSIGNED_BRANCHES, true) : null);
    }

    @Test
    void offByDefault_rootTeacherSeesEveryBranch() {
        settingOn(false);
        when(roles.findRolesOfUser(INST, "t-1")).thenReturn(Optional.of(Set.of("TEACHER")));
        assertNull(service.resolveVisibleSubOrgIds(rootUser("t-1"), INST));
        assertDoesNotThrow(() -> service.assertCanAccessSubOrg(rootUser("t-1"), "branch-9", INST));
    }

    @Test
    void on_rootTeacherSeesOnlyAssignedBranches() {
        settingOn(true);
        when(roles.findRolesOfUser(INST, "t-1")).thenReturn(Optional.of(Set.of("TEACHER")));
        when(leadScope.callerSubOrgIds("t-1")).thenReturn(List.of("branch-1"));
        assertEquals(List.of("branch-1"), service.resolveVisibleSubOrgIds(rootUser("t-1"), INST));
        assertThrows(VacademyException.class, () -> service.assertCanAccessSubOrg(rootUser("t-1"), "branch-9", INST));
        assertDoesNotThrow(() -> service.assertCanAccessSubOrg(rootUser("t-1"), "branch-1", INST));
    }

    @Test
    void on_unassignedTeacherSeesNoBranch() {
        settingOn(true);
        when(roles.findRolesOfUser(INST, "t-2")).thenReturn(Optional.of(Set.of("TEACHER")));
        assertEquals(List.of(), service.resolveVisibleSubOrgIds(rootUser("t-2"), INST));
    }

    @Test
    void on_instituteAdminStillSeesEveryBranch() {
        settingOn(true);
        when(roles.findRolesOfUser(INST, "a-1")).thenReturn(Optional.of(Set.of("ADMIN")));
        assertNull(service.resolveVisibleSubOrgIds(rootUser("a-1"), INST));
    }
}
