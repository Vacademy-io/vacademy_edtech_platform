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
        assertEquals(A, guard.codeSender(account("both"), B));
        assertEquals(A, guard.codeSender(account("both"), A));
        assertEquals(B, guard.codeSender(account("only-b"), B));
        assertEquals(C, guard.codeSender(account("both"), C), "not one of theirs: answered as before");
        assertEquals(B, guard.codeSender(account("nobody-yet"), B));
        assertEquals(B, guard(Mode.LOG).codeSender(account("both"), B));
    }

    @Test
    void whereTheFirstInstituteGivesNoAccessOnlyThePlatformCarriesACode() {
        people.role("held", A, "STUDENT", "DISABLED");
        people.role("held", B, "STUDENT");
        people.role("held", C, "STUDENT");
        assertEquals(List.of(), guard(Mode.ENFORCE).codeCarriers(account("held")));
        assertEquals(B, guard(Mode.ENFORCE).codeSender(account("held"), B));
    }
}
