package vacademy.io.admin_core_service.features.suborg.service;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import vacademy.io.admin_core_service.core.security.InstituteAccessValidator;
import vacademy.io.admin_core_service.core.security.ValidatorSwitches;
import vacademy.io.admin_core_service.features.institute.repository.InstituteSubOrgRepository;
import vacademy.io.admin_core_service.features.institute.service.setting.InstituteSettingService;
import vacademy.io.admin_core_service.features.live_session.client.InstituteRoleUserClient;
import vacademy.io.common.auth.dto.UserServiceDTO;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.exceptions.VacademyException;

import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * The root flag stands in for branch-level decisions only for staff of the institute the
 * request is about; for anyone else only while security.root-flag.enforce is off.
 */
class SubOrgRootFlagInstituteTest {

    private static final String OWN = "inst-own";
    private static final String OTHER = "inst-other";

    private SubOrgLeadScopeService leadScope;
    private InstituteRoleUserClient roles;
    private SubOrgAccessScopeService service;
    private final InstituteAccessValidator validator = new InstituteAccessValidator() {
        @Override
        public boolean isPlatformSuperAdmin(CustomUserDetails user) {
            return false;
        }
    };

    @BeforeEach
    void setUp() {
        ValidatorSwitches.off(validator);
        leadScope = mock(SubOrgLeadScopeService.class);
        roles = mock(InstituteRoleUserClient.class);
        service = new SubOrgAccessScopeService(leadScope, roles, mock(InstituteSubOrgRepository.class),
                mock(InstituteSettingService.class));
        ReflectionTestUtils.setField(service, "instituteAccessValidator", validator);
        when(leadScope.callerSubOrgIds(anyString())).thenReturn(List.of());
        when(roles.findRoleIdsOfUser(anyString(), anyString())).thenReturn(Optional.of(Set.of()));
        when(roles.findRolesOfUser(anyString(), anyString())).thenReturn(Optional.of(Set.of("TEACHER")));
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("clientId", OWN);
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
    }

    @AfterEach
    void tearDown() {
        RequestContextHolder.resetRequestAttributes();
    }

    private static CustomUserDetails rootUser(String id, String... authorities) {
        UserServiceDTO dto = new UserServiceDTO();
        dto.setUserId(id);
        dto.setUsername(id);
        dto.setRootUser(true);
        dto.setAuthorities(List.of(authorities));
        return new CustomUserDetails(dto);
    }

    private void enforceRootFlag() {
        ReflectionTestUtils.setField(validator, "rootFlagEnforced", true);
    }

    @Test
    void staffOfTheInstituteKeepEveryBranch_evenWithTheSwitchOn() {
        enforceRootFlag();
        CustomUserDetails teacher = rootUser("t-1", "TEACHER");
        assertTrue(service.rootFlagCoversInstitute(teacher, OWN));
        assertNull(service.resolveVisibleSubOrgIds(teacher, OWN));
        assertDoesNotThrow(() -> service.assertCanAccessSubOrg(teacher, "branch-1", OWN));
    }

    @Test
    void anotherInstitute_switchOff_rootFlagStillDecides() {
        CustomUserDetails teacher = rootUser("t-1", "TEACHER");
        assertTrue(service.rootFlagCoversInstitute(teacher, OTHER));
        assertNull(service.resolveVisibleSubOrgIds(teacher, OTHER));
    }

    @Test
    void anotherInstitute_switchOn_decidedLikeACallerWithoutTheFlag() {
        enforceRootFlag();
        CustomUserDetails teacher = rootUser("t-1", "TEACHER");
        assertFalse(service.rootFlagCoversInstitute(teacher, OTHER));
        assertEquals(List.of(), service.resolveVisibleSubOrgIds(teacher, OTHER));
        assertThrows(VacademyException.class, () -> service.assertCanAccessSubOrg(teacher, "branch-1", OTHER));
    }

    @Test
    void learnerOfTheInstitute_switchOn_notCovered() {
        enforceRootFlag();
        assertFalse(service.rootFlagCoversInstitute(rootUser("l-1", "STUDENT"), OWN));
    }

    @Test
    void aPermission_staffOfTheInstituteKeepIt_evenWithTheSwitchOn() {
        enforceRootFlag();
        CustomUserDetails teacher = rootUser("t-1", "TEACHER");
        assertDoesNotThrow(() -> service.assertRolePermission(teacher, OWN, SubOrgAccessScopeService.PERM_CREATE));
        assertDoesNotThrow(() -> service.assertRolePermission(teacher, OWN, SubOrgAccessScopeService.PERM_MANAGE_TEAM));
    }

    @Test
    void aPermissionOfAnotherInstitute_switchOff_rootFlagStillDecides() {
        CustomUserDetails teacher = rootUser("t-1", "TEACHER");
        assertDoesNotThrow(() -> service.assertRolePermission(teacher, OTHER, SubOrgAccessScopeService.PERM_CREATE));
    }

    @Test
    void aPermissionOfAnotherInstitute_switchOn_decidedLikeACallerWithoutTheFlag() {
        enforceRootFlag();
        CustomUserDetails teacher = rootUser("t-1", "TEACHER");
        for (String permission : List.of(SubOrgAccessScopeService.PERM_CREATE, SubOrgAccessScopeService.PERM_EDIT_CONFIG,
                SubOrgAccessScopeService.PERM_MANAGE_TEAM, SubOrgAccessScopeService.PERM_MANAGE_FINANCE)) {
            VacademyException refused = assertThrows(VacademyException.class,
                    () -> service.assertRolePermission(teacher, OTHER, permission), permission);
            assertEquals(org.springframework.http.HttpStatus.FORBIDDEN, refused.getStatus(), permission);
        }
    }

    @Test
    void aPermission_aLearnerOfTheInstitute_switchOn_isDecidedLikeACallerWithoutTheFlag() {
        enforceRootFlag();
        when(roles.findRolesOfUser(anyString(), anyString())).thenReturn(Optional.of(Set.of("STUDENT")));
        CustomUserDetails learner = rootUser("l-1", "STUDENT");
        assertThrows(VacademyException.class,
                () -> service.assertRolePermission(learner, OWN, SubOrgAccessScopeService.PERM_CREATE));
    }

    @Test
    void aPermissionOfAnotherInstitute_switchOn_itsAdminAndAnAssignedCallerPassAsBefore() {
        enforceRootFlag();
        when(roles.findRolesOfUser(OTHER, "a-1")).thenReturn(Optional.of(Set.of("ADMIN")));
        assertDoesNotThrow(() -> service.assertRolePermission(rootUser("a-1", "ADMIN"), OTHER,
                SubOrgAccessScopeService.PERM_CREATE));

        when(leadScope.callerSubOrgIds("p-1")).thenReturn(List.of("branch-1"));
        assertDoesNotThrow(() -> service.assertRolePermission(rootUser("p-1", "TEACHER"), OTHER,
                SubOrgAccessScopeService.PERM_MANAGE_TEAM));
    }
}
