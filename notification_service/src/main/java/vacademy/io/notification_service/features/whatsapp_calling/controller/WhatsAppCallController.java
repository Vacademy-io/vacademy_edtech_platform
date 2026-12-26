package vacademy.io.notification_service.features.whatsapp_calling.controller;

import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.notification_service.config.InstituteStaffAccess;
import vacademy.io.notification_service.features.whatsapp_calling.dto.CallDTO;
import vacademy.io.notification_service.features.whatsapp_calling.dto.CallingEligibility;
import vacademy.io.notification_service.features.whatsapp_calling.service.WhatsAppCallingException;
import vacademy.io.notification_service.features.whatsapp_calling.service.WhatsAppCallingService;

import java.util.List;
import java.util.Map;

/**
 * WhatsApp calling from the Inbox. Under /v1/inbox/** so it is already behind sign-in; every
 * method also requires staff of the institute it names (calls spend the institute's Meta credit).
 */
@RestController
@RequestMapping("/notification-service/v1/inbox/calls")
@RequiredArgsConstructor
public class WhatsAppCallController {

    private final WhatsAppCallingService callingService;

    @GetMapping("/eligibility")
    public CallingEligibility eligibility(
            @AuthenticationPrincipal CustomUserDetails user,
            @RequestHeader(value = "clientId", required = false) String clientId,
            @RequestParam String instituteId, @RequestParam String phone,
            @RequestParam(required = false) Long askedAfter) {
        InstituteStaffAccess.requireStaff(user, clientId, instituteId);
        return callingService.eligibility(instituteId, phone, askedAfter);
    }

    @PostMapping("/enable")
    public Map<String, Object> enable(
            @AuthenticationPrincipal CustomUserDetails user,
            @RequestHeader(value = "clientId", required = false) String clientId,
            @RequestBody Map<String, String> body) {
        String instituteId = body.get("instituteId");
        InstituteStaffAccess.requireStaff(user, clientId, instituteId);
        callingService.enableCalling(instituteId);
        return Map.of("success", true);
    }

    @PostMapping("/permission-request")
    public Map<String, Object> requestPermission(
            @AuthenticationPrincipal CustomUserDetails user,
            @RequestHeader(value = "clientId", required = false) String clientId,
            @RequestBody Map<String, String> body) {
        String instituteId = body.get("instituteId");
        InstituteStaffAccess.requireStaff(user, clientId, instituteId);
        callingService.requestPermission(instituteId, body.get("phone"), body.get("text"));
        return Map.of("success", true);
    }

    @PostMapping("/start")
    public CallDTO start(
            @AuthenticationPrincipal CustomUserDetails user,
            @RequestHeader(value = "clientId", required = false) String clientId,
            @RequestBody Map<String, String> body) {
        String instituteId = body.get("instituteId");
        InstituteStaffAccess.requireStaff(user, clientId, instituteId);
        return callingService.startCall(instituteId, body.get("phone"), body.get("sdp"), user.getUserId());
    }

    /** Learner calls ringing right now, for the "incoming call" bar. */
    @GetMapping("/ringing")
    public List<CallDTO> ringing(
            @AuthenticationPrincipal CustomUserDetails user,
            @RequestHeader(value = "clientId", required = false) String clientId,
            @RequestParam String instituteId) {
        InstituteStaffAccess.requireStaff(user, clientId, instituteId);
        return callingService.ringing(instituteId);
    }

    /** Learner calls nobody answered since {@code since} (epoch ms), for the missed-call alert. */
    @GetMapping("/missed")
    public List<CallDTO> missed(
            @AuthenticationPrincipal CustomUserDetails user,
            @RequestHeader(value = "clientId", required = false) String clientId,
            @RequestParam String instituteId,
            @RequestParam(defaultValue = "0") long since) {
        InstituteStaffAccess.requireStaff(user, clientId, instituteId);
        return callingService.missed(instituteId, since);
    }

    @GetMapping("/history")
    public List<CallDTO> history(
            @AuthenticationPrincipal CustomUserDetails user,
            @RequestHeader(value = "clientId", required = false) String clientId,
            @RequestParam String instituteId, @RequestParam String phone,
            @RequestParam(defaultValue = "30") int limit) {
        InstituteStaffAccess.requireStaff(user, clientId, instituteId);
        return callingService.history(instituteId, phone, limit);
    }

    @GetMapping("/{callId}")
    public CallDTO get(
            @AuthenticationPrincipal CustomUserDetails user,
            @RequestHeader(value = "clientId", required = false) String clientId,
            @PathVariable String callId, @RequestParam String instituteId) {
        InstituteStaffAccess.requireStaff(user, clientId, instituteId);
        return callingService.get(instituteId, callId);
    }

    @PostMapping("/{callId}/accept")
    public CallDTO accept(
            @AuthenticationPrincipal CustomUserDetails user,
            @RequestHeader(value = "clientId", required = false) String clientId,
            @PathVariable String callId, @RequestBody Map<String, String> body) {
        String instituteId = body.get("instituteId");
        InstituteStaffAccess.requireStaff(user, clientId, instituteId);
        return callingService.acceptCall(instituteId, callId, body.get("sdp"), user.getUserId());
    }

    @PostMapping("/{callId}/reject")
    public Map<String, Object> reject(
            @AuthenticationPrincipal CustomUserDetails user,
            @RequestHeader(value = "clientId", required = false) String clientId,
            @PathVariable String callId, @RequestBody Map<String, String> body) {
        String instituteId = body.get("instituteId");
        InstituteStaffAccess.requireStaff(user, clientId, instituteId);
        callingService.rejectCall(instituteId, callId);
        return Map.of("success", true);
    }

    @PostMapping("/{callId}/terminate")
    public Map<String, Object> terminate(
            @AuthenticationPrincipal CustomUserDetails user,
            @RequestHeader(value = "clientId", required = false) String clientId,
            @PathVariable String callId, @RequestBody Map<String, String> body) {
        String instituteId = body.get("instituteId");
        InstituteStaffAccess.requireStaff(user, clientId, instituteId);
        callingService.terminate(instituteId, callId);
        return Map.of("success", true);
    }

    /** Meta's refusal (or ours) as JSON with a code, so the UI can explain it. */
    @ExceptionHandler(WhatsAppCallingException.class)
    public ResponseEntity<Map<String, String>> onCallingError(WhatsAppCallingException e) {
        return ResponseEntity.status(e.getStatus()).body(Map.of("code", e.getCode(), "message", e.getMessage()));
    }
}
