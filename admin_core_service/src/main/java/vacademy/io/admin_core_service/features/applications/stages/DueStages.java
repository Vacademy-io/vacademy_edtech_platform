package vacademy.io.admin_core_service.features.applications.stages;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.util.List;

/** What happened in the processes and has not been looked at yet, oldest first. */
@Repository
@RequiredArgsConstructor
public class DueStages {

    private final NamedParameterJdbcTemplate jdbc;

    /** @param moment as in {@link StageRules#key}, so that each is looked at once per run */
    public record Due(String runId, String moment, StageMoment kind, String leadStatusId, String instituteId) {
    }

    List<Due> find(int limit) {
        return jdbc.query("""
                SELECT d.* FROM (
                    SELECT run.id AS run_id, 'STEP:' || r.step_id AS moment, r.moment AS kind, r.lead_status_id, r.institute_id, si.entered_at AS at, r.on_since
                    FROM admission_stage_rule r
                    JOIN onboarding_flow f ON f.id = r.flow_id AND f.status = 'ACTIVE'
                    JOIN onboarding_step_instance si ON si.step_id = r.step_id AND si.entered_at IS NOT NULL
                    JOIN onboarding_instance run ON run.id = si.onboarding_instance_id
                    WHERE r.moment = 'STEP'
                    UNION ALL
                    SELECT run.id, r.moment, r.moment, r.lead_status_id, r.institute_id, MIN(c.decided_at), r.on_since
                    FROM admission_stage_rule r
                    JOIN onboarding_flow f ON f.id = r.flow_id AND f.status = 'ACTIVE'
                    JOIN onboarding_instance run ON run.flow_id = r.flow_id AND run.status = 'IN_PROGRESS'
                    JOIN admission_application a ON a.onboarding_instance_id = run.id
                    JOIN admission_application_choice c ON c.application_id = a.id AND c.decision IN ('OFFERED', 'ACCEPTED') AND c.decided_at >= r.on_since
                    WHERE r.moment = 'OFFER'
                    GROUP BY run.id, r.id
                    UNION ALL
                    SELECT run.id, r.moment, r.moment, r.lead_status_id, r.institute_id, run.completed_at, r.on_since
                    FROM admission_stage_rule r
                    JOIN onboarding_flow f ON f.id = r.flow_id AND f.status = 'ACTIVE'
                    JOIN onboarding_instance run ON run.flow_id = r.flow_id AND run.status = 'CANCELLED'
                    WHERE r.moment = 'CLOSED'
                ) d
                WHERE d.at >= d.on_since
                  AND NOT EXISTS (SELECT 1 FROM admission_stage_move m WHERE m.run_id = d.run_id AND m.moment = d.moment)
                ORDER BY d.at LIMIT :limit
                """, new MapSqlParameterSource("limit", limit), (rs, n) -> new Due(rs.getString("run_id"), rs.getString("moment"),
                StageMoment.valueOf(rs.getString("kind")), rs.getString("lead_status_id"), rs.getString("institute_id")));
    }

    /** The enquiry a run came from: the person's latest for the intake they apply to, or else their latest in the institute. */
    String leadOf(String runId) {
        return jdbc.query("""
                SELECT r.id FROM onboarding_instance run
                LEFT JOIN admission_application a ON a.onboarding_instance_id = run.id
                JOIN audience_response r ON r.user_id IN (run.subject_user_id, run.resolved_subject_user_id)
                                         OR r.student_user_id IN (run.subject_user_id, run.resolved_subject_user_id)
                JOIN audience au ON au.id = r.audience_id AND au.institute_id = run.institute_id
                WHERE run.id = :runId AND r.audience_status = 'ACTIVE' AND r.overall_status IS DISTINCT FROM 'OPTED_OUT'
                ORDER BY EXISTS (SELECT 1 FROM lead_interest li WHERE li.response_id = r.id AND li.intake_id = a.intake_id) DESC, r.created_at DESC
                LIMIT 1
                """, new MapSqlParameterSource("runId", runId), rs -> rs.next() ? rs.getString(1) : null);
    }

    /** False when another run of the job was first. */
    boolean claim(Due due, String result) {
        return jdbc.update("INSERT INTO admission_stage_move (run_id, moment, result) VALUES (:runId, :moment, :result) ON CONFLICT DO NOTHING",
                new MapSqlParameterSource("runId", due.runId()).addValue("moment", due.moment()).addValue("result", result)) > 0;
    }
}
