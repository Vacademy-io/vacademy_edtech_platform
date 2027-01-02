package vacademy.io.assessment_service.features.learner_assessment.service;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;
import vacademy.io.assessment_service.core.security.AssessmentInstituteGuard;
import vacademy.io.assessment_service.features.assessment.entity.AssessmentUserRegistration;
import vacademy.io.assessment_service.features.assessment.service.aireport.ReportProfileService;
import vacademy.io.assessment_service.features.assessment.service.aireport.ReportSettings;
import vacademy.io.common.auth.model.CustomUserDetails;

import java.sql.Types;

/**
 * The institute a learner's report is made for: its report options, report profile and branding,
 * and the institute condition of the route's queries; and what a report shows when its settings
 * cannot be read.
 *
 * <p>It is the institute of the learner's registration when the test is mapped to it; else the
 * test's own. A test mapped to one institute has that one. For a test mapped to several it is the
 * one the request names when that is one of them, and otherwise the first row the database
 * returns, which is the pick of {@code ReportProfileService.reportOptions(String)}. A test mapped
 * to none keeps the institute the request names. One read finds it; a named institute that does
 * not have the form of an id is no part of that read. When the read fails, the institute the
 * request names is kept. The rule does not apply to platform super admins.
 *
 * <p>{@code assessment.report-institute.mode} (env ASSESSMENT_REPORT_INSTITUTE_MODE):
 * {@code off} = the institute the request names, no read; {@code log} (default, and any unknown
 * value) = the same, and a {@code REPORT_INSTITUTE_MISMATCH} line; {@code enforce} = the institute
 * the rule finds, with its report settings read through {@link ReportSettings}: options that cannot
 * be read show nothing per question, and the older report layouts follow the settings too.
 *
 * <p>The line carries ids only, at most once in ten minutes for a caller, test, route and reason
 * (for a caller, route and reason when the route has loaded no registration). Its {@code reason}
 * is where another institute than the named one was found, {@code registration} or
 * {@code mapping}; {@code named_own} when the request decides because it names one of several
 * institutes of the test and the registration names none of them; {@code no_mapping} or
 * {@code unknown} (the read failed) when none was found; and, in enforce mode,
 * {@code settings_unknown} when a report leaves something out because its settings were not read.
 */
@Slf4j
@Component
public class ReportInstitute {

    static final String PROPERTY = "assessment.report-institute.mode";

    /**
     * The institute the rule finds, or null, as an expression. Each part runs only when those before
     * it find no row. The mappings are indexed by their institute, not by their test
     * ({@code idx_aim_institute}): the first two parts can look for the test among the mappings of one
     * institute, the last one has no index to use.
     */
    static final String FOUND = """
            COALESCE(
                (SELECT aim.institute_id FROM assessment_institute_mapping aim
                 WHERE aim.institute_id = :registrationInstitute AND aim.assessment_id = :assessmentId LIMIT 1),
                (SELECT aim.institute_id FROM assessment_institute_mapping aim
                 WHERE aim.institute_id = :namedInstitute AND aim.assessment_id = :assessmentId LIMIT 1),
                (SELECT aim.institute_id FROM assessment_institute_mapping aim
                 WHERE aim.assessment_id = :assessmentId LIMIT 1))""";

    /**
     * The institute, and whether the request chose it among several of the test: it is the named one
     * and not the registration's, and the test is mapped to another one too. The last is asked only
     * when the first two hold; it has no index to use.
     */
    static final String SQL = """
            WITH report AS MATERIALIZED (SELECT %s AS institute_id)
            SELECT report.institute_id,
                CASE WHEN report.institute_id = :namedInstitute
                        AND report.institute_id IS DISTINCT FROM :registrationInstitute
                    THEN EXISTS (SELECT 1 FROM assessment_institute_mapping aim
                        WHERE aim.assessment_id = :assessmentId AND aim.institute_id <> :namedInstitute)
                    ELSE FALSE END AS chosen_by_request
            FROM report
            """.formatted(FOUND);

    /** The row of {@link #SQL}. */
    private record Row(String institute, boolean chosenByRequest) {
    }

    /**
     * What a route goes on with: the institute, and the report settings of a request the rule
     * applies to. {@code settings} is null in off and log mode and for platform super admins; the
     * report then reads its settings itself, and shows everything when it cannot.
     */
    public record Report(String institute, ReportSettings settings) {
    }

    private final String mode;
    private final NamedParameterJdbcTemplate jdbc;
    private final ReportProfileService reportProfileService;
    private final ReportRuleLines lines;

    @Autowired
    public ReportInstitute(@Value("${assessment.report-institute.mode:log}") String mode,
                           NamedParameterJdbcTemplate jdbc, ReportProfileService reportProfileService) {
        this(mode, jdbc, reportProfileService, new ReportRuleLines());
    }

    ReportInstitute(String mode, NamedParameterJdbcTemplate jdbc, ReportProfileService reportProfileService,
                    ReportRuleLines lines) {
        this.mode = ReportRuleLines.mode(mode);
        this.jdbc = jdbc;
        this.reportProfileService = reportProfileService;
        this.lines = lines;
        log.info("{}={}", PROPERTY, this.mode);
    }

    /**
     * What the route goes on with. {@code registration} is the caller's registration for the test,
     * or null when the route has loaded none.
     */
    public Report resolve(String route, CustomUserDetails user, String assessmentId,
                          AssessmentUserRegistration registration, String namedInstitute) {
        if (ReportRuleLines.OFF.equals(mode)) {
            return new Report(namedInstitute, null);
        }
        String registrationInstitute = registration == null ? null : registration.getInstituteId();
        Row found;
        try {
            if (user == null || AssessmentInstituteGuard.isSuperAdmin(user)) {
                return new Report(namedInstitute, null);
            }
            found = jdbc.queryForObject(SQL, parameters(assessmentId, registrationInstitute, namedInstitute),
                    (rs, i) -> new Row(rs.getString("institute_id"), rs.getBoolean("chosen_by_request")));
        } catch (RuntimeException e) {
            lines.failed(log, PROPERTY, e);
            found = null;
        }
        String institute = found == null ? null : found.institute();
        String reason = reason(found, registrationInstitute, namedInstitute);
        if (reason != null) {
            line(route, user, assessmentId, registration, namedInstitute, institute, reason);
        }
        if (!ReportRuleLines.ENFORCE.equals(mode)) {
            return new Report(namedInstitute, null);
        }
        String made = institute == null ? namedInstitute : institute;
        return new Report(made, new ReportSettings(reportProfileService, assessmentId, made, found != null, e -> {
            lines.failed(log, PROPERTY, e);
            line(route, user, assessmentId, registration, namedInstitute, institute, "settings_unknown");
        }));
    }

    /** The reason in the line; null when the request names the institute the rule finds by itself. */
    private static String reason(Row found, String registrationInstitute, String namedInstitute) {
        if (found == null) {
            return "unknown";
        }
        if (found.institute() == null) {
            return "no_mapping";
        }
        if (found.institute().equals(namedInstitute)) {
            return found.chosenByRequest() ? "named_own" : null;
        }
        return found.institute().equals(registrationInstitute) ? "registration" : "mapping";
    }

    /** The parameters of {@link #FOUND}. A named institute that does not have the form of an id is left out. */
    static MapSqlParameterSource parameters(String assessmentId, String registrationInstitute, String namedInstitute) {
        return new MapSqlParameterSource()
                .addValue("assessmentId", assessmentId, Types.VARCHAR)
                .addValue("registrationInstitute", registrationInstitute, Types.VARCHAR)
                .addValue("namedInstitute", ReportRuleLines.isId(namedInstitute) ? namedInstitute : null, Types.VARCHAR);
    }

    private void line(String route, CustomUserDetails user, String assessmentId, AssessmentUserRegistration registration,
                      String namedInstitute, String reportInstitute, String reason) {
        String userId = ReportRuleLines.id(user.getUserId());
        if (lines.first(route, userId, registration == null ? "-" : ReportRuleLines.id(assessmentId), reason)) {
            log.warn("REPORT_INSTITUTE_MISMATCH route={} user={} assessment={} named_institute={}"
                            + " report_institute={} mode={} reason={}",
                    route, userId, ReportRuleLines.id(assessmentId), ReportRuleLines.id(namedInstitute),
                    reportInstitute == null ? "none" : ReportRuleLines.id(reportInstitute), mode, reason);
        }
    }
}
