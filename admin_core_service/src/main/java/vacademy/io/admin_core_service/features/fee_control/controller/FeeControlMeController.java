package vacademy.io.admin_core_service.features.fee_control.controller;

import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import vacademy.io.admin_core_service.features.fee_control.dto.FeeControlMeDTO;
import vacademy.io.admin_core_service.features.fee_control.service.FeeControlAccess;
import vacademy.io.common.auth.model.CustomUserDetails;

/**
 * What the signed-in caller may do in an institute's fee controls. Always answers 200: someone
 * with no rights, or an institute with every switch off, gets the flags as false.
 */
@RestController
@RequestMapping("/admin-core-service/v1/fee-control")
@RequiredArgsConstructor
public class FeeControlMeController {

    private final FeeControlAccess access;

    @GetMapping("/me")
    public ResponseEntity<FeeControlMeDTO> me(
            @RequestParam(value = "instituteId", required = false) String instituteId,
            @AuthenticationPrincipal CustomUserDetails user) {
        return ResponseEntity.ok(access.me(user, instituteId));
    }
}
