package vacademy.io.notification_service.features.combot.controller;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.notification_service.config.InstituteStaffAccess;
import vacademy.io.notification_service.features.combot.dto.TrackingRequest;
import vacademy.io.notification_service.features.combot.service.TrackingService;

@RestController
@RequestMapping("/notification-service/v1/tracking")
@RequiredArgsConstructor
@Slf4j
public class TrackingController {

    private final TrackingService trackingService;

    /** The caller's own activity, or, for staff, that of someone in their institute. */
    @PostMapping("/log")
    public ResponseEntity<String> logEvent(@AuthenticationPrincipal CustomUserDetails user,
            @RequestHeader(value = "clientId", required = false) String clientId,
            @RequestBody TrackingRequest request) {
        InstituteStaffAccess.requireSelfOrStaff(user, clientId, request.getUserId());
        trackingService.logTrackingEvent(request);
        return ResponseEntity.ok("ok");
    }
}