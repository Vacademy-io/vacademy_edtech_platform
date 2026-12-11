package vacademy.io.admin_core_service.features.onboarding.autostart;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Reads the facts a flow's audience rule is checked against. */
@Component
@RequiredArgsConstructor
public class OnboardingPersonFactsReader {

    private final NamedParameterJdbcTemplate jdbc;

    /** The person as they stand now: every active batch and every lead list they are on. */
    public OnboardingPersonFacts forPerson(String userId, String instituteId) {
        // Someone who is only in their current batches is new; a past batch makes them returning.
        List<OnboardingPersonFacts.Enrolment> about = new ArrayList<>(activeEnrolments(userId, instituteId));
        about.addAll(askedAbout(userId, instituteId, null, null));
        return new OnboardingPersonFacts(about,
                leadLists(userId, instituteId), hasPastEnrolment(userId, instituteId));
    }

    private List<OnboardingPersonFacts.Enrolment> activeEnrolments(String userId, String instituteId) {
        return jdbc.query("""
                SELECT ps.package_id, ps.level_id, ps.session_id, ps.id AS package_session_id, m.sub_org_id
                FROM student_session_institute_group_mapping m
                JOIN package_session ps ON ps.id = m.package_session_id
                WHERE m.user_id = :userId AND m.institute_id = :instituteId AND m.status = 'ACTIVE'
                """, person(userId, instituteId), (rs, i) -> new OnboardingPersonFacts.Enrolment(
                rs.getString("package_id"), rs.getString("level_id"), rs.getString("session_id"),
                rs.getString("package_session_id"), rs.getString("sub_org_id")));
    }

    /**
     * The programmes the person asked about, read like batches they are joining, so "Class 6" means the
     * same thing for an enquiry as for an enrolment. With an audienceId only their lead in that list counts,
     * with a leadId only that lead.
     */
    private List<OnboardingPersonFacts.Enrolment> askedAbout(String userId, String instituteId,
                                                               String audienceId, String leadId) {
        return jdbc.query("""
                SELECT ip.package_id, ip.level_id, i.session_id, i.sub_org_id
                FROM lead_interest li
                JOIN audience_response r ON r.id = li.response_id
                JOIN intake i ON i.id = li.intake_id
                LEFT JOIN intake_programme ip ON ip.id = li.programme_id
                WHERE li.institute_id = :instituteId AND (r.user_id = :userId OR r.student_user_id = :userId)
                  AND r.audience_status = 'ACTIVE'
                  AND (CAST(:audienceId AS varchar) IS NULL OR r.audience_id = :audienceId)
                  AND (CAST(:leadId AS varchar) IS NULL OR r.id = :leadId)
                """, person(userId, instituteId).addValue("audienceId", audienceId).addValue("leadId", leadId),
                (rs, i) -> new OnboardingPersonFacts.Enrolment(rs.getString("package_id"), rs.getString("level_id"),
                        rs.getString("session_id"), null, rs.getString("sub_org_id")));
    }

    private Set<String> leadLists(String userId, String instituteId) {
        return new HashSet<>(jdbc.queryForList("""
                SELECT DISTINCT r.audience_id
                FROM audience_response r
                JOIN audience a ON a.id = r.audience_id
                WHERE a.institute_id = :instituteId AND (r.user_id = :userId OR r.student_user_id = :userId)
                """, person(userId, instituteId), String.class));
    }

    private static MapSqlParameterSource person(String userId, String instituteId) {
        return new MapSqlParameterSource("userId", userId).addValue("instituteId", instituteId);
    }

    /**
     * The person in the light of one event. When it is about a batch, only that batch counts:
     * joining Class 11 must not start the Class 10 flow. A lead event is about the programmes asked
     * for in that list; when none are known, the batches the person is already in count instead.
     */
    public OnboardingPersonFacts forSignal(OnboardingStartSignal s) {
        List<String> batchIds = new ArrayList<>(s.packageSessionIds());
        if (batchIds.isEmpty() && s.userPlanId() != null) {
            batchIds.addAll(jdbc.queryForList("""
                    SELECT DISTINCT COALESCE(m.destination_package_session_id, m.package_session_id)
                    FROM student_session_institute_group_mapping m
                    WHERE m.user_id = :userId AND m.user_plan_id = :planId AND m.status <> 'DELETED'
                      AND COALESCE(m.destination_package_session_id, m.package_session_id) IS NOT NULL
                    """, new MapSqlParameterSource("planId", s.userPlanId()).addValue("userId", s.userId()), String.class));
        }
        List<OnboardingPersonFacts.Enrolment> enrolments;
        if (batchIds.isEmpty()) {
            enrolments = s.audienceId() == null && s.leadId() == null ? List.of()
                    : askedAbout(s.userId(), s.instituteId(), s.audienceId(), s.audienceId() == null ? s.leadId() : null);
            if (enrolments.isEmpty()) enrolments = activeEnrolments(s.userId(), s.instituteId());
        } else {
            MapSqlParameterSource p = person(s.userId(), s.instituteId()).addValue("batchIds", batchIds);
            enrolments = jdbc.query("""
                    SELECT ps.package_id, ps.level_id, ps.session_id, ps.id AS package_session_id,
                           (SELECT m.sub_org_id FROM student_session_institute_group_mapping m
                             WHERE m.package_session_id = ps.id AND m.user_id = :userId
                               AND m.institute_id = :instituteId AND m.sub_org_id IS NOT NULL
                               AND m.status <> 'DELETED'
                             ORDER BY m.created_at DESC LIMIT 1) AS sub_org_id
                    FROM package_session ps
                    WHERE ps.id IN (:batchIds)
                    """, p, (rs, i) -> new OnboardingPersonFacts.Enrolment(rs.getString("package_id"),
                    rs.getString("level_id"), rs.getString("session_id"), rs.getString("package_session_id"),
                    s.subOrgId() != null ? s.subOrgId() : rs.getString("sub_org_id")));
        }
        Set<String> audiences = leadLists(s.userId(), s.instituteId());
        if (s.audienceId() != null) audiences.add(s.audienceId());
        boolean returning = batchIds.isEmpty()
                ? hasAnyEnrolment(s.userId(), s.instituteId())
                : hasEnrolmentOutside(s.userId(), s.instituteId(), batchIds);
        return new OnboardingPersonFacts(enrolments, audiences, returning);
    }

    private boolean hasPastEnrolment(String userId, String instituteId) {
        return exists("AND m.status IN ('INACTIVE', 'TERMINATED', 'EXPIRED')",
                person(userId, instituteId));
    }

    private boolean hasAnyEnrolment(String userId, String instituteId) {
        return exists("AND m.status IN ('ACTIVE', 'INACTIVE', 'TERMINATED', 'EXPIRED')",
                person(userId, instituteId));
    }

    private boolean hasEnrolmentOutside(String userId, String instituteId, List<String> batchIds) {
        return exists("AND m.status IN ('ACTIVE', 'INACTIVE', 'TERMINATED', 'EXPIRED') "
                        + "AND m.package_session_id NOT IN (:batchIds)",
                person(userId, instituteId).addValue("batchIds", batchIds));
    }

    private boolean exists(String extra, MapSqlParameterSource p) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT EXISTS (SELECT 1 FROM student_session_institute_group_mapping m "
                        + "WHERE m.user_id = :userId AND m.institute_id = :instituteId " + extra + ")",
                p, Boolean.class));
    }
}
