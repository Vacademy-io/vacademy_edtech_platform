package vacademy.io.notification_service.features.send.controller;

import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.notification_service.features.announcements.security.AnnouncementAccessGuard;
import vacademy.io.notification_service.features.send.dto.SendProgressDTO;
import vacademy.io.notification_service.features.send.service.BulkSendProgressService;

import java.util.List;

/** Progress and time left of an institute's bulk email sends, for the admin dashboard. */
@RestController
@RequiredArgsConstructor
@RequestMapping("notification-service/v1/send/progress")
public class BulkSendProgressController {

    private final BulkSendProgressService progressService;
    private final AnnouncementAccessGuard accessGuard;

    /** Unfinished sends, and those finished in the last half hour, newest first. */
    @GetMapping
    public ResponseEntity<List<SendProgressDTO>> recentSends(@AuthenticationPrincipal CustomUserDetails user,
            @RequestHeader(value = "clientId", required = false) String clientId,
            @RequestParam String instituteId) {
        accessGuard.requireStaff(user, clientId, instituteId);
        return ResponseEntity.ok(progressService.recentSends(instituteId));
    }

    /** One send, by the sourceId its parts were sent with (or the batch id of a single batch). */
    @GetMapping("/{sendId}")
    public ResponseEntity<SendProgressDTO> send(@AuthenticationPrincipal CustomUserDetails user,
            @RequestHeader(value = "clientId", required = false) String clientId,
            @RequestParam String instituteId,
            @PathVariable String sendId) {
        accessGuard.requireStaff(user, clientId, instituteId);
        SendProgressDTO progress = progressService.send(instituteId, sendId);
        return progress == null ? ResponseEntity.notFound().build() : ResponseEntity.ok(progress);
    }
}
