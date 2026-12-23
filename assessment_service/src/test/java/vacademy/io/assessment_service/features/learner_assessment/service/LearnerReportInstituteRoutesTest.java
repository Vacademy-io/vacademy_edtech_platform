package vacademy.io.assessment_service.features.learner_assessment.service;

import org.junit.jupiter.api.Test;
import org.springframework.dao.QueryTimeoutException;
import vacademy.io.assessment_service.features.assessment.service.aireport.ReportOptions;
import vacademy.io.assessment_service.features.learner_assessment.dto.ReportBrandingDto;

import java.util.List;
import java.util.TreeSet;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * The institute the learner result routes hand on (report options, profile, branding, queries)
 * with {@code assessment.report-institute.mode} off, log and enforce. Off and in log mode it is
 * the one the request names, as today.
 */
class LearnerReportInstituteRoutesTest extends LearnerReportRoutesSupport {

    /** The routes that use an institute today. */
    private static final List<Route> WITH_AN_INSTITUTE = List.of(DETAIL, COMPARISON, PDF, AI_PDF, AI_HTML, AI_DATA);

    /** The test's institutes, the registration's, the named one (used today), the one enforce uses, the line's reason. */
    private record Case(List<String> testOf, String registered, String named, String enforced, String reason) {
    }

    private static final List<Case> CASES = List.of(
            new Case(List.of(A), A, A, A, null),
            new Case(List.of(A), A, B, A, "registration"),
            // A registration without an institute gets the report it gets today.
            new Case(List.of(A), null, A, A, null),
            new Case(List.of(A), "", A, A, null),
            new Case(List.of(A), null, B, A, "mapping"),
            // A test of two institutes: the learner's own, whichever of the two is named.
            new Case(List.of(A, B), B, A, B, "registration"),
            new Case(List.of(A, B), B, B, B, null),
            new Case(List.of(A, B), null, B, B, null),
            new Case(List.of(A, B), null, C, A, "mapping"),
            // A test without an institute of its own keeps the one named.
            new Case(List.of(), A, B, B, "no_mapping"));

    private static String line(Route route, Case c, String mode) {
        return "REPORT_INSTITUTE_MISMATCH route=" + route + " user=" + USER + " assessment=" + TEST
                + " named_institute=" + c.named() + " report_institute="
                + ("no_mapping".equals(c.reason()) ? "none" : c.enforced()) + " mode=" + mode + " reason=" + c.reason();
    }

    @Test
    void theInstituteEachRouteHandsOn() {
        for (Case c : CASES) {
            classFigures();
            testBelongsTo(c.testOf().toArray(String[]::new));
            ownAttempt(exam(), c.registered(), "ENDED", null);
            for (Route route : WITH_AN_INSTITUTE) {
                String what = route + " " + c;

                forget();
                String off = answer(route, routes("off", "off", "off"), learner, ATTEMPT, c.named());
                List<String> askedOff = asked();
                assertThat(outcome(off)).as("off: " + what).isEqualTo("200");
                assertThat(institutesUsed()).as("off: " + what).containsExactly(c.named());
                assertThat(reads()).as("off: " + what).isZero();
                assertThat(lines.of("REPORT_INSTITUTE_MISMATCH")).as("off: " + what).isEmpty();

                forget();
                assertThat(answer(route, routes("off", "log", "off"), learner, ATTEMPT, c.named()))
                        .as("log: " + what).isEqualTo(off);
                assertThat(asked()).as("log: " + what).isEqualTo(askedOff);
                assertThat(reads()).as("log: " + what).isEqualTo(1);
                assertThat(lines.of("REPORT_INSTITUTE_MISMATCH")).as("log: " + what)
                        .isEqualTo(c.reason() == null ? List.of() : List.of(line(route, c, "log")));

                forget();
                assertThat(outcome(answer(route, routes("off", "enforce", "off"), learner, ATTEMPT, c.named())))
                        .as("enforce: " + what).isEqualTo("200");
                assertThat(institutesUsed()).as("enforce: " + what).containsExactly(c.enforced());
                assertThat(reads()).as("enforce: " + what).isEqualTo(1);
                assertThat(lines.of("REPORT_INSTITUTE_MISMATCH")).as("enforce: " + what)
                        .isEqualTo(c.reason() == null ? List.of() : List.of(line(route, c, "enforce")));
                if (c.enforced().equals(c.named())) {
                    assertThat(asked()).as("enforce: " + what).isEqualTo(askedOff);
                }
            }
        }
    }

    @Test
    void theOptionsOfTheTestsInstituteDecideWhatLeavesTheServer() {
        // The test's institute hides the correct answers, the named one shows everything.
        ReportOptions hides = new ReportOptions(true, true, false, true);
        ownAttempt(exam(), A, "ENDED", null);
        when(profiles.reportOptions(TEST, A)).thenReturn(hides);
        when(profiles.reportOptions(TEST, B)).thenReturn(ReportOptions.ALL);
        when(profiles.hideQuestionWise(TEST, A)).thenReturn(true);
        when(profiles.hideQuestionWise(TEST, B)).thenReturn(false);
        classFigures();

        for (String mode : new String[] {"off", "log"}) {
            forget();
            answer(DETAIL, routes("off", mode, "off"), learner, ATTEMPT, B);
            verify(profiles).reportOptions(TEST, B);
            verify(profiles, never()).reportOptions(TEST, A);
            assertThat(answer(COMPARISON, routes("off", mode, "off"), learner, ATTEMPT, B))
                    .contains("\"question_wise_hidden\":false");
        }
        forget();
        answer(DETAIL, routes("off", "enforce", "off"), learner, ATTEMPT, B);
        verify(profiles).reportOptions(TEST, A);
        verify(profiles, never()).reportOptions(TEST, B);
        assertThat(answer(COMPARISON, routes("off", "enforce", "off"), learner, ATTEMPT, B))
                .contains("\"question_wise_hidden\":true");
    }

    @Test
    void theBrandingOfTheAiReportIsTheTestsInstitutes() {
        ownAttempt(exam(), A, "ENDED", null);
        when(adminCore.getReportBranding(anyString())).thenReturn(ReportBrandingDto.builder().build());
        answer(AI_PDF, routes("off", "log", "off"), learner, ATTEMPT, B);
        verify(adminCore).getReportBranding(B);
        forget();
        answer(AI_PDF, routes("off", "enforce", "off"), learner, ATTEMPT, B);
        verify(adminCore).getReportBranding(A);
        verify(adminCore, never()).getReportBranding(B);
    }

    @Test
    void theOlderAiReportLayoutIsMadeForTheTestsInstituteToo() {
        classFigures();
        ownAttempt(exam(), A, "ENDED", null);
        when(aiPdf.isEnabled()).thenReturn(false);
        for (String mode : MODES) {
            String institute = "enforce".equals(mode) ? A : B;
            forget();
            assertThat(outcome(answer(AI_PDF, routes("off", mode, "off"), learner, ATTEMPT, B))).as(mode).isEqualTo("200");
            verify(profiles).reportOptions(TEST, institute);
            verify(adminCore, atLeastOnce()).getReportBranding(institute);
            verify(attempts).findAssessmentOverviewDetails(TEST, institute);
            assertThat(institutesUsed()).as(mode).containsExactly(institute);
        }
    }

    @Test
    void anAiReportForWhichNoAttemptIsFoundUsesTheTestsInstituteToo() {
        // The caller has no registration: today the route goes on with the analysis stored for them, if any.
        for (String mode : new String[] {"off", "log"}) {
            forget();
            assertThat(outcome(answer(AI_PDF, routes("off", mode, "off"), learner, null, B))).as(mode).isEqualTo("200");
            assertThat(institutesUsed()).as(mode).containsExactly(B);
        }
        assertThat(lines.of("REPORT_INSTITUTE_MISMATCH")).containsExactly("REPORT_INSTITUTE_MISMATCH route=ai-pdf user="
                + USER + " assessment=" + TEST + " named_institute=" + B + " report_institute=" + A
                + " mode=log reason=mapping");
        forget();
        assertThat(outcome(answer(AI_PDF, routes("off", "enforce", "off"), learner, null, B))).isEqualTo("200");
        assertThat(institutesUsed()).containsExactly(A);
        assertThat(reads()).isEqualTo(1);
    }

    @Test
    void theOptionDistributionAndTheAnnotatedCopyUseNoInstituteAndAskNothing() {
        classFigures();
        ownAttempt(exam(), A, "ENDED", null);
        for (Route route : List.of(OPTIONS, ANNOTATED_COPY)) {
            for (String mode : MODES) {
                forget();
                assertThat(outcome(answer(route, routes("off", mode, "off"), learner, ATTEMPT, B))).isEqualTo("200");
                assertThat(institutesUsed()).as(route + " " + mode).isEmpty();
                assertThat(reads()).as(route + " " + mode).isZero();
                assertThat(lines.of("REPORT_INSTITUTE_MISMATCH")).as(route + " " + mode).isEmpty();
            }
        }
    }

    @Test
    void aReadThatFailsLeavesEveryRouteAsItIsToday() {
        classFigures();
        ownAttempt(exam(), A, "ENDED", null);
        for (Route route : WITH_AN_INSTITUTE) {
            readFails = null;
            forget();
            String today = answer(route, routes("off", "off", "off"), learner, ATTEMPT, B);
            List<String> askedToday = asked();
            readFails = new QueryTimeoutException("timeout");
            for (String mode : new String[] {"log", "enforce"}) {
                forget();
                assertThat(answer(route, routes("off", mode, "off"), learner, ATTEMPT, B)).as(mode + " " + route).isEqualTo(today);
                assertThat(asked()).as(mode + " " + route).isEqualTo(askedToday);
                assertThat(institutesUsed()).as(mode + " " + route).isEqualTo(new TreeSet<>(List.of(B)));
                assertThat(lines.of("REPORT_INSTITUTE_MISMATCH")).as(mode + " " + route).containsExactly(
                        "REPORT_INSTITUTE_MISMATCH route=" + route + " user=" + USER + " assessment=" + TEST
                                + " named_institute=" + B + " report_institute=none mode=" + mode + " reason=unknown");
            }
        }
    }

    @Test
    void nothingIsReadForAnAttemptTheSharedCheckRefuses() {
        classFigures();
        ownAttempt(ReportRuleFixtures.assessment(TEST, "EXAM", "MANUAL", null), A, "ENDED", null);
        for (Route route : WITH_AN_INSTITUTE) {
            forget();
            assertThat(answer(route, routes("off", "enforce", "off"), learner, ATTEMPT, B)).as(route.name()).isEqualTo(NOT_RELEASED);
            assertThat(reads()).as(route.name()).isZero();
        }
        // The same request about a released result reads once.
        ownAttempt(ReportRuleFixtures.assessment(TEST, "EXAM", "MANUAL", null), A, "ENDED", "RELEASED");
        for (Route route : WITH_AN_INSTITUTE) {
            forget();
            assertThat(outcome(answer(route, routes("off", "enforce", "off"), learner, ATTEMPT, B))).as(route.name()).isEqualTo("200");
            assertThat(reads()).as(route.name()).isEqualTo(1);
        }
    }

    @Test
    void theInstituteOfTheClassQueriesFollowsTheRule() {
        classFigures();
        ownAttempt(exam(), A, "ENDED", null);
        forget();
        answer(COMPARISON, routes("off", "enforce", "off"), learner, ATTEMPT, B);
        verify(attempts).findAssessmentOverviewDetails(TEST, A);
        verify(attempts).findLeaderBoardForAssessmentAndInstituteId(TEST, A, List.of("ACTIVE"));
        verify(attempts).findParticipantsQuestionOverallDetails(TEST, A, ATTEMPT);
        verify(attempts, never()).findAssessmentOverviewDetails(TEST, B);
        assertThat(releasedQueries()).isEmpty();
        // In log mode they are asked for the institute the request names.
        forget();
        answer(COMPARISON, routes("off", "log", "off"), learner, ATTEMPT, B);
        verify(attempts).findAssessmentOverviewDetails(TEST, B);
        verify(attempts, never()).findAssessmentOverviewDetails(TEST, A);
    }
}
