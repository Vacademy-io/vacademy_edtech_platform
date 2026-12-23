package vacademy.io.auth_service.feature.user.controller;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import vacademy.io.auth_service.feature.user.dto.ModifyUserRolesDTO;
import vacademy.io.auth_service.feature.user.service.InstitutePeople;
import vacademy.io.auth_service.feature.user.service.MembershipRuleModes.Mode;
import vacademy.io.auth_service.feature.user.service.RoleService;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.auth.service.ClientAuthenticationService;
import vacademy.io.common.exceptions.VacademyException;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.same;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static vacademy.io.auth_service.feature.user.service.InstitutePeople.A;
import static vacademy.io.auth_service.feature.user.service.InstitutePeople.B;

/**
 * POST /user-roles/add-user-roles with security.role-grants.mode: roles are added to a person who
 * already holds a live role row in the institute, and by an ADMIN of it when that person is ADMIN
 * or commerce staff there, or the caller. Every kind of caller against every kind of target, in each
 * mode, through the controller with its real guards.
 */
class AddUserRolesMembershipTest {

    private static final String PASSES = "passes";
    private static final String STAFF_ONLY = "Only staff of this institute can do this";
    private static final String NOT_A_MEMBER = "Roles can be added only to a member of this institute";
    private static final String ADMIN_FOR_AN_ADMIN = "Only an admin of this institute can add roles to an admin";
    private static final String ADMIN_FOR_COMMERCE =
            "Only an admin of this institute can add roles to a commerce staff member";
    private static final String OWN_ROLES = "Only an admin of this institute can change their own roles";

    private static final List<String> CALLERS = List.of("admin", "teacher", "front-desk", "partner-staff", "learner",
            "elsewhere", "platform");
    private static final List<String> TARGETS = List.of("member", "left", "stranger", "second-admin", "cashier",
            "platform-account");

    /** What each caller (row) is answered for each target (column) with the rule enforced. */
    private static final String[][] ENFORCED = {
            /* admin         */ {PASSES, NOT_A_MEMBER, NOT_A_MEMBER, PASSES, PASSES, STAFF_ONLY},
            /* teacher       */ {PASSES, NOT_A_MEMBER, NOT_A_MEMBER, ADMIN_FOR_AN_ADMIN, ADMIN_FOR_COMMERCE, STAFF_ONLY},
            /* front-desk    */ {PASSES, NOT_A_MEMBER, NOT_A_MEMBER, ADMIN_FOR_AN_ADMIN, ADMIN_FOR_COMMERCE, STAFF_ONLY},
            /* partner-staff */ {PASSES, NOT_A_MEMBER, NOT_A_MEMBER, ADMIN_FOR_AN_ADMIN, ADMIN_FOR_COMMERCE, STAFF_ONLY},
            /* learner       */ {STAFF_ONLY, STAFF_ONLY, STAFF_ONLY, STAFF_ONLY, STAFF_ONLY, STAFF_ONLY},
            /* elsewhere     */ {STAFF_ONLY, STAFF_ONLY, STAFF_ONLY, STAFF_ONLY, STAFF_ONLY, STAFF_ONLY},
            /* platform      */ {PASSES, PASSES, PASSES, PASSES, PASSES, PASSES},
    };

    private final RoleService roleService = mock(RoleService.class);
    private InstitutePeople people;

    @BeforeEach
    void setUp() {
        people = new InstitutePeople();
        people.customRole(A, "FRONT DESK");
        people.customRole(A, "PARTNER COORDINATOR");

        people.role("admin", A, "ADMIN");
        people.role("teacher", A, "TEACHER");
        people.role("front-desk", A, "FRONT DESK");
        // Staff of a sub-organisation hold their role row in the parent institute.
        people.role("partner-staff", A, "PARTNER COORDINATOR");
        people.role("learner", A, "STUDENT");
        people.role("elsewhere", B, "TEACHER");

        people.role("member", A, "STUDENT");
        people.role("left", A, "STUDENT", "DELETE");
        people.role("stranger", B, "STUDENT");
        people.role("second-admin", A, "ADMIN");
        people.role("cashier", A, "COMMERCE_POS_CASHIER");
        people.role("platform-account", A, "ADMIN");
    }

    @AfterEach
    void tearDown() {
        people.close();
    }

    private RoleController controller(Mode mode) {
        return new RoleController(roleService, people.grantGuard(mode), people.accessGuard(mode, Mode.LOG, Mode.LOG),
                mock(ClientAuthenticationService.class));
    }

    private static ModifyUserRolesDTO body(String targetUserId, String... roles) {
        ModifyUserRolesDTO body = new ModifyUserRolesDTO();
        body.setUserId(targetUserId);
        body.setInstituteId(A);
        body.setRoles(List.of(roles));
        return body;
    }

    /** {@link #PASSES} when the roles reached the service, else the sentence of the 403 (nothing was added). */
    private String answer(Mode mode, String callerId, ModifyUserRolesDTO body) {
        clearInvocations(roleService);
        CustomUserDetails caller = InstitutePeople.caller(callerId);
        try {
            controller(mode).addRolesToUser(body, caller);
        } catch (VacademyException refused) {
            assertEquals(HttpStatus.FORBIDDEN, refused.getStatus());
            verifyNoInteractions(roleService);
            return refused.getMessage();
        }
        verify(roleService).addRolesToUser(same(body), eq(Optional.of("ACTIVE")), same(caller));
        return PASSES;
    }

    private static String reasonOf(String enforcedAnswer) {
        return switch (enforcedAnswer) {
            case NOT_A_MEMBER -> "target_not_member";
            case ADMIN_FOR_AN_ADMIN, ADMIN_FOR_COMMERCE -> "staff_target_needs_admin";
            default -> null;
        };
    }

    private static String line(String callerId, String targetId, String reason, Mode mode) {
        return "ROLE_GRANT_WOULD_REFUSE route=addUserRoles user=" + callerId + " institute=inst-a target=" + targetId
                + " roles=TEACHER reason=" + reason + " mode=" + mode.word();
    }

    private void everyCallerAgainstEveryTarget(Mode mode) {
        InstitutePeople.withPlatformAccounts(Set.of("platform", "platform-account"), () -> {
            int refusedByTheRule = 0;
            for (int c = 0; c < CALLERS.size(); c++) {
                for (int t = 0; t < TARGETS.size(); t++) {
                    String caller = CALLERS.get(c);
                    String target = TARGETS.get(t);
                    String enforced = ENFORCED[c][t];
                    String reason = reasonOf(enforced);
                    // Without the rule, or with it only written down, the answer is the one of the other checks.
                    String expected = mode == Mode.ENFORCE || reason == null ? enforced : PASSES;
                    List<String> expectedLines = reason == null || mode == Mode.OFF ? List.of()
                            : List.of(line(caller, target, reason, mode));

                    people.forgetLines();
                    assertEquals(expected, answer(mode, caller, body(target, "TEACHER")),
                            caller + " -> " + target + " in " + mode);
                    assertEquals(expectedLines, people.lines(), caller + " -> " + target + " in " + mode);
                    if (reason != null) {
                        refusedByTheRule++;
                    }
                }
            }
            // The table holds what the rule is about: people it stops, and people it lets through.
            assertEquals(4 * 2 + 3 * 2, refusedByTheRule);
        });
    }

    @Test
    void enforcedTheRuleRefusesAndTheOtherChecksAnswerAsTheyDo() {
        everyCallerAgainstEveryTarget(Mode.ENFORCE);
    }

    @Test
    void inLogEveryAnswerIsTheOneOfTheOtherChecksAndTheLineIsWritten() {
        everyCallerAgainstEveryTarget(Mode.LOG);
    }

    @Test
    void offNothingIsRefusedByTheRuleAndNothingIsWritten() {
        everyCallerAgainstEveryTarget(Mode.OFF);
    }

    @Test
    void aRoleRowCountsWhileItsStatusIsLive() {
        List<String> live = List.of("ACTIVE", "INVITED", "DISABLED", "INACTIVE");
        List<String> notLive = Arrays.asList("DELETE", "CANCEL", "DELETED", "PENDING", "active", "", null);
        for (Mode mode : Mode.values()) {
            List<String> statuses = new ArrayList<>(live);
            statuses.addAll(notLive);
            for (String status : statuses) {
                people.forget("member");
                people.role("member", A, "STUDENT", status);
                people.forgetLines();
                boolean refused = mode == Mode.ENFORCE && notLive.contains(status);
                assertEquals(refused ? NOT_A_MEMBER : PASSES, answer(mode, "teacher", body("member", "TEACHER")),
                        status + " in " + mode);
                assertEquals(notLive.contains(status) && mode != Mode.OFF
                                ? List.of(line("teacher", "member", "target_not_member", mode)) : List.of(),
                        people.lines(), status + " in " + mode);
            }
        }
    }

    @Test
    void oneLiveRowAmongRemovedOnesIsEnough() {
        people.forget("member");
        people.role("member", A, "STUDENT", "DELETE");
        people.role("member", A, "PARENT", "DISABLED");
        people.role("member", B, "STUDENT", "CANCEL");
        assertEquals(PASSES, answer(Mode.ENFORCE, "teacher", body("member", "TEACHER")));
        assertEquals(List.of(), people.lines());
    }

    @Test
    void aLiveRowInAnotherInstituteDoesNotMakeAMemberHere() {
        // "stranger" is a learner of the other institute only.
        assertEquals(NOT_A_MEMBER, answer(Mode.ENFORCE, "admin", body("stranger", "STUDENT")));
        assertEquals(1, people.lines().size());
        // The same person with a live row here is a member.
        people.role("stranger", A, "STUDENT", "INVITED");
        people.forgetLines();
        assertEquals(PASSES, answer(Mode.ENFORCE, "admin", body("stranger", "STUDENT")));
        assertEquals(List.of(), people.lines());
    }

    @Test
    void anAdminRowThatWasRemovedStillAsksForAnAdmin() {
        // The rule of user-details/update: every row that is not DELETED counts on this side.
        people.role("member", A, "ADMIN", "CANCEL");
        assertEquals(ADMIN_FOR_AN_ADMIN, answer(Mode.ENFORCE, "teacher", body("member", "TEACHER")));
        assertEquals(PASSES, answer(Mode.ENFORCE, "admin", body("member", "TEACHER")));
        people.forget("member");
        people.role("member", A, "STUDENT");
        people.role("member", A, "ADMIN", "DELETED");
        assertEquals(PASSES, answer(Mode.ENFORCE, "teacher", body("member", "TEACHER")));
    }

    @Test
    void addingToOnesOwnAccountIsAnAdminsToDo() {
        for (Mode mode : Mode.values()) {
            people.forgetLines();
            // TEACHER is held already: the line names what the request would add.
            assertEquals(mode == Mode.ENFORCE ? OWN_ROLES : PASSES,
                    answer(mode, "teacher", body("teacher", "TEACHER", "EVALUATOR")), mode.word());
            assertEquals(mode == Mode.OFF ? List.of() : List.of("ROLE_GRANT_WOULD_REFUSE route=addUserRoles user=teacher"
                    + " institute=inst-a target=teacher roles=EVALUATOR reason=own_roles mode=" + mode.word()),
                    people.lines(), mode.word());
        }
        // A learner still cannot: the staff check answers before the rule is asked.
        people.forgetLines();
        assertEquals(STAFF_ONLY, answer(Mode.ENFORCE, "learner", body("learner", "TEACHER")));
        assertEquals(List.of(), people.lines());
    }

    @Test
    void rolesHeldAlreadyAnAdminAndAPlatformSuperAdminPassOnTheirOwnAccount() {
        people.role("teacher", A, "EVALUATOR");
        InstitutePeople.withPlatformAccounts(Set.of("platform"), () -> {
            for (Mode mode : Mode.values()) {
                assertEquals(PASSES, answer(mode, "teacher", body("teacher", "TEACHER", "EVALUATOR")), mode.word());
                assertEquals(PASSES, answer(mode, "admin", body("admin", "EVALUATOR")), mode.word());
                assertEquals(PASSES, answer(mode, "platform", body("platform", "TEACHER")), mode.word());
            }
        });
        assertEquals(List.of(), people.lines());
    }

    @Test
    void aRoleHeldWithoutAccessOrInAnotherInstituteIsNotHeldHere() {
        people.role("teacher", A, "EVALUATOR", "DISABLED");
        people.role("teacher", B, "MENTOR");
        for (String role : List.of("EVALUATOR", "MENTOR")) {
            assertEquals(OWN_ROLES, answer(Mode.ENFORCE, "teacher", body("teacher", role)), role);
            assertEquals(PASSES, answer(Mode.LOG, "teacher", body("teacher", role)), role);
        }
        assertEquals(4, people.lines().size());
    }

    @Test
    void aRoleRowOfTheCallerWithoutAStatusGrantsNothing() {
        people.role("no-status", A, "ADMIN", null);
        for (Mode mode : Mode.values()) {
            assertEquals(STAFF_ONLY, answer(mode, "no-status", body("member", "TEACHER")), mode.word());
        }
        // Next to it, another row counts for what it is.
        people.role("no-status", A, "TEACHER");
        for (Mode mode : Mode.values()) {
            assertEquals(PASSES, answer(mode, "no-status", body("member", "TEACHER")), mode.word());
        }
        assertEquals(ADMIN_FOR_AN_ADMIN, answer(Mode.ENFORCE, "no-status", body("second-admin", "TEACHER")));
    }

    @Test
    void theRuleReadsTwoRowSetsAndNoneWhenOff() {
        people.forgetLines();
        clearInvocations(people.roleRows);
        assertEquals(PASSES, answer(Mode.OFF, "teacher", body("member", "TEACHER")));
        // The staff check alone reads the caller's rows.
        verify(people.roleRows).findInstituteRolesByUserId("teacher");
        org.mockito.Mockito.verifyNoMoreInteractions(people.roleRows);

        clearInvocations(people.roleRows);
        assertEquals(PASSES, answer(Mode.LOG, "teacher", body("member", "TEACHER")));
        verify(people.roleRows, org.mockito.Mockito.times(2)).findInstituteRolesByUserId("teacher");
        verify(people.roleRows).findInstituteRolesByUserId("member");
        org.mockito.Mockito.verifyNoMoreInteractions(people.roleRows);
    }

    @Test
    void aCheckThatCannotRunChangesNothingInLogAndIsTheAnswerWhenEnforced() {
        org.mockito.Mockito.when(people.roleRows.findInstituteRolesByUserId("member"))
                .thenThrow(new IllegalStateException("rows unavailable"));
        assertEquals(PASSES, answer(Mode.LOG, "teacher", body("member", "TEACHER")));
        assertEquals(List.of("ROLE_GRANT_CHECK_FAILED route=addUserRoles user=teacher error=IllegalStateException mode=log"),
                people.lines());

        people.forgetLines();
        assertEquals(PASSES, answer(Mode.OFF, "teacher", body("member", "TEACHER")));
        assertEquals(List.of(), people.lines());

        clearInvocations(roleService);
        IllegalStateException failed = org.junit.jupiter.api.Assertions.assertThrows(IllegalStateException.class,
                () -> controller(Mode.ENFORCE).addRolesToUser(body("member", "TEACHER"), InstitutePeople.caller("teacher")));
        assertTrue(failed.getMessage().contains("rows unavailable"));
        verifyNoInteractions(roleService);
    }
}
