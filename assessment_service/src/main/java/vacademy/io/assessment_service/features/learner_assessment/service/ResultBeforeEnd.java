package vacademy.io.assessment_service.features.learner_assessment.service;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import vacademy.io.assessment_service.core.security.AssessmentInstituteGuard;
import vacademy.io.assessment_service.features.assessment.entity.Assessment;
import vacademy.io.assessment_service.features.assessment.entity.StudentAttempt;
import vacademy.io.assessment_service.features.learner_assessment.enums.AssessmentAttemptEnum;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.exceptions.VacademyException;

import java.util.Date;

/**
 * A learner's result routes answer about an attempt that has ended. This rule runs after the
 * shared check of those routes (own attempt, result not held) and looks at the attempt's status
 * only; it reads nothing. Every play mode follows it; platform super admins do not.
 *
 * <p>{@code assessment.result-before-end.mode} (env ASSESSMENT_RESULT_BEFORE_END_MODE):
 * {@code off} = no check; {@code log} (default, and any unknown value) = write
 * {@code RESULT_BEFORE_END} and answer; {@code enforce} = 403 with the message of a result that
 * is not released yet. The line carries ids and stored words only, at most once in ten minutes
 * for an attempt, route and reason. Its {@code reason} is {@code past_end} when the test's own
 * end time has passed (an attempt that was not handed in) and {@code not_ended} otherwise.
 */
@Slf4j
@Component
public class ResultBeforeEnd {

    static final String PROPERTY = "assessment.result-before-end.mode";

    private final String mode;
    private final ReportRuleLines lines;

    @Autowired
    public ResultBeforeEnd(@Value("${assessment.result-before-end.mode:log}") String mode) {
        this(mode, new ReportRuleLines());
    }

    ResultBeforeEnd(String mode, ReportRuleLines lines) {
        this.mode = ReportRuleLines.mode(mode);
        this.lines = lines;
        log.info("{}={}", PROPERTY, this.mode);
    }

    /**
     * Null when the route goes on; in enforce mode the refusal for an attempt that has not ended.
     * {@code route} is one of detail, comparison, option-distribution, pdf, ai-pdf, ai-html,
     * ai-data, annotated-copy.
     */
    public VacademyException refusal(String route, CustomUserDetails user, String assessmentId,
                                     Assessment assessment, StudentAttempt attempt) {
        if (ReportRuleLines.OFF.equals(mode)) {
            return null;
        }
        try {
            if (user == null || attempt == null || ended(attempt) || AssessmentInstituteGuard.isSuperAdmin(user)) {
                return null;
            }
            line(route, user, assessmentId, assessment, attempt, mode);
        } catch (RuntimeException e) {
            lines.failed(log, PROPERTY, e);
            return null;
        }
        return ReportRuleLines.ENFORCE.equals(mode) ? notReleasedYet() : null;
    }

    /**
     * Writes this rule's line for a route that decides by a switch of its own: the survey report
     * ({@link SurveyReportScope}). {@code routeMode} is the mode of that switch, so the line says
     * what the route did. Nothing is refused here, and nothing is written while this rule is off.
     */
    void note(String route, CustomUserDetails user, String assessmentId, Assessment assessment,
              StudentAttempt attempt, String routeMode) {
        if (!ReportRuleLines.OFF.equals(mode)) {
            line(route, user, assessmentId, assessment, attempt, routeMode);
        }
    }

    static boolean ended(StudentAttempt attempt) {
        return AssessmentAttemptEnum.ENDED.name().equals(attempt.getStatus());
    }

    /** The refusal the result routes give for a result that is held. */
    static VacademyException notReleasedYet() {
        return new VacademyException(HttpStatus.FORBIDDEN, "Result has not been released yet");
    }

    private void line(String route, CustomUserDetails user, String assessmentId, Assessment assessment,
                      StudentAttempt attempt, String shownMode) {
        Date end = ReportRuleLines.end(assessment);
        String reason = end != null && new Date().after(end) ? "past_end" : "not_ended";
        if (lines.first(route, ReportRuleLines.id(attempt.getId()), reason)) {
            log.warn("RESULT_BEFORE_END route={} user={} assessment={} attempt={} attempt_status={}"
                            + " release_status={} result_type={} play_mode={} mode={} reason={}",
                    route, ReportRuleLines.id(user.getUserId()), ReportRuleLines.id(assessmentId),
                    ReportRuleLines.id(attempt.getId()), ReportRuleLines.word(attempt.getStatus()),
                    ReportRuleLines.word(attempt.getReportReleaseStatus()),
                    ReportRuleLines.word(assessment == null ? null : assessment.getResultType()),
                    ReportRuleLines.word(assessment == null ? null : assessment.getPlayMode()), shownMode, reason);
        }
    }
}
