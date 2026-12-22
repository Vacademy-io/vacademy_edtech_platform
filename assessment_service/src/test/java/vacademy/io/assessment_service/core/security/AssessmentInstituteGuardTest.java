package vacademy.io.assessment_service.core.security;

import org.junit.jupiter.api.Test;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import vacademy.io.common.auth.entity.User;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.exceptions.ForbiddenException;

import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class AssessmentInstituteGuardTest {

    private static final String A = "aaaaaaaa-0000-4000-8000-00000000000a";
    private static final String B = "bbbbbbbb-0000-4000-8000-00000000000b";

    private final InstituteRoleLookup roles = mock(InstituteRoleLookup.class);
    private final RecordInstituteChecks records = mock(RecordInstituteChecks.class);
    private final AssessmentInstituteGuard guard = guard("enforce");

    private AssessmentInstituteGuard guard(String mode) {
        return new AssessmentInstituteGuard(mode, roles, records);
    }

    private static CustomUserDetails user(String... authorities) {
        User user = new User();
        user.setId("u-1");
        user.setUsername("u-1");
        user.setRootUser(true);
        return new CustomUserDetails(user, A, List.of()) {
            @Override
            public Collection<? extends GrantedAuthority> getAuthorities() {
                return Arrays.stream(authorities).map(SimpleGrantedAuthority::new).toList();
            }
        };
    }

    private static AssessmentInstituteGuard.Claim claim(boolean participants, String... institutes) {
        List<String> none = List.of();
        return new AssessmentInstituteGuard.Claim(participants, List.of(institutes), List.of("as-1"), none, none, none,
                none, none, none, none, none, none);
    }

    private void assertAllowed(CustomUserDetails user) {
        assertDoesNotThrow(() -> guard.check("r", user, A, () -> claim(false, A)));
    }

    private void assertRefused(CustomUserDetails user) {
        assertThrows(ForbiddenException.class, () -> guard.check("r", user, A, () -> claim(false, A)));
    }

    @Test
    void staffAndCustomRolesPass() {
        for (String role : List.of("ADMIN", "TEACHER", "EVALUATOR", "MENTOR", "COUNSELLOR", "Exam cell")) {
            assertAllowed(user(role));
        }
    }

    @Test
    void learnersShopStaffAndOutsidersDoNotWhateverTheRootFlag() {
        assertRefused(user());
        assertRefused(user("STUDENT"));
        assertRefused(user("PARENT", "STUDENT"));
        assertRefused(user("COMMERCE_POS_CASHIER"));
        assertRefused(user("COMMERCE_POS_CASHIER", "STUDENT"));
        assertRefused(null);
    }

    @Test
    void aLearnerWithAnAssignedStaffRolePasses() {
        assertAllowed(user("STUDENT", "ADMIN"));
        assertAllowed(user("STUDENT", "COUNSELLOR"));
        when(roles.activeRoles(A, "u-1")).thenReturn(Set.of("STUDENT", "Exam cell"));
        assertAllowed(user("STUDENT", "EXAM CELL"));
        // A permission name next to STUDENT is not a role.
        when(roles.activeRoles(A, "u-1")).thenReturn(Set.of("STUDENT"));
        assertRefused(user("STUDENT", "READ"));
    }

    @Test
    void aLearnerWithTeacherPassesOnlyWhereLearnersMayNotCreateCourses() {
        when(roles.activeRoles(A, "u-1")).thenReturn(Set.of("STUDENT", "TEACHER"));
        when(roles.learnersMayCreateCourses(A)).thenReturn(false);
        assertAllowed(user("STUDENT", "TEACHER"));
        when(roles.learnersMayCreateCourses(A)).thenReturn(true);
        assertRefused(user("STUDENT", "TEACHER"));
        when(roles.learnersMayCreateCourses(A)).thenThrow(new IllegalStateException("down"));
        assertRefused(user("STUDENT", "TEACHER"));
    }

    @Test
    void everyNamedInstituteMustBeTheCallersOwn() {
        assertThrows(ForbiddenException.class, () -> guard.check("r", user("ADMIN"), A, () -> claim(false, B)));
        assertThrows(ForbiddenException.class, () -> guard.check("r", user("ADMIN"), A, () -> claim(false, A, B)));
        assertThrows(ForbiddenException.class, () -> guard.check("r", user("ADMIN"), null, () -> claim(false, A)));
        assertDoesNotThrow(() -> guard.check("r", user("ADMIN"), A, () -> claim(false)));
    }

    @Test
    void aRecordOfAnotherInstituteIsRefused() {
        when(records.refusal(any(), any(), any())).thenReturn("assessment_not_in_institute");
        assertRefused(user("ADMIN"));
    }

    @Test
    void aSharedRouteAsksForParticipationNotForAStaffRole() {
        assertDoesNotThrow(() -> guard.check("r", user("STUDENT"), A, () -> claim(true)));
        assertDoesNotThrow(() -> guard.check("r", user(), A, () -> claim(true)));
        when(records.participantRefusal("u-1", null, List.of("as-1"))).thenReturn("not_a_participant");
        assertThrows(ForbiddenException.class, () -> guard.check("r", user(), A, () -> claim(true)));
    }

    @Test
    void logModeNeverRefusesAndNeverFails() {
        for (String mode : new String[] {"log", "LOG ", "", null, "enforced"}) {
            AssessmentInstituteGuard logging = guard(mode);
            assertTrue(logging.isOn());
            assertDoesNotThrow(() -> logging.check("r", user("STUDENT"), B, () -> claim(false, A)));
            assertTrue(logging.staffViewAllowed("r", user("STUDENT"), A, List.of(), List.of()));
            assertDoesNotThrow(() -> logging.check("r", user("ADMIN"), A, () -> {
                throw new IllegalStateException("bad expression");
            }));
        }
        when(records.refusal(anyString(), anyString(), any())).thenThrow(new IllegalStateException("db"));
        assertDoesNotThrow(() -> guard("log").check("r", user("ADMIN"), A, () -> claim(false, A)));
        assertRefused(user("ADMIN"));
    }

    @Test
    void offChecksNothing() {
        AssessmentInstituteGuard off = guard(" Off ");
        assertFalse(off.isOn());
        assertTrue(off.staffViewAllowed("r", null, null, List.of(), List.of()));
        verifyNoInteractions(roles, records);
    }

    @Test
    void staffOfAnotherInstituteLoseTheStaffViewWhenEnforced() {
        when(records.refusal(any(), any(), any())).thenReturn("assessment_not_in_institute");
        assertFalse(guard.staffViewAllowed("r", user("TEACHER"), A, List.of("as-1"), List.of()));
    }

    @Test
    void whoIsStaffCanBeAskedInEveryModeAndRefusesNothing() {
        when(roles.activeRoles(A, "u-1")).thenReturn(Set.of("STUDENT"));
        for (String mode : new String[] {"enforce", "log", "off"}) {
            AssessmentInstituteGuard asked = guard(mode);
            assertTrue(asked.isStaffOf(user("TEACHER"), A));
            assertTrue(asked.isStaffOf(user("STUDENT", "ADMIN"), A));
            assertFalse(asked.isStaffOf(user("STUDENT"), A));
            assertFalse(asked.isStaffOf(user("STUDENT", "READ"), A));
            assertFalse(asked.isStaffOf(user("COMMERCE_POS_CASHIER"), A));
            assertFalse(asked.isStaffOf(user(), A));
            assertFalse(asked.isStaffOf(user("ADMIN"), null));
            assertFalse(asked.isStaffOf(user("ADMIN"), " "));
            assertFalse(asked.isStaffOf(null, A));
        }
        verifyNoInteractions(records);
    }

    private static final List<String> NO_INSTITUTE_ID = Arrays.asList(null, "", " ", "null", "admin", "undefined", A + "x");

    private void staffAt(Map<String, Set<String>> roleRows) {
        when(roles.activeRolesByInstitute("u-1")).thenReturn(roleRows);
    }

    private void assertHeader(boolean allowed, String header, String named) {
        if (allowed) {
            assertDoesNotThrow(() -> guard.check("r", user(), header, () -> claim(false, named)), "header " + header);
        } else {
            assertThrows(ForbiddenException.class,
                    () -> guard.check("r", user(), header, () -> claim(false, named)), "header " + header);
        }
    }

    @Test
    void withoutAnInstituteIdTheOnlyInstituteTheyWorkInCounts() {
        staffAt(Map.of(A, Set.of("ADMIN", "STUDENT", "TEACHER"), B, Set.of("STUDENT")));
        for (String header : NO_INSTITUTE_ID) {
            assertHeader(true, header, A);
            assertHeader(false, header, B);
            assertDoesNotThrow(() -> guard.check("r", user(), header, () -> claim(true)));
        }
        verify(records, org.mockito.Mockito.times(NO_INSTITUTE_ID.size())).refusal(org.mockito.ArgumentMatchers.eq(A), any(), any());
        when(records.refusal(any(), any(), any())).thenReturn("assessment_not_in_institute");
        assertHeader(false, "admin", A);
    }

    @Test
    void severalInstitutesOrNoneAreRefusedAsBefore() {
        for (Map<String, Set<String>> rows : List.<Map<String, Set<String>>>of(Map.of(),
                Map.of(A, Set.of("ADMIN"), B, Set.of("Exam cell")),
                Map.of(A, Set.of("STUDENT", "PARENT")), Map.of(A, Set.of("COMMERCE_ACCOUNTANT")))) {
            staffAt(rows);
            NO_INSTITUTE_ID.forEach(header -> assertHeader(false, header, A));
        }
        verify(records, never()).refusal(any(), any(), any());
        when(roles.activeRolesByInstitute("u-1")).thenThrow(new IllegalStateException("down"));
        assertHeader(false, "admin", A);
    }

    @Test
    void aLearnersTeacherRoleCountsByTheSameRuleWithoutAnInstituteId() {
        staffAt(Map.of(A, Set.of("STUDENT", "TEACHER")));
        when(roles.learnersMayCreateCourses(A)).thenReturn(true);
        assertHeader(false, "admin", A);
        when(roles.learnersMayCreateCourses(A)).thenReturn(false);
        assertHeader(true, "admin", A);
        // unknown at one institute: it cannot be said that the other is the only one
        staffAt(Map.of(A, Set.of("ADMIN"), B, Set.of("STUDENT", "TEACHER")));
        when(roles.learnersMayCreateCourses(B)).thenThrow(new IllegalStateException("down"));
        assertHeader(false, "admin", A);
    }

    @Test
    void theIdOfAnInstituteTheyDoNotWorkInIsNeverReplaced() {
        staffAt(Map.of(A, Set.of("ADMIN")));
        assertHeader(false, B, A);
        assertHeader(false, B, B);
        verify(roles, never()).activeRolesByInstitute(any());
    }
}
