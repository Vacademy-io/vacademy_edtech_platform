package vacademy.io.admin_core_service.features.department.service;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;
import vacademy.io.admin_core_service.features.department.dto.AcademicDepartmentDTO;
import vacademy.io.admin_core_service.features.hr_employee.dto.DepartmentDTO;
import vacademy.io.admin_core_service.features.hr_employee.service.DepartmentService;
import vacademy.io.common.exceptions.InvalidRequestException;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * The academic side of departments. The tree (name, code, what it is part of) stays in hr_department,
 * shared with staff records; this adds which courses a department holds and the centre it collects fees as.
 */
@Service
@RequiredArgsConstructor
public class AcademicDepartments {

    private final NamedParameterJdbcTemplate jdbc;
    private final DepartmentService departments;
    private final jakarta.persistence.EntityManager entityManager;

    public List<AcademicDepartmentDTO> list(String instituteId) {
        MapSqlParameterSource params = new MapSqlParameterSource("instituteId", instituteId);
        Map<String, List<String>> courses = new HashMap<>();
        jdbc.query("SELECT department_id, package_id FROM department_course WHERE institute_id = :instituteId", params,
                rs -> { courses.computeIfAbsent(rs.getString("department_id"), k -> new ArrayList<>()).add(rs.getString("package_id")); });
        return jdbc.query("""
                SELECT d.id, d.name, d.code, d.parent_id, dc.sub_org_id, c.name AS centre_name
                FROM hr_department d
                LEFT JOIN department_centre dc ON dc.department_id = d.id
                LEFT JOIN institutes c ON c.id = dc.sub_org_id
                WHERE d.institute_id = :instituteId AND COALESCE(d.status, 'ACTIVE') = 'ACTIVE'
                ORDER BY d.name
                """, params, (rs, n) -> new AcademicDepartmentDTO(rs.getString("id"), rs.getString("name"), rs.getString("code"),
                rs.getString("parent_id"), courses.getOrDefault(rs.getString("id"), List.of()),
                rs.getString("sub_org_id"), rs.getString("centre_name")));
    }

    @Transactional
    public String save(String instituteId, String id, AcademicDepartmentDTO.Save request) {
        if (request == null || !StringUtils.hasText(request.name())) throw new InvalidRequestException("Give the department a name.");
        DepartmentDTO dto = DepartmentDTO.builder().name(request.name().trim())
                .code(StringUtils.hasText(request.code()) ? request.code().trim() : null)
                // An empty string is how the staff side is told "part of nothing".
                .parentId(request.parentId() == null ? "" : request.parentId()).build();
        String departmentId = id == null ? departments.addDepartment(withParent(dto, request.parentId()), instituteId)
                : departments.updateDepartment(id, dto, instituteId);
        // The rows below point at the department, so it has to be in the database first.
        entityManager.flush();
        setCourses(instituteId, departmentId, request.courseIds() == null ? List.of() : request.courseIds());
        setCentre(instituteId, departmentId, request.centreId());
        return departmentId;
    }

    private static DepartmentDTO withParent(DepartmentDTO dto, String parentId) {
        dto.setParentId(StringUtils.hasText(parentId) ? parentId : null);
        return dto;
    }

    @Transactional
    public void archive(String instituteId, String id) {
        MapSqlParameterSource params = new MapSqlParameterSource("id", id).addValue("instituteId", instituteId);
        departments.deactivateDepartment(id, instituteId);
        jdbc.update("DELETE FROM department_course WHERE department_id = :id AND institute_id = :instituteId", params);
        jdbc.update("DELETE FROM department_centre WHERE department_id = :id AND institute_id = :instituteId", params);
    }

    /** A course sits in one department, so naming it here takes it out of wherever it was. */
    private void setCourses(String instituteId, String departmentId, List<String> courseIds) {
        Set<String> wanted = new LinkedHashSet<>(courseIds.stream().filter(StringUtils::hasText).toList());
        MapSqlParameterSource params = new MapSqlParameterSource("instituteId", instituteId).addValue("departmentId", departmentId);
        if (!wanted.isEmpty()) {
            Integer own = jdbc.queryForObject("""
                    SELECT COUNT(DISTINCT package_id) FROM package_institute
                    WHERE institute_id = :instituteId AND package_id IN (:ids)
                    """, params.addValue("ids", wanted), Integer.class);
            if (own == null || own != wanted.size()) throw new InvalidRequestException("One of the courses is not in this institute.");
            jdbc.update("DELETE FROM department_course WHERE institute_id = :instituteId AND package_id IN (:ids)", params);
        }
        jdbc.update("DELETE FROM department_course WHERE institute_id = :instituteId AND department_id = :departmentId", params);
        for (String courseId : wanted) {
            jdbc.update("""
                    INSERT INTO department_course (id, institute_id, department_id, package_id)
                    VALUES (:id, :instituteId, :departmentId, :courseId)
                    """, new MapSqlParameterSource("id", UUID.randomUUID().toString()).addValue("instituteId", instituteId)
                    .addValue("departmentId", departmentId).addValue("courseId", courseId));
        }
    }

    private void setCentre(String instituteId, String departmentId, String centreId) {
        MapSqlParameterSource params = new MapSqlParameterSource("instituteId", instituteId)
                .addValue("departmentId", departmentId).addValue("centreId", centreId);
        jdbc.update("DELETE FROM department_centre WHERE department_id = :departmentId", params);
        if (!StringUtils.hasText(centreId)) return;
        Integer own = jdbc.queryForObject("""
                SELECT COUNT(*) FROM institute_suborg WHERE institute_id = :instituteId AND suborg_id = :centreId
                """, params, Integer.class);
        if (own == null || own == 0) throw new InvalidRequestException("That centre is not part of this institute.");
        jdbc.update("""
                INSERT INTO department_centre (department_id, institute_id, sub_org_id)
                VALUES (:departmentId, :instituteId, :centreId)
                """, params);
    }

    /**
     * The centre that collects the fees of a batch's course: its department's, or the nearest department
     * above that has one. Empty when the course is in no department or none of them collects its own fees.
     */
    public Optional<String> centreOfBatch(String instituteId, String batchId) {
        return jdbc.query("""
                WITH RECURSIVE up AS (
                    SELECT d.id, d.parent_id, 0 AS depth
                    FROM package_session ps
                    JOIN department_course dc ON dc.package_id = ps.package_id AND dc.institute_id = :instituteId
                    JOIN hr_department d ON d.id = dc.department_id
                    WHERE ps.id = :batchId
                    UNION ALL
                    SELECT p.id, p.parent_id, up.depth + 1 FROM hr_department p JOIN up ON p.id = up.parent_id
                    WHERE up.depth < 10
                )
                SELECT c.sub_org_id FROM up JOIN department_centre c ON c.department_id = up.id
                ORDER BY up.depth LIMIT 1
                """, new MapSqlParameterSource("instituteId", instituteId).addValue("batchId", batchId),
                (rs, n) -> rs.getString("sub_org_id")).stream().findFirst();
    }
}
