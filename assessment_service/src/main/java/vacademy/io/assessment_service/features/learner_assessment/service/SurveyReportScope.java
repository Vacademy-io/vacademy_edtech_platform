package vacademy.io.assessment_service.features.learner_assessment.service;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import vacademy.io.assessment_service.core.security.AssessmentInstituteGuard;
import vacademy.io.assessment_service.features.assessment.entity.Assessment;
import vacademy.io.assessment_service.features.assessment.entity.Section;
import vacademy.io.assessment_service.features.assessment.entity.StudentAttempt;
import vacademy.io.assessment_service.features.learner_assessment.entity.QuestionWiseMarks;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.exceptions.VacademyException;

import java.util.List;
import java.util.Objects;

/**
 * The learner's own survey report ({@code /assessment/survey/student-report}) is the report of a
 * survey, built from the stored answers whose section belongs to that survey. The rule decides
 * from the rows the route has loaded (a row comes with its section, the section with its test)
 * and reads nothing; it does not apply to platform super admins.
 *
 * <p>For a test of any play mode it asks, in this order:
 * <ol>
 * <li>Does the section of a row belong to another test? {@code SURVEY_REPORT_OTHER_TEST} says how
 * many do ({@code rows}, {@code reason=other_test}); in enforce mode they are left out of the
 * report. A row without a section stays.
 * <li>Is the play mode another one than {@code SURVEY}? {@code SURVEY_REPORT_NOT_SURVEY} says so
 * ({@code reason=other_play_mode}); in enforce mode the answer is a 403, whatever the state of the
 * attempt and of its result.
 * </ol>
 * A survey is answered in every state of the attempt. When its result is released before the
 * attempt has ended, the line of {@link ResultBeforeEnd} says so
 * ({@code reason=released_not_ended}), unless the switch of that rule is off.
 *
 * <p>{@code assessment.survey-report-scope.mode} (env ASSESSMENT_SURVEY_REPORT_SCOPE_MODE):
 * {@code off} = no check; {@code log} (default, and any unknown value) = write the lines and
 * answer from every row; {@code enforce} = write the same lines, leave rows out and refuse as
 * above. The lines carry ids, counts and stored words only, at most once in ten minutes for an
 * attempt and reason, or for a caller and reason when no attempt is loaded.
 */
@Slf4j
@Component
public class SurveyReportScope {

    static final String PROPERTY = "assessment.survey-report-scope.mode";
    private static final String ROUTE = "survey";
    private static final String SURVEY = "SURVEY";

    private static final String OTHER_TEST = "other_test";
    private static final String OTHER_PLAY_MODE = "other_play_mode";

    /**
     * What the route does: with {@code refusal} null it builds the report of {@code rows}, which
     * may be none; otherwise it refuses.
     */
    public record Decision(VacademyException refusal, List<QuestionWiseMarks> rows) {
    }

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

    /** What the route does with {@code rows}, the stored answers it has loaded for the caller and this test. */
    public Decision decide(CustomUserDetails user, String assessmentId, Assessment assessment,
                           List<QuestionWiseMarks> rows) {
        if (ReportRuleLines.OFF.equals(mode) || user == null || assessment == null
                || AssessmentInstituteGuard.isSuperAdmin(user)) {
            return new Decision(null, rows);
        }
        List<QuestionWiseMarks> kept = rowsOfTheTest(user, assessmentId, assessment, rows);
        return new Decision(refusal(user, assessmentId, assessment, rows), kept);
    }

    /** The rows the report is built from: every row, or in enforce mode those not of another test. */
    private List<QuestionWiseMarks> rowsOfTheTest(CustomUserDetails user, String assessmentId, Assessment assessment,
                                                  List<QuestionWiseMarks> rows) {
        try {
            List<QuestionWiseMarks> kept = rows.stream().filter(row -> !ofAnotherTest(row, assessmentId)).toList();
            if (kept.size() == rows.size()) {
                return rows;
            }
            StudentAttempt attempt = attempt(rows);
            if (lines.first(ROUTE, key(user, attempt), OTHER_TEST)) {
                log.warn("SURVEY_REPORT_OTHER_TEST user={} assessment={} attempt={} play_mode={} rows={} of={} mode={}"
                                + " reason={}",
                        ReportRuleLines.id(user.getUserId()), ReportRuleLines.id(assessmentId),
                        ReportRuleLines.id(attempt == null ? null : attempt.getId()),
                        ReportRuleLines.word(assessment.getPlayMode()), rows.size() - kept.size(), rows.size(), mode,
                        OTHER_TEST);
            }
            return ReportRuleLines.ENFORCE.equals(mode) ? kept : rows;
        } catch (RuntimeException e) {
            lines.failed(log, PROPERTY, e);
            return rows;
        }
    }

    private static boolean ofAnotherTest(QuestionWiseMarks row, String assessmentId) {
        Section section = row.getSection();
        Assessment test = section == null ? null : section.getAssessment();
        return test != null && !test.getId().equals(assessmentId);
    }

    /** Null for a survey; in enforce mode the refusal for a test of another play mode. */
    private VacademyException refusal(CustomUserDetails user, String assessmentId, Assessment assessment,
                                      List<QuestionWiseMarks> rows) {
        try {
            StudentAttempt attempt = attempt(rows);
            String playMode = assessment.getPlayMode();
            if (playMode != null && SURVEY.equalsIgnoreCase(playMode.trim())) {
                if (attempt != null) {
                    resultBeforeEnd.noteReleased(ROUTE, user, assessmentId, assessment, attempt, mode);
                }
                return null;
            }
            if (lines.first(ROUTE, key(user, attempt), OTHER_PLAY_MODE)) {
                log.warn("SURVEY_REPORT_NOT_SURVEY user={} assessment={} play_mode={} attempt_status={}"
                                + " release_status={} mode={} reason={}",
                        ReportRuleLines.id(user.getUserId()), ReportRuleLines.id(assessmentId),
                        ReportRuleLines.word(playMode),
                        ReportRuleLines.word(attempt == null ? null : attempt.getStatus()),
                        ReportRuleLines.word(attempt == null ? null : attempt.getReportReleaseStatus()), mode,
                        OTHER_PLAY_MODE);
            }
        } catch (RuntimeException e) {
            lines.failed(log, PROPERTY, e);
            return null;
        }
        return ReportRuleLines.ENFORCE.equals(mode)
                ? new VacademyException(HttpStatus.FORBIDDEN, "This report is available for surveys only") : null;
    }

    /** The attempt the report is about, as the route takes it: that of the first row that has one. */
    private static StudentAttempt attempt(List<QuestionWiseMarks> rows) {
        return rows.stream().map(QuestionWiseMarks::getStudentAttempt).filter(Objects::nonNull).findFirst().orElse(null);
    }

    /** What a line is counted by: the attempt, or the caller when no attempt is loaded. */
    private static String key(CustomUserDetails user, StudentAttempt attempt) {
        return attempt == null ? "user " + ReportRuleLines.id(user.getUserId()) : ReportRuleLines.id(attempt.getId());
    }
}
