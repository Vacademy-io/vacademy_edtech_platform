package vacademy.io.notification_service.controller;

import vacademy.io.notification_service.util.LogMask;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import vacademy.io.notification_service.dto.WhatsAppOTPRequest;
import vacademy.io.notification_service.dto.WhatsAppOTPResponse;
import vacademy.io.notification_service.dto.WhatsAppOTPVerifyRequest;
import vacademy.io.notification_service.service.WhatsAppOTPService;

@RestController
@RequestMapping("notification-service/internal/v1")
@Slf4j
public class WhatsAppOTPController {

    @Autowired
    private WhatsAppOTPService whatsAppOTPService;

    /**
     * Send WhatsApp OTP to the given phone number
     * This is an internal endpoint called by auth-service
     */
    @PostMapping("/send-whatsapp-otp")
    public ResponseEntity<WhatsAppOTPResponse> sendWhatsAppOtp(@RequestBody WhatsAppOTPRequest request) {
        log.info("Received request to send WhatsApp OTP to phone: {}", LogMask.phone(request.getPhoneNumber()));
        WhatsAppOTPResponse response = whatsAppOTPService.sendWhatsAppOtp(request);
        return ResponseEntity.ok(response);
    }

    /**
     * Send a WhatsApp OTP using the platform-default Meta credentials.
     * No institute scope — used for pre-signup flows (e.g. Vimotion onboarding).
     */
    @PostMapping("/send-platform-default-whatsapp-otp")
    public ResponseEntity<WhatsAppOTPResponse> sendPlatformDefaultWhatsAppOtp(
            @RequestBody WhatsAppOTPRequest request) {
        log.info("Received platform-default WhatsApp OTP request for phone: {}",
                LogMask.phone(request.getPhoneNumber()));
        WhatsAppOTPResponse response = whatsAppOTPService.sendPlatformDefaultOtp(
                request.getPhoneNumber());
        return ResponseEntity.ok(response);
    }

    /**
     * Verify WhatsApp OTP
     * This is an internal endpoint called by auth-service
     */
    @PostMapping("/verify-whatsapp-otp")
    public ResponseEntity<Boolean> verifyWhatsAppOtp(@RequestBody WhatsAppOTPVerifyRequest request) {
        log.info("Received request to verify WhatsApp OTP for phone: {}", LogMask.phone(request.getPhoneNumber()));
        Boolean isValid = whatsAppOTPService.verifyWhatsAppOtp(request.getPhoneNumber(), request.getOtp(),
                Boolean.TRUE.equals(request.getForLogin()), request.getCarriers());
        return ResponseEntity.ok(isValid);
    }

    /** As {@link OtpInternalController#useEmailOtp}, for a WhatsApp code. */
    @PostMapping("/use-whatsapp-otp")
    public ResponseEntity<Boolean> useWhatsAppOtp(@RequestBody WhatsAppOTPVerifyRequest request) {
        return ResponseEntity.ok(whatsAppOTPService.useWhatsAppOtpForLogin(request.getPhoneNumber(),
                request.getOtp()));
    }
}
