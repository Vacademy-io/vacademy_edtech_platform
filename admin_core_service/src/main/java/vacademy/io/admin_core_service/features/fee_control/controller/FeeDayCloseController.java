package vacademy.io.admin_core_service.features.fee_control.controller;

import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import vacademy.io.admin_core_service.features.admin_activity_logs.annotation.Auditable;
import vacademy.io.admin_core_service.features.fee_control.dto.CloseDayRequestDTO;
import vacademy.io.admin_core_service.features.fee_control.dto.DayCloseDTO;
import vacademy.io.admin_core_service.features.fee_control.dto.DayCloseListDTO;
import vacademy.io.admin_core_service.features.fee_control.dto.DayPreviewDTO;
import vacademy.io.admin_core_service.features.fee_control.dto.ReopenDayRequestDTO;
import vacademy.io.admin_core_service.features.fee_control.service.FeeDayCloseService;
import vacademy.io.common.auth.model.CustomUserDetails;

import java.time.LocalDate;
import java.util.List;

/**
 * Day close of hand-recorded fee collection. Who may call each route is decided in
 * {@link FeeDayCloseService}: an institute admin for any centre, a centre's collecting staff
 * for their own centre, and only while the institute has day close turned on.
 */
@RestController
@RequestMapping("/admin-core-service/v1/fee-control/day-close")
@RequiredArgsConstructor
public class FeeDayCloseController {

    private final FeeDayCloseService dayCloseService;

    /** What the day holds for a centre (no {@code subOrgId} = the institute itself). Saves nothing. */
    @GetMapping("/preview")
    public ResponseEntity<DayPreviewDTO> preview(
            @RequestParam("instituteId") String instituteId,
            @RequestParam(value = "subOrgId", required = false) String subOrgId,
            @RequestParam("date") @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date,
            @AuthenticationPrincipal CustomUserDetails user) {
        return ResponseEntity.ok(dayCloseService.preview(user, instituteId, subOrgId, date));
    }

    @PostMapping("/close")
    @Auditable(
            entityType = "FEE_DAY_CLOSE",
            action = "CREATE",
            entityIdExpr = "#result?.body?.id",
            descriptionExpr = "'closed the fee collection of ' + #request?.businessDate"
                    + " + (#request?.subOrgId != null ? ' for centre ' + #request.subOrgId : '')")
    public ResponseEntity<DayCloseDTO> close(
            @RequestBody CloseDayRequestDTO request,
            @AuthenticationPrincipal CustomUserDetails user) {
        return ResponseEntity.ok(dayCloseService.close(user, request));
    }

    @PostMapping("/{closeId}/reopen")
    @Auditable(
            entityType = "FEE_DAY_CLOSE",
            action = "STATUS_CHANGE",
            entityIdExpr = "#closeId",
            descriptionExpr = "'reopened a closed fee collection day'"
                    + " + (#request?.reason != null ? ': ' + #request.reason : '')")
    public ResponseEntity<DayCloseDTO> reopen(
            @PathVariable String closeId,
            @RequestBody(required = false) ReopenDayRequestDTO request,
            @AuthenticationPrincipal CustomUserDetails user) {
        return ResponseEntity.ok(dayCloseService.reopen(user, closeId, request == null ? null : request.getReason()));
    }

    /** Closes of a range, and the days with payments that are not closed. */
    @GetMapping("/list")
    public ResponseEntity<DayCloseListDTO> list(
            @RequestParam("instituteId") String instituteId,
            @RequestParam(value = "subOrgIds", required = false) List<String> subOrgIds,
            @RequestParam(value = "from", required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(value = "to", required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @AuthenticationPrincipal CustomUserDetails user) {
        return ResponseEntity.ok(dayCloseService.list(user, instituteId, subOrgIds, from, to));
    }
}
