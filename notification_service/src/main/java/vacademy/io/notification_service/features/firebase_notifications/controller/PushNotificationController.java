package vacademy.io.notification_service.features.firebase_notifications.controller;


import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.auth.util.SuperAdminAuthUtil;
import vacademy.io.notification_service.features.firebase_notifications.service.PushNotificationService;
import vacademy.io.notification_service.features.firebase_notifications.repository.FcmTokenRepository;
import vacademy.io.notification_service.features.firebase_notifications.entity.FcmToken;
import vacademy.io.notification_service.features.firebase_notifications.dto.FcmTokenRequest;
import vacademy.io.notification_service.features.firebase_notifications.dto.FcmNotificationRequest;
import vacademy.io.notification_service.features.firebase_notifications.dto.BulkPushRequest;
import vacademy.io.notification_service.features.firebase_notifications.dto.SystemAlertRequest;
import vacademy.io.notification_service.features.announcements.service.AnnouncementEventService;
import vacademy.io.notification_service.features.announcements.dto.AnnouncementEvent;
import vacademy.io.notification_service.features.announcements.enums.EventType;
import vacademy.io.notification_service.features.announcements.enums.ModeType;

import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;



@Slf4j
@RestController
@RequestMapping("/notification-service/push-notifications")
@CrossOrigin(origins = "*")
public class PushNotificationController {

    @Autowired
    private PushNotificationService pushNotificationService;

    @Autowired
    private FcmTokenRepository fcmTokenRepository;

    @Autowired
    private AnnouncementEventService announcementEventService;

    /**
     * {@code security.push-register.mode}, for register calls without a sign-in (older learner
     * app builds send none):
     * <ul>
     *   <li>{@code log}: accepted, {@code PUSH_REGISTER_WOULD_REFUSE reason=...} is written;</li>
     *   <li>{@code guard} (default): accepted unless the token is active for another user
     *       ({@code token_of_other_user}) or, with {@code security.push-register.anonymous-new-device=refuse},
     *       the device is not one this user already registered ({@code new_device});</li>
     *   <li>{@code enforce}: 401 for every call without a sign-in.</li>
     * </ul>
     */
    @org.springframework.beans.factory.annotation.Value("${security.push-register.mode:guard}")
    String pushRegisterMode = "guard";

    @org.springframework.beans.factory.annotation.Value("${security.push-register.anonymous-new-device:allow}")
    String anonymousNewDevice = "allow";

    /**
     * {@code security.push-deactivate.mode}: {@code log} lets a caller without a
     * sign-in turn off a device whose token they present and writes
     * {@code PUSH_DEACTIVATE_WOULD_REFUSE reason=anonymous}; {@code enforce} (default) answers 401.
     * A signed-in caller only turns off their own registration.
     */
    @org.springframework.beans.factory.annotation.Value("${security.push-deactivate.mode:enforce}")
    String pushDeactivateMode = "enforce";

    /** Why a register call without a sign-in is worth refusing, most specific reason first. */
    String anonymousReason(FcmTokenRequest request) {
        if (fcmTokenRepository.existsByTokenAndIsActiveTrueAndUserIdNot(request.getToken(), request.getUserId())) {
            return "token_of_other_user";
        }
        boolean known = fcmTokenRepository.existsByTokenAndUserId(request.getToken(), request.getUserId())
                || knownDevice(request).isPresent();
        return known ? "anonymous" : "new_device";
    }

    private Optional<FcmToken> knownDevice(FcmTokenRequest request) {
        return request.getDeviceId() == null || request.getDeviceId().isBlank() ? Optional.empty()
                : fcmTokenRepository.findByUserIdAndDeviceId(request.getUserId(), request.getDeviceId());
    }

    private boolean refusesAnonymous(String reason) {
        if (isEnforcing(pushRegisterMode)) {
            return true;
        }
        if (pushRegisterMode == null || !"guard".equalsIgnoreCase(pushRegisterMode.trim())) {
            return false;
        }
        return "token_of_other_user".equals(reason) || ("new_device".equals(reason)
                && anonymousNewDevice != null && "refuse".equalsIgnoreCase(anonymousNewDevice.trim()));
    }

    static boolean isEnforcing(String mode) {
        return mode != null && "enforce".equalsIgnoreCase(mode.trim());
    }

    private static String safe(String s) {
        if (s == null || s.isBlank()) {
            return "-";
        }
        return s.matches("[A-Za-z0-9_-]{1,64}") ? s : "other";
    }

    /**
     * Register FCM token for a user. A signed-in caller can only register a device for
     * themselves; a signed-out call is staged by {@code security.push-register.mode}.
     */
    @PostMapping("/register")
    public ResponseEntity<Map<String, Object>> registerToken(@AuthenticationPrincipal CustomUserDetails user,
                                                             @RequestBody FcmTokenRequest request) {
        Map<String, Object> response = new HashMap<>();

        if (user == null) {
            String reason = anonymousReason(request);
            boolean refuse = refusesAnonymous(reason);
            log.warn("{} reason={} platform={} institute={}",
                    refuse ? "PUSH_REGISTER_REFUSED" : "PUSH_REGISTER_WOULD_REFUSE", reason,
                    safe(request.getPlatform()), safe(request.getInstituteId()));
            if (refuse) {
                response.put("success", false);
                response.put("message", "Please sign in to turn on notifications for this device");
                return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(response);
            }
        } else if (user.getUserId() == null || !user.getUserId().equals(request.getUserId())) {
            response.put("success", false);
            response.put("message", "A signed-in user can only register a device for themselves");
            return ResponseEntity.status(HttpStatus.FORBIDDEN).body(response);
        }

        try {
            // Signed in on this device now, so it is no longer anyone else's. A caller without a sign-in
            // never takes a device over.
            if (user != null) {
                fcmTokenRepository.deactivateTokenOfOtherUsers(request.getToken(), request.getUserId());
            }

            // Check if this user/device is already registered. A row turned off at logout is turned
            // on again: the (user, device) pair is unique, so a second insert would fail.
            Optional<FcmToken> existingToken = knownDevice(request);

            if (existingToken.isPresent()) {
                // Update existing token
                FcmToken token = existingToken.get();
                token.setToken(request.getToken());
                token.setPlatform(request.getPlatform());
                token.setInstituteId(request.getInstituteId());
                token.setIsActive(true);
                fcmTokenRepository.save(token);
                
                response.put("success", true);
                response.put("message", "FCM token updated successfully");
                response.put("tokenId", token.getId());
            } else {
                // Create new token
                FcmToken newToken = new FcmToken(
                    request.getInstituteId(),
                    request.getUserId(),
                    request.getToken(),
                    request.getPlatform(),
                    request.getDeviceId()
                );
                
                FcmToken savedToken = fcmTokenRepository.save(newToken);
                
                response.put("success", true);
                response.put("message", "FCM token registered successfully");
                response.put("tokenId", savedToken.getId());
            }

            return ResponseEntity.ok(response);
            
        } catch (Exception e) {
            response.put("success", false);
            response.put("message", "Failed to register FCM token: " + e.getMessage());
            return ResponseEntity.badRequest().body(response);
        }
    }

    /**
     * Send test notification
     */
    @PostMapping("/send-test")
    public ResponseEntity<Map<String, Object>> sendTestNotification(@AuthenticationPrincipal CustomUserDetails user,
                                                                    @RequestBody FcmNotificationRequest request) {
        SuperAdminAuthUtil.requireSuperAdmin(user);
        Map<String, Object> response = new HashMap<>();
        
        try {
            Map<String, String> data = new HashMap<>();
            data.put("type", "test");
            data.put("timestamp", String.valueOf(System.currentTimeMillis()));

            pushNotificationService.sendNotificationToUser(
                request.getInstituteId(),
                request.getUserId(),
                request.getTitle(),
                request.getBody(),
                data
            );

            response.put("success", true);
            response.put("message", "Test notification sent successfully");
            return ResponseEntity.ok(response);
            
        } catch (Exception e) {
            response.put("success", false);
            response.put("message", "Failed to send test notification: " + e.getMessage());
            return ResponseEntity.badRequest().body(response);
        }
    }

    /**
     * Deactivate FCM token
     */
    @PostMapping("/deactivate")
    public ResponseEntity<Map<String, Object>> deactivateToken(@AuthenticationPrincipal CustomUserDetails user,
                                                               @RequestParam String token) {
        Map<String, Object> response = new HashMap<>();

        if (user == null) {
            boolean refuse = isEnforcing(pushDeactivateMode);
            log.warn("{} reason=anonymous", refuse ? "PUSH_DEACTIVATE_REFUSED" : "PUSH_DEACTIVATE_WOULD_REFUSE");
            if (refuse) {
                response.put("success", false);
                response.put("message", "Please sign in to turn off notifications for this device");
                return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(response);
            }
        }

        try {
            if (user == null) {
                fcmTokenRepository.deactivateTokenByToken(token);
            } else {
                fcmTokenRepository.deactivateTokenOfUser(token, user.getUserId());
            }

            response.put("success", true);
            response.put("message", "FCM token deactivated successfully");
            return ResponseEntity.ok(response);

        } catch (Exception e) {
            response.put("success", false);
            response.put("message", "Failed to deactivate FCM token: " + e.getMessage());
            return ResponseEntity.badRequest().body(response);
        }
    }

    /**
     * Internal endpoint: Send push notification to multiple users
     */
    @PostMapping("/internal/send-to-users")
    public ResponseEntity<Map<String, Object>> sendToUsers(@RequestBody BulkPushRequest request) {
        Map<String, Object> response = new HashMap<>();

        try {
            for (String userId : request.getUserIds()) {
                pushNotificationService.sendNotificationToUser(
                        request.getInstituteId(),
                        userId,
                        request.getTitle(),
                        request.getBody(),
                        request.getData() != null ? request.getData() : Map.of()
                );
            }

            response.put("success", true);
            response.put("message", "Push notifications sent to " + request.getUserIds().size() + " users");
            return ResponseEntity.ok(response);

        } catch (Exception e) {
            response.put("success", false);
            response.put("message", "Failed to send push notifications: " + e.getMessage());
            return ResponseEntity.badRequest().body(response);
        }
    }

    /**
     * Internal endpoint: Send system alert (SSE) to multiple users
     */
    @PostMapping("/internal/send-system-alert")
    public ResponseEntity<Map<String, Object>> sendSystemAlert(@RequestBody SystemAlertRequest request) {
        Map<String, Object> response = new HashMap<>();

        try {
            AnnouncementEvent event = AnnouncementEvent.builder()
                    .type(EventType.SYSTEM_ALERT)
                    .modeType(ModeType.SYSTEM_ALERT)
                    .instituteId(request.getInstituteId())
                    .data(Map.of("title", request.getTitle(), "body", request.getBody()))
                    .timestamp(LocalDateTime.now())
                    .priority("MEDIUM")
                    .persistent(true)
                    .eventId("system_alert_" + System.currentTimeMillis())
                    .build();

            announcementEventService.sendToUsers(request.getUserIds(), event);

            response.put("success", true);
            response.put("message", "System alert sent to " + request.getUserIds().size() + " users");
            return ResponseEntity.ok(response);

        } catch (Exception e) {
            response.put("success", false);
            response.put("message", "Failed to send system alert: " + e.getMessage());
            return ResponseEntity.badRequest().body(response);
        }
    }
}