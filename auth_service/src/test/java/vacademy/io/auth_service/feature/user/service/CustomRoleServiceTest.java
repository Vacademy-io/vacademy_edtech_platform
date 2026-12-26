package vacademy.io.auth_service.feature.user.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import vacademy.io.auth_service.feature.user.dto.CreateRoleDTO;
import vacademy.io.auth_service.feature.user.dto.UpdateRoleDTO;
import vacademy.io.auth_service.feature.user.repository.PermissionRepository;
import vacademy.io.common.auth.entity.Role;
import vacademy.io.common.auth.repository.RoleRepository;
import vacademy.io.common.exceptions.VacademyException;

import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * The name of an institute's own role: not that of a shared role in another spelling (case, spaces
 * around it, a space or a hyphen for an underscore), when it is created and when it is renamed.
 */
class CustomRoleServiceTest {

    private static final String CONFLICT = "Role name conflicts with a system role.";
    private static final List<String> TAKEN = List.of("ADMIN", "admin", " Admin ", "DEMO_READ_ONLY", "Demo Read Only",
            "demo-read-only", " DEMO_READ-only ", "HR ADMIN", "hr-manager", "CONTENT CREATOR", "Content_Creator",
            "content-creator", "User");
    // The last one is a shared role that is no longer used: only its exact name is taken.
    private static final List<String> FREE = List.of("Front Desk", "Demo Viewer", "HR Admin Lead", "Administrator",
            "DEMOREADONLY", "user");

    private final RoleRepository roles = mock(RoleRepository.class);
    private final CustomRoleService service = new CustomRoleService();
    private final Role ours = role("Front Office", "inst-a");

    @BeforeEach
    void setUp() {
        ReflectionTestUtils.setField(service, "roleRepository", roles);
        ReflectionTestUtils.setField(service, "permissionRepository", mock(PermissionRepository.class));
        when(roles.findAllByInstituteIdIsNull()).thenReturn(Stream.of("ADMIN", "HR_ADMIN", "HR_MANAGER",
                "DEMO_READ_ONLY", "CONTENT CREATOR", "Admin", "User").map(name -> role(name, null)).toList());
        when(roles.findById("ours")).thenReturn(Optional.of(ours));
        when(roles.save(any())).thenAnswer(call -> call.getArgument(0));
    }

    private static Role role(String name, String instituteId) {
        Role role = new Role();
        role.setId("ours");
        role.setName(name);
        role.setInstituteId(instituteId);
        role.setAuthorities(new HashSet<>());
        return role;
    }

    private String create(String name) {
        CreateRoleDTO body = new CreateRoleDTO();
        body.setName(name);
        body.setPermissionIds(List.of());
        return service.createCustomRole("inst-a", body).getName();
    }

    private String rename(String name) {
        UpdateRoleDTO body = new UpdateRoleDTO();
        body.setName(name);
        body.setPermissionIds(List.of());
        return service.updateCustomRole("inst-a", "ours", body).getName();
    }

    @Test
    void aSharedRolesNameIsTakenInEverySpelling() {
        for (String name : TAKEN) {
            assertEquals(CONFLICT, assertThrows(VacademyException.class, () -> create(name), name).getMessage());
            assertEquals(CONFLICT, assertThrows(VacademyException.class, () -> rename(name), name).getMessage());
        }
        verify(roles, never()).save(any());
        assertEquals("Front Office", ours.getName());
    }

    @Test
    void anyOtherNameIsFree() {
        for (String name : FREE) {
            assertEquals(name, create(name));
            assertEquals(name, rename(name));
        }
    }

    @Test
    void aRoleThatKeepsItsNameIsSavedWhateverTheNameIs() {
        ours.setName("content-creator");
        assertEquals("content-creator", rename("content-creator"));
        verify(roles).save(ours);
    }
}
