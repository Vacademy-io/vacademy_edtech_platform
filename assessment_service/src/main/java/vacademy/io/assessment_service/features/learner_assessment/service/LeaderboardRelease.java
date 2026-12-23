package vacademy.io.assessment_service.features.learner_assessment.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;
import vacademy.io.assessment_service.core.security.AssessmentInstituteGuard;
import vacademy.io.assessment_service.features.assessment.entity.Assessment;
import vacademy.io.assessment_service.features.assessment.entity.StudentAttempt;
import vacademy.io.assessment_service.features.assessment.service.aireport.ReportOptions;
import vacademy.io.assessment_service.features.assessment.service.aireport.ReportProfileService;
import vacademy.io.common.auth.model.CustomUserDetails;

import java.io.UncheckedIOException;
import java.util.Date;
import java.util.List;
import java.util.function.Supplier;

/**
 * Which attempts a learner's class figures are built from: the leaderboard, the comparison, the
 * option distribution and, in the normal PDF, the averages, the leaderboard, the section figures
 * and the learner's place (rank and percentile). The older layout of the AI report PDF prints the
 * same comparison, and the older layout of the normal PDF the same shares of the options.
 *
 * <p>For a learner they come from attempts that have ended and whose result is not held, by the
 * rule the result routes apply to the caller's own report
 * ({@link LearnerReportService#isHeldManualResult}): an attempt marked {@code PENDING} is held,
 * and a test that keeps results until they are released counts only attempts marked
 * {@code RELEASED}. Staff of the test's institute (on the leaderboard, as
 * {@link LeaderboardAccess} finds them) and platform super admins get the figures of every
 * started attempt, as do the staff screens and jobs, which do not come through here.
 *
 * <p>Figures that come from statements of their own do not follow this rule: in the normal PDF
 * the shares of correct answers per question and the score projected from them
 * ({@code StudentReportAnalyticsService}); the class figures of the newer AI report as PDF, page
 * and data ({@code AiReportDataService}), which takes the place of the normal PDF once an attempt
 * has an analysis; the rank and the number of participants on added profile pages
 * ({@code ReportComposer}); the rank and percentile of the report detail.
 *
 * <p>The rule decides from what the route has loaded. Only the option distribution of an
 * enforced rule costs a read, and only a leaderboard caller who is neither registered nor staff
 * costs one there. When it cannot be decided whose attempts count, every started one does; when
 * the report options of the option distribution cannot be read, it shows nothing. Both are
 * written with {@code reason=unknown}.
 *
 * <p>{@code assessment.leaderboard-release.mode} (env ASSESSMENT_LEADERBOARD_RELEASE_MODE):
 * {@code off} = every started attempt; {@code log} (default, and any unknown value) = the same,
 * and {@code LEADERBOARD_BEFORE_RELEASE} for the first of these that holds: the learner's own
 * attempt has not ended ({@code own_not_ended}), the test's end time is still ahead
 * ({@code window_open}), the test counts attempts marked {@code RELEASED} only
 * ({@code released_only}); {@code enforce} = ended attempts with an open result only. Without a
 * line the figures can still differ, by what no route loads: another learner's attempt that has
 * not ended or is held. The line carries ids and stored words only, at most once in ten minutes
 * for a caller, test, route and reason. The leaderboard loads no attempt of the caller: its line
 * shows none, and is written at most once in ten minutes for a caller and reason, whatever the
 * test.
 */
@Slf4j
@Component
public class LeaderboardRelease {

    static final String PROPERTY = "assessment.leaderboard-release.mode";
    private static final String LEADERBOARD = "leaderboard";
    private static final String OPTION_DISTRIBUTION = "option-distribution";

    /**
     * {@code ended} false = every started attempt. True = ended attempts whose result is open;
     * {@code releasedOnly} then says that the test counts only attempts marked RELEASED.
     */
    public record Rows(boolean ended, boolean releasedOnly) {
        public static final Rows EVERY_STARTED = new Rows(false, false);
    }

    /**
     * What {@link ReportProfileService#hideQuestionWise} needs, in one row for a test that exists:
     * whether its solutions are held, its own report options, and the profile that applies (the
     * linked one, else the default) in the institute {@link ReportInstitute} finds, or in the one
     * the request names when it finds none.
     */
    static final String QUESTION_WISE_SQL = """
            SELECT EXISTS (
            %s) AS held,
                CAST(a.report_options AS TEXT) AS own_options,
                p.id AS profile_id, p.institute_id AS profile_institute, p.updated_at AS profile_version
            FROM assessment a
            LEFT JOIN LATERAL (
                SELECT rp.id, rp.institute_id, rp.updated_at
                FROM assessment_report_profile rp
                LEFT JOIN assessment_report_profile_link l ON l.assessment_id = :assessmentId
                WHERE rp.institute_id = COALESCE(%s, :namedInstitute)
                AND rp.status = 'ACTIVE'
                AND (rp.id = l.profile_id OR (l.profile_id IS NULL AND rp.is_institute_default))
                ORDER BY rp.updated_at DESC
                LIMIT 1
            ) p ON TRUE
            WHERE a.id = :assessmentId
            """.formatted(ReportProfileService.SOLUTIONS_HELD_SQL
                    .replace("id = ?", "id = :assessmentId").replace("days => ?", "days => :examWindowDays"),
            ReportInstitute.FOUND);

    private record QuestionWise(boolean held, String ownOptions, String profileId, String profileInstitute,
                                String profileVersion) {
    }

    private static final ObjectMapper JSON = new ObjectMapper();

    private final String mode;
    private final int examWindowDays;
    private final NamedParameterJdbcTemplate jdbc;
    private final ReportProfileService reportProfileService;
    private final ReportRuleLines lines;
    /** Whether a profile leaves out the question-wise section, by profile id and version. */
    private final Cache<String, Boolean> hiddenByProfile = Caffeine.newBuilder().maximumSize(1_000).build();

    @Autowired
    public LeaderboardRelease(@Value("${assessment.leaderboard-release.mode:log}") String mode,
                              @Value("${assessment.solutions.exam-window-days:30}") int examWindowDays,
                              NamedParameterJdbcTemplate jdbc, ReportProfileService reportProfileService) {
        this(mode, examWindowDays, jdbc, reportProfileService, new ReportRuleLines());
    }

    LeaderboardRelease(String mode, int examWindowDays, NamedParameterJdbcTemplate jdbc,
                       ReportProfileService reportProfileService, ReportRuleLines lines) {
        this.mode = ReportRuleLines.mode(mode);
        this.examWindowDays = examWindowDays;
        this.jdbc = jdbc;
        this.reportProfileService = reportProfileService;
        this.lines = lines;
        log.info("{}={}", PROPERTY, this.mode);
    }

    /**
     * For a route that has loaded the caller's registration and attempt (comparison,
     * option-distribution, pdf, ai-pdf): {@code assessment} is the registration's test.
     */
    public Rows rows(String route, CustomUserDetails user, String assessmentId, Assessment assessment,
                     StudentAttempt attempt) {
        if (ReportRuleLines.OFF.equals(mode)) {
            return Rows.EVERY_STARTED;
        }
        try {
            return AssessmentInstituteGuard.isSuperAdmin(user) ? Rows.EVERY_STARTED
                    : decide(route, user, assessmentId, assessment, attempt);
        } catch (RuntimeException e) {
            lines.failed(log, PROPERTY, e);
            line(route, user, assessmentId, assessment, attempt, "unknown");
            return Rows.EVERY_STARTED;
        }
    }

    /**
     * For the leaderboard, after {@link LeaderboardAccess}. {@code test} reads the test; it is
     * asked only in enforce mode and only for a caller who is neither registered nor staff.
     */
    public Rows leaderboardRows(CustomUserDetails user, String assessmentId, LeaderboardCaller caller,
                                Supplier<Assessment> test) {
        if (ReportRuleLines.OFF.equals(mode)) {
            return Rows.EVERY_STARTED;
        }
        try {
            switch (caller.kind()) {
                case LEARNER -> {
                    return decide(LEADERBOARD, user, assessmentId, caller.registration().getAssessment(), null);
                }
                case OTHER -> {
                    return ReportRuleLines.ENFORCE.equals(mode)
                            ? decide(LEADERBOARD, user, assessmentId, test.get(), null) : Rows.EVERY_STARTED;
                }
                case UNKNOWN -> line(LEADERBOARD, user, assessmentId, null, null, "unknown");
                default -> {
                    // Staff and platform super admins: every started attempt.
                }
            }
        } catch (RuntimeException e) {
            lines.failed(log, PROPERTY, e);
            line(LEADERBOARD, user, assessmentId, null, null, "unknown");
        }
        return Rows.EVERY_STARTED;
    }

    /**
     * Whether the option distribution has nothing to show: the test's solutions are held, or its
     * report options leave out the question-wise section, as
     * {@link ReportProfileService#hideQuestionWise} says. One read; the options of a profile are
     * read again only when the profile has changed. True when it cannot be read.
     */
    public boolean questionWiseHidden(CustomUserDetails user, String assessmentId, String registrationInstitute,
                                      String namedInstitute, Assessment assessment, StudentAttempt attempt) {
        try {
            List<QuestionWise> found = jdbc.query(QUESTION_WISE_SQL,
                    ReportInstitute.parameters(assessmentId, registrationInstitute, namedInstitute)
                            .addValue("examWindowDays", examWindowDays),
                    (rs, i) -> new QuestionWise(rs.getBoolean("held"), rs.getString("own_options"),
                            rs.getString("profile_id"), rs.getString("profile_institute"),
                            rs.getString("profile_version")));
            return !found.isEmpty() && hides(found.get(0));
        } catch (RuntimeException e) {
            lines.failed(log, PROPERTY, e);
            line(OPTION_DISTRIBUTION, user, assessmentId, assessment, attempt, "unknown");
            return true;
        }
    }

    private boolean hides(QuestionWise found) {
        if (found.held()) {
            return true;
        }
        if (found.ownOptions() != null) {
            JsonNode own = json(found.ownOptions());
            // Without a switch of its own the test follows the institute's default.
            if (!ReportOptions.followsInstituteDefault(own)) {
                return !ReportOptions.fromJson(own).showQuestionWise();
            }
        }
        if (found.profileId() == null) {
            return false;
        }
        String key = found.profileId() + "|" + found.profileVersion();
        Boolean known = hiddenByProfile.getIfPresent(key);
        if (known != null) {
            return known;
        }
        ReportProfileService.Profile profile = reportProfileService.getOrThrow(found.profileId(), found.profileInstitute());
        if (profile == null) {
            // Deleted since the statement ran: no profile applies.
            return false;
        }
        boolean hidden = !ReportOptions.fromJson(profile.config().path("report_options")).showQuestionWise();
        hiddenByProfile.put(key, hidden);
        return hidden;
    }

    private static JsonNode json(String stored) {
        try {
            return JSON.readTree(stored);
        } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
            throw new UncheckedIOException(e);
        }
    }

    private Rows decide(String route, CustomUserDetails user, String assessmentId, Assessment assessment,
                        StudentAttempt attempt) {
        // A new attempt carries no release mark: it is held exactly when the test counts released results only.
        boolean releasedOnly = LearnerReportService.isHeldManualResult(assessment, new StudentAttempt());
        Date end = ReportRuleLines.end(assessment);
        String reason = null;
        if (attempt != null && !ResultBeforeEnd.ended(attempt)) {
            reason = "own_not_ended";
        } else if (end != null && !new Date().after(end)) {
            reason = "window_open";
        } else if (releasedOnly) {
            reason = "released_only";
        }
        if (reason != null) {
            line(route, user, assessmentId, assessment, attempt, reason);
        }
        return ReportRuleLines.ENFORCE.equals(mode) ? new Rows(true, releasedOnly) : Rows.EVERY_STARTED;
    }

    private void line(String route, CustomUserDetails user, String assessmentId, Assessment assessment,
                      StudentAttempt attempt, String reason) {
        String userId = ReportRuleLines.id(user == null ? null : user.getUserId());
        if (lines.first(route, userId, attempt == null ? "-" : ReportRuleLines.id(assessmentId), reason)) {
            log.warn("LEADERBOARD_BEFORE_RELEASE route={} user={} assessment={} caller_attempt_status={}"
                            + " caller_release_status={} result_type={} mode={} reason={}",
                    route, userId, ReportRuleLines.id(assessmentId),
                    ReportRuleLines.word(attempt == null ? null : attempt.getStatus()),
                    ReportRuleLines.word(attempt == null ? null : attempt.getReportReleaseStatus()),
                    ReportRuleLines.word(assessment == null ? null : assessment.getResultType()), mode, reason);
        }
    }
}
