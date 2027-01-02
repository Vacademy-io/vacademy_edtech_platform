package vacademy.io.admin_core_service.features.suborg.registration.controller;

import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import vacademy.io.admin_core_service.core.security.OpenExtraFieldsAnswer;
import vacademy.io.admin_core_service.features.suborg.registration.dto.SubOrgRegistrationFlowDTOs;
import vacademy.io.admin_core_service.features.suborg.registration.dto.SubOrgRegistrationFlowDTOs.CompleteRegistrationRequestDTO;
import vacademy.io.admin_core_service.features.suborg.registration.dto.SubOrgRegistrationFlowDTOs.CompleteRegistrationResponseDTO;
import vacademy.io.admin_core_service.features.suborg.registration.dto.SubOrgRegistrationFlowDTOs.PublicTemplateDTO;
import vacademy.io.admin_core_service.features.suborg.registration.dto.SubOrgRegistrationFlowDTOs.RegistrationStatusResponseDTO;
import vacademy.io.admin_core_service.features.suborg.registration.dto.SubOrgRegistrationFlowDTOs.ResendOtpRequestDTO;
import vacademy.io.admin_core_service.features.suborg.registration.dto.SubOrgRegistrationFlowDTOs.StartRegistrationRequestDTO;
import vacademy.io.admin_core_service.features.suborg.registration.dto.SubOrgRegistrationFlowDTOs.StartRegistrationResponseDTO;
import vacademy.io.admin_core_service.features.suborg.registration.dto.SubOrgRegistrationFlowDTOs.UpdateDetailsRequestDTO;
import vacademy.io.admin_core_service.features.suborg.registration.dto.SubOrgRegistrationFlowDTOs.VerifyOtpRequestDTO;
import vacademy.io.admin_core_service.features.suborg.registration.service.SubOrgRegistrationService;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;

/**
 * PUBLIC endpoints for the open sub-org self-registration wizard.
 * Whitelisted via the existing /admin-core-service/open/** rule — no auth.
 * OTP verification is enforced server-side in SubOrgRegistrationService.
 */
@RestController
@RequestMapping("/admin-core-service/open/v1/sub-org-registration")
@RequiredArgsConstructor
@Tag(name = "Open Sub-Org Registration", description = "Public self-registration flow")
public class OpenSubOrgRegistrationController {

    /** Entries of the identity check summary that the registration page does not read. */
    private static final Set<String> SUMMARY_ENTRIES_NOT_READ = Set.of("dob", "pan_name");

    private final SubOrgRegistrationService registrationService;
    private final vacademy.io.admin_core_service.features.suborg.registration.service.SubOrgRegistrationKycService kycService;

    /** {@code open.extra-fields.answer}: {@code full} unless the deployment says {@code minimal}. */
    @Autowired
    OpenExtraFieldsAnswer extraFields = new OpenExtraFieldsAnswer();

    @GetMapping("/template")
    public ResponseEntity<PublicTemplateDTO> getTemplate(
            @RequestParam("instituteId") String instituteId,
            @RequestParam("code") String code) {
        return ResponseEntity.ok(registrationService.getTemplate(instituteId, code));
    }

    @PostMapping("/start")
    public ResponseEntity<StartRegistrationResponseDTO> start(
            @RequestBody StartRegistrationRequestDTO request) {
        return ResponseEntity.ok(registrationService.start(request));
    }

    /** Edit DETAILS of a DRAFT/OTP_VERIFIED registration; DRAFT response = re-verify OTP. */
    @PostMapping("/update-details")
    public ResponseEntity<StartRegistrationResponseDTO> updateDetails(
            @RequestBody UpdateDetailsRequestDTO request) {
        return ResponseEntity.ok(registrationService.updateDetails(request));
    }

    /** Status poll for the payment-result/return page (public; minimal fields only). */
    @GetMapping("/status")
    public ResponseEntity<RegistrationStatusResponseDTO> status(
            @RequestParam("registrationId") String registrationId) {
        return ResponseEntity.ok(registrationService.getRegistrationStatus(registrationId));
    }

    @PostMapping("/verify-otp")
    public ResponseEntity<StartRegistrationResponseDTO> verifyOtp(
            @RequestBody VerifyOtpRequestDTO request) {
        return ResponseEntity.ok(
                registrationService.verifyOtp(request.getRegistrationId(), request.getOtp()));
    }

    /** Resume an in-flight registration by email — sends a fresh OTP to it. */
    @PostMapping("/resume")
    public ResponseEntity<StartRegistrationResponseDTO> resume(
            @RequestBody SubOrgRegistrationFlowDTOs.ResumeRegistrationRequestDTO request) {
        return ResponseEntity.ok(registrationService.resume(request));
    }

    /** Strict OTP check for resume; returns the prefill snapshot + current status. */
    @PostMapping("/resume-verify")
    public ResponseEntity<SubOrgRegistrationFlowDTOs.ResumeVerifyResponseDTO> resumeVerify(
            @RequestBody SubOrgRegistrationFlowDTOs.ResumeVerifyRequestDTO request) {
        return ResponseEntity.ok(registrationService.resumeVerify(request));
    }

    /** Fresh gateway session for a PENDING_PAYMENT registration. */
    @PostMapping("/retry-payment")
    public ResponseEntity<CompleteRegistrationResponseDTO> retryPayment(
            @RequestBody SubOrgRegistrationFlowDTOs.RetryPaymentRequestDTO request) {
        return ResponseEntity.ok(registrationService.retryPayment(request));
    }

    @PostMapping("/resend-otp")
    public ResponseEntity<Map<String, String>> resendOtp(
            @RequestBody ResendOtpRequestDTO request) {
        registrationService.resendOtp(request.getRegistrationId());
        return ResponseEntity.ok(Map.of("status", "SENT"));
    }

    @PostMapping("/complete")
    public ResponseEntity<CompleteRegistrationResponseDTO> complete(
            @RequestBody CompleteRegistrationRequestDTO request) {
        return ResponseEntity.ok(registrationService.complete(request));
    }

    // ---- DigiLocker KYC (Cashfree SecureID) ----

    @PostMapping("/kyc/start")
    public ResponseEntity<SubOrgRegistrationFlowDTOs.StartKycResponseDTO> startKyc(
            @RequestBody SubOrgRegistrationFlowDTOs.StartKycRequestDTO request) {
        return ResponseEntity.ok(
                kycService.startKyc(request.getRegistrationId(), request.getRedirectUrl()));
    }

    @GetMapping("/kyc/status")
    public ResponseEntity<SubOrgRegistrationFlowDTOs.KycStatusResponseDTO> kycStatus(
            @RequestParam("registrationId") String registrationId) {
        SubOrgRegistrationFlowDTOs.KycStatusResponseDTO status = kycService.getKycStatus(registrationId);
        if (extraFields.isMinimal()) {
            keepSummaryEntriesThePageReads(status);
        }
        return ResponseEntity.ok(status);
    }

    /**
     * Leaves the summary with the entries the page prints. An entry that is left out looks like
     * one the identity check never returned (no such key), and a summary with nothing left looks
     * like a summary that was never built (null).
     */
    private static void keepSummaryEntriesThePageReads(SubOrgRegistrationFlowDTOs.KycStatusResponseDTO status) {
        if (status == null || status.getSummary() == null) {
            return;
        }
        Map<String, String> kept = new HashMap<>();
        status.getSummary().forEach((key, value) -> {
            if (key == null || !SUMMARY_ENTRIES_NOT_READ.contains(key)) {
                kept.put(key, value);
            }
        });
        status.setSummary(kept.isEmpty() ? null : kept);
    }

    /**
     * Cashfree SecureID webhook (register in Merchant Dashboard → Developers → Webhooks).
     * Raw body is required for signature verification — do not bind to a DTO.
     */
    @PostMapping("/kyc/webhook")
    public ResponseEntity<String> kycWebhook(
            @RequestBody String payload,
            @RequestHeader(value = "x-webhook-signature", required = false) String signature,
            @RequestHeader(value = "x-webhook-timestamp", required = false) String timestamp) {
        try {
            kycService.handleWebhook(payload, signature, timestamp);
            return ResponseEntity.ok("OK");
        } catch (Exception e) {
            return ResponseEntity.status(401).body("Invalid signature");
        }
    }
}
