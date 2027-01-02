package vacademy.io.admin_core_service.features.engagement.report;

import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import vacademy.io.admin_core_service.features.engagement.service.EngagementAccessGuard;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.exceptions.ForbiddenException;
import vacademy.io.common.exceptions.InvalidRequestException;
import vacademy.io.common.exceptions.VacademyException;

/** Stage 7: the Engagement Dashboard's Action Center. Institute admins only, like the reports. */
@RestController
@RequestMapping("/admin-core-service/v1/engagement/reports")
@RequiredArgsConstructor
public class EngagementActionCenterController {

    private final EngagementActionCenterService service;
    private final EngagementHeldBackService heldBackService;
    private final EngagementAccessGuard accessGuard;

    /** @param days 1, 7 or 30: the last day, week or month, compared with the same length before it */
    @GetMapping("/action-center")
    public ResponseEntity<EngagementActionCenter> actionCenter(
            @RequestAttribute("user") CustomUserDetails user,
            @RequestParam("instituteId") String instituteId,
            @RequestParam(value = "days", required = false, defaultValue = "1") int days,
            @RequestParam(value = "fresh", required = false, defaultValue = "false") boolean fresh) {
        if (instituteId == null || instituteId.isBlank()) throw new InvalidRequestException("instituteId is required");
        if (!EngagementActionCenterService.PERIODS.contains(days)) {
            throw new InvalidRequestException("days must be 1, 7 or 30");
        }
        try {
            accessGuard.requireAdmin(user, instituteId);
        } catch (VacademyException e) {
            throw new ForbiddenException(e.getMessage());
        }
        return ResponseEntity.ok(service.build(instituteId, days, fresh));
    }

    /**
     * The Held back view: leads the engines are not contacting right now, why, and when they are next.
     *
     * @param engineId optional, one engine
     * @param reason   optional, one reason (CONTACT_LIMIT, OTHER_ENGINE, CALL_WAITING ...)
     */
    @GetMapping("/held-back")
    public ResponseEntity<EngagementHeldBack> heldBack(
            @RequestAttribute("user") CustomUserDetails user,
            @RequestParam("instituteId") String instituteId,
            @RequestParam(value = "engineId", required = false) String engineId,
            @RequestParam(value = "reason", required = false) String reason) {
        if (instituteId == null || instituteId.isBlank()) throw new InvalidRequestException("instituteId is required");
        try {
            accessGuard.requireAdmin(user, instituteId);
        } catch (VacademyException e) {
            throw new ForbiddenException(e.getMessage());
        }
        return ResponseEntity.ok(heldBackService.build(instituteId, engineId, reason));
    }
}
