package vacademy.io.auth_service.feature.user.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.test.util.ReflectionTestUtils;
import vacademy.io.auth_service.feature.admin_core_service.service.InstitutePolicyService;
import vacademy.io.auth_service.feature.admin_core_service.service.LearnerLoginGrantClient;
import vacademy.io.auth_service.feature.admin_core_service.service.LearnerLoginGrantClient.Grants;
import vacademy.io.auth_service.feature.admin_core_service.service.UserInstituteLinkClient;
import vacademy.io.auth_service.feature.user.repository.UserInstituteRoleRepository;
import vacademy.io.auth_service.feature.user.repository.UserInstituteRoleRepository.HeldRole;
import vacademy.io.auth_service.feature.user.repository.UserInstituteRoleRepository.UserRoleRow;
import vacademy.io.auth_service.feature.user.service.UserAccountAccessGuard.LoginRightsOfCaller;
import vacademy.io.common.auth.entity.User;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.exceptions.VacademyException;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Learners' logins are for an institute's admins and the roles they allowed it. */
class LearnerLoginRightsTest {

    private static final String A = "inst-a";
    private static final String B = "inst-b";

    private final UserInstituteRoleRepository repo = mock(UserInstituteRoleRepository.class);
    private final LearnerLoginGrantClient grants = mock(LearnerLoginGrantClient.class);
    private final Map<String, List<UserRoleRow>> rows = new HashMap<>();

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        when(repo.findInstituteRolesByUserId(anyString()))
                .thenAnswer(call -> new ArrayList<>(rows.getOrDefault(call.getArgument(0, String.class), List.of())));
        when(repo.findInstituteRolesByUserIds(any())).thenAnswer(call -> ((Collection<String>) call.getArgument(0))
                .stream().flatMap(id -> rows.getOrDefault(id, List.of()).stream()).toList());
        when(repo.findHeldRoles(anyString(), any())).thenAnswer(call -> rows
                .getOrDefault(call.getArgument(0, String.class), List.of()).stream()
                .filter(row -> ((Collection<String>) call.getArgument(1)).contains(row.getStatus()))
                .map(LearnerLoginRightsTest::held).toList());
        when(grants.of(anyString())).thenReturn(Grants.NONE);
        role("admin", A, "ADMIN");
        role("teacher", A, "TEACHER");
        role("desk", A, "FRONT DESK");
        role("learner", A, "STUDENT");
        role("guardian", A, "PARENT");
    }

    private static HeldRole held(UserRoleRow row) {
        return new HeldRole() {
            public String getInstituteId() { return row.getInstituteId(); }
            public String getRoleId() { return "id of " + row.getRoleName(); }
            public String getRoleName() { return row.getRoleName(); }
        };
    }

    private void role(String userId, String institute, String roleName) {
        role(userId, institute, roleName, "ACTIVE");
    }

    private void role(String userId, String institute, String roleName, String status) {
        UserRoleRow row = new UserRoleRow() {
            public String getId() { return userId + institute + roleName; }
            public String getUserId() { return userId; }
            public String getInstituteId() { return institute; }
            public String getRoleName() { return roleName; }
            public String getStatus() { return status; }
        };
        rows.computeIfAbsent(userId, k -> new ArrayList<>()).add(row);
    }

    private UserAccountAccessGuard guard(String mode) {
        UserAccountAccessGuard guard = new UserAccountAccessGuard(repo, mock(UserInstituteLinkClient.class),
                mock(InstitutePolicyService.class));
        ReflectionTestUtils.setField(guard, "loginRights", new LearnerLoginRights(repo, grants, mode));
        return guard;
    }

    private static CustomUserDetails caller(String userId) {
        User user = new User();
        user.setId(userId);
        user.setUsername(userId);
        user.setRootUser(false);
        return new CustomUserDetails(user, A, List.of());
    }

    private static void refused(org.junit.jupiter.api.function.Executable call) {
        assertEquals(HttpStatus.FORBIDDEN, assertThrows(VacademyException.class, call).getStatus());
    }

    private void allow(Set<String> teacher, Map<String, Set<String>> roles) {
        when(grants.of(A)).thenReturn(new Grants(teacher, roles));
    }

    @Test
    void anAdminMayDoEverythingAndTheSettingsAreNotAsked() {
        UserAccountAccessGuard guard = guard("enforce");
        for (String person : List.of("learner", "guardian")) {
            assertDoesNotThrow(() -> guard.requireCanViewCredentials(caller("admin"), person));
            assertDoesNotThrow(() -> guard.requireCanChangeCredentials(caller("admin"), person));
            assertDoesNotThrow(() -> guard.requireCanOpenPortal(A, "admin", person));
        }
        assertEquals(Set.of("learner", "guardian"), guard.loginsShownTo("admin", List.of("learner", "guardian")));
        verify(grants, never()).of(anyString());
    }

    @Test
    void anAdminIsNotAskedAboutSomeoneWhoLeftForAnotherInstitute() {
        role("moved", A, "STUDENT", "CANCEL");
        role("moved", B, "STUDENT");
        assertEquals(guard("off").loginsShownTo("admin", List.of("moved")),
                guard("enforce").loginsShownTo("admin", List.of("moved")));
        assertEquals(Set.of(), guard("enforce").loginsShownTo("teacher", List.of("moved")));
    }

    @Test
    void otherStaffMayDoNothingUntilTheirRoleIsAllowedIt() {
        UserAccountAccessGuard guard = guard("enforce");
        for (String staff : List.of("teacher", "desk")) {
            for (String person : List.of("learner", "guardian")) {
                refused(() -> guard.requireCanViewCredentials(caller(staff), person));
                refused(() -> guard.requireCanChangeCredentials(caller(staff), person));
                refused(() -> guard.requireCanOpenPortal(A, staff, person));
            }
            assertEquals(Set.of(), guard.loginsShownTo(staff, List.of("learner", "guardian")));
            assertEquals(Set.of(), guard.loginsCallerMayList(caller(staff), List.of("learner", "guardian")));
            assertEquals(Set.of(), guard.loginsCallerMayView(caller(staff), List.of("learner", "guardian")));
        }
    }

    @Test
    void eachRightIsAllowedByItself() {
        UserAccountAccessGuard guard = guard("enforce");
        allow(Set.of("view"), Map.of());
        assertDoesNotThrow(() -> guard.requireCanViewCredentials(caller("teacher"), "learner"));
        assertEquals(Set.of("learner"), guard.loginsShownTo("teacher", List.of("learner")));
        refused(() -> guard.requireCanChangeCredentials(caller("teacher"), "learner"));
        refused(() -> guard.requireCanOpenPortal(A, "teacher", "learner"));

        allow(Set.of("edit"), Map.of());
        refused(() -> guard.requireCanViewCredentials(caller("teacher"), "learner"));
        assertDoesNotThrow(() -> guard.requireCanChangeCredentials(caller("teacher"), "learner"));

        allow(Set.of("portal"), Map.of());
        refused(() -> guard.requireCanViewCredentials(caller("teacher"), "learner"));
        assertDoesNotThrow(() -> guard.requireCanOpenPortal(A, "teacher", "learner"));
    }

    @Test
    void theEmailAndMobileNumberOfALearnerAreChangedWithTheRightToChangeTheLogin() {
        UserAccountAccessGuard guard = guard("enforce");
        role("colleague", A, "TEACHER");
        for (String person : List.of("learner", "guardian")) {
            assertDoesNotThrow(() -> details(guard, "admin", person, true));
            assertDoesNotThrow(() -> guard.requireCanUpdateInvitation(caller("admin"), A, person, () -> true));
            refused(() -> details(guard, "teacher", person, true));
            refused(() -> guard.requireCanUpdateInvitation(caller("teacher"), A, person, () -> true));
            // The rest of the profile stays open.
            assertDoesNotThrow(() -> details(guard, "teacher", person, false));
            assertDoesNotThrow(() -> guard.requireCanUpdateInvitation(caller("teacher"), A, person, () -> false));
        }
        assertDoesNotThrow(() -> details(guard, "learner", "learner", true));
        assertDoesNotThrow(() -> details(guard("log"), "teacher", "learner", true));
        assertDoesNotThrow(() -> details(guard("off"), "teacher", "learner", true));

        allow(Set.of("view"), Map.of());
        refused(() -> details(guard, "teacher", "learner", true));
        allow(Set.of("edit"), Map.of());
        assertDoesNotThrow(() -> details(guard, "teacher", "learner", true));
        assertDoesNotThrow(() -> guard.requireCanUpdateInvitation(caller("teacher"), A, "learner", () -> true));
        refused(() -> details(guard, "teacher", "colleague", true));
    }

    private static void details(UserAccountAccessGuard guard, String staff, String person, boolean changes) {
        guard.requireCanUpdateDetails(caller(staff), A, person, () -> changes, List.of(), List.of());
    }

    @Test
    void aRoleWithACardOfItsOwnFollowsThatCardOnly() {
        UserAccountAccessGuard guard = guard("enforce");
        allow(Set.of("view"), Map.of("id of FRONT DESK", Set.of()));
        assertDoesNotThrow(() -> guard.requireCanViewCredentials(caller("teacher"), "learner"));
        refused(() -> guard.requireCanViewCredentials(caller("desk"), "learner"));

        allow(Set.of(), Map.of("id of FRONT DESK", Set.of("view")));
        refused(() -> guard.requireCanViewCredentials(caller("teacher"), "learner"));
        assertDoesNotThrow(() -> guard.requireCanViewCredentials(caller("desk"), "learner"));
    }

    @Test
    void whatOneInstituteAllowsSaysNothingAboutAnother() {
        UserAccountAccessGuard guard = guard("enforce");
        role("teacher", B, "TEACHER");
        role("other learner", B, "STUDENT");
        allow(Set.of("view", "edit", "portal"), Map.of());

        assertEquals(Set.of("learner"), guard.loginsShownTo("teacher", List.of("learner", "other learner")));
        refused(() -> guard.requireCanOpenPortal(B, "teacher", "other learner"));
    }

    @Test
    void aRightNeverReachesStaffOrOutsidersOrLearners() {
        UserAccountAccessGuard guard = guard("enforce");
        role("outsider", B, "TEACHER");
        allow(Set.of("view", "edit", "portal"), Map.of());

        refused(() -> guard.requireCanViewCredentials(caller("teacher"), "admin"));
        refused(() -> guard.requireCanViewCredentials(caller("teacher"), "desk"));
        refused(() -> guard.requireCanViewCredentials(caller("outsider"), "learner"));
        refused(() -> guard.requireCanOpenPortal(A, "outsider", "learner"));
        refused(() -> guard.requireCanOpenPortal(A, "guardian", "learner"));
        refused(() -> guard.requireCanOpenPortal(A, null, "learner"));
    }

    @Test
    void everyoneStillSeesTheirOwnLogin() {
        UserAccountAccessGuard guard = guard("enforce");
        assertDoesNotThrow(() -> guard.requireCanViewCredentials(caller("teacher"), "teacher"));
        assertEquals(Set.of("teacher"), guard.loginsShownTo("teacher", List.of("teacher", "learner")));
    }

    @Test
    void sendingALoginToItsOwnerIsNotSeeingIt() {
        assertEquals(Set.of("learner", "guardian"),
                guard("enforce").loginsUserMayView("teacher", List.of("learner", "guardian")));
        assertEquals(List.of("learner"),
                guard("enforce").loginsCallerMaySend(caller("teacher"), List.of("learner")));
    }

    @Test
    void logAndOffAnswerAsWithoutTheRuleAlsoWhenItCannotBeAsked() {
        when(repo.findHeldRoles(anyString(), any())).thenThrow(new IllegalStateException("down"));
        for (String mode : List.of("log", "off", "", "anything")) {
            UserAccountAccessGuard guard = guard(mode);
            assertDoesNotThrow(() -> guard.requireCanViewCredentials(caller("teacher"), "learner"));
            assertDoesNotThrow(() -> guard.requireCanChangeCredentials(caller("teacher"), "learner"));
            assertDoesNotThrow(() -> guard.requireCanOpenPortal(A, "teacher", "learner"));
            assertEquals(Set.of("learner"), guard.loginsShownTo("teacher", List.of("learner")));
            assertEquals(new LoginRightsOfCaller(false, true, true, true), guard.loginRightsOf(caller("teacher"), A));
        }
        assertThrows(IllegalStateException.class,
                () -> guard("enforce").requireCanViewCredentials(caller("teacher"), "learner"));
    }

    @Test
    void theScreensAreToldTheSame() {
        UserAccountAccessGuard guard = guard("enforce");
        allow(Set.of("view"), Map.of("id of FRONT DESK", Set.of("portal", "edit")));
        assertEquals(new LoginRightsOfCaller(true, true, true, true), guard.loginRightsOf(caller("admin"), A));
        assertEquals(new LoginRightsOfCaller(true, true, false, false), guard.loginRightsOf(caller("teacher"), A));
        assertEquals(new LoginRightsOfCaller(true, false, true, true), guard.loginRightsOf(caller("desk"), A));
        assertEquals(new LoginRightsOfCaller(true, false, false, false), guard.loginRightsOf(caller("admin"), B));
        assertEquals(new LoginRightsOfCaller(true, false, false, false), guard.loginRightsOf(caller("learner"), A));
    }
}
