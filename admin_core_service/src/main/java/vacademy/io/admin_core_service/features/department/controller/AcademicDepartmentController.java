package vacademy.io.admin_core_service.features.department.controller;

import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import vacademy.io.admin_core_service.core.security.InstituteAccessValidator;
import vacademy.io.admin_core_service.features.department.dto.AcademicDepartmentDTO;
import vacademy.io.admin_core_service.features.department.service.AcademicDepartments;
import vacademy.io.common.auth.model.CustomUserDetails;

import java.util.List;
import java.util.Map;

/** Departments of an institute with the courses they hold. Staff read; admins change. */
@RestController
@RequestMapping("/admin-core-service/v1/departments")
@RequiredArgsConstructor
public class AcademicDepartmentController {

    private final AcademicDepartments departments;
    private final InstituteAccessValidator access;

    @GetMapping
    public ResponseEntity<List<AcademicDepartmentDTO>> list(@RequestAttribute("user") CustomUserDetails user,
                                                            @RequestParam("instituteId") String instituteId) {
        access.requireInstituteStaffOrSuperAdmin(user, instituteId);
        return ResponseEntity.ok(departments.list(instituteId));
    }

    @PostMapping
    public ResponseEntity<Map<String, String>> create(@RequestAttribute("user") CustomUserDetails user,
                                                      @RequestParam("instituteId") String instituteId,
                                                      @RequestBody AcademicDepartmentDTO.Save request) {
        access.requireInstituteAdminOrSuperAdmin(user, instituteId);
        return ResponseEntity.ok(Map.of("id", departments.save(instituteId, null, request)));
    }

    @PutMapping("/{id}")
    public ResponseEntity<Map<String, String>> update(@RequestAttribute("user") CustomUserDetails user,
                                                      @RequestParam("instituteId") String instituteId,
                                                      @PathVariable("id") String id,
                                                      @RequestBody AcademicDepartmentDTO.Save request) {
        access.requireInstituteAdminOrSuperAdmin(user, instituteId);
        return ResponseEntity.ok(Map.of("id", departments.save(instituteId, id, request)));
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> archive(@RequestAttribute("user") CustomUserDetails user,
                                        @RequestParam("instituteId") String instituteId,
                                        @PathVariable("id") String id) {
        access.requireInstituteAdminOrSuperAdmin(user, instituteId);
        departments.archive(instituteId, id);
        return ResponseEntity.noContent().build();
    }
}
