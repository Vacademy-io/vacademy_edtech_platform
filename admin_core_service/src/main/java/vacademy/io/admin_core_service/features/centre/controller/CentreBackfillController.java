package vacademy.io.admin_core_service.features.centre.controller;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import vacademy.io.admin_core_service.core.security.InstituteAccessValidator;
import vacademy.io.admin_core_service.features.centre.dto.CentreBackfillRequestDTO;
import vacademy.io.admin_core_service.features.centre.dto.CentreBackfillResultDTO;
import vacademy.io.admin_core_service.features.centre.service.CentreBackfillService;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.exceptions.ForbiddenException;

/**
 * Runs the centre backfill. Platform super admins only (the explicit allow-list, never the
 * root flag), whatever the institute access settings are. Defaults to a dry run.
 */
@RestController
@RequestMapping("/admin-core-service/centre/v1/backfill")
public class CentreBackfillController {

    private final CentreBackfillService backfillService;
    private final InstituteAccessValidator instituteAccessValidator;

    public CentreBackfillController(CentreBackfillService backfillService,
            InstituteAccessValidator instituteAccessValidator) {
        this.backfillService = backfillService;
        this.instituteAccessValidator = instituteAccessValidator;
    }

    @PostMapping
    public ResponseEntity<CentreBackfillResultDTO> run(
            @RequestAttribute("user") CustomUserDetails user,
            @RequestBody(required = false) CentreBackfillRequestDTO request) {
        if (!instituteAccessValidator.isPlatformSuperAdmin(user)) {
            throw new ForbiddenException("Access denied: platform super admin required");
        }
        return ResponseEntity.ok(backfillService.run(request));
    }
}
