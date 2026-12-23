package vacademy.io.assessment_service.features.learner_assessment.service;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import vacademy.io.assessment_service.core.security.AssessmentInstituteGuard;
import vacademy.io.assessment_service.features.assessment.entity.Assessment;
import vacademy.io.assessment_service.features.assessment.entity.StudentAttempt;
import vacademy.io.assessment_service.features.assessment.enums.ReleaseResultStatusEnum;
import vacademy.io.assessment_service.features.learner_assessment.enums.AssessmentAttemptEnum;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.exceptions.VacademyException;

import java.util.Date;

/**
 * A learner's result routes answer about an attempt that has ended, and about one that has not
 * when staff have released its result. This rule runs after the shared check of those routes (own
 * attempt, result not held) and looks at the attempt's status and release mark only; it reads
 * nothing. Every play mode follows it; platform super admins do not.
 *
 * <p>{@code assessment.result-before-end.mode} (env ASSESSMENT_RESULT_BEFORE_END_MODE):
 * {@code off} = no check; {@code log} (default, and any unknown value) = write
 * {@code RESULT_BEFORE_END} for an attempt that has not ended, and answer; {@code enforce} = write
 * the same line, and answer only when its {@code reason} is {@code released_not_ended}, else 403
 * with the message of a result that is not released yet. The line carries ids and stored words
 * only, at most once in ten minutes for an attempt, route and reason. The {@code reason} is
 * {@code released_not_ended} when the attempt is marked {@code RELEASED}; without that mark it is
 * {@code past_end} when the test's own end time has passed (an attempt that was not handed in)
 * and {@code not_ended} otherwise.
 *
 * <p>The question list of a test follows the same switch and writes the same line, for a caller
 * without an attempt: see {@link QuestionsBeforeStart}.
 */
@Slf4j
@Component
public class ResultBeforeEnd {

    static final String PROPERTY = "assessment.result-before-end.mode";

    private static final String RELEASED_NOT_ENDED = "released_not_ended";
    private static final String PAST_END = "past_end";
    private static final String NOT_ENDED = "not_ended";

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
     * Null when the route goes on; in enforce mode the refusal for an attempt that has not ended
     * and whose result is not released. {@code route} is one of detail, comparison,
     * option-distribution, pdf, ai-pdf, ai-html, ai-data, annotated-copy.
     */
    public VacademyException refusal(String route, CustomUserDetails user, String assessmentId,
                                     Assessment assessment, StudentAttempt attempt) {
        if (ReportRuleLines.OFF.equals(mode)) {
            return null;
        }
        String reason;
        try {
            if (user == null || attempt == null || ended(attempt) || AssessmentInstituteGuard.isSuperAdmin(user)) {
                return null;
            }
            reason = reason(assessment, attempt);
            line(route, user, assessmentId, assessment, attempt, mode, reason);
        } catch (RuntimeException e) {
            lines.failed(log, PROPERTY, e);
            return null;
        }
        return ReportRuleLines.ENFORCE.equals(mode) && !RELEASED_NOT_ENDED.equals(reason)
                ? new VacademyException(HttpStatus.FORBIDDEN, "Result has not been released yet") : null;
    }

    /**
     * Writes this rule's line for the survey report of a survey ({@link SurveyReportScope}), which
     * decides by a switch of its own and answers in every state of the attempt: only a result
     * released before the attempt has ended is written. {@code routeMode} is the mode of that
     * switch. Nothing is written while this rule is off.
     */
    void noteReleased(String route, CustomUserDetails user, String assessmentId, Assessment assessment,
                      StudentAttempt attempt, String routeMode) {
        if (!ReportRuleLines.OFF.equals(mode) && !ended(attempt) && released(attempt)) {
            line(route, user, assessmentId, assessment, attempt, routeMode, RELEASED_NOT_ENDED);
        }
    }

    /** The value of the switch, for {@link QuestionsBeforeStart}. */
    String mode() {
        return mode;
    }

    /**
     * Writes this rule's line for {@link QuestionsBeforeStart}, which looked for an attempt of the
     * caller and found none or could not look: at most once in ten minutes for a caller, route and reason.
     */
    void noteWithoutAttempt(String route, CustomUserDetails user, Assessment assessment, String reason) {
        line(route, user, assessment == null ? null : assessment.getId(), assessment, null, mode, reason);
    }

    /** Writes that this rule could not be decided. */
    void noteFailed(RuntimeException e) {
        lines.failed(log, PROPERTY, e);
    }

    static boolean ended(StudentAttempt attempt) {
        return AssessmentAttemptEnum.ENDED.name().equals(attempt.getStatus());
    }

    static boolean released(StudentAttempt attempt) {
        return ReleaseResultStatusEnum.RELEASED.name().equals(attempt.getReportReleaseStatus());
    }

    /** Why an attempt that has not ended is written. */
    private static String reason(Assessment assessment, StudentAttempt attempt) {
        if (released(attempt)) {
            return RELEASED_NOT_ENDED;
        }
        Date end = ReportRuleLines.end(assessment);
        return end != null && new Date().after(end) ? PAST_END : NOT_ENDED;
    }

    /** {@code attempt} is null when the caller has none; the line is then counted by the caller. */
    private void line(String route, CustomUserDetails user, String assessmentId, Assessment assessment,
                      StudentAttempt attempt, String shownMode, String reason) {
        String userId = ReportRuleLines.id(user.getUserId());
        String attemptId = ReportRuleLines.id(attempt == null ? null : attempt.getId());
        if (lines.first(route, attempt == null ? userId : attemptId, reason)) {
            log.warn("RESULT_BEFORE_END route={} user={} assessment={} attempt={} attempt_status={}"
                            + " release_status={} result_type={} play_mode={} mode={} reason={}",
                    route, userId, ReportRuleLines.id(assessmentId), attemptId,
                    ReportRuleLines.word(attempt == null ? null : attempt.getStatus()),
                    ReportRuleLines.word(attempt == null ? null : attempt.getReportReleaseStatus()),
                    ReportRuleLines.word(assessment == null ? null : assessment.getResultType()),
                    ReportRuleLines.word(assessment == null ? null : assessment.getPlayMode()), shownMode, reason);
        }
    }
}
