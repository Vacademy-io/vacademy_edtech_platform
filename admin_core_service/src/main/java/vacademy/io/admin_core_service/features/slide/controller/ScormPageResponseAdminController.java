package vacademy.io.admin_core_service.features.slide.controller;

import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import vacademy.io.admin_core_service.core.security.StaffRouteGuard;
import vacademy.io.admin_core_service.features.slide.dto.ScormPageResponseDTO;
import vacademy.io.admin_core_service.features.slide.service.ScormPageResponseService;
import vacademy.io.common.auth.model.CustomUserDetails;

/** Staff: what website visitors answered in a scormViewer section's package (saveResponses on). */
@RestController
@RequestMapping("/admin-core-service/scorm-page-response/v1")
@RequiredArgsConstructor
public class ScormPageResponseAdminController {

    private final ScormPageResponseService service;
    private final StaffRouteGuard staffRouteGuard;

    @GetMapping("/list")
    public ResponseEntity<ScormPageResponseDTO.ResponsePage> list(@RequestParam("instituteId") String instituteId,
                                                                  @RequestParam("launchUrl") String launchUrl,
                                                                  @RequestParam(value = "pageNo", defaultValue = "0") int pageNo,
                                                                  @RequestParam(value = "pageSize", defaultValue = "20") int pageSize,
                                                                  @RequestAttribute("user") CustomUserDetails user) {
        staffRouteGuard.staffOfInstitute("scorm-page-response.list", user, instituteId);
        return ResponseEntity.ok().header("Cache-Control", "no-store")
                .body(service.list(instituteId, launchUrl, pageNo, pageSize));
    }
}
