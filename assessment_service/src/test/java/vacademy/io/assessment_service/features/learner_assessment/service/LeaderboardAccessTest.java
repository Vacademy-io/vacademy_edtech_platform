package vacademy.io.assessment_service.features.learner_assessment.service;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.util.ReflectionTestUtils;
import vacademy.io.assessment_service.core.security.AssessmentInstituteGuard;
import vacademy.io.assessment_service.core.security.InstituteRoleLookup;
import vacademy.io.assessment_service.core.security.RecordInstituteChecks;
import vacademy.io.assessment_service.features.assessment.entity.AssessmentInstituteMapping;
import vacademy.io.assessment_service.features.assessment.entity.AssessmentUserRegistration;
import vacademy.io.assessment_service.features.assessment.repository.AssessmentInstituteMappingRepository;
import vacademy.io.assessment_service.features.assessment.repository.AssessmentUserRegistrationRepository;
import vacademy.io.assessment_service.features.learner_assessment.controller.LearnerReportController;
import vacademy.io.common.auth.entity.User;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.auth.util.SuperAdminAuthUtil;
import vacademy.io.common.exceptions.VacademyException;

import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * The learner leaderboard of a test is answered to learners registered for it, staff of the
 * institute that owns it and platform super admins, and the institute named must be the test's
 * own. Anyone else is still answered in log mode, with one line, and gets a 403 in enforce mode.
 */
class LeaderboardAccessTest {

    private static final String A = "aaaaaaaa-0000-4000-8000-00000000000a";
    private static final String B = "bbbbbbbb-0000-4000-8000-00000000000b";
    private static final String TEST = "as-1";

    private final AssessmentUserRegistrationRepository registrations = mock(AssessmentUserRegistrationRepository.class);
    private final AssessmentInstituteMappingRepository mappings = mock(AssessmentInstituteMappingRepository.class);
    private final InstituteRoleLookup roles = mock(InstituteRoleLookup.class);
    private final AssessmentInstituteGuard guard =
            new AssessmentInstituteGuard("enforce", roles, mock(RecordInstituteChecks.class));
    private final LeaderboardAccess access = access("enforce");

    private ListAppender<ILoggingEvent> logs;
    private Logger logger;

    @BeforeEach
    void captureLogs() {
        logger = (Logger) LoggerFactory.getLogger(LeaderboardAccess.class);
        logs = new ListAppender<>();
        logs.start();
        logger.addAppender(logs);
    }

    @AfterEach
    void releaseLogs() {
        logger.detachAppender(logs);
    }

    private LeaderboardAccess access(String mode) {
        return new LeaderboardAccess(mode, registrations, mappings, guard);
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

    /** The test belongs to this institute. */
    private void testOf(String institute) {
        when(mappings.findByAssessmentIdAndInstituteId(TEST, institute))
                .thenReturn(Optional.of(new AssessmentInstituteMapping()));
    }

    /** The caller is registered for the test, through this institute. */
    private AssessmentUserRegistration registeredAt(String institute) {
        AssessmentUserRegistration registration = new AssessmentUserRegistration();
        registration.setId("reg-" + institute);
        registration.setInstituteId(institute);
        when(registrations.findTopByUserIdAndAssessmentId("u-1", TEST)).thenReturn(Optional.of(registration));
        return registration;
    }

    private void assertAnswered(LeaderboardAccess rule, CustomUserDetails user, String clientId, String named) {
        assertThatCode(() -> rule.check(user, clientId, TEST, named)).doesNotThrowAnyException();
    }

    private void assertRefused(CustomUserDetails user, String clientId, String named, String message) {
        assertThatThrownBy(() -> access.check(user, clientId, TEST, named))
                .isInstanceOfSatisfying(VacademyException.class,
                        e -> assertThat(e.getStatus()).isEqualTo(HttpStatus.FORBIDDEN))
                .hasMessage(message);
    }

    private List<String> lines() {
        return logs.list.stream().map(ILoggingEvent::getFormattedMessage).toList();
    }

    @Test
    void aLearnerRegisteredForTheTestIsAnswered() {
        testOf(A);
        registeredAt(A);
        assertAnswered(access, user("STUDENT"), A, A);
        // The institute header plays no part for a participant: an app that sends none still works.
        assertAnswered(access, user(), null, A);
        assertAnswered(access, user(), "", A);
        assertThat(lines()).isEmpty();
        verifyNoInteractions(roles);
    }

    @Test
    void aRegistrationOrTheTestItselfSaysWhichInstituteIsTheTestsOwn() {
        // Registered through A; the test has no institute row of its own.
        registeredAt(A);
        assertAnswered(access, user("STUDENT"), A, A);
        // Registered through another institute's batch; the test is A's.
        registeredAt(B);
        testOf(A);
        assertAnswered(access, user("STUDENT"), A, A);
        assertAnswered(access, user("STUDENT"), A, B);
        assertThat(lines()).isEmpty();
    }

    @Test
    void aParticipantWhoNamesAnotherInstituteIsRefused() {
        testOf(A);
        registeredAt(A);
        assertRefused(user("STUDENT"), A, B, "This assessment does not belong to this institute");
        assertRefused(user("STUDENT"), B, B, "This assessment does not belong to this institute");
        assertRefused(user("STUDENT"), A, "", "This assessment does not belong to this institute");
    }

    @Test
    void staffOfTheInstituteThatOwnsTheTestAreAnswered() {
        testOf(A);
        for (String role : List.of("ADMIN", "TEACHER", "EVALUATOR", "Exam cell")) {
            assertAnswered(access, user(role), A, A);
        }
        assertAnswered(access, user("STUDENT", "ADMIN"), A, A);
        assertThat(lines()).isEmpty();
    }

    @Test
    void staffOfAnotherInstituteAreRefused() {
        testOf(B);
        // Works in A, asks for B's test: by B's id, and by passing it off as A's.
        assertRefused(user("ADMIN"), A, B, "You are not registered for this assessment");
        assertRefused(user("ADMIN"), A, A, "This assessment does not belong to this institute");
        assertRefused(user("ADMIN"), null, B, "You are not registered for this assessment");
    }

    @Test
    void aLearnerOfTheInstituteWhoIsNotRegisteredIsRefusedWhateverTheRootFlag() {
        testOf(A);
        assertRefused(user("STUDENT"), A, A, "You are not registered for this assessment");
        assertRefused(user("PARENT"), A, A, "You are not registered for this assessment");
        when(roles.activeRoles(A, "u-1")).thenReturn(Set.of("STUDENT"));
        assertRefused(user("STUDENT", "READ"), A, A, "You are not registered for this assessment");
    }

    @Test
    void someoneWithNoRoleInTheInstituteIsRefused() {
        testOf(A);
        assertRefused(user(), A, A, "You are not registered for this assessment");
        assertRefused(user(), null, A, "You are not registered for this assessment");
        assertRefused(user("COMMERCE_POS_CASHIER"), A, A, "You are not registered for this assessment");
        assertRefused(null, A, A, "You are not registered for this assessment");
        // A test that does not exist has no institute.
        assertThatThrownBy(() -> access.check(user("ADMIN"), A, "as-unknown", A)).isInstanceOf(VacademyException.class);
    }

    @Test
    void aPlatformSuperAdminIsAnswered() {
        CustomUserDetails admin = user();
        try (MockedStatic<SuperAdminAuthUtil> util = mockStatic(SuperAdminAuthUtil.class)) {
            util.when(() -> SuperAdminAuthUtil.isSuperAdminUserId("u-1")).thenReturn(true);
            assertAnswered(access, admin, null, B);
        }
        assertThat(lines()).isEmpty();
        verifyNoInteractions(registrations, mappings, roles);
        // The same person off the allowlist is an outsider.
        assertRefused(admin, null, B, "This assessment does not belong to this institute");
    }

    @Test
    void logModeAnswersEveryoneAndWritesOneLineWithIdsOnly() {
        testOf(A);
        for (String mode : new String[] {"log", " LOG ", "", null, "enforced", "off"}) {
            logs.list.clear();
            LeaderboardAccess logging = access(mode);
            assertAnswered(logging, user("STUDENT"), A, A);
            assertThat(lines()).as(String.valueOf(mode)).containsExactly(
                    "LEADERBOARD_NOT_PARTICIPANT user=u-1 assessment=as-1 institute=" + A
                            + " reason=not_a_participant mode=log");
        }
        logs.list.clear();
        assertAnswered(access("log"), user("ADMIN"), A, B);
        assertAnswered(access("log"), user(), null, "not an id\nsecond line");
        assertAnswered(access("log"), null, A, A);
        assertThat(lines()).containsExactly(
                "LEADERBOARD_NOT_PARTICIPANT user=u-1 assessment=as-1 institute=" + B
                        + " reason=assessment_not_in_institute mode=log",
                "LEADERBOARD_NOT_PARTICIPANT user=u-1 assessment=as-1 institute=invalid"
                        + " reason=assessment_not_in_institute mode=log",
                "LEADERBOARD_NOT_PARTICIPANT user=- assessment=as-1 institute=" + A + " reason=no_user mode=log");
    }

    @Test
    void enforceModeWritesTheSameLineAndRefuses() {
        testOf(A);
        for (String mode : new String[] {"enforce", " Enforce "}) {
            logs.list.clear();
            assertThatThrownBy(() -> access(mode).check(user("STUDENT"), A, TEST, A))
                    .isInstanceOf(VacademyException.class);
            assertThat(lines()).containsExactly(
                    "LEADERBOARD_NOT_PARTICIPANT user=u-1 assessment=as-1 institute=" + A
                            + " reason=not_a_participant mode=enforce");
        }
    }

    @Test
    void aCheckThatCannotBeMadeNeverFailsTheRequestInLogMode() {
        when(registrations.findTopByUserIdAndAssessmentId(anyString(), anyString()))
                .thenThrow(new IllegalStateException("db"));
        assertAnswered(access("log"), user("STUDENT"), A, A);
        assertThat(lines()).containsExactly(
                "Leaderboard check could not be made: IllegalStateException",
                "LEADERBOARD_NOT_PARTICIPANT user=u-1 assessment=as-1 institute=" + A
                        + " reason=check_failed mode=log");
        assertRefused(user("STUDENT"), A, A, "You are not registered for this assessment");
    }

    private LearnerReportController route(LearnerReportService service, LeaderboardAccess rule) {
        LearnerReportController controller = new LearnerReportController();
        ReflectionTestUtils.setField(controller, "learnerReportService", service);
        ReflectionTestUtils.setField(controller, "leaderboardAccess", rule);
        return controller;
    }

    @Test
    void theRouteAsksBeforeItReadsTheLeaderboard() {
        testOf(A);
        CustomUserDetails learner = user("STUDENT");
        LearnerReportService service = mock(LearnerReportService.class);
        assertThatThrownBy(() -> route(service, access).getStudentLeaderboard(learner, A, TEST, A))
                .isInstanceOf(VacademyException.class);
        verifyNoInteractions(service);

        route(service, access("log")).getStudentLeaderboard(learner, A, TEST, A);
        verify(service).getStudentLeaderboard(learner, TEST, A, LeaderboardCaller.OTHER);

        AssessmentUserRegistration registration = registeredAt(A);
        LearnerReportService forParticipant = mock(LearnerReportService.class);
        route(forParticipant, access).getStudentLeaderboard(learner, A, TEST, A);
        verify(forParticipant).getStudentLeaderboard(learner, TEST, A, LeaderboardCaller.learner(registration));
    }

    @Test
    void itSaysWhoAsksInBothModes() {
        testOf(A);
        for (String mode : new String[] {"log", "enforce"}) {
            assertThat(access(mode).check(user("TEACHER"), A, TEST, A)).as(mode).isEqualTo(LeaderboardCaller.STAFF);
        }
        // Answered in log mode only.
        LeaderboardAccess logging = access("log");
        assertThat(logging.check(user("STUDENT"), A, TEST, A)).isEqualTo(LeaderboardCaller.OTHER);
        assertThat(logging.check(user("TEACHER"), B, TEST, A)).isEqualTo(LeaderboardCaller.OTHER);
        assertThat(logging.check(user("TEACHER"), A, TEST, B)).isEqualTo(LeaderboardCaller.OTHER);
        assertThat(logging.check(null, A, TEST, A)).isEqualTo(LeaderboardCaller.OTHER);
        try (MockedStatic<SuperAdminAuthUtil> util = mockStatic(SuperAdminAuthUtil.class)) {
            util.when(() -> SuperAdminAuthUtil.isSuperAdminUserId("u-1")).thenReturn(true);
            assertThat(access.check(user(), null, TEST, B)).isEqualTo(LeaderboardCaller.SUPER_ADMIN);
        }
        // Registered: a learner whatever roles they hold, also when they name another institute.
        AssessmentUserRegistration registration = registeredAt(A);
        for (CustomUserDetails registered : List.of(user("STUDENT"), user("TEACHER"), user())) {
            for (LeaderboardCaller caller : List.of(access.check(registered, A, TEST, A), logging.check(registered, A, TEST, B))) {
                assertThat(caller.kind()).isEqualTo(LeaderboardCaller.Kind.LEARNER);
                assertThat(caller.registration()).isSameAs(registration);
            }
        }
        when(registrations.findTopByUserIdAndAssessmentId(anyString(), anyString()))
                .thenThrow(new IllegalStateException("db"));
        assertThat(logging.check(user("STUDENT"), A, TEST, A)).isEqualTo(LeaderboardCaller.UNKNOWN);
    }
}
