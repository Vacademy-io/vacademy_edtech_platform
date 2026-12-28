package vacademy.io.auth_service.feature.user.service;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import vacademy.io.auth_service.feature.user.service.MembershipRuleModes.Mode;
import vacademy.io.common.exceptions.VacademyException;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.function.BiConsumer;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static vacademy.io.auth_service.feature.user.service.InstitutePeople.A;
import static vacademy.io.auth_service.feature.user.service.InstitutePeople.B;
import static vacademy.io.auth_service.feature.user.service.InstitutePeople.C;

/**
 * security.login-membership.live-rows.mode: where belonging to an institute opens a person's login
 * or account to its staff, the role row has to be live (ACTIVE, INVITED, DISABLED, INACTIVE), unless
 * the person holds no live row in any institute. Every status against every rule that reads
 * "belongs", in each mode.
 */
class LoginMembershipLiveRowsTest {

    private static final List<String> LIVE = List.of("ACTIVE", "INVITED", "DISABLED", "INACTIVE");
    /** Not live, and counted as belonging without the rule: everything that is not exactly DELETED. */
    private static final List<String> REMOVED = Arrays.asList("DELETE", "CANCEL", "PENDING", "deleted", "active", "", null);

    /** One rule that asks whether a person belongs: the word its line carries, who asks, and its refusal. */
    private record Reader(String name, String route, String viewer, String refusal,
                          BiConsumer<UserAccountAccessGuard, String> ask) {
    }

    private static final List<Reader> READERS = List.of(
            new Reader("view login", "credentialsView", "teacher", "You cannot view this user's login details",
                    (guard, target) -> guard.requireCanViewCredentials(InstitutePeople.caller("teacher"), target)),
            new Reader("change login", "updatePassword", "teacher", "You cannot change this user's login details",
                    (guard, target) -> guard.requireCanChangeCredentials(InstitutePeople.caller("teacher"), target)),
            new Reader("end logins", "endLogins", "teacher", "You cannot change this user's login details",
                    (guard, target) -> guard.requireCanEndLogins(InstitutePeople.caller("teacher"), List.of(target))),
            new Reader("edit account", "other", "admin",
                    "You can only change your own account, or that of a member of an institute you administer",
                    (guard, target) -> guard.requireCanEditAccount(InstitutePeople.caller("admin"), target)),
            new Reader("update invitation", "other", "teacher", "Only staff of this institute can update an invitation",
                    (guard, target) -> guard.requireCanUpdateInvitation(InstitutePeople.caller("teacher"), A, target,
                            () -> false)),
            new Reader("resend login", "other", "teacher", "Only staff of this institute can resend login details",
                    (guard, target) -> guard.requireCanResendLogin(InstitutePeople.caller("teacher"), A, target)),
            new Reader("update details", "other", "teacher", "Only staff of this institute can update its members",
                    (guard, target) -> guard.requireCanUpdateDetails(InstitutePeople.caller("teacher"), A, target,
                            () -> false, List.of(), List.of())));

    private InstitutePeople people;

    @BeforeEach
    void setUp() {
        people = new InstitutePeople();
        people.role("teacher", A, "TEACHER");
        people.role("admin", A, "ADMIN");
        people.role("teacher-b", B, "TEACHER");
    }

    @AfterEach
    void tearDown() {
        people.close();
    }

    /** The guard with this mode for live rows; the two other rules are off, so each line here is this rule's. */
    private UserAccountAccessGuard guard(Mode liveRows) {
        return people.accessGuard(Mode.OFF, liveRows, Mode.OFF);
    }

    private void onlyRowOf(String userId, String status) {
        people.forget(userId);
        people.role(userId, A, "STUDENT", status);
    }

    /** Removed in A with this status, and a learner of B. */
    private void movedOn(String userId, String status) {
        onlyRowOf(userId, status);
        people.role(userId, B, "STUDENT");
    }

    private static String line(Reader reader, String target, Mode mode) {
        return "LOGIN_MEMBERSHIP_WOULD_REFUSE route=" + reader.route() + " viewer=" + reader.viewer() + " target="
                + target + " reason=row_not_live mode=" + mode.word();
    }

    private static void refused(String sentence, Runnable call, String what) {
        VacademyException refusal = assertThrows(VacademyException.class, call::run, what);
        assertEquals(HttpStatus.FORBIDDEN, refusal.getStatus(), what);
        assertEquals(sentence, refusal.getMessage(), what);
    }

    @Test
    void aPersonWithALiveRowIsManagedInEveryMode() {
        for (String status : LIVE) {
            onlyRowOf("person", status);
            for (Reader reader : READERS) {
                for (Mode mode : Mode.values()) {
                    assertDoesNotThrow(() -> reader.ask().accept(guard(mode), "person"),
                            reader.name() + " " + status + " " + mode);
                }
            }
        }
        assertEquals(List.of(), people.lines());
    }

    @Test
    void aPersonWhoIsNowSomewhereElseIsRefusedOnlyWhenEnforced() {
        int refusedWhenEnforced = 0;
        for (String status : REMOVED) {
            movedOn("person", status);
            for (Reader reader : READERS) {
                String what = reader.name() + " with status " + status;

                people.forgetLines();
                refused(reader.refusal(), () -> reader.ask().accept(guard(Mode.ENFORCE), "person"), what);
                assertEquals(List.of(line(reader, "person", Mode.ENFORCE)), people.lines(), what);
                refusedWhenEnforced++;

                people.forgetLines();
                assertDoesNotThrow(() -> reader.ask().accept(guard(Mode.LOG), "person"), what);
                assertEquals(List.of(line(reader, "person", Mode.LOG)), people.lines(), what);

                people.forgetLines();
                assertDoesNotThrow(() -> reader.ask().accept(guard(Mode.OFF), "person"), what);
                assertEquals(List.of(), people.lines(), what);
            }
        }
        assertEquals(REMOVED.size() * READERS.size(), refusedWhenEnforced);
    }

    @Test
    void theStatusOfTheRowSomewhereElseHasToBeLive() {
        for (String status : LIVE) {
            onlyRowOf("person", "DELETE");
            people.role("person", B, "STUDENT", status);
            refused("You cannot view this user's login details",
                    () -> guard(Mode.ENFORCE).requireCanViewCredentials(InstitutePeople.caller("teacher"), "person"), status);
        }
        people.forgetLines();
        for (String status : REMOVED) {
            onlyRowOf("person", "DELETE");
            people.role("person", B, "STUDENT", status);
            assertDoesNotThrow(() -> guard(Mode.ENFORCE).requireCanViewCredentials(InstitutePeople.caller("teacher"),
                    "person"), "status there: " + status);
        }
        assertEquals(List.of(), people.lines());
    }

    /** Their login opens no institute. The institute may still have them enrolled, and manages them as before. */
    @Test
    void aPersonWithoutALiveRowAnywhereIsManagedInEveryMode() {
        for (String status : REMOVED) {
            onlyRowOf("person", status);
            for (Reader reader : READERS) {
                for (Mode mode : Mode.values()) {
                    assertDoesNotThrow(() -> reader.ask().accept(guard(mode), "person"),
                            reader.name() + " " + status + " " + mode);
                }
            }
        }
        assertEquals(List.of(), people.lines());
    }

    @Test
    void aRowMarkedDeletedCountsInNoModeAndWritesNoLine() {
        onlyRowOf("person", "DELETED");
        for (Reader reader : READERS) {
            for (Mode mode : Mode.values()) {
                refused(reader.refusal(), () -> reader.ask().accept(guard(mode), "person"), reader.name() + " " + mode);
            }
        }
        assertEquals(List.of(), people.lines());
    }

    @Test
    void theListsLeaveOutWhoIsNowSomewhereElseOnlyWhenEnforced() {
        people.role("live-1", A, "STUDENT");
        people.role("paused", A, "STUDENT", "DISABLED");
        people.role("moved-1", A, "STUDENT", "DELETE");
        people.role("moved-1", B, "STUDENT");
        people.role("moved-2", A, "PARENT", "CANCEL");
        people.role("moved-2", C, "PARENT", "INVITED");
        people.role("left", A, "STUDENT", "CANCEL");
        people.role("gone", A, "STUDENT", "DELETED");
        people.role("elsewhere", B, "STUDENT");
        List<String> asked = List.of("live-1", "paused", "moved-1", "moved-2", "left", "gone", "elsewhere", "teacher",
                "nobody");
        Set<String> withoutTheRule = Set.of("live-1", "paused", "moved-1", "moved-2", "left", "teacher");
        Set<String> liveOnly = Set.of("live-1", "paused", "left", "teacher");

        // POST /user/users-credential.
        assertEquals(liveOnly, guard(Mode.ENFORCE).loginsCallerMayList(InstitutePeople.caller("teacher"), asked));
        assertEquals(withoutTheRule, guard(Mode.LOG).loginsCallerMayList(InstitutePeople.caller("teacher"), asked));
        assertEquals(List.of(
                "LOGIN_MEMBERSHIP_WOULD_REFUSE route=credentialsList viewer=teacher target=- withheld=2 of=5"
                        + " reason=row_not_live mode=enforce",
                "LOGIN_MEMBERSHIP_WOULD_REFUSE route=credentialsList viewer=teacher target=- withheld=2 of=5"
                        + " reason=row_not_live mode=log"), people.lines());
        people.forgetLines();
        assertEquals(withoutTheRule, guard(Mode.OFF).loginsCallerMayList(InstitutePeople.caller("teacher"), asked));
        assertEquals(List.of(), people.lines());

        // The Teams listing and the list one of our services asks for a named viewer.
        assertEquals(liveOnly, guard(Mode.ENFORCE).loginsCallerMayView(InstitutePeople.caller("teacher"), asked));
        assertEquals(withoutTheRule, guard(Mode.LOG).loginsUserMayView("teacher", asked));
        assertEquals(List.of(
                "LOGIN_MEMBERSHIP_WOULD_REFUSE route=other viewer=teacher target=- withheld=2 of=5"
                        + " reason=row_not_live mode=enforce",
                "LOGIN_MEMBERSHIP_WOULD_REFUSE route=other viewer=teacher target=- withheld=2 of=5"
                        + " reason=row_not_live mode=log"), people.lines());
        people.forgetLines();
        assertEquals(withoutTheRule, guard(Mode.OFF).loginsCallerMayView(InstitutePeople.caller("teacher"), asked));
        assertEquals(withoutTheRule, guard(Mode.OFF).loginsUserMayView("teacher", asked));
        assertEquals(List.of(), people.lines());
    }

    @Test
    void aListOfPeopleWhoAreAllHereWritesNothing() {
        people.role("live-1", A, "STUDENT");
        people.role("paused", A, "STUDENT", "INACTIVE");
        people.role("invited", A, "PARENT", "INVITED");
        List<String> asked = List.of("live-1", "paused", "invited", "teacher");
        for (Mode mode : Mode.values()) {
            assertEquals(Set.copyOf(asked), guard(mode).loginsCallerMayList(InstitutePeople.caller("teacher"), asked));
        }
        assertEquals(List.of(), people.lines());
    }

    @Test
    void endingSeveralLoginsIsAllOrNothingWithOneLine() {
        people.role("live-1", A, "STUDENT");
        people.role("live-2", A, "STUDENT", "INVITED");
        movedOn("moved", "DELETE");
        List<String> asked = List.of("live-1", "moved", "teacher", "live-2");

        refused("You cannot change this user's login details",
                () -> guard(Mode.ENFORCE).requireCanEndLogins(InstitutePeople.caller("teacher"), asked), "enforce");
        assertDoesNotThrow(() -> guard(Mode.LOG).requireCanEndLogins(InstitutePeople.caller("teacher"), asked));
        // One line for the request: of the three other people, one is now somewhere else.
        assertEquals(List.of(
                "LOGIN_MEMBERSHIP_WOULD_REFUSE route=endLogins viewer=teacher target=- withheld=1 of=3"
                        + " reason=row_not_live mode=enforce",
                "LOGIN_MEMBERSHIP_WOULD_REFUSE route=endLogins viewer=teacher target=- withheld=1 of=3"
                        + " reason=row_not_live mode=log"), people.lines());
        people.forgetLines();
        assertDoesNotThrow(() -> guard(Mode.OFF).requireCanEndLogins(InstitutePeople.caller("teacher"), asked));
        // Without that person the same request passes when enforced, also with one who is nowhere any more.
        onlyRowOf("left", "DELETE");
        assertDoesNotThrow(() -> guard(Mode.ENFORCE).requireCanEndLogins(InstitutePeople.caller("teacher"),
                List.of("live-1", "teacher", "live-2", "left")));
        assertEquals(List.of(), people.lines());
    }

    @Test
    void endingLoginsStopsAtTheFirstPersonTheOtherChecksRefuse() {
        people.role("live-1", A, "STUDENT");
        people.role("elsewhere", B, "STUDENT");
        movedOn("moved", "DELETE");
        for (Mode mode : Mode.values()) {
            refused("You cannot change this user's login details", () -> guard(mode).requireCanEndLogins(
                    InstitutePeople.caller("teacher"), List.of("live-1", "elsewhere", "moved")), mode.word());
        }
        // Refused by the membership rule itself: nothing is written about the person who moved on.
        assertEquals(List.of(), people.lines());
    }

    @Test
    void aLiveRowWhereTheViewerWorksIsWhatCounts() {
        // Removed here, a learner of the other institute.
        people.role("moved", A, "STUDENT", "DELETE");
        people.role("moved", B, "STUDENT");
        UserAccountAccessGuard enforced = guard(Mode.ENFORCE);
        refused("You cannot view this user's login details",
                () -> enforced.requireCanViewCredentials(InstitutePeople.caller("teacher"), "moved"), "staff of A");
        assertEquals(List.of("LOGIN_MEMBERSHIP_WOULD_REFUSE route=credentialsView viewer=teacher target=moved"
                + " reason=row_not_live mode=enforce"), people.lines());
        people.forgetLines();
        for (Mode mode : Mode.values()) {
            assertDoesNotThrow(() -> guard(mode).requireCanViewCredentials(InstitutePeople.caller("teacher-b"), "moved"));
        }
        assertEquals(List.of(), people.lines());
    }

    @Test
    void aRemovedStaffRowAsksForAnAdminAndDoesNotOpenTheLogin() {
        people.role("ex-teacher", A, "TEACHER", "CANCEL");
        people.role("ex-teacher", A, "STUDENT");
        // A removed staff row holds non-admin staff back in every mode, as without the rule.
        for (Mode mode : Mode.values()) {
            refused("You cannot view this user's login details",
                    () -> guard(mode).requireCanViewCredentials(InstitutePeople.caller("teacher"), "ex-teacher"), mode.word());
            assertDoesNotThrow(() -> guard(mode).requireCanViewCredentials(InstitutePeople.caller("admin"), "ex-teacher"));
        }
        assertEquals(List.of(), people.lines());

        // With no live row anywhere it still asks for an admin.
        people.forget("ex-teacher");
        people.role("ex-teacher", A, "TEACHER", "CANCEL");
        for (Mode mode : Mode.values()) {
            refused("You cannot view this user's login details",
                    () -> guard(mode).requireCanViewCredentials(InstitutePeople.caller("teacher"), "ex-teacher"), mode.word());
            assertDoesNotThrow(() -> guard(mode).requireCanViewCredentials(InstitutePeople.caller("admin"), "ex-teacher"));
        }
        assertEquals(List.of(), people.lines());

        // Now a learner somewhere else: the admin is refused when enforced.
        people.role("ex-teacher", B, "STUDENT");
        refused("You cannot view this user's login details",
                () -> guard(Mode.ENFORCE).requireCanViewCredentials(InstitutePeople.caller("admin"), "ex-teacher"), "admin");
        assertDoesNotThrow(() -> guard(Mode.LOG).requireCanViewCredentials(InstitutePeople.caller("admin"), "ex-teacher"));
        assertEquals(2, people.lines().size());
    }

    @Test
    void anAccountIsEditedByAnAdminOfAnInstituteWhereItsRowIsLive() {
        people.role("admin-c", C, "ADMIN");
        people.role("person", A, "STUDENT", "DELETE");
        people.role("person", C, "STUDENT");
        // ADMIN of A, where the row was removed: only the removed row ties them.
        refused("You can only change your own account, or that of a member of an institute you administer",
                () -> guard(Mode.ENFORCE).requireCanEditAccount(InstitutePeople.caller("admin"), "person"), "admin of A");
        assertEquals(List.of("LOGIN_MEMBERSHIP_WOULD_REFUSE route=other viewer=admin target=person"
                + " reason=row_not_live mode=enforce"), people.lines());
        people.forgetLines();
        // ADMIN of C, where the row is live.
        for (Mode mode : Mode.values()) {
            assertDoesNotThrow(() -> guard(mode).requireCanEditAccount(InstitutePeople.caller("admin-c"), "person"));
        }
        assertEquals(List.of(), people.lines());
    }

    @Test
    void onesOwnLoginAndAPlatformSuperAdminAreNotAsked() {
        movedOn("person", "DELETE");
        InstitutePeople.withPlatformAccounts(Set.of("platform"), () -> {
            UserAccountAccessGuard enforced = guard(Mode.ENFORCE);
            assertDoesNotThrow(() -> enforced.requireCanViewCredentials(InstitutePeople.caller("person"), "person"));
            assertDoesNotThrow(() -> enforced.requireCanChangeCredentials(InstitutePeople.caller("person"), "person"));
            assertDoesNotThrow(() -> enforced.requireCanEndLogins(InstitutePeople.caller("person"), List.of("person")));
            assertEquals(Set.of("person"), enforced.loginsCallerMayList(InstitutePeople.caller("person"),
                    List.of("person")));
            assertDoesNotThrow(() -> enforced.requireCanViewCredentials(InstitutePeople.caller("platform"), "person"));
            assertDoesNotThrow(() -> enforced.requireCanEndLogins(InstitutePeople.caller("platform"), List.of("person")));
            assertDoesNotThrow(() -> enforced.requireCanEditAccount(InstitutePeople.caller("platform"), "person"));
            assertEquals(Set.of("person", "teacher"), enforced.loginsCallerMayList(InstitutePeople.caller("platform"),
                    List.of("person", "teacher")));
        });
        assertEquals(List.of(), people.lines());
    }

    @Test
    void theRuleReadsNoRowItDidNotAlreadyHave() {
        people.role("live-1", A, "STUDENT");
        movedOn("moved", "DELETE");
        List<String> asked = new ArrayList<>(List.of("live-1", "moved"));
        for (Mode mode : Mode.values()) {
            org.mockito.Mockito.clearInvocations(people.roleRows);
            guard(mode).loginsCallerMayList(InstitutePeople.caller("teacher"), asked);
            org.mockito.Mockito.verify(people.roleRows).findInstituteRolesByUserId("teacher");
            org.mockito.Mockito.verify(people.roleRows).findInstituteRolesByUserIds(org.mockito.ArgumentMatchers.any());
            org.mockito.Mockito.verifyNoMoreInteractions(people.roleRows);

            org.mockito.Mockito.clearInvocations(people.roleRows);
            try {
                guard(mode).requireCanViewCredentials(InstitutePeople.caller("teacher"), "moved");
            } catch (VacademyException refusedWhenEnforced) {
                assertEquals(Mode.ENFORCE, mode);
            }
            org.mockito.Mockito.verify(people.roleRows).findInstituteRolesByUserId("teacher");
            org.mockito.Mockito.verify(people.roleRows).findInstituteRolesByUserId("moved");
            org.mockito.Mockito.verifyNoMoreInteractions(people.roleRows);
        }
    }
}
