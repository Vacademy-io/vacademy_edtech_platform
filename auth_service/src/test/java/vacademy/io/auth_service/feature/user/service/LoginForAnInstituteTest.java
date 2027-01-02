package vacademy.io.auth_service.feature.user.service;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import vacademy.io.auth_service.feature.user.service.MembershipRuleModes.LoginUse;
import vacademy.io.auth_service.feature.user.service.MembershipRuleModes.Mode;
import vacademy.io.common.auth.entity.Role;
import vacademy.io.common.auth.entity.User;
import vacademy.io.common.auth.entity.UserRole;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static vacademy.io.auth_service.feature.user.service.InstitutePeople.A;
import static vacademy.io.auth_service.feature.user.service.InstitutePeople.B;
import static vacademy.io.auth_service.feature.user.service.InstitutePeople.C;

/**
 * security.login-membership.shared-accounts.mode for a login that one of our services works with in
 * the name of an institute: it goes to the institute the person joined first, whatever the use.
 */
class LoginForAnInstituteTest {

    private InstitutePeople people;

    @BeforeEach
    void setUp() {
        people = new InstitutePeople();
        people.role("both", A, "STUDENT");
        people.role("both", B, "STUDENT");
        people.role("only-a", A, "STUDENT");
        people.role("only-b", B, "STUDENT");
        people.role("admin-a", A, "ADMIN");
        people.role("admin-b", B, "ADMIN");
        people.role("admin-ab", A, "ADMIN");
        people.role("admin-ab", B, "ADMIN");
        people.role("teacher-ab", A, "TEACHER");
        people.role("teacher-ab", B, "TEACHER");
        people.role("guardian-a", A, "PARENT");
        people.role("guardian-b", B, "PARENT");
        people.forgetLines();
    }

    @AfterEach
    void tearDown() {
        people.close();
    }

    private UserAccountAccessGuard guard(Mode sharedAccounts) {
        return people.accessGuard(Mode.LOG, Mode.LOG, sharedAccounts);
    }

    private boolean kept(String instituteId, String viewer, String person) {
        return guard(Mode.ENFORCE).isLoginKeptFrom(LoginUse.STORED_LOGIN, instituteId, viewer, person);
    }

    @Test
    void itGoesToTheInstituteThePersonJoinedFirst() {
        assertFalse(kept(A, null, "both"));
        assertTrue(kept(B, null, "both"));
        assertTrue(kept(C, null, "both"), "an institute they do not belong to");
    }

    @Test
    void someoneOfOneInstituteIsTheirsAlone() {
        assertFalse(kept(B, null, "only-b"));
        assertTrue(kept(A, null, "only-b"));
        assertFalse(kept(null, null, "only-b"), "no institute named, and only one to belong to");
        assertFalse(kept(B, null, "nobody-yet"), "an account without a role, as right after it is made");
    }

    @Test
    void whoeverManagesTheLoginGetsItInTheOtherInstituteToo() {
        assertTrue(kept(B, "admin-b", "both"));
        assertFalse(kept(B, "admin-a", "both"), "staff of the one joined first");
        assertFalse(kept(B, "admin-ab", "both"));
        assertFalse(kept(B, "teacher-ab", "both"));
        assertTrue(kept(B, "guardian-a", "both"), "a learner or guardian there is not staff");
        assertTrue(kept(B, "guardian-b", "both"));
        assertFalse(kept(A, "guardian-a", "both"));
        assertFalse(kept(B, "both", "both"), "their own");
    }

    @Test
    void anAdminOfEveryInstituteGetsItThoughTheyJoinedNoneFirst() {
        people.role("three", A, "STUDENT");
        people.role("three", B, "STUDENT");
        people.role("three", C, "STUDENT");
        assertFalse(kept(C, "admin-ab", "three"), "staff of the one joined first");
        people.role("admin-bc", B, "ADMIN");
        people.role("admin-bc", C, "ADMIN");
        assertTrue(kept(C, "admin-bc", "three"));
        people.role("admin-bc", A, "ADMIN");
        assertFalse(kept(C, "admin-bc", "three"));
    }

    @Test
    void withoutAnInstituteTheViewerDecidesForSomeoneOfSeveral() {
        assertTrue(kept(null, null, "both"));
        assertTrue(kept(" ", "admin-b", "both"));
        assertFalse(kept(null, "admin-a", "both"));
    }

    @Test
    void rolesThatWereTakenAwayDoNotCount() {
        people.role("moved", A, "STUDENT", "DELETED");
        people.role("moved", B, "STUDENT");
        assertFalse(kept(B, null, "moved"));
        assertTrue(kept(A, null, "moved"));

        people.role("taken-back", A, "STUDENT");
        people.role("taken-back", B, "STUDENT", "DELETED");
        assertTrue(kept(B, null, "taken-back"), "an institute that took its own role away again");
        // INACTIVE is a membership that is paused, not one that is over.
        people.role("paused", A, "STUDENT", "INACTIVE");
        people.role("paused", B, "STUDENT");
        assertTrue(kept(B, null, "paused"));
    }

    @Test
    void whoeverWorksInAnotherInstituteIsKeptBackFromTheOneTheyJoinedFirstToo() {
        people.role("works-b", A, "STUDENT");
        people.role("works-b", B, "ADMIN");
        assertTrue(kept(A, null, "works-b"));
        assertTrue(kept(B, null, "works-b"));
        assertTrue(kept(A, "admin-a", "works-b"));
        assertTrue(kept(null, "admin-a", "works-b"));
        assertTrue(kept(A, "teacher-ab", "works-b"), "staff there, but not an ADMIN");
        assertFalse(kept(A, "admin-ab", "works-b"));
        assertFalse(kept(A, "works-b", "works-b"), "their own");
        for (String status : List.of("INVITED", "DISABLED", "INACTIVE")) {
            people.role("held-" + status, A, "STUDENT");
            people.role("held-" + status, B, "TEACHER", status);
            assertTrue(kept(A, null, "held-" + status), status);
        }
    }

    @Test
    void whereTheyWorkIsWhatCounts() {
        people.role("works-a", A, "TEACHER");
        people.role("works-a", B, "STUDENT");
        assertFalse(kept(A, null, "works-a"), "the institute they joined first and work in");
        people.role("left-b", A, "STUDENT");
        people.role("left-b", B, "TEACHER", "DELETED");
        people.role("left-b", B, "STUDENT");
        assertFalse(kept(A, null, "left-b"), "no longer staff there");
        people.role("cancelled-b", A, "STUDENT");
        people.role("cancelled-b", B, "STUDENT");
        people.role("cancelled-b", B, "TEACHER", "CANCEL");
        assertFalse(kept(A, null, "cancelled-b"), "an invitation that was withdrawn");
        people.role("teacher-only-a", A, "TEACHER");
        assertFalse(kept(A, null, "teacher-only-a"), "one institute only");
    }

    @Test
    void theLineSaysWhichOfTheTwoItWas() {
        people.role("works-b", A, "STUDENT");
        people.role("works-b", B, "TEACHER");
        people.role("b-first", B, "STUDENT");
        people.role("b-first", A, "STUDENT");
        UserAccountAccessGuard guard = guard(Mode.ENFORCE);
        assertTrue(guard.isLoginKeptFrom(LoginUse.STORED_LOGIN, A, null, "works-b"));
        assertEquals(Set.of("works-b"), guard.loginsKeptFrom(LoginUse.LOGIN_CODE, A, null, List.of("works-b", "both")));
        assertEquals(Set.of("works-b", "b-first"),
                guard.loginsKeptFrom(LoginUse.LOGIN_CODE, A, null, List.of("works-b", "both", "b-first")));
        assertEquals(List.of("LOGIN_MEMBERSHIP_WOULD_REFUSE route=storedLogin institute=inst-a viewer=- target=works-b "
                        + "reason=staff_elsewhere institutes=2 mode=enforce",
                "LOGIN_MEMBERSHIP_WOULD_REFUSE route=loginCode institute=inst-a viewer=- target=- withheld=1 of=2 "
                        + "reason=staff_elsewhere mode=enforce",
                "LOGIN_MEMBERSHIP_WOULD_REFUSE route=loginCode institute=inst-a viewer=- target=- withheld=2 of=3 "
                        + "reason=later_institute,staff_elsewhere mode=enforce"), people.lines());
    }

    @Test
    void aPlatformAdminIsNotAskedAbout() {
        InstitutePeople.withPlatformAccounts(Set.of("platform"), () -> assertFalse(kept(B, "platform", "both")));
        assertEquals(List.of(), people.lines());
    }

    @Test
    void aListLeavesOutThoseItDoesNotGetInOneLine() {
        assertEquals(Set.of("both", "only-a"), guard(Mode.ENFORCE).loginsKeptFrom(LoginUse.LOGIN_CODE, B, null,
                Arrays.asList("both", "only-b", null, " ", "only-a", "both", "nobody-yet")));
        assertEquals(List.of("LOGIN_MEMBERSHIP_WOULD_REFUSE route=loginCode institute=inst-b viewer=- target=- "
                + "withheld=2 of=4 reason=later_institute mode=enforce"), people.lines());
    }

    @Test
    void logWritesTheLineAndKeepsNothingBack() {
        UserAccountAccessGuard guard = guard(Mode.LOG);
        assertFalse(guard.isLoginKeptFrom(LoginUse.LEARNER_SESSION, B, "admin-b", "both"));
        assertFalse(guard.isLoginKeptFrom(LoginUse.LEARNER_SESSION, A, "admin-a", "both"));
        assertEquals(Set.of(), guard.loginsKeptFrom(LoginUse.GUARDIAN_ACCOUNT, B, null, List.of("both", "only-b")));
        assertEquals(List.of("LOGIN_MEMBERSHIP_WOULD_REFUSE route=learnerSession institute=inst-b viewer=admin-b "
                        + "target=both reason=later_institute institutes=2 mode=log",
                "LOGIN_MEMBERSHIP_WOULD_REFUSE route=guardianAccount institute=inst-b viewer=- target=- "
                        + "withheld=1 of=2 reason=later_institute mode=log"), people.lines());
    }

    @Test
    void offLooksAtNothing() {
        clearInvocations(people.roleRows);
        assertFalse(guard(Mode.OFF).isLoginKeptFrom(LoginUse.LOGIN_CODE, B, null, "both"));
        verify(people.roleRows, never()).findInstituteRolesByUserIds(any());
        assertEquals(List.of(), people.lines());
    }

    @Test
    void aCheckThatFailsIsTheAnswerOnlyInEnforce() {
        when(people.roleRows.findInstituteRolesByUserIds(any())).thenThrow(new IllegalStateException("no database"));
        assertFalse(guard(Mode.LOG).isLoginKeptFrom(LoginUse.LOGIN_CODE, B, "admin-b", "both"));
        assertEquals(List.of("LOGIN_MEMBERSHIP_CHECK_FAILED route=loginCode viewer=admin-b error=IllegalStateException "
                + "mode=log"), people.lines());
        assertThrows(IllegalStateException.class,
                () -> guard(Mode.ENFORCE).isLoginKeptFrom(LoginUse.LOGIN_CODE, B, "admin-b", "both"));
    }

    @Test
    void aLongListTakesNoMoreQueriesThanOnePerson() {
        List<String> many = new ArrayList<>();
        for (int i = 0; i < 40; i++) {
            people.role("many-" + i, A, "STUDENT");
            people.role("many-" + i, B, "STUDENT");
            many.add("many-" + i);
        }
        clearInvocations(people.roleRows);
        assertEquals(40, guard(Mode.ENFORCE).loginsKeptFrom(LoginUse.LOGIN_CODE, B, null, many).size());
        verify(people.roleRows, times(1)).findInstituteRolesByUserIds(any());
        verify(people.roleRows, times(1)).findRoleRowTimesByUserIds(any());
        verify(people.roleRows, never()).findInstituteRolesByUserId(any());
        assertEquals(Set.of(), guard(Mode.ENFORCE).loginsKeptFrom(LoginUse.LOGIN_CODE, B, null, null));
    }

    // ── WhatsApp codes: whose account carries them ──

    /** The account as it is loaded with its roles, from the rows of {@link #people}. */
    private User account(String id) {
        User user = new User();
        user.setId(id);
        user.setRoles(new HashSet<>());
        for (String row : people.rowsHeldBy(id)) {
            String[] parts = row.split(" ");
            Role role = new Role();
            role.setName(parts[2]);
            UserRole held = new UserRole();
            held.setId(parts[0]);
            held.setInstituteId(parts[1]);
            held.setRole(role);
            held.setStatus(parts[3]);
            user.getRoles().add(held);
        }
        return user;
    }

    @Test
    void onlyTheInstituteJoinedFirstCarriesACode() {
        UserAccountAccessGuard guard = guard(Mode.ENFORCE);
        assertEquals(List.of(A), guard.codeCarriers(account("both")));
        assertEquals(List.of(B), guard.codeCarriers(account("only-b")));
        assertNull(guard.codeCarriers(account("nobody-yet")), "no institute at all: any, as before");
        assertNull(guard.codeCarriers(null));
        for (Mode notYet : List.of(Mode.OFF, Mode.LOG)) {
            assertEquals(Set.of(A, B), Set.copyOf(guard(notYet).codeCarriers(account("both"))));
        }
    }

    @Test
    void aCodeGoesOutFromAnInstituteWhoseCodesCount() {
        UserAccountAccessGuard guard = guard(Mode.ENFORCE);
        assertEquals(Optional.of(A), guard.codeSender(account("both"), B));
        assertEquals(Optional.of(A), guard.codeSender(account("both"), A));
        assertEquals(Optional.of(B), guard.codeSender(account("only-b"), B));
        assertEquals(Optional.of(C), guard.codeSender(account("both"), C), "not one of theirs: answered as before");
        assertEquals(Optional.of(B), guard.codeSender(account("nobody-yet"), B));
        assertEquals(Optional.of(B), guard(Mode.LOG).codeSender(account("both"), B));
    }

    @Test
    void whereTheFirstInstituteGivesNoAccessOnlyThePlatformCarriesACode() {
        people.role("held", A, "STUDENT", "DISABLED");
        people.role("held", B, "STUDENT");
        people.role("held", C, "STUDENT");
        assertEquals(List.of(), guard(Mode.ENFORCE).codeCarriers(account("held")));
        assertEquals(Optional.empty(), guard(Mode.ENFORCE).codeSender(account("held"), B), "none is sent in vain");
    }

    @Test
    void noInstituteCarriesACodeForSomeoneWhoWorksInAnother() {
        people.role("works-b", A, "STUDENT");
        people.role("works-b", B, "ADMIN");
        people.role("works-in-both", A, "TEACHER");
        people.role("works-in-both", B, "TEACHER");
        for (String id : List.of("works-b", "works-in-both")) {
            assertEquals(List.of(), guard(Mode.ENFORCE).codeCarriers(account(id)), id);
            assertEquals(Optional.empty(), guard(Mode.ENFORCE).codeSender(account(id), A), id);
            assertEquals(Set.of(A, B), Set.copyOf(guard(Mode.LOG).codeCarriers(account(id))), id);
        }
        people.role("works-a", A, "TEACHER");
        people.role("works-a", B, "STUDENT");
        assertEquals(List.of(A), guard(Mode.ENFORCE).codeCarriers(account("works-a")));
        people.role("teacher-only-a", A, "TEACHER");
        assertEquals(List.of(A), guard(Mode.ENFORCE).codeCarriers(account("teacher-only-a")));
    }
}
