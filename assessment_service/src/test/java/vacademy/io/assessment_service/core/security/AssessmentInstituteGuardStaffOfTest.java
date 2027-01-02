package vacademy.io.assessment_service.core.security;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import vacademy.io.assessment_service.core.security.AssessmentInstituteGuard.Staff;
import vacademy.io.common.auth.entity.User;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.core.internal_api_wrapper.InternalClientUtils;

import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** {@link AssessmentInstituteGuard#staffOf}: the answer of {@code isStaffOf}, and a third one while the assigned roles that decide are not known. */
class AssessmentInstituteGuardStaffOfTest {

    private static final String A = "aaaaaaaa-0000-4000-8000-00000000000a";

    private final InternalClientUtils internalClient = mock(InternalClientUtils.class);
    private final AssessmentInstituteGuard guard = new AssessmentInstituteGuard("enforce", new InstituteRoleLookup(internalClient), null);
    private final AtomicInteger reads = new AtomicInteger();

    private static CustomUserDetails user(String... authorities) {
        User user = new User();
        user.setId("u-1");
        user.setRootUser(true);
        return new CustomUserDetails(user, A, List.of()) {
            @Override
            public Collection<? extends GrantedAuthority> getAuthorities() {
                return Arrays.stream(authorities).map(SimpleGrantedAuthority::new).toList();
            }
        };
    }

    private static String answer(String route, String assigned, boolean learnersCreateCourses) {
        return route.contains("/institute-roles?") ? "{\"u-1\":[\"" + assigned.replace(" ", "\",\"") + "\"]}"
                : "{\"permissions\":{\"allowLearnersToCreateCourses\":" + learnersCreateCourses + "}}";
    }

    private static Staff staffOf(AssessmentInstituteGuard guard, CustomUserDetails user, String institute, InstituteRoleLookup.Reader reader) {
        return guard.staffOf(user.getUserId(), AssessmentInstituteGuard.authorities(user), institute, reader);
    }

    /** The authorities; the roles the institute assigned; whether learners may create courses there; staff or not; what is said without reading. */
    @ParameterizedTest
    @CsvSource({
            "ADMIN,            '',                false, YES, YES",
            "Exam cell,        '',                false, YES, YES",
            "STUDENT ADMIN,    '',                false, YES, YES",
            "STUDENT,          '',                false, NO,  NO",
            "PARENT STUDENT,   '',                false, NO,  NO",
            "COMMERCE_POS_CASHIER, '',            false, NO,  NO",
            "'',               '',                false, NO,  NO",
            "STUDENT EVALUATOR, STUDENT Evaluator, false, YES, UNKNOWN",
            "STUDENT READ,     STUDENT,           false, NO,  UNKNOWN",
            "STUDENT TEACHER,  STUDENT TEACHER,   false, YES, UNKNOWN",
            "STUDENT TEACHER,  STUDENT TEACHER,   true,  NO,  UNKNOWN"})
    void theAnswerIsThatOfIsStaffOf(String authorities, String assigned, boolean learnersCreateCourses, Staff expected, Staff withoutReading) {
        CustomUserDetails user = user(authorities.equals("Exam cell") ? new String[] {authorities} : authorities.isEmpty() ? new String[0] : authorities.split(" "));
        assertThat(staffOf(guard, user, A, null)).isEqualTo(withoutReading);
        InstituteRoleLookup.Reader reader = (baseUrl, route) -> {
            reads.incrementAndGet();
            return answer(route, assigned, learnersCreateCourses);
        };
        assertThat(staffOf(guard, user, A, reader)).isEqualTo(expected);
        assertThat(reads.get() > 0).isEqualTo(withoutReading == Staff.UNKNOWN);

        AssessmentInstituteGuard another = new AssessmentInstituteGuard("enforce", new InstituteRoleLookup(internalClient), null);
        when(internalClient.makeHmacRequest(any(), anyString(), any(), anyString(), any()))
                .thenAnswer(call -> ResponseEntity.ok(answer(call.getArgument(3), assigned, learnersCreateCourses)));
        assertThat(another.isStaffOf(user, A)).isEqualTo(expected == Staff.YES);
    }

    @Test
    void rolesThatCannotBeReadAreNotKnownAndMakeNobodyStaff() {
        InstituteRoleLookup.Reader fails = (baseUrl, route) -> {
            throw new IllegalStateException("no answer");
        };
        CustomUserDetails user = user("STUDENT", "EVALUATOR");
        assertThat(staffOf(guard, user, A, fails)).isEqualTo(Staff.UNKNOWN);
        when(internalClient.makeHmacRequest(any(), anyString(), any(), anyString(), any())).thenThrow(new IllegalStateException("no answer"));
        assertThat(guard.isStaffOf(user, A)).isFalse();
        // An answer read through a reader is kept for nobody else, and least of all for the staff routes.
        assertThat(staffOf(guard, user, A, (baseUrl, route) -> answer(route, "EVALUATOR", false))).isEqualTo(Staff.YES);
        assertThat(staffOf(guard, user, A, fails)).isEqualTo(Staff.UNKNOWN);
        assertThat(guard.isStaffOf(user, A)).isFalse();
    }

    @Test
    void whatTheStaffRoutesRememberIsNotWhatAReaderIsAnsweredFrom() {
        CustomUserDetails user = user("STUDENT", "EVALUATOR");
        when(internalClient.makeHmacRequest(any(), anyString(), any(), anyString(), any()))
                .thenAnswer(call -> ResponseEntity.ok(answer(call.getArgument(3), "EVALUATOR", false)));
        assertThat(guard.isStaffOf(user, A)).isTrue();
        assertThat(staffOf(guard, user, A, (baseUrl, route) -> answer(route, "STUDENT", false))).isEqualTo(Staff.NO);
        assertThat(guard.isStaffOf(user, A)).isTrue();
    }

    @Test
    void withoutACallerOrAnInstituteNobodyIsStaffAndAnIdThatIsNoPlainIdIsNotAskedAbout() {
        Set<String> admin = Set.of("ADMIN");
        assertThat(guard.staffOf(null, admin, A, null)).isEqualTo(Staff.NO);
        assertThat(guard.staffOf("u-1", admin, null, null)).isEqualTo(Staff.NO);
        assertThat(guard.staffOf("u-1", admin, " ", null)).isEqualTo(Staff.NO);
        assertThat(guard.staffOf("u-1", Set.of("STUDENT", "EVALUATOR"), "institute a", null)).isEqualTo(Staff.NO);
        assertThat(guard.staffOf("u 1", Set.of("STUDENT", "EVALUATOR"), A, null)).isEqualTo(Staff.NO);
    }
}
