package vacademy.io.assessment_service.features.learner_assessment.scope;

import org.junit.jupiter.api.Test;
import vacademy.io.assessment_service.core.security.AssessmentInstituteGuard;
import vacademy.io.assessment_service.core.security.InstituteRoleLookup;
import vacademy.io.assessment_service.core.security.RecordInstituteChecks;
import vacademy.io.assessment_service.features.learner_assessment.scope.StaffOfInstitute.Answer;
import vacademy.io.common.auth.model.CustomUserDetails;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static vacademy.io.assessment_service.features.learner_assessment.scope.ScopeFixtures.A;
import static vacademy.io.assessment_service.features.learner_assessment.scope.ScopeFixtures.user;

/**
 * The staff question is the guard's own rule with a third answer: unknown, when a read the rule
 * needed failed. The rule alone answers "not staff" then.
 */
class StaffOfInstituteTest {

    private final InstituteRoleLookup lookup = mock(InstituteRoleLookup.class);
    private final StaffOfInstitute staff = new StaffOfInstitute(lookup);
    /** The rule as the service asks it. */
    private final AssessmentInstituteGuard guard =
            new AssessmentInstituteGuard("enforce", lookup, mock(RecordInstituteChecks.class));

    @Test
    void staffRolesAreAnsweredFromTheAuthorities() {
        for (String role : List.of("ADMIN", "TEACHER", "EVALUATOR", "COUNSELLOR", "Exam cell")) {
            assertThat(staff.ask(user("u-1", role), A)).as(role).isEqualTo(Answer.YES);
        }
        assertThat(staff.ask(user("u-1", "STUDENT", "ADMIN"), A)).isEqualTo(Answer.YES);
        verifyNoInteractions(lookup);
    }

    @Test
    void learnerRolesAreAnsweredFromTheAuthorities() {
        assertThat(staff.ask(user("u-1", "STUDENT"), A)).isEqualTo(Answer.NO);
        assertThat(staff.ask(user("u-1", "PARENT", "GUARDIAN"), A)).isEqualTo(Answer.NO);
        assertThat(staff.ask(user("u-1"), A)).isEqualTo(Answer.NO);
        assertThat(staff.ask(user("u-1", "COMMERCE_POS_CASHIER"), A)).isEqualTo(Answer.NO);
        assertThat(staff.ask(user("u-1", "ADMIN"), null)).isEqualTo(Answer.NO);
        assertThat(staff.ask(user("u-1", "ADMIN"), " ")).isEqualTo(Answer.NO);
        assertThat(staff.ask(null, A)).isEqualTo(Answer.NO);
        verifyNoInteractions(lookup);
    }

    @Test
    void aLearnerRoleNextToAnotherIsAnsweredFromTheAssignedRoles() {
        when(lookup.activeRoles(A, "u-1")).thenReturn(Set.of("STUDENT", "EVALUATOR"));
        when(lookup.activeRoles(A, "u-2")).thenReturn(Set.of("STUDENT"));

        assertThat(staff.ask(user("u-1", "STUDENT", "EVALUATOR"), A)).isEqualTo(Answer.YES);
        assertThat(staff.ask(user("u-2", "STUDENT", "READ"), A)).isEqualTo(Answer.NO);
        verify(lookup).activeRoles(A, "u-1");
        verify(lookup).activeRoles(A, "u-2");
    }

    @Test
    void rolesThatCannotBeReadAreUnknownWhereTheRuleAloneSaysNotStaff() {
        when(lookup.activeRoles(A, "u-1")).thenThrow(new IllegalStateException("no answer"));
        CustomUserDetails caller = user("u-1", "STUDENT", "EVALUATOR");

        assertThat(guard.isStaffOf(caller, A)).isFalse();
        assertThat(staff.ask(caller, A)).isEqualTo(Answer.UNKNOWN);
    }

    @Test
    void anInstituteSettingThatCannotBeReadIsUnknown() {
        when(lookup.activeRoles(A, "u-1")).thenReturn(Set.of("STUDENT", "TEACHER"));
        when(lookup.learnersMayCreateCourses(A)).thenThrow(new IllegalStateException("no answer"));
        CustomUserDetails caller = user("u-1", "STUDENT", "TEACHER");

        assertThat(guard.isStaffOf(caller, A)).isFalse();
        assertThat(staff.ask(caller, A)).isEqualTo(Answer.UNKNOWN);
    }

    @Test
    void aFailedReadDoesNotColourTheNextAnswer() {
        when(lookup.activeRoles(A, "u-1")).thenThrow(new IllegalStateException("no answer"));
        when(lookup.activeRoles(A, "u-2")).thenReturn(Set.of("STUDENT"));

        assertThat(staff.ask(user("u-1", "STUDENT", "EVALUATOR"), A)).isEqualTo(Answer.UNKNOWN);
        assertThat(staff.ask(user("u-2", "STUDENT", "READ"), A)).isEqualTo(Answer.NO);
        assertThat(staff.ask(user("u-3", "STUDENT"), A)).isEqualTo(Answer.NO);
        assertThat(staff.ask(user("u-4", "ADMIN"), A)).isEqualTo(Answer.YES);
    }

    @Test
    void whereEveryReadAnswersTheAnswerIsTheRulesOwn() {
        when(lookup.activeRoles(A, "u-1")).thenReturn(Set.of("STUDENT", "TEACHER", "EVALUATOR"));
        when(lookup.learnersMayCreateCourses(A)).thenReturn(true);
        String[][] authorities = {
                {}, {"STUDENT"}, {"ADMIN"}, {"TEACHER"}, {"STUDENT", "TEACHER"}, {"STUDENT", "EVALUATOR"},
                {"STUDENT", "COUNSELLOR"}, {"PARENT", "READ"}, {"COMMERCE_ACCOUNTANT"}, {"STUDENT", "COMMERCE_ACCOUNTANT"},
                {"GUARDIAN", "TEACHER", "EVALUATOR"}, {"student"}, {"Exam cell"}};
        for (String[] held : authorities) {
            CustomUserDetails caller = user("u-1", held);
            assertThat(staff.ask(caller, A) == Answer.YES).as(String.join(",", held)).isEqualTo(guard.isStaffOf(caller, A));
            assertThat(staff.ask(caller, A)).isNotEqualTo(Answer.UNKNOWN);
        }
    }

    @Test
    void anErrorOfTheLookupNeverLeavesTheQuestion() {
        when(lookup.activeRoles(A, "u-1")).thenThrow(new IllegalStateException("no answer"));
        assertThatCode(() -> staff.ask(user("u-1", "STUDENT", "EVALUATOR"), A)).doesNotThrowAnyException();
    }

    /** A method added to the lookup must be passed on as well, or the rule would read through nothing. */
    @Test
    void everyPublicMethodOfTheLookupIsPassedOn() throws Exception {
        int checked = 0;
        for (Method method : InstituteRoleLookup.class.getDeclaredMethods()) {
            if (!Modifier.isPublic(method.getModifiers()) || method.isSynthetic()) {
                continue;
            }
            Method passedOn = StaffOfInstitute.Watched.class.getDeclaredMethod(method.getName(), method.getParameterTypes());
            assertThat(passedOn.getReturnType()).isEqualTo(method.getReturnType());
            checked++;
        }
        assertThat(checked).isEqualTo(4);
    }

    @Test
    void theCopyThatReadsThroughAReaderIsPassedOnAndWatchedToo() {
        InstituteRoleLookup.Reader reader = (baseUrl, route) -> null;
        InstituteRoleLookup copy = mock(InstituteRoleLookup.class);
        when(lookup.through(reader)).thenReturn(copy);
        when(copy.activeRoles(A, "u-1")).thenReturn(Set.of("EVALUATOR"));
        when(copy.learnersMayCreateCourses(A)).thenThrow(new IllegalStateException("no answer"));

        InstituteRoleLookup watched = staff.new Watched(lookup).through(reader);

        assertThat(watched).isInstanceOf(StaffOfInstitute.Watched.class);
        assertThat(watched.activeRoles(A, "u-1")).containsExactly("EVALUATOR");
        assertThatCode(() -> watched.learnersMayCreateCourses(A)).isInstanceOf(IllegalStateException.class);
        verify(lookup).through(reader);
        verify(copy).activeRoles(A, "u-1");
        verify(copy).learnersMayCreateCourses(A);
    }
}
