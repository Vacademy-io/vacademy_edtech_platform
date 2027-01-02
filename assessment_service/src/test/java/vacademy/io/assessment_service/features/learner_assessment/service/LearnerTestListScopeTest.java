package vacademy.io.assessment_service.features.learner_assessment.service;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.slf4j.LoggerFactory;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.util.ReflectionTestUtils;
import vacademy.io.assessment_service.features.learner_assessment.controller.StudentAssessmentGetController;
import vacademy.io.assessment_service.features.learner_assessment.dto.StudentAssessmentFilter;
import vacademy.io.assessment_service.features.learner_assessment.manager.LearnerAssessmentGetManager;
import vacademy.io.common.auth.entity.User;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.auth.util.SuperAdminAuthUtil;
import vacademy.io.common.exceptions.ForbiddenException;

import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

/**
 * A learner's test list is limited to that learner: the user ids of the filter are the caller's
 * own id, and the institutes it names are the institute the caller is signed in to, where they
 * hold a role. In log mode the filter is answered as sent, with one line when it asks for more;
 * in enforce mode the caller's own list is answered and another institute gets a 403.
 */
class LearnerTestListScopeTest {

    private static final String A = "aaaaaaaa-0000-4000-8000-00000000000a";
    private static final String B = "bbbbbbbb-0000-4000-8000-00000000000b";
    private static final String OUT_OF_SCOPE = "LEARNER_TEST_LIST_OUT_OF_SCOPE user=u-1 institute=" + A;

    private final LearnerTestListScope logging = new LearnerTestListScope("log");
    private final LearnerTestListScope enforcing = new LearnerTestListScope("enforce");

    private ListAppender<ILoggingEvent> logs;
    private Logger logger;

    @BeforeEach
    void captureLogs() {
        logger = (Logger) LoggerFactory.getLogger(LearnerTestListScope.class);
        logs = new ListAppender<>();
        logs.start();
        logger.addAppender(logs);
    }

    @AfterEach
    void releaseLogs() {
        logger.detachAppender(logs);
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

    private static StudentAssessmentFilter filter(List<String> userIds, List<String> instituteIds) {
        StudentAssessmentFilter filter = new StudentAssessmentFilter();
        filter.setUserIds(userIds);
        filter.setInstituteIds(instituteIds);
        filter.setBatchIds(List.of("batch-1"));
        filter.setAssessmentTypes(List.of("ASSESSMENT"));
        filter.setGetLiveAssessments(true);
        return filter;
    }

    /** What an app holding no id sends in a list. */
    private static List<List<String>> noId() {
        return Arrays.asList(null, List.of(), Collections.singletonList(null), List.of(""), List.of(" "));
    }

    private List<String> lines() {
        return logs.list.stream().map(ILoggingEvent::getFormattedMessage).toList();
    }

    /** Log mode answers the filter exactly as sent. */
    private void assertAnsweredAsSent(CustomUserDetails user, String clientId, String instituteId,
                                      List<String> userIds, List<String> instituteIds) {
        StudentAssessmentFilter sent = filter(userIds, instituteIds);
        assertThatCode(() -> logging.apply(user, clientId, instituteId, sent)).doesNotThrowAnyException();
        assertThat(sent).isEqualTo(filter(userIds, instituteIds));
    }

    /** Enforce mode answers the caller's own list in the caller's institute. */
    private void assertAnsweredForTheCaller(CustomUserDetails user, String instituteId,
                                            List<String> userIds, List<String> instituteIds) {
        StudentAssessmentFilter sent = filter(userIds, instituteIds);
        assertThatCode(() -> enforcing.apply(user, A, instituteId, sent)).doesNotThrowAnyException();
        assertThat(sent).isEqualTo(filter(List.of("u-1"), List.of(A)));
    }

    private void assertRefused(CustomUserDetails user, String clientId, String instituteId,
                               List<String> userIds, List<String> instituteIds, String message) {
        StudentAssessmentFilter sent = filter(userIds, instituteIds);
        assertThatThrownBy(() -> enforcing.apply(user, clientId, instituteId, sent))
                .isInstanceOf(ForbiddenException.class).hasMessage(message);
        assertThat(sent).isEqualTo(filter(userIds, instituteIds));
    }

    @Test
    void aLearnerAskingForTheirOwnListIsAnswered() {
        for (String instituteId : new String[] {A, null, ""}) {
            assertAnsweredAsSent(user("STUDENT"), A, instituteId, List.of("u-1"), List.of(A));
            assertAnsweredForTheCaller(user("STUDENT"), instituteId, List.of("u-1"), List.of(A));
        }
        assertThat(lines()).isEmpty();
    }

    @Test
    void staffWhoOpenTheLearnerAppGetTheirOwnListByTheSameRule() {
        for (String role : List.of("ADMIN", "TEACHER", "EVALUATOR", "Exam cell")) {
            assertAnsweredAsSent(user(role), A, A, List.of("u-1"), List.of(A));
            assertAnsweredForTheCaller(user(role), A, List.of("u-1"), List.of(A));
        }
        assertThat(lines()).isEmpty();
    }

    @Test
    void anAppThatSendsNoUserIdGetsTheCallersOwnList() {
        for (List<String> userIds : noId()) {
            assertAnsweredAsSent(user("STUDENT"), A, A, userIds, List.of(A));
            assertAnsweredForTheCaller(user("STUDENT"), A, userIds, List.of(A));
        }
        assertThat(lines()).isEmpty();
    }

    @Test
    void anotherPersonsIdNeverCounts() {
        for (List<String> userIds : List.of(List.of("u-2"), List.of("u-1", "u-2"), Arrays.asList(null, "u-2"))) {
            logs.list.clear();
            assertAnsweredAsSent(user("STUDENT"), A, A, userIds, List.of(A));
            assertAnsweredForTheCaller(user("STUDENT"), A, userIds, List.of(A));
            assertThat(lines()).containsExactly(
                    OUT_OF_SCOPE + " mismatch=user reason=other_user_named named=- mode=log",
                    OUT_OF_SCOPE + " mismatch=user reason=other_user_named named=- mode=enforce");
        }
        // Staff of the institute are no exception: the learner list is the caller's own.
        assertAnsweredForTheCaller(user("ADMIN"), A, List.of("u-2"), List.of(A));
    }

    @Test
    void anotherInstituteIsRefusedInTheFilterAndInTheParameter() {
        String message = "This institute is not your active institute";
        String line = OUT_OF_SCOPE + " mismatch=institute reason=other_institute_named named=" + B;
        for (CustomUserDetails caller : List.of(user("STUDENT"), user("ADMIN"), user())) {
            logs.list.clear();
            assertAnsweredAsSent(caller, A, A, List.of("u-1"), List.of(B));
            assertAnsweredAsSent(caller, A, A, List.of("u-1"), List.of(A, B));
            assertAnsweredAsSent(caller, A, B, List.of("u-1"), List.of(A));
            assertAnsweredAsSent(caller, A, B, List.of("u-1"), List.of());
            assertRefused(caller, A, A, List.of("u-1"), List.of(B), message);
            assertRefused(caller, A, A, List.of("u-1"), List.of(A, B), message);
            assertRefused(caller, A, B, List.of("u-1"), List.of(A), message);
            assertRefused(caller, A, B, List.of("u-1"), List.of(), message);
            assertThat(lines()).containsExactly(line + " mode=log", line + " mode=log", line + " mode=log",
                    line + " mode=log", line + " mode=enforce", line + " mode=enforce", line + " mode=enforce",
                    line + " mode=enforce");
        }
    }

    @Test
    void theInstituteSignedInToIsTheOneInTheHeader() {
        for (String clientId : new String[] {null, "", " "}) {
            logs.list.clear();
            assertAnsweredAsSent(user("STUDENT"), clientId, A, List.of("u-1"), List.of(A));
            assertRefused(user("STUDENT"), clientId, A, List.of("u-1"), List.of(A), "Institute context is required");
            String line = "LEARNER_TEST_LIST_OUT_OF_SCOPE user=u-1 institute=- mismatch=institute"
                    + " reason=no_institute_context named=" + A;
            assertThat(lines()).containsExactly(line + " mode=log", line + " mode=enforce");
        }
    }

    @Test
    void aCallerWithNoRoleInTheInstituteIsRefusedWhateverTheRootFlag() {
        assertAnsweredAsSent(user(), A, A, List.of("u-1"), List.of(A));
        assertRefused(user(), A, A, List.of("u-1"), List.of(A), "You do not have a role in this institute");
        assertRefused(user(), A, null, List.of("u-1"), List.of(), "You do not have a role in this institute");
        String line = OUT_OF_SCOPE + " mismatch=institute reason=no_role_in_institute named=-";
        assertThat(lines()).containsExactly(line + " mode=log", line + " mode=enforce", line + " mode=enforce");
    }

    @Test
    void aFilterThatNamesNoInstituteIsAnsweredForTheCallersInstitute() {
        String line = OUT_OF_SCOPE + " mismatch=institute reason=no_institute_named named=-";
        for (List<String> instituteIds : noId()) {
            for (String instituteId : new String[] {null, A}) {
                logs.list.clear();
                assertAnsweredAsSent(user("STUDENT"), A, instituteId, List.of("u-1"), instituteIds);
                assertAnsweredForTheCaller(user("STUDENT"), instituteId, List.of("u-1"), instituteIds);
                assertThat(lines()).containsExactly(line + " mode=log", line + " mode=enforce");
            }
        }
    }

    @Test
    void oneLineSaysEverythingThatDidNotMatch() {
        assertAnsweredAsSent(user("STUDENT"), A, B, List.of("u-2"), List.of(B));
        assertRefused(user("STUDENT"), A, B, List.of("u-2"), List.of(B), "This institute is not your active institute");
        assertAnsweredForTheCaller(user("STUDENT"), null, List.of("u-2"), List.of());
        assertThat(lines()).containsExactly(
                OUT_OF_SCOPE + " mismatch=user,institute reason=other_institute_named named=" + B + " mode=log",
                OUT_OF_SCOPE + " mismatch=user,institute reason=other_institute_named named=" + B + " mode=enforce",
                OUT_OF_SCOPE + " mismatch=user,institute reason=no_institute_named named=- mode=enforce");
    }

    @Test
    void theLineCarriesIdsOnly() {
        assertAnsweredAsSent(user("STUDENT"), "not an id\nsecond line", A, List.of("someone@example.com"),
                List.of("x y"));
        assertAnsweredAsSent(null, A, A, List.of("u-1"), List.of(A));
        assertThat(lines()).containsExactly(
                "LEARNER_TEST_LIST_OUT_OF_SCOPE user=u-1 institute=invalid mismatch=user,institute"
                        + " reason=other_institute_named named=invalid mode=log",
                "LEARNER_TEST_LIST_OUT_OF_SCOPE user=- institute=" + A + " mismatch=institute"
                        + " reason=no_user named=- mode=log");
        assertRefused(null, A, A, List.of("u-1"), List.of(A), "Authentication is required");
    }

    @Test
    void aPlatformSuperAdminIsAnsweredAsAsked() {
        StudentAssessmentFilter sent = filter(List.of("u-2"), List.of(B));
        try (MockedStatic<SuperAdminAuthUtil> util = mockStatic(SuperAdminAuthUtil.class)) {
            util.when(() -> SuperAdminAuthUtil.isSuperAdminUserId("u-1")).thenReturn(true);
            assertThatCode(() -> enforcing.apply(user(), null, B, sent)).doesNotThrowAnyException();
            assertThatCode(() -> logging.apply(user(), null, B, sent)).doesNotThrowAnyException();
        }
        assertThat(sent).isEqualTo(filter(List.of("u-2"), List.of(B)));
        assertThat(lines()).isEmpty();
    }

    @Test
    void onlyTheWordEnforceEnforces() {
        for (String mode : new String[] {"log", " LOG ", "", null, "enforced", "off"}) {
            StudentAssessmentFilter sent = filter(List.of("u-2"), List.of(B));
            assertThatCode(() -> new LearnerTestListScope(mode).apply(user("STUDENT"), A, A, sent))
                    .as(String.valueOf(mode)).doesNotThrowAnyException();
            assertThat(sent).isEqualTo(filter(List.of("u-2"), List.of(B)));
        }
        for (String mode : new String[] {"enforce", " Enforce "}) {
            assertThatThrownBy(() -> new LearnerTestListScope(mode)
                    .apply(user("STUDENT"), A, A, filter(List.of("u-1"), List.of(B))))
                    .isInstanceOf(ForbiddenException.class);
        }
    }

    @Test
    void aCheckThatCannotBeMadeNeverFailsTheRequestInLogMode() {
        assertThatCode(() -> logging.apply(user("STUDENT"), A, A, null)).doesNotThrowAnyException();
        assertThat(lines()).containsExactly(
                "Test list scope check could not be made: NullPointerException",
                OUT_OF_SCOPE + " mismatch=institute reason=check_failed named=- mode=log");
        assertThatThrownBy(() -> enforcing.apply(user("STUDENT"), A, A, null))
                .isInstanceOf(ForbiddenException.class)
                .hasMessage("You do not have access to this in your institute");
    }

    private static StudentAssessmentGetController route(LearnerAssessmentGetManager manager, LearnerTestListScope scope) {
        StudentAssessmentGetController controller = new StudentAssessmentGetController();
        ReflectionTestUtils.setField(controller, "learnerAssessmentGetManager", manager);
        ReflectionTestUtils.setField(controller, "learnerTestListScope", scope);
        return controller;
    }

    @Test
    void theRouteSetsTheScopeBeforeTheListIsRead() {
        CustomUserDetails learner = user("STUDENT");

        LearnerAssessmentGetManager refused = mock(LearnerAssessmentGetManager.class);
        assertThatThrownBy(() -> route(refused, enforcing)
                .assessmentListFilter(learner, A, filter(List.of("u-1"), List.of(B)), 0, 10, B))
                .isInstanceOf(ForbiddenException.class);
        verifyNoInteractions(refused);

        LearnerAssessmentGetManager enforced = mock(LearnerAssessmentGetManager.class);
        route(enforced, enforcing).assessmentListFilter(learner, A, filter(List.of("u-2"), List.of(A)), 0, 10, A);
        verify(enforced).assessmentListFilter(learner, filter(List.of("u-1"), List.of(A)), A, 0, 10);

        LearnerAssessmentGetManager logged = mock(LearnerAssessmentGetManager.class);
        route(logged, logging).assessmentListFilter(learner, A, filter(List.of("u-2"), List.of(B)), 0, 10, B);
        verify(logged).assessmentListFilter(learner, filter(List.of("u-2"), List.of(B)), B, 0, 10);
    }
}
