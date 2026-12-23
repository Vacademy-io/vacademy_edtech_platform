package vacademy.io.assessment_service.features.learner_assessment.service;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;
import vacademy.io.assessment_service.core.security.AssessmentInstituteGuard;
import vacademy.io.assessment_service.features.assessment.entity.AssessmentUserRegistration;
import vacademy.io.common.auth.model.CustomUserDetails;

import java.sql.Types;

/**
 * The institute a learner's report is made for: its report options, report profile and branding,
 * and the institute condition of the route's queries.
 *
 * <p>It is the institute of the learner's registration when the test is mapped to it; else the
 * test's own. A test mapped to one institute has that one. For a test mapped to several it is the
 * one the request names when that is one of them, and otherwise the first row the database
 * returns, which is the pick of {@code ReportProfileService.reportOptions(String)}. A test mapped
 * to none keeps the institute the request names. One read finds it. A read that fails changes
 * nothing. The rule does not apply to platform super admins.
 *
 * <p>{@code assessment.report-institute.mode} (env ASSESSMENT_REPORT_INSTITUTE_MODE):
 * {@code off} = the institute the request names, no read; {@code log} (default, and any unknown
 * value) = the same, and {@code REPORT_INSTITUTE_MISMATCH} when the rule finds another one;
 * {@code enforce} = the institute the rule finds. The line carries ids only, at most once in ten
 * minutes for a caller, test, route and reason (for a caller, route and reason when the route has
 * loaded no registration). Its {@code reason} says where the institute was found:
 * {@code registration} or {@code mapping}; or why there is none: {@code no_mapping} or
 * {@code unknown} (the read failed), both of which keep the institute the request names.
 */
@Slf4j
@Component
public class ReportInstitute {

    static final String PROPERTY = "assessment.report-institute.mode";

    /**
     * The institute the rule finds, or null, as an expression. The first two parts are probes of
     * the institute index; the last one reads the mappings without an index and runs only when
     * neither finds a row.
     */
    static final String FOUND = """
            COALESCE(
                (SELECT aim.institute_id FROM assessment_institute_mapping aim
                 WHERE aim.institute_id = :registrationInstitute AND aim.assessment_id = :assessmentId LIMIT 1),
                (SELECT aim.institute_id FROM assessment_institute_mapping aim
                 WHERE aim.institute_id = :namedInstitute AND aim.assessment_id = :assessmentId LIMIT 1),
                (SELECT aim.institute_id FROM assessment_institute_mapping aim
                 WHERE aim.assessment_id = :assessmentId LIMIT 1))""";

    static final String SQL = "SELECT " + FOUND + " AS institute_id";

    private final String mode;
    private final NamedParameterJdbcTemplate jdbc;
    private final ReportRuleLines lines;

    @Autowired
    public ReportInstitute(@Value("${assessment.report-institute.mode:log}") String mode,
                           NamedParameterJdbcTemplate jdbc) {
        this(mode, jdbc, new ReportRuleLines());
    }

    ReportInstitute(String mode, NamedParameterJdbcTemplate jdbc, ReportRuleLines lines) {
        this.mode = ReportRuleLines.mode(mode);
        this.jdbc = jdbc;
        this.lines = lines;
        log.info("{}={}", PROPERTY, this.mode);
    }

    /**
     * The institute the route goes on with. {@code registration} is the caller's registration for
     * the test, or null when the route has loaded none.
     */
    public String resolve(String route, CustomUserDetails user, String assessmentId,
                          AssessmentUserRegistration registration, String namedInstitute) {
        if (ReportRuleLines.OFF.equals(mode)) {
            return namedInstitute;
        }
        String registrationInstitute = registration == null ? null : registration.getInstituteId();
        String found;
        try {
            if (user == null || AssessmentInstituteGuard.isSuperAdmin(user)) {
                return namedInstitute;
            }
            found = jdbc.queryForObject(SQL, parameters(assessmentId, registrationInstitute, namedInstitute),
                    String.class);
        } catch (RuntimeException e) {
            lines.failed(log, PROPERTY, e);
            line(route, user, assessmentId, registration, namedInstitute, null, "unknown");
            return namedInstitute;
        }
        if (found == null) {
            line(route, user, assessmentId, registration, namedInstitute, null, "no_mapping");
            return namedInstitute;
        }
        if (found.equals(namedInstitute)) {
            return namedInstitute;
        }
        line(route, user, assessmentId, registration, namedInstitute, found,
                found.equals(registrationInstitute) ? "registration" : "mapping");
        return ReportRuleLines.ENFORCE.equals(mode) ? found : namedInstitute;
    }

    /** The parameters of {@link #FOUND}. */
    static MapSqlParameterSource parameters(String assessmentId, String registrationInstitute, String namedInstitute) {
        return new MapSqlParameterSource()
                .addValue("assessmentId", assessmentId, Types.VARCHAR)
                .addValue("registrationInstitute", registrationInstitute, Types.VARCHAR)
                .addValue("namedInstitute", namedInstitute, Types.VARCHAR);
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
