package vacademy.io.admin_core_service.features.fee_control.controller;

import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import vacademy.io.admin_core_service.core.security.InstituteAccessValidator;
import vacademy.io.admin_core_service.features.admin_activity_logs.annotation.Auditable;
import vacademy.io.admin_core_service.features.fee_control.dto.PeriodLockStateDTO;
import vacademy.io.admin_core_service.features.fee_control.dto.ReleasePeriodLockRequestDTO;
import vacademy.io.admin_core_service.features.fee_control.dto.SetPeriodLockRequestDTO;
import vacademy.io.admin_core_service.features.fee_control.service.FeePeriodLockService;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.exceptions.VacademyException;

/**
 * The period lock on an institute's fee payments. Every route is for an institute admin: the
 * caller must hold the ADMIN authority for the institute named by the {@code clientId} header,
 * and that institute must be the one in the request. The root-user flag is not consulted.
 */
@RestController
@RequestMapping("/admin-core-service/v1/fee-control/period-lock")
@RequiredArgsConstructor
public class FeePeriodLockController {

    private final FeePeriodLockService periodLockService;
    private final InstituteAccessValidator instituteAccessValidator;

    /** The lock in force and the history of locks. */
    @GetMapping
    public ResponseEntity<PeriodLockStateDTO> get(
            @RequestParam("instituteId") String instituteId,
            @AuthenticationPrincipal CustomUserDetails user) {
        instituteAccessValidator.requireInstituteAdmin(user, instituteId);
        return ResponseEntity.ok(periodLockService.get(instituteId));
    }

    /** Locks payments dated on or before the given date. A lock in force can only move forward. */
    @PostMapping
    @Auditable(
            entityType = "FEE_PERIOD_LOCK",
            action = "CREATE",
            entityIdExpr = "#request?.instituteId",
            descriptionExpr = "'locked fee payments through ' + #request?.lockedThrough")
    public ResponseEntity<PeriodLockStateDTO> set(
            @RequestBody SetPeriodLockRequestDTO request,
            @AuthenticationPrincipal CustomUserDetails user) {
        String instituteId = instituteOf(request == null ? null : request.getInstituteId());
        instituteAccessValidator.requireInstituteAdmin(user, instituteId);
        return ResponseEntity.ok(periodLockService.set(instituteId, request.getLockedThrough(), request.getNote(),
                user.getUserId()));
    }

    /** Releases the lock in force. */
    @PostMapping("/release")
    @Auditable(
            entityType = "FEE_PERIOD_LOCK",
            action = "DELETE",
            entityIdExpr = "#request?.instituteId",
            descriptionExpr = "'released the fee period lock'")
    public ResponseEntity<PeriodLockStateDTO> release(
            @RequestBody ReleasePeriodLockRequestDTO request,
            @AuthenticationPrincipal CustomUserDetails user) {
        String instituteId = instituteOf(request == null ? null : request.getInstituteId());
        instituteAccessValidator.requireInstituteAdmin(user, instituteId);
        return ResponseEntity.ok(periodLockService.release(instituteId, user.getUserId()));
    }

    private static String instituteOf(String instituteId) {
        if (instituteId == null || instituteId.isBlank()) {
            throw new VacademyException(HttpStatus.BAD_REQUEST, "institute_id is required");
        }
        return instituteId;
    }
}
