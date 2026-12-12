package vacademy.io.admin_core_service.features.setup.controller;

import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import vacademy.io.admin_core_service.core.security.InstituteAccessValidator;
import vacademy.io.admin_core_service.features.setup.service.SetupStatusService;
import vacademy.io.common.auth.model.CustomUserDetails;

import java.util.Map;

/** What an institute has set up for admissions and what is still missing. Staff of the institute only. */
@RestController
@RequestMapping("/admin-core-service/v1/setup")
@RequiredArgsConstructor
public class SetupStatusController {

    private final SetupStatusService setupStatus;
    private final InstituteAccessValidator access;

    @GetMapping("/status")
    public ResponseEntity<Map<String, Object>> status(@RequestAttribute("user") CustomUserDetails user,
                                                      @RequestParam("instituteId") String instituteId) {
        access.requireInstituteStaffOrSuperAdmin(user, instituteId);
        return ResponseEntity.ok(setupStatus.status(instituteId));
    }
}
