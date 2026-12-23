package vacademy.io.auth_service.feature.user.service;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import vacademy.io.auth_service.feature.user.service.MembershipRuleModes.Mode;
import vacademy.io.common.exceptions.VacademyException;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BiConsumer;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;
import static vacademy.io.auth_service.feature.user.service.InstitutePeople.A;
import static vacademy.io.auth_service.feature.user.service.InstitutePeople.B;
import static vacademy.io.auth_service.feature.user.service.InstitutePeople.C;

/**
 * security.login-membership.shared-accounts.mode: the login of a person with live rows in more
 * than one institute is managed by an ADMIN of all of them, or by staff of the institute the
 * person joined first. One, two and three institutes against each kind of viewer, in each mode.
 */
class LoginMembershipSharedAccountsTest {

    private static final LocalDateTime FIRST = LocalDateTime.of(2023, 1, 10, 9, 0);
    private static final LocalDateTime SECOND = LocalDateTime.of(2023, 6, 1, 9, 0);
    private static final LocalDateTime THIRD = LocalDateTime.of(2024, 2, 1, 9, 0);

    private static final String PASSES = "passes";
    /** Let through by the membership rule itself, and reached from a later institute only. */
    private static final String LATER = "later institute";
    /** Refused by the membership rule itself. */
    private static final String NOT_THEIRS = "not theirs";

    private static final List<String> VIEWERS = List.of("admin-all", "admin-ab", "admin-bc", "teacher-a", "teacher-b",
            "teacher-c");

    /** One way of managing a login: the word its line carries, its refusal, and whether it takes an ADMIN. */
    private record Reader(String name, String route, String refusal, boolean adminsOnly,
                          TriConsumer ask) {
    }

    private interface TriConsumer {
        void accept(UserAccountAccessGuard guard, String viewer, String target);
    }

    private static final List<Reader> READERS = List.of(
            new Reader("view login", "credentialsView", "You cannot view this user's login details", false,
                    (guard, viewer, target) -> guard.requireCanViewCredentials(InstitutePeople.caller(viewer), target)),
            new Reader("change login", "updatePassword", "You cannot change this user's login details", false,
                    (guard, viewer, target) -> guard.requireCanChangeCredentials(InstitutePeople.caller(viewer), target)),
            new Reader("end logins", "endLogins", "You cannot change this user's login details", false,
                    (guard, viewer, target) -> guard.requireCanEndLogins(InstitutePeople.caller(viewer), List.of(target))),
            new Reader("edit account", "other",
                    "You can only change your own account, or that of a member of an institute you administer", true,
                    (guard, viewer, target) -> guard.requireCanEditAccount(InstitutePeople.caller(viewer), target)));

    private InstitutePeople people;

    @BeforeEach
    void setUp() {
        people = new InstitutePeople();
        for (String institute : List.of(A, B, C)) {
            people.role("admin-all", institute, "ADMIN");
        }
        people.role("admin-ab", A, "ADMIN");
        people.role("admin-ab", B, "ADMIN");
        people.role("admin-bc", B, "ADMIN");
        people.role("admin-bc", C, "ADMIN");
        people.role("teacher-a", A, "TEACHER");
        people.role("teacher-b", B, "TEACHER");
        people.role("teacher-c", C, "TEACHER");
    }

    @AfterEach
    void tearDown() {
        people.close();
    }

    /** The guard with this mode for shared accounts; the two other rules are off, so each line here is this rule's. */
    private UserAccountAccessGuard guard(Mode sharedAccounts) {
        return people.accessGuard(Mode.OFF, Mode.OFF, sharedAccounts);
    }

    private void learnerOf(String userId, Map<String, LocalDateTime> institutes) {
        people.forget(userId);
        institutes.forEach((institute, joined) -> people.roleAt(userId, institute, "STUDENT", "ACTIVE", joined));
    }

    private static void refused(String sentence, Runnable call, String what) {
        VacademyException refusal = assertThrows(VacademyException.class, call::run, what);
        assertEquals(HttpStatus.FORBIDDEN, refusal.getStatus(), what);
        assertEquals(sentence, refusal.getMessage(), what);
    }

    private static String line(String route, String viewer, String target, int institutes, Mode mode) {
        return "LOGIN_MEMBERSHIP_WOULD_REFUSE route=" + route + " viewer=" + viewer + " target=" + target
                + " reason=later_institute institutes=" + institutes + " mode=" + mode.word();
    }

    /** Every viewer and every way of managing the login of "shared", against what the table says of the viewer. */
    private void expect(int institutes, Map<String, String> byViewer) {
        assertEquals(new LinkedHashSet<>(VIEWERS), byViewer.keySet());
        for (Reader reader : READERS) {
            for (String viewer : VIEWERS) {
                String expected = byViewer.get(viewer);
                if (reader.adminsOnly() && viewer.startsWith("teacher")) {
                    // The account itself is an ADMIN's to edit, whatever the rule says.
                    expected = NOT_THEIRS;
                }
                String what = reader.name() + " by " + viewer + " with " + institutes + " institute(s)";
                BiConsumer<Mode, String> ask = (mode, target) -> reader.ask().accept(guard(mode), viewer, target);

                people.forgetLines();
                if (PASSES.equals(expected)) {
                    for (Mode mode : Mode.values()) {
                        assertDoesNotThrow(() -> ask.accept(mode, "shared"), what + " in " + mode);
                    }
                    assertEquals(List.of(), people.lines(), what);
                } else if (NOT_THEIRS.equals(expected)) {
                    for (Mode mode : Mode.values()) {
                        refused(reader.refusal(), () -> ask.accept(mode, "shared"), what + " in " + mode);
                    }
                    assertEquals(List.of(), people.lines(), what);
                } else {
                    refused(reader.refusal(), () -> ask.accept(Mode.ENFORCE, "shared"), what);
                    assertEquals(List.of(line(reader.route(), viewer, "shared", institutes, Mode.ENFORCE)),
                            people.lines(), what);

                    people.forgetLines();
                    assertDoesNotThrow(() -> ask.accept(Mode.LOG, "shared"), what);
                    assertEquals(List.of(line(reader.route(), viewer, "shared", institutes, Mode.LOG)), people.lines(),
                            what);

                    people.forgetLines();
                    assertDoesNotThrow(() -> ask.accept(Mode.OFF, "shared"), what);
                    assertEquals(List.of(), people.lines(), what);
                }
            }
        }
    }

    // ---- one, two and three institutes -----------------------------------------------------

    @Test
    void aPersonOfOneInstituteIsNotAskedAbout() {
        learnerOf("shared", Map.of(A, FIRST));
        expect(1, Map.of("admin-all", PASSES, "admin-ab", PASSES, "admin-bc", NOT_THEIRS, "teacher-a", PASSES,
                "teacher-b", NOT_THEIRS, "teacher-c", NOT_THEIRS));
    }

    @Test
    void aPersonOfTwoInstitutes() {
        learnerOf("shared", Map.of(A, FIRST, B, SECOND));
        expect(2, Map.of(
                "admin-all", PASSES,      // ADMIN of both
                "admin-ab", PASSES,       // ADMIN of both
                "admin-bc", LATER,        // ADMIN of the later one only
                "teacher-a", PASSES,      // staff of the first
                "teacher-b", LATER,       // staff of the later one
                "teacher-c", NOT_THEIRS));
    }

    @Test
    void aPersonOfThreeInstitutes() {
        learnerOf("shared", Map.of(A, FIRST, B, SECOND, C, THIRD));
        expect(3, Map.of(
                "admin-all", PASSES,      // ADMIN of all three
                "admin-ab", PASSES,       // ADMIN of some, the first among them
                "admin-bc", LATER,        // ADMIN of some, none of them the first
                "teacher-a", PASSES,      // staff of the first
                "teacher-b", LATER,
                "teacher-c", LATER));
    }

    @Test
    void theOrderIsTheOrderTheInstitutesWereJoinedIn() {
        // The same three institutes, joined the other way round.
        learnerOf("shared", Map.of(C, FIRST, B, SECOND, A, THIRD));
        expect(3, Map.of("admin-all", PASSES, "admin-ab", LATER, "admin-bc", PASSES, "teacher-a", LATER,
                "teacher-b", LATER, "teacher-c", PASSES));
    }

    // ---- which institute is first ------------------------------------------------------------

    private String view(Mode mode, String viewer) {
        try {
            guard(mode).requireCanViewCredentials(InstitutePeople.caller(viewer), "shared");
            return PASSES;
        } catch (VacademyException refusal) {
            assertEquals(HttpStatus.FORBIDDEN, refusal.getStatus());
            return refusal.getMessage();
        }
    }

    private static final String REFUSED = "You cannot view this user's login details";

    @Test
    void institutesJoinedAtTheSameMomentAreBothFirst() {
        learnerOf("shared", Map.of(A, FIRST, B, FIRST, C, THIRD));
        assertEquals(PASSES, view(Mode.ENFORCE, "teacher-a"));
        assertEquals(PASSES, view(Mode.ENFORCE, "teacher-b"));
        assertEquals(List.of(), people.lines());
        assertEquals(REFUSED, view(Mode.ENFORCE, "teacher-c"));
        assertEquals(List.of(line("credentialsView", "teacher-c", "shared", 3, Mode.ENFORCE)), people.lines());
    }

    @Test
    void aRowWithoutACreationTimeCountsAsTheEarliest() {
        people.roleAt("shared", A, "STUDENT", "ACTIVE", FIRST);
        people.roleAt("shared", B, "STUDENT", "ACTIVE", null);
        assertEquals(PASSES, view(Mode.ENFORCE, "teacher-b"));
        assertEquals(REFUSED, view(Mode.ENFORCE, "teacher-a"));
        // Neither has one: both are first.
        people.forget("shared");
        people.roleAt("shared", A, "STUDENT", "ACTIVE", null);
        people.roleAt("shared", B, "STUDENT", "ACTIVE", null);
        assertEquals(PASSES, view(Mode.ENFORCE, "teacher-a"));
        assertEquals(PASSES, view(Mode.ENFORCE, "teacher-b"));
    }

    @Test
    void aRowThatNamesNoInstituteIsNotAnInstitute() {
        // One institute and a row without one: nothing to decide, and nothing more to read.
        people.roleAt("shared", A, "STUDENT", "ACTIVE", SECOND);
        people.roleAt("shared", null, "STUDENT", "ACTIVE", FIRST);
        clearInvocations(people.roleRows);
        assertEquals(PASSES, view(Mode.ENFORCE, "teacher-a"));
        verify(people.roleRows, never()).findRoleRowTimesByUserIds(any());
        assertEquals(List.of(), people.lines());

        // With a second institute there are two to count, and the row without one decides nothing.
        people.roleAt("shared", B, "STUDENT", "ACTIVE", THIRD);
        assertEquals(PASSES, view(Mode.ENFORCE, "teacher-a"));
        assertEquals(REFUSED, view(Mode.ENFORCE, "teacher-b"));
        verify(people.roleRows, times(2)).findRoleRowTimesByUserIds(any());
        assertEquals(List.of(line("credentialsView", "teacher-b", "shared", 2, Mode.ENFORCE)), people.lines());
    }

    @Test
    void anInstituteThatAttachedThePersonAgainIsAsOldAsTheRowTheyHoldNow() {
        // B removed the person and added the account again later; the person has been in A since before that.
        for (String removed : List.of("DELETE", "CANCEL", "DELETED")) {
            people.forget("shared");
            people.roleAt("shared", B, "STUDENT", removed, FIRST);
            people.roleAt("shared", A, "STUDENT", "ACTIVE", SECOND);
            people.roleAt("shared", B, "STUDENT", "ACTIVE", THIRD);
            people.forgetLines();
            assertEquals(PASSES, view(Mode.ENFORCE, "teacher-a"), removed);
            assertEquals(List.of(), people.lines(), removed);
            assertEquals(REFUSED, view(Mode.ENFORCE, "teacher-b"), removed);
            assertEquals(PASSES, view(Mode.LOG, "teacher-b"), removed);
            assertEquals(List.of(line("credentialsView", "teacher-b", "shared", 2, Mode.ENFORCE),
                    line("credentialsView", "teacher-b", "shared", 2, Mode.LOG)), people.lines(), removed);
        }
    }

    @Test
    void aRemovedRowIsFollowedBackOnlyWhenNoTimeLiesBetween() {
        LocalDateTime later = THIRD.plusMonths(1);
        // In A since FIRST under a role that is gone; B joined at SECOND; the role held in A now dates from THIRD.
        Map<LocalDateTime, Boolean> removedAt = new LinkedHashMap<>();
        removedAt.put(SECOND, false);                 // left A, came back later
        removedAt.put(THIRD.minusSeconds(1), false);
        removedAt.put(THIRD, true);                   // replaced in one save
        removedAt.put(later, true);                   // held both roles for a while
        for (String removed : List.of("DELETE", "CANCEL", "DELETED")) {
            removedAt.forEach((at, keepsItsDate) -> {
                String what = removed + " at " + at;
                people.forget("shared");
                people.roleAt("shared", A, "STUDENT", removed, FIRST, at);
                people.roleAt("shared", B, "STUDENT", "ACTIVE", SECOND);
                people.roleAt("shared", A, "PARENT", "ACTIVE", THIRD);
                assertEquals(keepsItsDate ? PASSES : REFUSED, view(Mode.ENFORCE, "teacher-a"), what);
                assertEquals(keepsItsDate ? REFUSED : PASSES, view(Mode.ENFORCE, "teacher-b"), what);
            });
        }
        // A removed row that does not say when it was changed is not followed.
        people.forget("shared");
        people.roleAt("shared", A, "STUDENT", "DELETED", FIRST, null);
        people.roleAt("shared", B, "STUDENT", "ACTIVE", SECOND);
        people.roleAt("shared", A, "PARENT", "ACTIVE", THIRD);
        assertEquals(REFUSED, view(Mode.ENFORCE, "teacher-a"));
        // One without a creation time counts as the earliest, as a live row does.
        people.forget("shared");
        people.roleAt("shared", A, "STUDENT", "DELETED", null, THIRD);
        people.roleAt("shared", B, "STUDENT", "ACTIVE", FIRST);
        people.roleAt("shared", A, "PARENT", "ACTIVE", THIRD);
        assertEquals(PASSES, view(Mode.ENFORCE, "teacher-a"));
        assertEquals(REFUSED, view(Mode.ENFORCE, "teacher-b"));
    }

    @Test
    void rolesReplacedOneAfterTheOtherAreFollowedBackToTheFirstWhateverTheOrderOfTheRows() {
        LocalDateTime fourth = THIRD.plusMonths(1);
        List<Runnable> rowsOfA = List.of(
                () -> people.roleAt("shared", A, "STUDENT", "DELETED", FIRST, THIRD),
                () -> people.roleAt("shared", A, "PARENT", "DELETED", THIRD, fourth),
                () -> people.roleAt("shared", A, "GUARDIAN", "ACTIVE", fourth));
        for (List<Integer> order : List.of(List.of(0, 1, 2), List.of(2, 1, 0), List.of(1, 0, 2), List.of(0, 2, 1))) {
            people.forget("shared");
            people.roleAt("shared", B, "STUDENT", "ACTIVE", SECOND);
            order.forEach(i -> rowsOfA.get(i).run());
            assertEquals(PASSES, view(Mode.ENFORCE, "teacher-a"), order.toString());
            assertEquals(REFUSED, view(Mode.ENFORCE, "teacher-b"), order.toString());
        }
        // The same rows with a gap between the first two: A counts from the second.
        people.forget("shared");
        people.roleAt("shared", B, "STUDENT", "ACTIVE", SECOND);
        people.roleAt("shared", A, "STUDENT", "DELETED", FIRST, THIRD.minusDays(1));
        rowsOfA.subList(1, 3).forEach(Runnable::run);
        assertEquals(REFUSED, view(Mode.ENFORCE, "teacher-a"));
        assertEquals(PASSES, view(Mode.ENFORCE, "teacher-b"));
    }

    @Test
    void aRemovedRowOfOneInstituteSaysNothingAboutAnother() {
        // C removed the person when B took them in; A came between the two.
        people.roleAt("shared", C, "STUDENT", "DELETED", FIRST, THIRD);
        people.roleAt("shared", A, "STUDENT", "ACTIVE", SECOND);
        people.roleAt("shared", B, "STUDENT", "ACTIVE", THIRD);
        assertEquals(PASSES, view(Mode.ENFORCE, "teacher-a"));
        assertEquals(REFUSED, view(Mode.ENFORCE, "teacher-b"));
        assertEquals(REFUSED, view(Mode.ENFORCE, "teacher-c"));
    }

    @Test
    void aPausedRowKeepsItsInstitutesTime() {
        // Access was switched off and given again under another role: the person never left A.
        people.roleAt("shared", A, "STUDENT", "DISABLED", FIRST);
        people.roleAt("shared", B, "STUDENT", "ACTIVE", SECOND);
        people.roleAt("shared", A, "PARENT", "ACTIVE", THIRD);
        assertEquals(PASSES, view(Mode.ENFORCE, "teacher-a"));
        assertEquals(REFUSED, view(Mode.ENFORCE, "teacher-b"));
    }

    @Test
    void anInstituteThePersonHasLeftIsNotTheirFirst() {
        // C came first and removed the person; of the two they still belong to, A is the earlier.
        people.roleAt("shared", C, "STUDENT", "CANCEL", FIRST);
        people.roleAt("shared", A, "STUDENT", "ACTIVE", SECOND);
        people.roleAt("shared", B, "STUDENT", "ACTIVE", THIRD);
        assertEquals(PASSES, view(Mode.ENFORCE, "teacher-a"));
        assertEquals(REFUSED, view(Mode.ENFORCE, "teacher-b"));
        assertEquals(List.of(line("credentialsView", "teacher-b", "shared", 2, Mode.ENFORCE)), people.lines());
        // Staff of C reach the login through the removed row alone: a later institute as well.
        people.forgetLines();
        assertEquals(REFUSED, view(Mode.ENFORCE, "teacher-c"));
        assertEquals(PASSES, view(Mode.LOG, "teacher-c"));
        assertEquals(List.of(line("credentialsView", "teacher-c", "shared", 2, Mode.ENFORCE),
                line("credentialsView", "teacher-c", "shared", 2, Mode.LOG)), people.lines());
    }

    @Test
    void aSecondInstituteCountsWhileItsRowIsLive() {
        for (String status : List.of("INVITED", "DISABLED", "INACTIVE")) {
            people.forget("shared");
            people.roleAt("shared", A, "STUDENT", "ACTIVE", FIRST);
            people.roleAt("shared", B, "STUDENT", status, SECOND);
            assertEquals(REFUSED, view(Mode.ENFORCE, "teacher-b"), status);
            assertEquals(PASSES, view(Mode.ENFORCE, "teacher-a"), status);
        }
        people.forgetLines();
        // A removed row in the first institute leaves one institute: nothing to decide.
        for (String status : List.of("DELETE", "CANCEL", "DELETED")) {
            people.forget("shared");
            people.roleAt("shared", A, "STUDENT", status, FIRST);
            people.roleAt("shared", B, "STUDENT", "ACTIVE", SECOND);
            assertEquals(PASSES, view(Mode.ENFORCE, "teacher-b"), status);
        }
        assertEquals(List.of(), people.lines());
    }

    @Test
    void whenNoCreationTimeComesBackOnlyAnAdminOfAllPasses() {
        learnerOf("shared", Map.of(A, FIRST, B, SECOND));
        when(people.roleRows.findRoleRowTimesByUserIds(any())).thenReturn(List.of());
        assertEquals(REFUSED, view(Mode.ENFORCE, "teacher-a"));
        assertEquals(REFUSED, view(Mode.ENFORCE, "teacher-b"));
        assertEquals(PASSES, view(Mode.ENFORCE, "admin-ab"));
        assertEquals(PASSES, view(Mode.LOG, "teacher-a"));
        when(people.roleRows.findRoleRowTimesByUserIds(any())).thenReturn(null);
        assertEquals(REFUSED, view(Mode.ENFORCE, "teacher-a"));
    }

    @Test
    void aStaffMemberOfTwoInstitutesIsManagedByAnAdminOfBothInEveryMode() {
        people.roleAt("shared", A, "TEACHER", "ACTIVE", FIRST);
        people.roleAt("shared", B, "TEACHER", "ACTIVE", SECOND);
        for (Mode mode : Mode.values()) {
            assertEquals(PASSES, view(mode, "admin-ab"), mode.word());
            // ADMIN of one of the two: refused by the membership rule itself.
            assertEquals(REFUSED, view(mode, "admin-bc"), mode.word());
            assertEquals(REFUSED, view(mode, "teacher-a"), mode.word());
        }
        assertEquals(List.of(), people.lines());
    }

    // ---- lists -------------------------------------------------------------------------------

    private List<String> twentyFiveSharedAndFifteenOfBAlone() {
        List<String> ids = new ArrayList<>();
        for (int i = 0; i < 25; i++) {
            learnerOf("shared-" + i, Map.of(A, FIRST, B, SECOND));
            ids.add("shared-" + i);
        }
        for (int i = 0; i < 15; i++) {
            learnerOf("own-" + i, Map.of(B, SECOND));
            ids.add("own-" + i);
        }
        return ids;
    }

    @Test
    void theListLeavesOutSharedPeopleOnlyWhenEnforcedAndWritesOneLine() {
        List<String> asked = twentyFiveSharedAndFifteenOfBAlone();
        Set<String> all = Set.copyOf(asked);
        Set<String> ownOnly = Set.copyOf(asked.subList(25, 40));

        assertEquals(ownOnly, guard(Mode.ENFORCE).loginsCallerMayList(InstitutePeople.caller("teacher-b"), asked));
        assertEquals(all, guard(Mode.LOG).loginsCallerMayList(InstitutePeople.caller("teacher-b"), asked));
        assertEquals(List.of(
                "LOGIN_MEMBERSHIP_WOULD_REFUSE route=credentialsList viewer=teacher-b target=- withheld=25 of=40"
                        + " reason=later_institute mode=enforce",
                "LOGIN_MEMBERSHIP_WOULD_REFUSE route=credentialsList viewer=teacher-b target=- withheld=25 of=40"
                        + " reason=later_institute mode=log"), people.lines());

        people.forgetLines();
        assertEquals(all, guard(Mode.OFF).loginsCallerMayList(InstitutePeople.caller("teacher-b"), asked));
        // Staff of the first institute, and an admin of both, get the whole list in every mode.
        for (Mode mode : Mode.values()) {
            assertEquals(Set.copyOf(asked.subList(0, 25)),
                    guard(mode).loginsCallerMayList(InstitutePeople.caller("teacher-a"), asked));
            assertEquals(all, guard(mode).loginsCallerMayList(InstitutePeople.caller("admin-ab"), asked));
        }
        assertEquals(List.of(), people.lines());
    }

    @Test
    @SuppressWarnings("unchecked")
    void theListAsksForCreationTimesOnceWhateverTheNumberOfPeople() {
        List<String> asked = twentyFiveSharedAndFifteenOfBAlone();
        Set<String> shared = Set.copyOf(asked.subList(0, 25));

        // Without the rule: the viewer's rows and the listed people's rows.
        clearInvocations(people.roleRows);
        guard(Mode.OFF).loginsCallerMayList(InstitutePeople.caller("teacher-b"), asked);
        verify(people.roleRows, times(1)).findInstituteRolesByUserId("teacher-b");
        verify(people.roleRows, times(1)).findInstituteRolesByUserIds(any());
        verifyNoMoreInteractions(people.roleRows);

        // In log: the same two, and one read of creation times for the shared people alone.
        for (Mode mode : List.of(Mode.LOG, Mode.ENFORCE)) {
            clearInvocations(people.roleRows);
            guard(mode).loginsCallerMayList(InstitutePeople.caller("teacher-b"), asked);
            verify(people.roleRows, times(1)).findInstituteRolesByUserId("teacher-b");
            verify(people.roleRows, times(1)).findInstituteRolesByUserIds(any());
            verify(people.roleRows, times(1)).findRoleRowTimesByUserIds(
                    argThat(ids -> shared.equals(Set.copyOf((Collection<String>) ids))));
            verifyNoMoreInteractions(people.roleRows);
        }

        // People of one institute only: two reads, as with the switch off.
        clearInvocations(people.roleRows);
        guard(Mode.LOG).loginsCallerMayList(InstitutePeople.caller("teacher-b"), asked.subList(25, 40));
        verify(people.roleRows, times(1)).findInstituteRolesByUserId("teacher-b");
        verify(people.roleRows, times(1)).findInstituteRolesByUserIds(any());
        verifyNoMoreInteractions(people.roleRows);

        // An admin of every institute the people belong to: nothing to look up either.
        clearInvocations(people.roleRows);
        guard(Mode.LOG).loginsCallerMayList(InstitutePeople.caller("admin-ab"), asked);
        verify(people.roleRows, never()).findRoleRowTimesByUserIds(any());
    }

    @Test
    void oneLoginCostsOneMoreReadOnlyForASharedPerson() {
        learnerOf("shared", Map.of(A, FIRST, B, SECOND));
        learnerOf("own", Map.of(B, SECOND));
        for (Mode mode : List.of(Mode.LOG, Mode.ENFORCE)) {
            clearInvocations(people.roleRows);
            guard(mode).requireCanViewCredentials(InstitutePeople.caller("teacher-b"), "own");
            guard(mode).requireCanViewCredentials(InstitutePeople.caller("teacher-a"), "shared");
            verify(people.roleRows, times(1)).findRoleRowTimesByUserIds(any());
        }
        clearInvocations(people.roleRows);
        guard(Mode.OFF).requireCanViewCredentials(InstitutePeople.caller("teacher-a"), "shared");
        verify(people.roleRows, never()).findRoleRowTimesByUserIds(any());
    }

    @Test
    void endingSeveralLoginsIsAllOrNothingWithOneLine() {
        learnerOf("shared", Map.of(A, FIRST, B, SECOND));
        learnerOf("shared-2", Map.of(A, FIRST, B, SECOND));
        learnerOf("own", Map.of(B, SECOND));
        List<String> asked = List.of("own", "shared", "teacher-b", "shared-2");

        refused("You cannot change this user's login details",
                () -> guard(Mode.ENFORCE).requireCanEndLogins(InstitutePeople.caller("teacher-b"), asked), "enforce");
        assertDoesNotThrow(() -> guard(Mode.LOG).requireCanEndLogins(InstitutePeople.caller("teacher-b"), asked));
        assertEquals(List.of(
                "LOGIN_MEMBERSHIP_WOULD_REFUSE route=endLogins viewer=teacher-b target=- withheld=2 of=3"
                        + " reason=later_institute mode=enforce",
                "LOGIN_MEMBERSHIP_WOULD_REFUSE route=endLogins viewer=teacher-b target=- withheld=2 of=3"
                        + " reason=later_institute mode=log"), people.lines());
        people.forgetLines();
        assertDoesNotThrow(() -> guard(Mode.OFF).requireCanEndLogins(InstitutePeople.caller("teacher-b"), asked));
        assertDoesNotThrow(() -> guard(Mode.ENFORCE).requireCanEndLogins(InstitutePeople.caller("teacher-a"),
                List.of("shared", "shared-2")));
        assertEquals(List.of(), people.lines());
    }

    // ---- failures, and the two rules together ---------------------------------------------------

    @Test
    void aReadThatFailsChangesNothingInLogAndIsTheAnswerWhenEnforced() {
        learnerOf("shared", Map.of(A, FIRST, B, SECOND));
        when(people.roleRows.findRoleRowTimesByUserIds(any())).thenThrow(new IllegalStateException("times unavailable"));

        assertEquals(PASSES, view(Mode.LOG, "teacher-b"));
        assertEquals(Set.of("shared"), guard(Mode.LOG).loginsCallerMayList(InstitutePeople.caller("teacher-b"),
                List.of("shared")));
        assertEquals(List.of(
                "LOGIN_MEMBERSHIP_CHECK_FAILED route=credentialsView viewer=teacher-b error=IllegalStateException mode=log",
                "LOGIN_MEMBERSHIP_CHECK_FAILED route=credentialsList viewer=teacher-b error=IllegalStateException mode=log"),
                people.lines());

        people.forgetLines();
        assertEquals(PASSES, view(Mode.OFF, "teacher-b"));
        assertEquals(List.of(), people.lines());

        assertThrows(IllegalStateException.class,
                () -> guard(Mode.ENFORCE).requireCanViewCredentials(InstitutePeople.caller("teacher-b"), "shared"));
        assertThrows(IllegalStateException.class, () -> guard(Mode.ENFORCE)
                .loginsCallerMayList(InstitutePeople.caller("teacher-b"), List.of("shared")));
    }

    @Test
    void thePersonTheLiveRowRuleAlreadyRefusesIsNotLookedAtAgain() {
        // Removed in A, live in B and C: staff of A reach the login through the removed row alone.
        people.roleAt("shared", A, "STUDENT", "DELETE", FIRST);
        people.roleAt("shared", B, "STUDENT", "ACTIVE", SECOND);
        people.roleAt("shared", C, "STUDENT", "ACTIVE", THIRD);
        String notLive = "LOGIN_MEMBERSHIP_WOULD_REFUSE route=credentialsView viewer=teacher-a target=shared"
                + " reason=row_not_live mode=";

        // Both written down: each line says what its own switch would do.
        assertDoesNotThrow(() -> people.accessGuard(Mode.OFF, Mode.LOG, Mode.LOG)
                .requireCanViewCredentials(InstitutePeople.caller("teacher-a"), "shared"));
        assertEquals(List.of(notLive + "log", line("credentialsView", "teacher-a", "shared", 2, Mode.LOG)),
                people.lines());

        // Live rows enforced: that rule refuses, and the other has nothing left to say.
        people.forgetLines();
        refused(REFUSED, () -> people.accessGuard(Mode.OFF, Mode.ENFORCE, Mode.ENFORCE)
                .requireCanViewCredentials(InstitutePeople.caller("teacher-a"), "shared"), "both enforced");
        assertEquals(List.of(notLive + "enforce"), people.lines());

        // Shared accounts alone enforced: it refuses, and the live-row line is still written.
        people.forgetLines();
        refused(REFUSED, () -> people.accessGuard(Mode.OFF, Mode.LOG, Mode.ENFORCE)
                .requireCanViewCredentials(InstitutePeople.caller("teacher-a"), "shared"), "shared enforced");
        assertEquals(List.of(notLive + "log", line("credentialsView", "teacher-a", "shared", 2, Mode.ENFORCE)),
                people.lines());
    }

    @Test
    void onesOwnLoginAndAPlatformSuperAdminAreNotAsked() {
        learnerOf("shared", Map.of(A, FIRST, B, SECOND));
        InstitutePeople.withPlatformAccounts(Set.of("platform"), () -> {
            UserAccountAccessGuard enforced = guard(Mode.ENFORCE);
            assertDoesNotThrow(() -> enforced.requireCanViewCredentials(InstitutePeople.caller("shared"), "shared"));
            assertDoesNotThrow(() -> enforced.requireCanChangeCredentials(InstitutePeople.caller("shared"), "shared"));
            assertDoesNotThrow(() -> enforced.requireCanEndLogins(InstitutePeople.caller("shared"), List.of("shared")));
            assertDoesNotThrow(() -> enforced.requireCanViewCredentials(InstitutePeople.caller("platform"), "shared"));
            assertDoesNotThrow(() -> enforced.requireCanEditAccount(InstitutePeople.caller("platform"), "shared"));
            assertEquals(Set.of("shared"), enforced.loginsCallerMayList(InstitutePeople.caller("platform"),
                    List.of("shared")));
        });
        assertEquals(List.of(), people.lines());
        verify(people.roleRows, never()).findRoleRowTimesByUserIds(any());
    }
}
