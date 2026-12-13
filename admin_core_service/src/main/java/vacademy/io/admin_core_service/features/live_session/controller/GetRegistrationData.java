package vacademy.io.admin_core_service.features.live_session.controller;

import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import vacademy.io.admin_core_service.core.security.OpenRouteGuard;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import vacademy.io.admin_core_service.features.live_session.dto.GuestRegistrationRequestDTO;
import vacademy.io.admin_core_service.features.live_session.dto.LiveSessionRegistrationPaymentResponseDTO;
import vacademy.io.admin_core_service.features.live_session.dto.PaidLiveSessionRegistrationRequestDTO;
import vacademy.io.admin_core_service.features.live_session.dto.RegistrationFromResponseDTO;
import vacademy.io.admin_core_service.features.live_session.service.*;
import vacademy.io.common.auth.model.CustomUserDetails;
import org.springframework.web.bind.annotation.*;

import java.util.Optional;

@RestController
@RequestMapping("/admin-core-service/live-session")
@RequiredArgsConstructor
public class GetRegistrationData {

    private final GetRegistrationDataService getRegistrationFromResponseDTO;

    @Autowired
    RegistrationService registrationService;

    @Autowired
    GetSessionByIdService getSessionByIdService;

    @Autowired
    LiveSessionPaymentService liveSessionPaymentService;

    @Autowired
    OpenRouteGuard openRouteGuard;

    @GetMapping("/get-registration-data")
    ResponseEntity<RegistrationFromResponseDTO> getRegistrationData(@RequestParam("sessionId") String SessionId) {
        return ResponseEntity.ok( getRegistrationFromResponseDTO.getRegistrationData(SessionId));
    }

    @PostMapping("/register-guest-user")
    ResponseEntity<String> registerGuestUser(@RequestBody GuestRegistrationRequestDTO requestDTO){
        return ResponseEntity.ok(registrationService.saveGuestUserDetails(requestDTO));
    }

    @GetMapping("/check-email-registration")
    public ResponseEntity<String> checkEmailRegistration(
            @RequestParam("email") String email,
            @RequestParam("sessionId") String sessionId,
            HttpServletRequest request
    ) {
        // No frontend or service calls this route, and its answer is the registration id that
        // admits a guest to a paid session. Staged: logged, refused when enforcing.
        if (openRouteGuard.signedInUser() == null && !openRouteGuard.isInternalClient(request)) {
            openRouteGuard.refuseOrLog(CHECK_EMAIL_ROUTE, "no_known_caller", null);
        }
        Optional<String> registrationId = getRegistrationFromResponseDTO.checkEmailRegistration(email, sessionId);
        return ResponseEntity.ok(registrationId.orElse(""));
    }


    @GetMapping("/get-earliest-schedule-id")
    ResponseEntity<String> getEarliestScheduleId(@RequestParam("sessionId") String sessionId){
        return ResponseEntity.ok(getSessionByIdService.findEarliestSchedule(sessionId));
    }

    // ── Paid live sessions (open endpoints — whitelisted in ApplicationSecurityConfig) ──

    /**
     * Registers the guest AND raises the fee invoice in one call. For free
     * sessions this behaves like /register-guest-user. The client settles the
     * returned invoice via the open /pay/invoice/{invoiceId} page.
     */
    @PostMapping("/register-and-pay")
    ResponseEntity<LiveSessionRegistrationPaymentResponseDTO> registerAndPay(
            @RequestBody PaidLiveSessionRegistrationRequestDTO requestDTO) {
        return ResponseEntity.ok(liveSessionPaymentService.registerAndInitiate(requestDTO, null));
    }

    /**
     * Payment requirement + this guest's registration/payment state for a
     * session, looked up by email and/or mobile number (phone-identity
     * institutes register without an email), or by the registration id carried
     * in a registrant's personal join link.
     */
    @GetMapping("/payment-info")
    ResponseEntity<LiveSessionRegistrationPaymentResponseDTO> getPaymentInfo(
            @RequestParam("sessionId") String sessionId,
            @RequestParam(value = "email", required = false) String email,
            @RequestParam(value = "mobileNumber", required = false) String mobileNumber,
            @RequestParam(value = "registrationId", required = false) String registrationId) {
        if (registrationId != null && !registrationId.isBlank()) {
            return ResponseEntity.ok(liveSessionPaymentService.getPaymentInfoByRegistrationId(sessionId, registrationId));
        }
        LiveSessionRegistrationPaymentResponseDTO info = liveSessionPaymentService.getPaymentInfo(sessionId, email, mobileNumber);
        return ResponseEntity.ok(guardIdentityLookup(info, openRouteGuard, openRouteGuard.signedInUser() != null));
    }

    static final String CHECK_EMAIL_ROUTE = "/live-session/check-email-registration";
    static final String PAYMENT_INFO_ROUTE = "/live-session/payment-info";

    /**
     * An anonymous lookup by email or phone hands back the registration id (and invoice id) of
     * whoever registered with that contact, and the registration id is what admits a guest to
     * the class. The register page then asks for an OTP, but only in the browser. Staged:
     * logged as {@code identity_lookup_returns_registration}; when enforcing, those ids are
     * left out and only the payment requirement and status are returned.
     */
    static LiveSessionRegistrationPaymentResponseDTO guardIdentityLookup(
            LiveSessionRegistrationPaymentResponseDTO info, OpenRouteGuard guard, boolean signedIn) {
        if (info == null || signedIn || info.getRegistrationId() == null || info.getRegistrationId().isBlank()) {
            return info;
        }
        if (guard.wouldRefuse(PAYMENT_INFO_ROUTE, "identity_lookup_returns_registration", info.getInstituteId())) {
            info.setRegistrationId(null);
            info.setInvoiceId(null);
        }
        return info;
    }
}
