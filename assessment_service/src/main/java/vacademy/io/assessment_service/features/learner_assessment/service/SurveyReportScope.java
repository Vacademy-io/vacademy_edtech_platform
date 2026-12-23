package vacademy.io.assessment_service.features.learner_assessment.service;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import vacademy.io.assessment_service.core.security.AssessmentInstituteGuard;
import vacademy.io.assessment_service.features.assessment.entity.Assessment;
import vacademy.io.assessment_service.features.assessment.entity.AssessmentUserRegistration;
import vacademy.io.assessment_service.features.assessment.entity.StudentAttempt;
import vacademy.io.assessment_service.features.learner_assessment.entity.QuestionWiseMarks;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.exceptions.VacademyException;

import java.util.List;

/**
 * The learner's own survey report ({@code /assessment/survey/student-report}) is the report of a
 * survey. For a test of any other play mode it is a result like the ones of the learner result
 * routes and is answered on their terms: the attempt is the caller's own attempt of that test,
 * its result is not held, and it has ended. The rule decides from the rows the route has loaded
 * and reads nothing; it does not apply to platform super admins.
 *
 * <p>{@code assessment.survey-report-scope.mode} (env ASSESSMENT_SURVEY_REPORT_SCOPE_MODE):
 * {@code off} = no check; {@code log} (default, and any unknown value) = write
 * {@code SURVEY_REPORT_NOT_SURVEY} and answer; {@code enforce} = 403 with the messages of the
 * result routes, whatever the mode of {@link ResultBeforeEnd}. The line carries ids and stored
 * words only, at most once in ten minutes for an attempt and reason. Its {@code reason} says what
 * those terms find: {@code open}, {@code held}, {@code not_ended} or {@code not_own}.
 */
@Slf4j
@Component
public class SurveyReportScope {

    static final String PROPERTY = "assessment.survey-report-scope.mode";
    private static final String ROUTE = "survey";
    private static final String SURVEY = "SURVEY";

    private static final String OPEN = "open";
    private static final String HELD = "held";
    private static final String NOT_ENDED = "not_ended";
    private static final String NOT_OWN = "not_own";

    private final String mode;
    private final ResultBeforeEnd resultBeforeEnd;
    private final ReportRuleLines lines;

    @Autowired
    public SurveyReportScope(@Value("${assessment.survey-report-scope.mode:log}") String mode,
                             ResultBeforeEnd resultBeforeEnd) {
        this(mode, resultBeforeEnd, new ReportRuleLines());
    }

    SurveyReportScope(String mode, ResultBeforeEnd resultBeforeEnd, ReportRuleLines lines) {
        this.mode = ReportRuleLines.mode(mode);
        this.resultBeforeEnd = resultBeforeEnd;
        this.lines = lines;
        log.info("{}={}", PROPERTY, this.mode);
    }

    /**
     * Null when the report is answered; in enforce mode the refusal for a test that is not a
     * survey. {@code rows} are the stored answers the route has loaded for the caller.
     */
    public VacademyException refusal(CustomUserDetails user, String assessmentId, Assessment assessment,
                                     List<QuestionWiseMarks> rows) {
        if (ReportRuleLines.OFF.equals(mode)) {
            return null;
        }
        String reason = OPEN;
        try {
            String playMode = assessment == null ? null : assessment.getPlayMode();
            if (user == null || playMode != null && SURVEY.equalsIgnoreCase(playMode.trim())
                    || AssessmentInstituteGuard.isSuperAdmin(user)) {
                return null;
            }
            // The rows are those of one attempt; were there more, the first that is not open decides.
            StudentAttempt attempt = null;
            for (QuestionWiseMarks row : rows) {
                if (row.getStudentAttempt() != null && row.getStudentAttempt() != attempt) {
                    attempt = row.getStudentAttempt();
                    reason = reason(user, assessmentId, attempt);
                    if (!OPEN.equals(reason)) {
                        break;
                    }
                }
            }
            if (attempt == null) {
                return null;
            }
            line(user, assessmentId, playMode, attempt, reason);
            if (NOT_ENDED.equals(reason)) {
                resultBeforeEnd.note(ROUTE, user, assessmentId, assessment, attempt, mode);
            }
        } catch (RuntimeException e) {
            lines.failed(log, PROPERTY, e);
            return null;
        }
        if (OPEN.equals(reason) || !ReportRuleLines.ENFORCE.equals(mode)) {
            return null;
        }
        return NOT_OWN.equals(reason)
                ? new VacademyException(HttpStatus.FORBIDDEN, "You do not have access to this attempt")
                : ResultBeforeEnd.notReleasedYet();
    }

    /** What the terms of the result routes find for this attempt, in the order those routes ask. */
    private static String reason(CustomUserDetails user, String assessmentId, StudentAttempt attempt) {
        AssessmentUserRegistration registration = attempt.getRegistration();
        Assessment test = registration == null ? null : registration.getAssessment();
        if (test == null || user.getUserId() == null || !user.getUserId().equals(registration.getUserId())
                || !test.getId().equals(assessmentId)) {
            return NOT_OWN;
        }
        if (LearnerReportService.isHeldManualResult(test, attempt)) {
            return HELD;
        }
        return ResultBeforeEnd.ended(attempt) ? OPEN : NOT_ENDED;
    }

    private void line(CustomUserDetails user, String assessmentId, String playMode, StudentAttempt attempt,
                      String reason) {
        if (lines.first(ROUTE, ReportRuleLines.id(attempt.getId()), reason)) {
            log.warn("SURVEY_REPORT_NOT_SURVEY user={} assessment={} play_mode={} attempt_status={}"
                            + " release_status={} mode={} reason={}",
                    ReportRuleLines.id(user.getUserId()), ReportRuleLines.id(assessmentId),
                    ReportRuleLines.word(playMode), ReportRuleLines.word(attempt.getStatus()),
                    ReportRuleLines.word(attempt.getReportReleaseStatus()), mode, reason);
        }
    }
}
