package vacademy.io.admin_core_service.features.class_timetable.planner;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import vacademy.io.admin_core_service.features.class_timetable.planner.PlannerDtos.BatchBranch;

import java.util.List;

/**
 * A first guess at the branch each batch is taught at: where most of its current students joined. A student with
 * no branch, or a branch that is no longer active, counts for head office (the institute's own id). Batches with no
 * students are left out. Read only; staff confirm or change it in the planner.
 */
@Service
@RequiredArgsConstructor
public class BatchBranchService {

    private final NamedParameterJdbcTemplate jdbc;

    public List<BatchBranch> of(String instituteId) {
        return jdbc.query("""
                        SELECT package_session_id, branch FROM (
                            SELECT m.package_session_id,
                                   COALESCE(s.suborg_id, m.institute_id) AS branch,
                                   ROW_NUMBER() OVER (PARTITION BY m.package_session_id
                                           ORDER BY COUNT(*) DESC, COALESCE(s.suborg_id, m.institute_id)) AS rk
                            FROM student_session_institute_group_mapping m
                            LEFT JOIN institute_suborg s ON s.institute_id = m.institute_id
                                 AND s.suborg_id = m.sub_org_id AND COALESCE(s.status, 'ACTIVE') = 'ACTIVE'
                            WHERE m.institute_id = :i AND m.status = 'ACTIVE' AND m.package_session_id IS NOT NULL
                            GROUP BY m.package_session_id, COALESCE(s.suborg_id, m.institute_id)
                        ) x WHERE rk = 1""",
                new MapSqlParameterSource("i", instituteId),
                (rs, n) -> new BatchBranch(rs.getString("package_session_id"), rs.getString("branch")));
    }
}
