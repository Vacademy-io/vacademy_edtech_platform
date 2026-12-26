package vacademy.io.notification_service.controller;


import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import vacademy.io.common.notification.dto.EmailOTPRequest;
import vacademy.io.notification_service.dto.CustomEmailOtpRequest;
import vacademy.io.notification_service.features.email_otp.service.OTPService;
import vacademy.io.notification_service.service.EmailService;

@RestController
@RequestMapping("notification-service/internal/v1")
public class OtpInternalController {

    /** On the answer of send-email-otp: SENT, TOO_MANY, ADDRESS_REFUSED or FAILED. */
    public static final String CODE_MAIL_HEADER = "X-Code-Mail";

    @Autowired
    private OTPService otpService;

    @Autowired
    private EmailService emailService;

    /** The text of the answer is the same whatever happened; a caller that wants to know reads the header. */
    @PostMapping("/send-email-otp")
    public ResponseEntity<String> sendEmailOtp(@RequestBody EmailOTPRequest request, @RequestParam(name = "instituteId",required = false)String instituteId) {
        OTPService.CodeMail outcome = otpService.sendCodeMail(request.getTo(), request.getSubject(),
                request.getService(), request.getName(), instituteId, request.getProduct());
        return ResponseEntity.ok().header(CODE_MAIL_HEADER, outcome.name()).body("Email OTP sent successfully");
    }

    /** Whether a mail to this address would go out. Sends nothing. */
    @PostMapping("/email-takes-mail")
    public ResponseEntity<Boolean> emailTakesMail(@RequestBody EmailOTPRequest request) {
        return ResponseEntity.ok(emailService.takesMail(request.getTo()));
    }

    /**
     * OTP email from a chosen sender type, optionally in a caller-supplied HTML template.
     * Answers true when the code went out, false when the per-address limit was hit or
     * the send failed.
     */
    @PostMapping("/send-custom-email-otp")
    public ResponseEntity<Boolean> sendCustomEmailOtp(@RequestBody CustomEmailOtpRequest request) {
        return ResponseEntity.ok(otpService.sendCustomEmailOtp(request.getTo(), request.getInstituteId(),
                request.getEmailType(), request.getSubject(), request.getHtmlBody(), request.getName(),
                request.getService()));
    }

    @PostMapping("/verify-email-otp")
    public ResponseEntity<Boolean> verifyEmailOtp(@RequestBody EmailOTPRequest request) {
        return ResponseEntity.ok(otpService.verifyEmailOtp(request.getOtp(), request.getTo(),
                Boolean.TRUE.equals(request.getForLogin())));
    }

    /**
     * A sign-in that checked its code with {@code forLogin} uses the code up here, just before it
     * hands out tokens. False = the code has already signed someone in.
     */
    @PostMapping("/use-email-otp")
    public ResponseEntity<Boolean> useEmailOtp(@RequestBody EmailOTPRequest request) {
        return ResponseEntity.ok(otpService.useEmailOtpForLogin(request.getTo(), request.getOtp()));
    }

}