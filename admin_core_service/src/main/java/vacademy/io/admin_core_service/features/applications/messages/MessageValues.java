package vacademy.io.admin_core_service.features.applications.messages;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import vacademy.io.admin_core_service.features.applications.link.ApplyPageService;
import vacademy.io.admin_core_service.features.institute.repository.InstituteRepository;
import vacademy.io.admin_core_service.features.learner.service.LearnerPortalAccessService;
import vacademy.io.common.institute.entity.Institute;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Fills in the blanks of a message for one family. */
@Service
@RequiredArgsConstructor
public class MessageValues {

    /** What stands where nothing is known, in the languages the ready-made messages come in. */
    private record Unknown(String name, String course, String lastDate) {
        static Unknown in(String language) {
            return "hi".equals(language) ? new Unknown("अभिभावक", "हमारे कोर्स", "जल्द बताई जाएगी")
                    : new Unknown("there", "our courses", "to be announced");
        }
    }

    private final NamedParameterJdbcTemplate jdbc;
    private final InstituteRepository institutes;
    private final ApplyPageService applyPages;
    private final LearnerPortalAccessService portal;

    Map<String, String> forEnquiry(MessagePlan plan, DueMessages.Enquiry enquiry) {
        Facts facts = jdbc.query("""
                SELECT i.name AS intake, i.closes_on, p.package_name, l.level_name, NULL AS step_name
                FROM intake i
                LEFT JOIN lead_interest li ON li.intake_id = i.id AND li.response_id = :responseId AND li.programme_id IS NOT NULL
                LEFT JOIN intake_programme ip ON ip.id = li.programme_id
                LEFT JOIN package p ON p.id = ip.package_id
                LEFT JOIN level l ON l.id = ip.level_id
                WHERE i.id = :intakeId ORDER BY li.preference LIMIT 1
                """, new MapSqlParameterSource("intakeId", enquiry.intakeId()).addValue("responseId", enquiry.responseId()),
                MessageValues::facts).get(0);
        return values(plan, enquiry.name(), facts, facts.closesOn(),
                applyPages.url(plan.getInstituteId(), enquiry.userId(), enquiry.responseId(), enquiry.intakeId()));
    }

    /**
     * @param payLink the link that pays the open fee, when there is one: it needs no signing in
     * @param lastDay of an offer, or null
     */
    Map<String, String> forRun(MessagePlan plan, String runId, String userId, String name, String payLink, LocalDate lastDay) {
        Facts facts = jdbc.query("""
                SELECT i.name AS intake, i.closes_on, p.package_name, l.level_name, st.step_name, i.id AS intake_id,
                       (SELECT r.id FROM audience_response r JOIN audience au ON au.id = r.audience_id
                        WHERE r.user_id = :userId AND au.institute_id = :instituteId AND r.audience_status = 'ACTIVE'
                        ORDER BY r.created_at DESC LIMIT 1) AS response_id
                FROM onboarding_instance run
                LEFT JOIN onboarding_step st ON st.id = run.current_step_id
                LEFT JOIN admission_application a ON a.onboarding_instance_id = run.id
                LEFT JOIN intake i ON i.id = a.intake_id
                LEFT JOIN admission_application_choice c ON c.application_id = a.id
                LEFT JOIN intake_programme ip ON ip.id = c.programme_id
                LEFT JOIN package p ON p.id = ip.package_id
                LEFT JOIN level l ON l.id = ip.level_id
                WHERE run.id = :runId
                ORDER BY CASE c.decision WHEN 'ENROLLED' THEN 0 WHEN 'ACCEPTED' THEN 1 WHEN 'OFFERED' THEN 2 ELSE 3 END, c.preference LIMIT 1
                """, new MapSqlParameterSource("runId", runId).addValue("userId", userId).addValue("instituteId", plan.getInstituteId()),
                MessageValues::facts).get(0);
        String link = payLink != null ? payLink
                : facts.responseId() != null && facts.intakeId() != null
                ? applyPages.url(plan.getInstituteId(), userId, facts.responseId(), facts.intakeId())
                : portal.resolvePortalBaseUrl(plan.getInstituteId(), userId).replaceAll("/+$", "") + "/profile/onboarding";
        return values(plan, name, facts, lastDay, link);
    }

    Map<String, String> sample(MessagePlan plan) {
        Map<String, String> values = new HashMap<>(MessageTexts.BLANKS);
        values.put("institute", institute(plan.getInstituteId()));
        values.put("link", portal.resolvePortalBaseUrl(plan.getInstituteId(), null).replaceAll("/+$", "") + "/apply/sample");
        return values;
    }

    private Map<String, String> values(MessagePlan plan, String name, Facts facts, LocalDate lastDay, String link) {
        Unknown unknown = Unknown.in(plan.getLanguage());
        Map<String, String> values = new HashMap<>();
        values.put("name", StringUtils.hasText(name) ? name.trim() : unknown.name());
        values.put("course", StringUtils.hasText(facts.course()) ? facts.course() : unknown.course());
        values.put("intake", facts.intake() == null ? "" : facts.intake());
        values.put("institute", institute(plan.getInstituteId()));
        values.put("last_date", lastDay == null ? unknown.lastDate()
                : DateTimeFormatter.ofPattern("d MMMM yyyy", Locale.forLanguageTag(plan.getLanguage())).format(lastDay));
        values.put("step", facts.step() == null ? "" : facts.step());
        values.put("link", link);
        return values;
    }

    private String institute(String instituteId) {
        return institutes.findById(instituteId).map(Institute::getInstituteName).orElse("");
    }

    private record Facts(String intake, LocalDate closesOn, String course, String step, String intakeId, String responseId) {
    }

    private static Facts facts(ResultSet rs, int row) throws SQLException {
        String course = rs.getString("package_name");
        String level = rs.getString("level_name");
        if (course != null && StringUtils.hasText(level) && !"DEFAULT".equalsIgnoreCase(level)) course += ", " + level;
        boolean ofRun = rs.getMetaData().getColumnCount() > 5;
        return new Facts(rs.getString("intake"), rs.getObject("closes_on", LocalDate.class), course, rs.getString("step_name"),
                ofRun ? rs.getString("intake_id") : null, ofRun ? rs.getString("response_id") : null);
    }
}
