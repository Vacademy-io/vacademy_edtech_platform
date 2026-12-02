package vacademy.io.admin_core_service.features.teacher_scope.controller;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import vacademy.io.admin_core_service.core.security.InstituteAccessValidator;
import vacademy.io.admin_core_service.features.teacher_scope.service.TeacherScope;
import vacademy.io.admin_core_service.features.teacher_scope.service.TeacherScopeService;
import vacademy.io.common.auth.model.CustomUserDetails;

import java.util.Map;

/** What "Teachers see only their assigned batches" means for the signed-in staff member. Read only. */
@RestController
@RequestMapping("/admin-core-service/teacher-scope/v1")
public class TeacherScopeController {

    private final TeacherScopeService teacherScopeService;
    private final InstituteAccessValidator instituteAccessValidator;

    public TeacherScopeController(TeacherScopeService teacherScopeService,
                                  InstituteAccessValidator instituteAccessValidator) {
        this.teacherScopeService = teacherScopeService;
        this.instituteAccessValidator = instituteAccessValidator;
    }

    /**
     * {@code restricted}: this caller sees only {@code batch_ids} / {@code course_ids} (empty =
     * nothing is assigned yet). {@code enabled}: the institute has the setting on.
     */
    @GetMapping("/me")
    public ResponseEntity<Map<String, Object>> me(@RequestParam("instituteId") String instituteId,
                                                  @RequestAttribute("user") CustomUserDetails user) {
        instituteAccessValidator.requireInstituteStaffOrSuperAdmin(user, instituteId);
        TeacherScope scope = teacherScopeService.scopeFor(user, instituteId);
        return ResponseEntity.ok(Map.of(
                "enabled", scope.restricted() || teacherScopeService.settingEnabled(instituteId),
                "restricted", scope.restricted(),
                "batch_ids", scope.batchIds().stream().sorted().toList(),
                "course_ids", scope.courseIds().stream().sorted().toList()));
    }
}
