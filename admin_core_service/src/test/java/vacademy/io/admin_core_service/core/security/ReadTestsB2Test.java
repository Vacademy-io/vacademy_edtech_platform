package vacademy.io.admin_core_service.core.security;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import vacademy.io.common.auth.model.CustomUserDetails;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * The answers of {@link ReadTestsB2}, with the real validator; only where a class belongs is a
 * stand-in. Everybody here carries the root flag.
 */
class ReadTestsB2Test {

    private static final String HERE = "inst-a";
    private static final String THERE = "inst-b";
    private static final String PLATFORM = "platform-1";

    private final ValidatorWithRoleLookup validator = new ValidatorWithRoleLookup() {
        @Override
        public boolean isPlatformSuperAdmin(CustomUserDetails user) {
            return user != null && PLATFORM.equals(user.getUserId());
        }
    };
    private final RecordInstituteResolver records = mock(RecordInstituteResolver.class);
    private final ReadTestsB2 tests = new ReadTestsB2(validator, records);

    @AfterEach
    void tearDown() {
        RequestContextHolder.resetRequestAttributes();
    }

    /** The principal of this person, with their request as the current one. */
    private CustomUserDetails asked(SignedInCaller caller) {
        validator.knows(caller);
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(caller.request()));
        return caller.principal();
    }

    private static SignedInCaller in(String institute, String... roles) {
        return SignedInCaller.of("user-1").with(institute, roles).selecting(institute);
    }

    @Test
    @DisplayName("the staff of a class are the staff of its institute, whatever the role is called")
    void staffOfTheClassesInstitute() {
        when(records.ofLiveClass("ses-1", null)).thenReturn(List.of(HERE));
        when(records.ofLiveClass(null, "date-1")).thenReturn(List.of(HERE));
        for (String role : List.of("ADMIN", "TEACHER", "FRONT DESK")) {
            assertTrue(tests.isStaffOfLiveClass(asked(in(HERE, role)), "ses-1", null), role);
            assertTrue(tests.isStaffOfLiveClass(asked(in(HERE, role)), null, "date-1"), role);
        }
    }

    @Test
    @DisplayName("a learner of the institute, a person of another one and a caller without sign-in are not")
    void notStaff() {
        when(records.ofLiveClass("ses-1", null)).thenReturn(List.of(HERE));
        assertFalse(tests.isStaffOfLiveClass(asked(in(HERE, "STUDENT")), "ses-1", null));
        assertFalse(tests.isStaffOfLiveClass(asked(in(HERE, "PARENT")), "ses-1", null));
        assertFalse(tests.isStaffOfLiveClass(asked(in(THERE, "ADMIN")), "ses-1", null));
        // The other institute's admin names this institute: no role is held here.
        assertFalse(tests.isStaffOfLiveClass(asked(in(THERE, "ADMIN").selecting(HERE)), "ses-1", null));
        // Staff here, signed in to the other institute.
        assertFalse(tests.isStaffOfLiveClass(
                asked(SignedInCaller.of("user-1").with(HERE, "ADMIN").with(THERE, "ADMIN").selecting(THERE)), "ses-1", null));
        // An app that sends no institute.
        assertFalse(tests.isStaffOfLiveClass(
                asked(SignedInCaller.of("user-1").with(HERE, "ADMIN").selecting(null)), "ses-1", null));
        asked(in(HERE, "ADMIN"));
        assertFalse(tests.isStaffOfLiveClass(null, "ses-1", null));
    }

    @Test
    @DisplayName("a learner who also holds TEACHER is staff only where learners cannot give themselves that role")
    void aLearnerWhoIsAlsoATeacher() {
        when(records.ofLiveClass("ses-1", null)).thenReturn(List.of(HERE));
        validator.learnersCreateCourses(true);
        assertFalse(tests.isStaffOfLiveClass(asked(in(HERE, "STUDENT", "TEACHER")), "ses-1", null));
        validator.learnersCreateCourses(false);
        assertTrue(tests.isStaffOfLiveClass(asked(in(HERE, "STUDENT", "TEACHER")), "ses-1", null));
        validator.learnersCreateCourses(true);
        assertTrue(tests.isStaffOfLiveClass(asked(in(HERE, "STUDENT", "ADMIN")), "ses-1", null));
    }

    @Test
    @DisplayName("a class that is not on record, or has no institute, has no staff")
    void aClassWithoutAnInstitute() {
        when(records.ofLiveClass("ses-0", null)).thenReturn(List.of());
        assertFalse(tests.isStaffOfLiveClass(asked(in(HERE, "ADMIN")), "ses-0", null));
        verify(records).ofLiveClass("ses-0", null);
    }

    @Test
    @DisplayName("a session and a date of two institutes have no common staff")
    void aSessionAndADateOfTwoInstitutes() {
        when(records.ofLiveClass("ses-1", "date-b")).thenReturn(List.of(HERE, THERE));
        assertFalse(tests.isStaffOfLiveClass(asked(in(HERE, "ADMIN")), "ses-1", "date-b"));
        assertFalse(tests.isStaffOfLiveClass(asked(in(THERE, "ADMIN")), "ses-1", "date-b"));
    }

    @Test
    @DisplayName("a platform super admin is staff of every class, and nothing is looked up for one")
    void aPlatformSuperAdmin() {
        SignedInCaller platform = SignedInCaller.of(PLATFORM);
        assertTrue(tests.isStaffOfLiveClass(asked(platform), "ses-1", null));
        assertTrue(tests.isStaffOfLiveClass(asked(platform.selecting(THERE)), "ses-0", null));
        verifyNoInteractions(records);
    }

    @Test
    @DisplayName("a lookup that fails is not an answer: the failure reaches the rule")
    void aLookupThatFails() {
        IllegalStateException failure = new IllegalStateException("no connection");
        when(records.ofLiveClass("ses-1", null)).thenThrow(failure);
        CustomUserDetails admin = asked(in(HERE, "ADMIN"));
        assertSame(failure, assertThrows(IllegalStateException.class,
                () -> tests.isStaffOfLiveClass(admin, "ses-1", null)));
    }

    @Test
    @DisplayName("learners and staff are members of the institute their request names, and of no other")
    void membersOfAnInstitute() {
        for (String role : List.of("STUDENT", "PARENT", "TEACHER", "ADMIN", "FRONT DESK")) {
            assertTrue(tests.isMemberOfInstitute(asked(in(HERE, role)), HERE), role);
            assertFalse(tests.isMemberOfInstitute(asked(in(HERE, role)), THERE), role);
        }
        // A role here, while the request names the other institute, or none.
        assertFalse(tests.isMemberOfInstitute(asked(
                SignedInCaller.of("user-1").with(HERE, "STUDENT").with(THERE, "STUDENT").selecting(THERE)), HERE));
        assertFalse(tests.isMemberOfInstitute(asked(in(HERE, "STUDENT").selecting(null)), HERE));
        // No role here, while the request names this institute.
        assertFalse(tests.isMemberOfInstitute(asked(in(THERE, "ADMIN").selecting(HERE)), HERE));
        assertFalse(tests.isMemberOfInstitute(asked(in(HERE, "ADMIN")), null));
        assertFalse(tests.isMemberOfInstitute(asked(in(HERE, "ADMIN")), " "));
        asked(in(HERE, "ADMIN"));
        assertFalse(tests.isMemberOfInstitute(null, HERE));
        assertTrue(tests.isMemberOfInstitute(asked(SignedInCaller.of(PLATFORM)), HERE));
        assertTrue(tests.isMemberOfInstitute(asked(SignedInCaller.of(PLATFORM).selecting(THERE)), null));
        verifyNoInteractions(records);
    }

    @Test
    @DisplayName("staff of an institute hold a staff role in the institute their request names")
    void staffOfAnInstitute() {
        for (String role : List.of("ADMIN", "TEACHER", "FRONT DESK")) {
            assertTrue(tests.isStaffOfInstitute(asked(in(HERE, role)), HERE), role);
            assertFalse(tests.isStaffOfInstitute(asked(in(HERE, role)), THERE), role);
            assertFalse(tests.isStaffOfInstitute(asked(in(HERE, role)), null), role);
        }
        assertFalse(tests.isStaffOfInstitute(asked(in(HERE, "STUDENT")), HERE));
        assertFalse(tests.isStaffOfInstitute(asked(in(THERE, "ADMIN").selecting(HERE)), HERE));
        asked(in(HERE, "ADMIN"));
        assertFalse(tests.isStaffOfInstitute(null, HERE));
        assertTrue(tests.isStaffOfInstitute(asked(SignedInCaller.of(PLATFORM)), HERE));
        assertTrue(tests.isStaffOfInstitute(asked(SignedInCaller.of(PLATFORM).selecting(THERE)), null));
        verifyNoInteractions(records);
    }

    @Test
    @DisplayName("staff of the institute in use hold a staff role in the institute their request names, whichever it is")
    void staffOfTheInstituteInUse() {
        assertTrue(tests.isStaffOfInstituteInUse(asked(in(HERE, "TEACHER"))));
        assertTrue(tests.isStaffOfInstituteInUse(asked(in(THERE, "ADMIN"))));
        assertFalse(tests.isStaffOfInstituteInUse(asked(in(HERE, "STUDENT"))));
        assertFalse(tests.isStaffOfInstituteInUse(asked(in(HERE, "ADMIN").selecting(null))));
        assertFalse(tests.isStaffOfInstituteInUse(asked(in(THERE, "ADMIN").selecting(HERE))));
        asked(in(HERE, "ADMIN"));
        assertFalse(tests.isStaffOfInstituteInUse(null));
        assertTrue(tests.isStaffOfInstituteInUse(asked(SignedInCaller.of(PLATFORM))));
        assertTrue(tests.isStaffOfInstituteInUse(asked(SignedInCaller.of(PLATFORM).selecting(THERE))));
        verifyNoInteractions(records);
    }

    @Test
    @DisplayName("a platform super admin is who the validator says is one, with any role or none")
    void platformSuperAdmin() {
        assertTrue(tests.isPlatformSuperAdmin(asked(SignedInCaller.of(PLATFORM))));
        assertFalse(tests.isPlatformSuperAdmin(asked(in(HERE, "ADMIN"))));
        assertFalse(tests.isPlatformSuperAdmin(asked(in(HERE, "STUDENT"))));
        assertFalse(tests.isPlatformSuperAdmin(null));
        verifyNoInteractions(records);
    }
}
