package vacademy.io.auth_service.feature.user.service;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.springframework.http.HttpStatus;
import vacademy.io.auth_service.feature.user.service.MembershipRuleModes.GrantRoute;
import vacademy.io.auth_service.feature.user.service.MembershipRuleModes.Mode;
import vacademy.io.common.exceptions.VacademyException;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;
import static vacademy.io.auth_service.feature.user.service.InstitutePeople.A;
import static vacademy.io.auth_service.feature.user.service.InstitutePeople.B;

/**
 * {@link AdminRoleGrantGuard#requireMayGive} with security.role-grants.mode: which role names a
 * caller may give through add-user-roles, invite, invitation update and user-details/update.
 */
class RoleNameRulesTest {

    private static final String PLATFORM_ONLY = "Only a platform super admin can grant this role";
    private static final String ADMIN_FOR_HR = "Only an admin of this institute can grant HR roles";
    private static final String ANOTHER_INSTITUTES = "A role of another institute cannot be granted here";

    private static final List<GrantRoute> GIVING_ROUTES = List.of(GrantRoute.ADD_USER_ROLES, GrantRoute.INVITE,
            GrantRoute.INVITATION_UPDATE, GrantRoute.USER_DETAILS_UPDATE);

    private InstitutePeople people;

    @BeforeEach
    void setUp() {
        people = new InstitutePeople();
        people.customRole(A, "FRONT DESK");
        people.customRole(B, "LAB HEAD");
        people.role("admin", A, "ADMIN");
        people.role("teacher", A, "TEACHER");
        people.role("member", A, "STUDENT");
    }

    @AfterEach
    void tearDown() {
        people.close();
    }

    private Executable give(Mode mode, GrantRoute route, String callerId, String targetId, String... names) {
        return () -> people.grantGuard(mode).requireMayGive(route, InstitutePeople.caller(callerId), A, targetId,
                List.of(names));
    }

    private static void refused(String sentence, Executable call) {
        VacademyException refusal = assertThrows(VacademyException.class, call);
        assertEquals(HttpStatus.FORBIDDEN, refusal.getStatus());
        assertEquals(sentence, refusal.getMessage());
    }

    private static String line(GrantRoute route, String callerId, String targetId, String roles, String reason,
                               Mode mode) {
        return "ROLE_GRANT_WOULD_REFUSE route=" + route.word() + " user=" + callerId + " institute=inst-a target="
                + (targetId == null ? "-" : targetId) + " roles=" + roles + " reason=" + reason + " mode=" + mode.word();
    }

    /** The account the roles go to: an invite of a new address has none yet. */
    private static String targetOn(GrantRoute route) {
        return route == GrantRoute.INVITE ? null : "member";
    }

    /** Enforced: refused with the line. Log: let through with the line. Off: let through, nothing written. */
    private void refusedOnlyWhenEnforced(GrantRoute route, String callerId, String targetId, String name,
                                         String writtenName, String reason, String sentence) {
        people.forgetLines();
        refused(sentence, give(Mode.ENFORCE, route, callerId, targetId, name));
        assertEquals(List.of(line(route, callerId, targetId, writtenName, reason, Mode.ENFORCE)), people.lines());

        people.forgetLines();
        assertDoesNotThrow(give(Mode.LOG, route, callerId, targetId, name));
        assertEquals(List.of(line(route, callerId, targetId, writtenName, reason, Mode.LOG)), people.lines());

        people.forgetLines();
        assertDoesNotThrow(give(Mode.OFF, route, callerId, targetId, name));
        assertEquals(List.of(), people.lines());
    }

    private void passesInEveryMode(GrantRoute route, String callerId, String targetId, String... names) {
        for (Mode mode : Mode.values()) {
            people.forgetLines();
            assertDoesNotThrow(give(mode, route, callerId, targetId, names), route + " in " + mode);
            assertEquals(List.of(), people.lines(), route + " in " + mode);
        }
    }

    // ---- the demo role ----------------------------------------------------------------

    @Test
    void theReadOnlyDemoRoleIsNotGivenByAnInstitute() {
        for (GrantRoute route : GIVING_ROUTES) {
            for (String caller : List.of("admin", "teacher")) {
                refusedOnlyWhenEnforced(route, caller, targetOn(route), "DEMO_READ_ONLY", "DEMO_READ_ONLY",
                        "platform_role", PLATFORM_ONLY);
            }
            // Any spelling the demo gate reads as its role.
            refusedOnlyWhenEnforced(route, "admin", targetOn(route), "demo-read-only", "demo-read-only",
                    "platform_role", PLATFORM_ONLY);
            refusedOnlyWhenEnforced(route, "admin", targetOn(route), " Demo Read Only ", "Demo Read Only",
                    "platform_role", PLATFORM_ONLY);
        }
    }

    @Test
    void aPlatformSuperAdminGivesTheDemoRoleInEveryMode() {
        InstitutePeople.withPlatformAccounts(Set.of("platform"), () -> {
            for (GrantRoute route : GIVING_ROUTES) {
                passesInEveryMode(route, "platform", targetOn(route), "DEMO_READ_ONLY");
                passesInEveryMode(route, "platform", targetOn(route), "HR_ADMIN", "LAB HEAD", "COUNSELLOR");
            }
            // The same request from the institute's own admin is the refused one.
            refused(PLATFORM_ONLY, give(Mode.ENFORCE, GrantRoute.ADD_USER_ROLES, "admin", "member", "DEMO_READ_ONLY"));
        });
    }

    @Test
    void aRoleThePersonAlreadyHoldsIsNotBeingGiven() {
        people.role("member", A, "DEMO_READ_ONLY");
        for (GrantRoute route : List.of(GrantRoute.ADD_USER_ROLES, GrantRoute.INVITE, GrantRoute.INVITATION_UPDATE,
                GrantRoute.USER_DETAILS_UPDATE)) {
            passesInEveryMode(route, "admin", "member", "STUDENT", "DEMO_READ_ONLY");
        }
        // Held in another institute only, it is being given here.
        people.forget("member");
        people.role("member", A, "STUDENT");
        people.role("member", B, "DEMO_READ_ONLY");
        refused(PLATFORM_ONLY, give(Mode.ENFORCE, GrantRoute.INVITATION_UPDATE, "admin", "member", "DEMO_READ_ONLY"));
    }

    @Test
    void aPausedRowIsLeftAloneByTheInvitationRoutesAndReplacedByTheOtherTwo() {
        people.role("member", A, "HR_MANAGER", "DISABLED");
        // The invitation routes add no row beside a paused one.
        passesInEveryMode(GrantRoute.INVITE, "teacher", "member", "HR_MANAGER");
        passesInEveryMode(GrantRoute.INVITATION_UPDATE, "teacher", "member", "HR_MANAGER");
        // add-user-roles and user-details/update add an ACTIVE row unless one is ACTIVE already.
        refused(ADMIN_FOR_HR, give(Mode.ENFORCE, GrantRoute.ADD_USER_ROLES, "teacher", "member", "HR_MANAGER"));
        refused(ADMIN_FOR_HR, give(Mode.ENFORCE, GrantRoute.USER_DETAILS_UPDATE, "teacher", "member", "HR_MANAGER"));
        // A removed row holds nothing on any route.
        people.forget("member");
        people.role("member", A, "STUDENT");
        people.role("member", A, "HR_MANAGER", "DELETE");
        for (GrantRoute route : GIVING_ROUTES) {
            refused(ADMIN_FOR_HR, give(Mode.ENFORCE, route, "teacher", "member", "HR_MANAGER"));
        }
    }

    // ---- HR roles ---------------------------------------------------------------------

    @Test
    void hrRolesAreGivenByAnAdminOfTheInstitute() {
        for (GrantRoute route : GIVING_ROUTES) {
            refusedOnlyWhenEnforced(route, "teacher", targetOn(route), "HR_ADMIN", "HR_ADMIN", "role_needs_admin",
                    ADMIN_FOR_HR);
            refusedOnlyWhenEnforced(route, "teacher", targetOn(route), "HR_MANAGER", "HR_MANAGER", "role_needs_admin",
                    ADMIN_FOR_HR);
            refusedOnlyWhenEnforced(route, "teacher", targetOn(route), " hr_manager ", "hr_manager",
                    "role_needs_admin", ADMIN_FOR_HR);
            passesInEveryMode(route, "admin", targetOn(route), "HR_ADMIN", "HR_MANAGER");
        }
    }

    @Test
    void anAdminOfAnotherInstituteIsNotAnAdminHere() {
        people.role("visiting", B, "ADMIN");
        people.role("visiting", A, "TEACHER");
        refused(ADMIN_FOR_HR, give(Mode.ENFORCE, GrantRoute.ADD_USER_ROLES, "visiting", "member", "HR_ADMIN"));
        // An admin row that no longer gives access does not count either.
        people.role("former", A, "ADMIN", "DISABLED");
        people.role("former", A, "TEACHER");
        refused(ADMIN_FOR_HR, give(Mode.ENFORCE, GrantRoute.INVITE, "former", null, "HR_ADMIN"));
        people.role("invited-admin", A, "ADMIN", "INVITED");
        assertDoesNotThrow(give(Mode.ENFORCE, GrantRoute.INVITE, "invited-admin", null, "HR_ADMIN"));
    }

    // ---- a role of another institute, on user-details/update ----------------------------

    @Test
    void aRoleOfAnotherInstituteIsNotGivenThroughUserDetailsUpdate() {
        for (String caller : List.of("admin", "teacher")) {
            refusedOnlyWhenEnforced(GrantRoute.USER_DETAILS_UPDATE, caller, "member", "LAB HEAD", "LAB HEAD",
                    "role_of_another_institute", ANOTHER_INSTITUTES);
        }
        // The institute's own role, a built-in one, and a name no role carries.
        passesInEveryMode(GrantRoute.USER_DETAILS_UPDATE, "admin", "member", "FRONT DESK", "TEACHER", "NO SUCH ROLE");
    }

    @Test
    void theOtherRoutesAlreadyLeaveSuchANameOut() {
        // add-user-roles, invite and invitation update resolve names for the institute themselves.
        for (GrantRoute route : List.of(GrantRoute.ADD_USER_ROLES, GrantRoute.INVITE, GrantRoute.INVITATION_UPDATE)) {
            passesInEveryMode(route, "admin", targetOn(route), "LAB HEAD");
        }
    }

    // ---- what non-admin staff hand out with an invitation --------------------------------

    @Test
    void anInvitationByNonAdminStaffOutsideTheUsualRolesIsWrittenDownAndNeverRefused() {
        for (Mode mode : List.of(Mode.LOG, Mode.ENFORCE)) {
            people.forgetLines();
            assertDoesNotThrow(give(mode, GrantRoute.INVITE, "teacher", null, "TEACHER", "COUNSELLOR", "EVALUATOR"));
            assertEquals(List.of(line(GrantRoute.INVITE, "teacher", null, "COUNSELLOR", "role_outside_usual_set", mode)),
                    people.lines());
        }
        people.forgetLines();
        assertDoesNotThrow(give(Mode.OFF, GrantRoute.INVITE, "teacher", null, "TEACHER", "COUNSELLOR", "EVALUATOR"));
        assertEquals(List.of(), people.lines());
    }

    @Test
    void theUsualRolesAndTheInstitutesOwnRolesAreNotWrittenDown() {
        passesInEveryMode(GrantRoute.INVITE, "teacher", null, "TEACHER", "EVALUATOR", "CONTENT CREATOR",
                "ASSESSMENT CREATOR", "MENTOR", "STUDENT", "PARENT", "GUARDIAN", "FRONT DESK");
        // Another institute's role and a name no role carries give nothing.
        passesInEveryMode(GrantRoute.INVITE, "teacher", null, "LAB HEAD", "NO SUCH ROLE");
        // An admin's invitations are not looked at.
        passesInEveryMode(GrantRoute.INVITE, "admin", null, "COUNSELLOR");
        // The other routes have no such note.
        passesInEveryMode(GrantRoute.INVITATION_UPDATE, "teacher", "member", "COUNSELLOR");
        passesInEveryMode(GrantRoute.ADD_USER_ROLES, "teacher", "member", "COUNSELLOR");
        // A role the invited account already holds here is not being handed out.
        people.role("member", A, "COUNSELLOR", "INVITED");
        passesInEveryMode(GrantRoute.INVITE, "teacher", "member", "COUNSELLOR");
    }

    // ---- several reasons at once, and failures --------------------------------------------

    @Test
    void eachReasonIsWrittenOnceAndTheFirstRefusalIsTheAnswer() {
        Executable enforced = give(Mode.ENFORCE, GrantRoute.INVITE, "teacher", null, "DEMO_READ_ONLY", "HR_ADMIN",
                "COUNSELLOR", "TEACHER", "HR_MANAGER", "DEMO_READ_ONLY");
        refused(PLATFORM_ONLY, enforced);
        assertEquals(List.of(
                line(GrantRoute.INVITE, "teacher", null, "DEMO_READ_ONLY", "platform_role", Mode.ENFORCE),
                line(GrantRoute.INVITE, "teacher", null, "HR_ADMIN,HR_MANAGER", "role_needs_admin", Mode.ENFORCE)),
                people.lines());

        people.forgetLines();
        assertDoesNotThrow(give(Mode.LOG, GrantRoute.INVITE, "teacher", null, "DEMO_READ_ONLY", "HR_ADMIN",
                "COUNSELLOR", "TEACHER", "HR_MANAGER", "DEMO_READ_ONLY"));
        assertEquals(List.of(
                line(GrantRoute.INVITE, "teacher", null, "DEMO_READ_ONLY", "platform_role", Mode.LOG),
                line(GrantRoute.INVITE, "teacher", null, "HR_ADMIN,HR_MANAGER", "role_needs_admin", Mode.LOG),
                line(GrantRoute.INVITE, "teacher", null, "COUNSELLOR", "role_outside_usual_set", Mode.LOG)),
                people.lines());
    }

    @Test
    void noRoleNamesNoQuestion() {
        for (GrantRoute route : GIVING_ROUTES) {
            for (Mode mode : Mode.values()) {
                AdminRoleGrantGuard guard = people.grantGuard(mode);
                assertDoesNotThrow(() -> guard.requireMayGive(route, InstitutePeople.caller("teacher"), A, "member", null));
                assertDoesNotThrow(() -> guard.requireMayGive(route, InstitutePeople.caller("teacher"), A, "member",
                        List.of()));
                List<String> blanks = new ArrayList<>();
                blanks.add(null);
                blanks.add(" ");
                assertDoesNotThrow(() -> guard.requireMayGive(route, InstitutePeople.caller("teacher"), A, "member",
                        blanks));
            }
        }
        assertEquals(List.of(), people.lines());
    }

    @Test
    void ordinaryRoleNamesCostNoRead() {
        clearInvocations(people.userRoles, people.roleCatalogue);
        for (Mode mode : Mode.values()) {
            for (GrantRoute route : List.of(GrantRoute.ADD_USER_ROLES, GrantRoute.INVITE, GrantRoute.INVITATION_UPDATE)) {
                assertDoesNotThrow(give(mode, route, "teacher", "member", "TEACHER", "STUDENT"));
            }
        }
        verifyNoInteractions(people.userRoles, people.roleCatalogue);

        // user-details/update resolves the names it is given: one read, and none when off.
        assertDoesNotThrow(give(Mode.OFF, GrantRoute.USER_DETAILS_UPDATE, "teacher", "member", "TEACHER"));
        verifyNoInteractions(people.userRoles, people.roleCatalogue);
        assertDoesNotThrow(give(Mode.LOG, GrantRoute.USER_DETAILS_UPDATE, "teacher", "member", "TEACHER"));
        verify(people.roleCatalogue, times(1)).findByNameIn(List.of("TEACHER"));
        verifyNoMoreInteractions(people.roleCatalogue);
        verifyNoInteractions(people.userRoles);

        // An HR name asks who the caller is; a refused one also what the person holds.
        assertDoesNotThrow(give(Mode.LOG, GrantRoute.ADD_USER_ROLES, "admin", "member", "HR_ADMIN"));
        verify(people.userRoles, times(1)).findFirstByUserIdAndInstituteIdAndRoleNamesAndStatuses(any(), any(),
                anyList(), anyList());
        verifyNoMoreInteractions(people.userRoles);
    }

    @Test
    void aCheckThatCannotRunChangesNothingInLogAndIsTheAnswerWhenEnforced() {
        when(people.userRoles.findUserRolesByUserIdAndStatusesAndRoleNames(any(), anyList(), anyList()))
                .thenThrow(new IllegalStateException("rows unavailable"));
        assertDoesNotThrow(give(Mode.LOG, GrantRoute.ADD_USER_ROLES, "admin", "member", "DEMO_READ_ONLY"));
        assertEquals(List.of("ROLE_GRANT_CHECK_FAILED route=addUserRoles user=admin error=IllegalStateException mode=log"),
                people.lines());

        people.forgetLines();
        assertDoesNotThrow(give(Mode.OFF, GrantRoute.ADD_USER_ROLES, "admin", "member", "DEMO_READ_ONLY"));
        assertEquals(List.of(), people.lines());

        assertThrows(IllegalStateException.class,
                give(Mode.ENFORCE, GrantRoute.ADD_USER_ROLES, "admin", "member", "DEMO_READ_ONLY"));
    }

    @Test
    void theNoteOfAnInvitationNeverBecomesARefusal() {
        when(people.roleCatalogue.findByNameIn(anyList())).thenThrow(new IllegalStateException("roles unavailable"));
        for (Mode mode : List.of(Mode.LOG, Mode.ENFORCE)) {
            people.forgetLines();
            assertDoesNotThrow(give(mode, GrantRoute.INVITE, "teacher", null, "COUNSELLOR"));
            assertEquals(List.of("ROLE_GRANT_CHECK_FAILED route=invite user=teacher error=IllegalStateException mode="
                    + mode.word()), people.lines());
        }
    }

    @Test
    void theAdminAndCommerceRuleDoesNotDependOnTheMode() {
        for (Mode mode : Mode.values()) {
            AdminRoleGrantGuard guard = people.grantGuard(mode);
            assertThrows(VacademyException.class,
                    () -> guard.requireAdminToGrantAdmin(InstitutePeople.caller("teacher"), A, List.of("ADMIN")));
            assertThrows(VacademyException.class, () -> guard.requireAdminToGrantAdmin(InstitutePeople.caller("teacher"),
                    A, List.of("COMMERCE_POS_CASHIER")));
            assertThrows(VacademyException.class,
                    () -> guard.requireAdminToRemoveAdmin(InstitutePeople.caller("teacher"), A, List.of("ADMIN")));
            assertDoesNotThrow(
                    () -> guard.requireAdminToGrantAdmin(InstitutePeople.caller("admin"), A, List.of("ADMIN")));
            assertDoesNotThrow(() -> guard.requireAdminToGrantAdmin(InstitutePeople.caller("teacher"), A,
                    List.of("TEACHER", "HR_ADMIN", "DEMO_READ_ONLY")));
        }
        // A platform super-admin without an ADMIN row here is held to it as well.
        InstitutePeople.withPlatformAccounts(Set.of("platform"), () -> assertThrows(VacademyException.class,
                () -> people.grantGuard(Mode.ENFORCE).requireAdminToGrantAdmin(InstitutePeople.caller("platform"), A,
                        List.of("ADMIN"))));
        assertEquals(List.of(), people.lines());
    }
}
