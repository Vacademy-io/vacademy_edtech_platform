package vacademy.io.admin_core_service.features.syllabus.service;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;

/**
 * Head of department for a course: the course's department (department_course) and its head
 * (hr_department.head_user_id). A department without a head falls back to the nearest parent
 * department that has one. Courses outside any department have no head (admins review).
 */
@Component
@RequiredArgsConstructor
public class DepartmentHeadLookup {

    private final NamedParameterJdbcTemplate jdbc;

    public List<String> headIds(String instituteId, String packageId) {
        if (packageId == null) return List.of();
        return jdbc.queryForList("""
                WITH RECURSIVE up AS (
                    SELECT d.id, d.parent_id, d.head_user_id, 0 AS lvl
                      FROM department_course dc JOIN hr_department d ON d.id = dc.department_id
                     WHERE dc.institute_id = :inst AND dc.package_id = :pkg
                    UNION ALL
                    SELECT p.id, p.parent_id, p.head_user_id, up.lvl + 1
                      FROM hr_department p JOIN up ON p.id = up.parent_id
                     WHERE up.head_user_id IS NULL AND up.lvl < 10
                )
                SELECT head_user_id FROM up WHERE head_user_id IS NOT NULL ORDER BY lvl LIMIT 1
                """, Map.of("inst", instituteId, "pkg", packageId), String.class);
    }

    /** Courses whose (nearest) head of department is this user. */
    public List<String> packagesHeadedBy(String instituteId, String userId) {
        return jdbc.queryForList("""
                SELECT dc.package_id FROM department_course dc WHERE dc.institute_id = :inst
                """, Map.of("inst", instituteId), String.class).stream()
                .filter(pkg -> headIds(instituteId, pkg).contains(userId)).toList();
    }
}
