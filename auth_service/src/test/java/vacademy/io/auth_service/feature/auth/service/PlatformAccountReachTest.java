package vacademy.io.auth_service.feature.auth.service;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.springframework.http.HttpStatus;
import org.springframework.test.util.ReflectionTestUtils;
import vacademy.io.auth_service.feature.admin_core_service.service.InstitutePolicyService;
import vacademy.io.auth_service.feature.demo.service.TrialAccessGuard;
import vacademy.io.auth_service.feature.panel.service.PanelAccessPolicy;
import vacademy.io.auth_service.feature.user.controller.RoleInternalController;
import vacademy.io.auth_service.feature.user.controller.UserController;
import vacademy.io.auth_service.feature.user.controller.UserDetailController;
import vacademy.io.auth_service.feature.user.dto.ModifyUserRolesDTO;
import vacademy.io.auth_service.feature.user.service.InstitutePeople;
import vacademy.io.auth_service.feature.user.service.RoleService;
import vacademy.io.auth_service.feature.user.service.UserAccountAccessGuard;
import vacademy.io.auth_service.feature.user.service.UserDetailService;
import vacademy.io.auth_service.feature.user.service.UserOperationService;
import vacademy.io.common.auth.dto.UserDTO;
import vacademy.io.common.auth.entity.Role;
import vacademy.io.common.auth.entity.User;
import vacademy.io.common.auth.entity.UserRole;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.auth.repository.UserRepository;
import vacademy.io.common.auth.repository.UserRoleRepository;
import vacademy.io.common.auth.service.UserService;
import vacademy.io.common.auth.util.SuperAdminAuthUtil;
import vacademy.io.common.core.internal_api_wrapper.InternalClientUtils;
import vacademy.io.common.exceptions.VacademyException;

import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** The login of a platform account is not handed to other services or changed through them. */
class PlatformAccountReachTest {

    private static final String PLATFORM = "platform-1";
    private static final String TEACHER = "teacher-1";

    private final UserRepository users = mock(UserRepository.class);
    private final UserService userService = mock(UserService.class);
    private MockedStatic<SuperAdminAuthUtil> platformList;

    @BeforeEach
    void setUp() {
        platformList = mockStatic(SuperAdminAuthUtil.class, CALLS_REAL_METHODS);
        platformList.when(() -> SuperAdminAuthUtil.isSuperAdminUserId(PLATFORM)).thenReturn(true);
        for (String id : List.of(PLATFORM, TEACHER)) {
            User user = account(id);
            when(users.findById(id)).thenReturn(Optional.of(user));
            when(users.findFirstByEmailOrderByCreatedAtDesc(user.getEmail())).thenReturn(Optional.of(user));
        }
    }

    @AfterEach
    void tearDown() {
        platformList.close();
    }

    private static User account(String id) {
        User user = new User();
        user.setId(id);
        user.setUsername(id);
        user.setEmail(id + "@example.com");
        user.setPassword("stored-pw");
        user.setRoles(Set.of(role()));
        return user;
    }

    private static UserRole role() {
        Role name = new Role();
        name.setName("TEACHER");
        UserRole role = new UserRole();
        role.setRole(name);
        role.setInstituteId("inst-a");
        role.setStatus("ACTIVE");
        return role;
    }

    private static CustomUserDetails caller(String id) {
        return new CustomUserDetails(account(id), "inst-a", List.of());
    }

    private UserController userController() {
        UserController controller = new UserController();
        ReflectionTestUtils.setField(controller, "userService", userService);
        return controller;
    }

    @Test
    void otherServicesReadEveryPasswordButThisOne() {
        when(userService.getUsersCredentials(any())).thenReturn(List.of());
        userController().getUsersCredentials(List.of(TEACHER, PLATFORM), (String) null);
        verify(userService).getUsersCredentials(List.of(TEACHER));

        UserDetailService details = new UserDetailService();
        ReflectionTestUtils.setField(details, "userRepository", users);
        ReflectionTestUtils.setField(details, "accountAccessGuard", InstitutePeople.accessGuardOff());
        assertEquals("stored-pw", details.getUserByIdWithPassword(TEACHER, "inst-a").getPassword());
        assertNull(details.getUserByIdWithPassword(PLATFORM, "inst-a").getPassword());

        UserOperationService operations = new UserOperationService();
        ReflectionTestUtils.setField(operations, "userRepository", users);
        assertEquals("stored-pw", operations.findUserByEmail(TEACHER + "@example.com").getPassword());
        assertNull(operations.findUserByEmail(PLATFORM + "@example.com").getPassword());
    }

    @Test
    void aProfileEditFromAnotherServiceLeavesTheLoginAlone() {
        UserDTO edit = new UserDTO();
        edit.setUsername("renamed");
        edit.setPassword("new-pw");
        edit.setEmail("new@example.com");
        edit.setMobileNumber("5550001234");
        edit.setFullName("New Name");
        userController().updateUser(edit, PLATFORM);
        // No credential service is wired here: reaching it would fail the test.
        verify(userService).updateUserDetails(edit, PLATFORM);
        assertNull(edit.getUsername());
        assertNull(edit.getPassword());
        assertNull(edit.getEmail());
        assertNull(edit.getMobileNumber());
        assertEquals("New Name", edit.getFullName());
    }

    @Test
    void itsLoginIsNotShownToOthers() {
        when(userService.getUserDetailsById(any())).thenAnswer(call -> new UserDTO(account(call.getArgument(0))));
        UserDetailController controller = new UserDetailController();
        ReflectionTestUtils.setField(controller, "userService", userService);
        ReflectionTestUtils.setField(controller, "userAccountAccessGuard", mock(UserAccountAccessGuard.class));
        UserDTO seen = controller.getUserDetailByUserId(PLATFORM, caller(TEACHER)).getBody();
        assertNull(seen.getUsername());
        assertNull(seen.getEmail());
        assertEquals(PLATFORM, controller.getUserDetailByUserId(PLATFORM, caller(PLATFORM)).getBody().getUsername());
        assertEquals(TEACHER, controller.getUserDetailByUserId(TEACHER, caller(TEACHER)).getBody().getUsername());
    }

    @Test
    void itsRolesAreNotChangedByAnotherService() {
        RoleService roles = mock(RoleService.class);
        RoleInternalController controller = new RoleInternalController();
        ReflectionTestUtils.setField(controller, "roleService", roles);
        ModifyUserRolesDTO add = new ModifyUserRolesDTO();
        add.setUserId(PLATFORM);
        add.setInstituteId("inst-a");
        add.setRoles(List.of("STUDENT"));
        assertEquals(200, controller.addUserRolesInternal(add, "admin_core_service").getStatusCode().value());
        assertEquals(0, controller.updateRoleStatus("inst-a", PLATFORM, "DISABLED", List.of("STUDENT")).getBody()
                .get("updated"));
        verifyNoInteractions(roles);
    }

    @Test
    void itIsNotTakenOverAsTheSamePerson() {
        assertDoesNotThrow(() -> PasswordOnlyAccounts.refuseReuse(account(TEACHER)));
        assertEquals(HttpStatus.CONFLICT, assertThrows(VacademyException.class,
                () -> PasswordOnlyAccounts.refuseReuse(account(PLATFORM))).getStatus());
    }

    @Test
    void aSharedScreenDoesNotOpenIt() {
        UserRoleRepository roles = mock(UserRoleRepository.class);
        when(roles.findByUser(any())).thenReturn(List.of(role()));
        PanelAccessPolicy policy = new PanelAccessPolicy(users, roles, mock(TrialAccessGuard.class));
        assertDoesNotThrow(() -> policy.check(TEACHER, "inst-a", "School"));
        assertThrows(RuntimeException.class, () -> policy.check(PLATFORM, "inst-a", "School"));
    }

    @Test
    void itsPasswordIsNotCopiedToALearningSite() {
        InternalClientUtils client = mock(InternalClientUtils.class);
        InstitutePolicyService service = mock(InstitutePolicyService.class, CALLS_REAL_METHODS);
        ReflectionTestUtils.setField(service, "internalClientUtils", client);
        service.syncLmsPassword(PLATFORM, "platform@example.com", "stored-pw");
        verifyNoInteractions(client);
        service.syncLmsPassword(TEACHER, "teacher@example.com", "stored-pw");
        verify(client).makeHmacRequest(any(), any(), any(), eq("/admin-core-service/internal/learner/v1/sync-lms-password"),
                any());
    }

    @Test
    void onlyAStaffLoginMailIsConfidential() {
        User learner = account("learner-1");
        learner.getRoles().iterator().next().getRole().setName("STUDENT");
        assertEquals(List.of(true, true, false, false), List.of(LoginMailPrivacy.appliesTo(account(TEACHER)),
                LoginMailPrivacy.appliesTo(account(PLATFORM)), LoginMailPrivacy.appliesTo(learner),
                LoginMailPrivacy.appliesTo(new User())));
    }
}
