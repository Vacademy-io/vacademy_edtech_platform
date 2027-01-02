package vacademy.io.admin_core_service.features.live_session.controller;

import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import vacademy.io.admin_core_service.core.security.OpenRouteGuard;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import vacademy.io.common.exceptions.VacademyException;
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
    ResponseEntity<String> registerGuestUser(@RequestBody GuestRegistrationRequestDTO requestDTO,
                                             HttpServletRequest request){
        if (requestDTO != null && refuseExistingRegistration(REGISTER_GUEST_ROUTE, request,
                requestDTO.getSessionId(), requestDTO.getEmail(), requestDTO.getMobileNumber())) {
            throw alreadyRegistered();
        }
        if (requestDTO != null) {
            checkUploads(REGISTER_GUEST_ROUTE, requestDTO.getSessionId(), requestDTO.getCustomFields());
        }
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
            @RequestBody PaidLiveSessionRegistrationRequestDTO requestDTO, HttpServletRequest request) {
        if (requestDTO != null && refuseExistingRegistration(REGISTER_AND_PAY_ROUTE, request,
                requestDTO.getSessionId(), requestDTO.getEmail(), requestDTO.getMobileNumber())) {
            throw alreadyRegistered();
        }
        if (requestDTO != null) {
            checkUploads(REGISTER_AND_PAY_ROUTE, requestDTO.getSessionId(), requestDTO.getCustomFields());
        }
        return ResponseEntity.ok(payable(liveSessionPaymentService.registerAndInitiate(requestDTO, null)));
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
            return ResponseEntity.ok(payable(liveSessionPaymentService.getPaymentInfoByRegistrationId(sessionId, registrationId)));
        }
        LiveSessionRegistrationPaymentResponseDTO info = liveSessionPaymentService.getPaymentInfo(sessionId, email, mobileNumber);
        return ResponseEntity.ok(payable(guardIdentityLookup(info, openRouteGuard, keepsIdentityLookup(info))));
    }

    @Autowired
    private vacademy.io.admin_core_service.features.invoice.service.InvoiceLinkSigner invoiceLinkSigner;

    /** The page puts this id on the payment page's address, which takes only a signed one. */
    private LiveSessionRegistrationPaymentResponseDTO payable(LiveSessionRegistrationPaymentResponseDTO info) {
        if (info != null) {
            info.setInvoiceId(invoiceLinkSigner.forApp(info.getInvoiceId()));
        }
        return info;
    }

    @Autowired(required = false)
    private vacademy.io.admin_core_service.core.security.OpenUploadFormCheck openUploadFormCheck;

    /** Files in the answers must have been uploaded for this session's registration form. */
    private void checkUploads(String route, String sessionId,
                              java.util.List<GuestRegistrationRequestDTO.CustomFieldValueDTO> answers) {
        if (openUploadFormCheck == null || answers == null) {
            return;
        }
        openUploadFormCheck.check(route, sessionId, answers.stream()
                .filter(java.util.Objects::nonNull)
                .map(GuestRegistrationRequestDTO.CustomFieldValueDTO::getValue)
                .toList());
    }

    static final String CHECK_EMAIL_ROUTE = "/live-session/check-email-registration";
    static final String REGISTER_GUEST_ROUTE = "/live-session/register-guest-user";
    static final String REGISTER_AND_PAY_ROUTE = "/live-session/register-and-pay";

    /**
     * {@code security.guest-registration-reuse.mode}: an anonymous register call for an email or
     * phone that is already registered for the session answers with that existing registration
     * id (and, on the free form, rewrites its answers). The id is what admits the guest, so
     * knowing someone's email is enough to take their seat. {@code log} (default) writes
     * {@code OPEN_ROUTE_WOULD_REFUSE ... reason=returns_existing_registration} and answers as
     * before; {@code enforce} answers 409 "already registered" and changes nothing, and the
     * guest uses the personal join link sent to them. Separate from
     * {@code security.open-routes.mode} because a returning guest on a new device is refused.
     */
    @Value("${security.guest-registration-reuse.mode:log}")
    String guestRegistrationReuseMode = "log";

    boolean refuseExistingRegistration(String route, HttpServletRequest request,
                                       String sessionId, String email, String mobileNumber) {
        if (openRouteGuard.signedInUser() != null || openRouteGuard.isInternalClient(request)) {
            return false;
        }
        Optional<String> existing;
        try {
            existing = liveSessionPaymentService.existingRegistrationId(sessionId, email, mobileNumber);
        } catch (Exception e) {
            return false;
        }
        if (existing.isEmpty()) {
            return false;
        }
        openRouteGuard.wouldRefuse(route, "returns_existing_registration", null);
        return "enforce".equalsIgnoreCase(guestRegistrationReuseMode == null ? "" : guestRegistrationReuseMode.trim());
    }

    private static VacademyException alreadyRegistered() {
        return new VacademyException(HttpStatus.CONFLICT,
                "You are already registered for this class. Please use the join link sent to you.");
    }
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

    @Autowired
    vacademy.io.admin_core_service.core.security.ReadRule readRule;

    @Autowired
    vacademy.io.admin_core_service.core.security.ReadTestsB2 readTests;

    /**
     * Whether the look-up by email or phone of a signed-in caller keeps the registration id and
     * the invoice id: for staff of the class's institute and a platform super admin. Any other
     * signed-in caller gets the answer of a caller without sign-in when security.reads.mode is
     * enforce. The institute is the one the answer carries, so nothing more is read.
     */
    private boolean keepsIdentityLookup(LiveSessionRegistrationPaymentResponseDTO info) {
        CustomUserDetails signedIn = openRouteGuard.signedInUser();
        return signedIn != null && readRule.allows("liveSession.paymentInfo", "not_staff", signedIn,
                () -> info == null || info.getRegistrationId() == null || info.getRegistrationId().isBlank()
                        || readTests.isStaffOfInstitute(signedIn, info.getInstituteId()));
    }
}
