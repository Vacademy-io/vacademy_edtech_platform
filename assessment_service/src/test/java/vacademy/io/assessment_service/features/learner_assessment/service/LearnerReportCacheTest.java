package vacademy.io.assessment_service.features.learner_assessment.service;

import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.core.env.MapPropertySource;
import vacademy.io.assessment_service.core.config.CacheConfiguration;
import vacademy.io.assessment_service.features.assessment.entity.Assessment;
import vacademy.io.assessment_service.features.learner_assessment.controller.LearnerReportController;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.nullable;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * The comparison cache as Spring builds it around the service, with the switches given as the
 * service reads them. Off and in log mode a comparison is kept as today, by test and attempt; the
 * figures of ended attempts are kept apart from those, by test, attempt, institute and release
 * flag, and an empty comparison of theirs is not kept.
 */
class LearnerReportCacheTest extends LearnerReportRoutesSupport {

    private AnnotationConfigApplicationContext started(String resultBeforeEnd, String reportInstitute, String leaderboardRelease) {
        AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext();
        context.getEnvironment().getPropertySources().addFirst(new MapPropertySource("switches", Map.of(
                "assessment.result-before-end.mode", resultBeforeEnd,
                "assessment.report-institute.mode", reportInstitute,
                "assessment.leaderboard-release.mode", leaderboardRelease)));
        for (Object collaborator : List.of(attempts, registrations, mappings, participants, assessments, sections, marks,
                layouts, pdfRender, aiHtml, aiPdf, profiles, files, adminCore, questionMappings, released, jdbc)) {
            context.getBeanFactory().registerSingleton("mock" + System.identityHashCode(collaborator), collaborator);
        }
        context.register(CacheConfiguration.class, ResultBeforeEnd.class, ReportInstitute.class, LeaderboardRelease.class,
                LearnerReportService.class);
        context.refresh();
        return context;
    }

    private LearnerReportController cachedRoutes(AnnotationConfigApplicationContext context) {
        return routes(context.getBean(LearnerReportService.class));
    }

    private int overviewQueries() {
        return (int) asked().stream().filter(call -> call.startsWith("attempts.findAssessmentOverviewDetails")).count();
    }

    @Test
    void offAndInLogModeAComparisonIsKeptByTestAndAttemptAsToday() {
        classFigures();
        ownAttempt(exam(), A, "ENDED", null);
        for (String mode : new String[] {"off", "log"}) {
            try (AnnotationConfigApplicationContext context = started(mode, mode, mode)) {
                LearnerReportController routes = cachedRoutes(context);
                forget();
                String first = answer(COMPARISON, routes);
                assertThat(first).contains("\"total_participants\":" + EVERY_STARTED);
                assertThat(answer(COMPARISON, routes)).isEqualTo(first);
                assertThat(answer(COMPARISON, routes, learner, ATTEMPT, B)).isEqualTo(first);
                assertThat(overviewQueries()).as(mode).isEqualTo(1);
                // The option distribution was worked out once, inside the comparison.
                answer(OPTIONS, routes);
                verify(marks, times(1)).findOptionResponsesByAssessmentId(TEST);
                assertThat(releasedQueries()).as(mode).isEmpty();
            }
        }
    }

    @Test
    void anEmptyComparisonStaysForEveryCallerTodayAndIsNotKeptOnceEnforced() {
        classFigures();
        ownAttempt(exam(), A, "ENDED", null);
        // The queries find nobody in an institute the test is not of.
        when(attempts.findParticipantsQuestionOverallDetails(TEST, B, ATTEMPT)).thenReturn(null);
        when(released.findParticipantsQuestionOverallDetails(TEST, B, ATTEMPT, false)).thenReturn(null);
        for (String mode : new String[] {"off", "log"}) {
            try (AnnotationConfigApplicationContext context = started(mode, mode, mode)) {
                LearnerReportController routes = cachedRoutes(context);
                assertThat(answer(COMPARISON, routes, learner, ATTEMPT, B)).as(mode).isEqualTo("200 null");
                assertThat(answer(COMPARISON, routes)).as(mode).isEqualTo("200 null");
            }
        }
        // Only the class-figures rule enforced: the empty answer is not kept, and the test's own institute has its entry.
        try (AnnotationConfigApplicationContext context = started("log", "log", "enforce")) {
            LearnerReportController routes = cachedRoutes(context);
            assertThat(answer(COMPARISON, routes, learner, ATTEMPT, B)).isEqualTo("200 null");
            assertThat(answer(COMPARISON, routes)).contains("\"total_participants\":" + ENDED_OPEN);
            when(released.findParticipantsQuestionOverallDetails(TEST, B, ATTEMPT, false))
                    .thenAnswer(call -> released.findParticipantsQuestionOverallDetails(TEST, A, ATTEMPT, false));
            assertThat(answer(COMPARISON, routes, learner, ATTEMPT, B)).contains("\"total_participants\":" + ENDED_OPEN);
        }
        // The institute rule enforced: no request reaches the queries with an institute the test is not of.
        when(attempts.findParticipantsQuestionOverallDetails(TEST, B, ATTEMPT)).thenReturn(null);
        try (AnnotationConfigApplicationContext context = started("log", "enforce", "log")) {
            LearnerReportController routes = cachedRoutes(context);
            forget();
            assertThat(answer(COMPARISON, routes, learner, ATTEMPT, B)).contains("\"total_participants\":" + EVERY_STARTED);
            assertThat(answer(COMPARISON, routes)).contains("\"total_participants\":" + EVERY_STARTED);
            assertThat(institutesUsed()).containsExactly(A);
        }
    }

    @Test
    void theFiguresOfEndedAttemptsAreKeptApartFromTodays() {
        classFigures();
        ownAttempt(exam(), A, "ENDED", null);
        try (AnnotationConfigApplicationContext context = started("enforce", "enforce", "enforce")) {
            LearnerReportService service = context.getBean(LearnerReportService.class);
            LearnerReportController routes = routes(service);
            // What a staff screen or job has worked out does not answer the learner, nor the other way round.
            assertThat(service.buildComparisonData(USER, TEST, ATTEMPT, A).getTotalParticipants()).isEqualTo(EVERY_STARTED);
            assertThat(answer(COMPARISON, routes)).contains("\"total_participants\":" + ENDED_OPEN);
            assertThat(service.buildComparisonData(USER, TEST, ATTEMPT, A).getTotalParticipants()).isEqualTo(EVERY_STARTED);
            assertThat(service.computeOptionDistribution(TEST).get("q-1").get("o-1")).isEqualTo(firstOptionShare(EVERY_STARTED));
            assertThat(answer(OPTIONS, routes)).contains("\"o-1\":" + firstOptionShare(ENDED_OPEN));
            // Each was worked out once.
            forget();
            for (int i = 0; i < 5; i++) {
                answer(COMPARISON, routes);
                answer(OPTIONS, routes);
            }
            verify(released, never()).findAssessmentOverviewDetails(anyString(), nullable(String.class), anyBoolean());
            verify(released, never()).findOptionResponsesByAssessmentId(anyString(), anyBoolean());
            assertThat(overviewQueries()).isZero();
        }
    }

    @Test
    void theInstituteIsPartOfTheKey() {
        classFigures();
        ownAttempt(exam(), A, "ENDED", null);
        // A test of two institutes, asked for as the request names them: the class in the second is smaller.
        testBelongsTo(A, B);
        when(released.findAssessmentOverviewDetails(TEST, B, false)).thenReturn(overview(ENDED_RELEASED));
        when(released.findLeaderBoardForAssessmentAndInstituteId(TEST, B, List.of("ACTIVE"), false)).thenReturn(board(ENDED_RELEASED));
        String three = "\"total_participants\":" + ENDED_OPEN;
        String two = "\"total_participants\":" + ENDED_RELEASED;
        try (AnnotationConfigApplicationContext context = started("log", "log", "enforce")) {
            LearnerReportController routes = cachedRoutes(context);
            for (int i = 0; i < 2; i++) {
                assertThat(answer(COMPARISON, routes)).contains(three).doesNotContain(two);
                assertThat(answer(COMPARISON, routes, learner, ATTEMPT, B)).contains(two).doesNotContain(three);
            }
            // Each class was worked out once.
            verify(released, times(1)).findAssessmentOverviewDetails(TEST, A, false);
            verify(released, times(1)).findAssessmentOverviewDetails(TEST, B, false);
        }
    }

    @Test
    void theReleaseFlagIsPartOfTheKey() {
        classFigures();
        try (AnnotationConfigApplicationContext context = started("enforce", "enforce", "enforce")) {
            LearnerReportController routes = cachedRoutes(context);
            // Before the end of a release-after-end test only released attempts count, after it every ended one.
            Assessment running = ReportRuleFixtures.assessment(TEST, "EXAM", "AUTO_AFTER_ASSESSMENT_END", ReportRuleFixtures.NEXT_WEEK);
            ownAttempt(running, A, "ENDED", "RELEASED");
            assertThat(answer(COMPARISON, routes)).contains("\"total_participants\":" + ENDED_RELEASED);
            assertThat(answer(OPTIONS, routes)).contains("\"o-1\":" + firstOptionShare(ENDED_RELEASED));
            Assessment over = ReportRuleFixtures.assessment(TEST, "EXAM", "AUTO_AFTER_ASSESSMENT_END", ReportRuleFixtures.LAST_WEEK);
            ownAttempt(over, A, "ENDED", "RELEASED");
            assertThat(answer(COMPARISON, routes)).contains("\"total_participants\":" + ENDED_OPEN);
            assertThat(answer(OPTIONS, routes)).contains("\"o-1\":" + firstOptionShare(ENDED_OPEN));
        }
    }
}
