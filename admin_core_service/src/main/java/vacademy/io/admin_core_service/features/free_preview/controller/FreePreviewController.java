package vacademy.io.admin_core_service.features.free_preview.controller;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import vacademy.io.admin_core_service.core.security.InstituteAccessValidator;
import vacademy.io.admin_core_service.features.free_preview.dto.FreePreviewDTOs.AdminView;
import vacademy.io.admin_core_service.features.free_preview.dto.FreePreviewDTOs.SaveRequest;
import vacademy.io.admin_core_service.features.free_preview.service.FreePreviewService;
import vacademy.io.common.auth.model.CustomUserDetails;

/** Staff choose which lessons of a course visitors can open before enrolling. */
@RestController
@RequestMapping("/admin-core-service/free-preview/v1")
public class FreePreviewController {

    private final FreePreviewService service;
    private final InstituteAccessValidator accessValidator;

    public FreePreviewController(FreePreviewService service, InstituteAccessValidator accessValidator) {
        this.service = service;
        this.accessValidator = accessValidator;
    }

    @GetMapping("/course/{courseId}")
    public ResponseEntity<AdminView> get(@PathVariable String courseId, @RequestParam String instituteId,
                                         @RequestParam(required = false) String packageSessionId,
                                         @RequestAttribute("user") CustomUserDetails user) {
        accessValidator.requireInstituteStaffOrSuperAdmin(user, instituteId);
        return ResponseEntity.ok(service.adminView(instituteId, courseId, packageSessionId));
    }

    @PutMapping("/course/{courseId}")
    public ResponseEntity<AdminView> save(@PathVariable String courseId, @RequestParam String instituteId,
                                          @RequestParam(required = false) String packageSessionId,
                                          @RequestBody SaveRequest body,
                                          @RequestAttribute("user") CustomUserDetails user) {
        accessValidator.requireInstituteStaffOrSuperAdmin(user, instituteId);
        return ResponseEntity.ok(service.save(instituteId, courseId, packageSessionId, body, user.getUserId()));
    }
}
