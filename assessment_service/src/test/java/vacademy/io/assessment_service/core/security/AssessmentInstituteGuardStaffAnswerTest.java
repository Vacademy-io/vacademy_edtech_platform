package vacademy.io.assessment_service.core.security;

import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import vacademy.io.common.auth.entity.User;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.core.internal_api_wrapper.InternalClientUtils;

import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockingDetails;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static vacademy.io.assessment_service.core.security.AssessmentInstituteGuard.Staff.NO;
import static vacademy.io.assessment_service.core.security.AssessmentInstituteGuard.Staff.UNKNOWN;
import static vacademy.io.assessment_service.core.security.AssessmentInstituteGuard.Staff.YES;

/**
 * The staff question with a third answer: a role or a setting it needs could not be read, or the
 * question was asked without reading.
 */
class AssessmentInstituteGuardStaffAnswerTest {

    private static final String A = "aaaaaaaa-0000-4000-8000-00000000000a";

    private final InstituteRoleLookup roles = mock(InstituteRoleLookup.class);
    private final RecordInstituteChecks records = mock(RecordInstituteChecks.class);

    private AssessmentInstituteGuard guard(String mode) {
        return new AssessmentInstituteGuard(mode, roles, records);
    }

    private static CustomUserDetails user(String id, String... authorities) {
        User user = new User();
        user.setId(id);
        user.setUsername("someone");
        return new CustomUserDetails(user, A, List.of()) {
            @Override
            public Collection<? extends GrantedAuthority> getAuthorities() {
                return Arrays.stream(authorities).map(SimpleGrantedAuthority::new).toList();
            }
        };
    }

    @Test
    void whereTheRolesCanBeReadItIsTheAnswerOfTheStaffQuestion() {
        when(roles.activeRoles(A, "u-assigned")).thenReturn(Set.of("STUDENT", "TEACHER"));
        when(roles.activeRoles(A, "u-signed-up")).thenReturn(Set.of("STUDENT"));
        List<CustomUserDetails> callers = Arrays.asList(
                user("u-1", "TEACHER"), user("u-1", "ADMIN"), user("u-1", "Exam cell"),
                user("u-1", "STUDENT", "ADMIN"), user("u-1", "STUDENT", "COUNSELLOR"),
                user("u-assigned", "STUDENT", "TEACHER"), user("u-signed-up", "STUDENT", "TEACHER"),
                user("u-1", "STUDENT"), user("u-1", "PARENT", "STUDENT"), user("u-1", "COMMERCE_POS_CASHIER"),
                user("u-1"), user(null, "ADMIN"), null);
        boolean[] staff = {true, true, true, true, true, true, false, false, false, false, false, false, false};
        for (String mode : new String[] {"enforce", "log", "off"}) {
            AssessmentInstituteGuard asked = guard(mode);
            for (int i = 0; i < callers.size(); i++) {
                assertThat(asked.isStaffOf(callers.get(i), A)).as(mode + " " + i).isEqualTo(staff[i]);
                assertThat(asked.staffOf(callers.get(i), A, true)).as(mode + " " + i).isEqualTo(staff[i] ? YES : NO);
            }
            for (String noInstitute : new String[] {null, "", " "}) {
                assertThat(asked.isStaffOf(user("u-1", "ADMIN"), noInstitute)).isFalse();
                assertThat(asked.staffOf(user("u-1", "ADMIN"), noInstitute, true)).isEqualTo(NO);
                assertThat(asked.staffOf(user("u-1", "ADMIN"), noInstitute, false)).isEqualTo(NO);
            }
        }
        verifyNoInteractions(records);
    }

    @Test
    void whereTheRolesCannotBeReadTheAnswerIsUnknownAndTheStaffQuestionSaysNoAsItDoes() {
        when(roles.activeRoles(any(), any())).thenThrow(new IllegalStateException("not reachable"));
        CustomUserDetails learnerWithTeacher = user("u-1", "STUDENT", "TEACHER");
        assertThat(guard("enforce").staffOf(learnerWithTeacher, A, true)).isEqualTo(UNKNOWN);
        assertThat(guard("enforce").isStaffOf(learnerWithTeacher, A)).isFalse();
        // A caller whose authorities answer the question is not affected: nothing is read for them.
        assertThat(guard("enforce").staffOf(user("u-1", "TEACHER"), A, true)).isEqualTo(YES);
        assertThat(guard("enforce").staffOf(user("u-1", "STUDENT"), A, true)).isEqualTo(NO);
    }

    @Test
    void theSettingThatSaysWhatTeacherMeansCountsAsARoleThatHadToBeRead() {
        when(roles.activeRoles(A, "u-1")).thenReturn(Set.of("STUDENT", "TEACHER"));
        when(roles.learnersMayCreateCourses(A)).thenThrow(new IllegalStateException("not reachable"));
        assertThat(guard("enforce").staffOf(user("u-1", "STUDENT", "TEACHER"), A, true)).isEqualTo(UNKNOWN);
        assertThat(guard("enforce").isStaffOf(user("u-1", "STUDENT", "TEACHER"), A)).isFalse();
    }

    @Test
    void bothQuestionsReadTheRolesTheSameNumberOfTimes() {
        when(roles.activeRoles(A, "u-1")).thenReturn(Set.of("STUDENT", "TEACHER"));
        AssessmentInstituteGuard asked = guard("enforce");
        int[] reads = {0, 0, 2};
        List<CustomUserDetails> callers = List.of(user("u-1", "TEACHER"), user("u-1", "STUDENT"),
                user("u-1", "STUDENT", "TEACHER"));
        for (int i = 0; i < callers.size(); i++) {
            clearInvocations(roles);
            asked.isStaffOf(callers.get(i), A);
            assertThat(mockingDetails(roles).getInvocations()).hasSize(reads[i]);
            clearInvocations(roles);
            assertThat(asked.staffOf(callers.get(i), A, true)).isNotEqualTo(UNKNOWN);
            assertThat(mockingDetails(roles).getInvocations()).hasSize(reads[i]);
        }
    }

    // ---- asked without reading ----

    private void assertNobodyWasAsked() {
        verify(roles, never()).activeRoles(any(), any());
        verify(roles, never()).activeRolesByInstitute(any());
        verify(roles, never()).learnersMayCreateCourses(any());
    }

    @Test
    void withoutReadingTheAuthoritiesAnswerWhereTheyCanAndTheRestIsUnknown() {
        for (CustomUserDetails staff : List.of(user("u-1", "TEACHER"), user("u-1", "ADMIN"), user("u-1", "Exam cell"),
                user("u-1", "STUDENT", "ADMIN"), user("u-1", "STUDENT", "COUNSELLOR"))) {
            assertThat(guard("enforce").staffOf(staff, A, false)).isEqualTo(YES);
        }
        for (CustomUserDetails other : List.of(user("u-1", "STUDENT"), user("u-1", "PARENT", "STUDENT"),
                user("u-1", "COMMERCE_POS_CASHIER"), user("u-1"))) {
            assertThat(guard("enforce").staffOf(other, A, false)).isEqualTo(NO);
        }
        verifyNoInteractions(roles);

        assertThat(guard("enforce").staffOf(user("u-1", "STUDENT", "TEACHER"), A, false)).isEqualTo(UNKNOWN);
        assertThat(guard("enforce").staffOf(user("u-1", "STUDENT", "Exam cell"), A, false)).isEqualTo(UNKNOWN);
        assertNobodyWasAsked();
    }

    @Test
    void withoutReadingNothingHeldInMemoryDecides() {
        InternalClientUtils client = mock(InternalClientUtils.class);
        when(client.makeHmacRequest(any(), any(), any(), contains("/institute-roles?instituteId=" + A), any()))
                .thenReturn(ResponseEntity.ok("{\"u-1\":[\"STUDENT\",\"TEACHER\"]}"));
        when(client.makeHmacRequest(any(), any(), any(), contains("settingKey=COURSE_SETTING"), any()))
                .thenReturn(ResponseEntity.ok("{\"permissions\":{\"allowLearnersToCreateCourses\":false}}"));
        InstituteRoleLookup lookup = new InstituteRoleLookup(client);
        AssessmentInstituteGuard asked = new AssessmentInstituteGuard("enforce", lookup, records);
        CustomUserDetails teacher = user("u-1", "STUDENT", "TEACHER");

        assertThat(asked.staffOf(teacher, A, false)).isEqualTo(UNKNOWN);
        verifyNoInteractions(client);

        // The staff question reads the roles and the setting. Asked again without reading, the answer is
        // still unknown; asked with reading, it is the staff question's answer and nobody is asked twice.
        assertThat(asked.isStaffOf(teacher, A)).isTrue();
        verify(client, times(2)).makeHmacRequest(any(), any(), any(), any(), any());
        assertThat(asked.staffOf(teacher, A, false)).isEqualTo(UNKNOWN);
        assertThat(asked.staffOf(teacher, A, true)).isEqualTo(YES);
        verify(client, times(2)).makeHmacRequest(any(), any(), any(), any(), any());
    }
}
