package vacademy.io.admin_core_service.features.user_subscription.controller;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import vacademy.io.admin_core_service.features.user_subscription.dto.CouponVerificationRequestDTO;
import vacademy.io.admin_core_service.features.user_subscription.dto.CouponVerificationResponseDTO;
import vacademy.io.admin_core_service.features.user_subscription.service.ReferralOptionService;

@RestController
@RequestMapping("/admin-core-service/open/v1/user-subscription")
public class CouponVerificationController {

    @Autowired
    private ReferralOptionService referralOptionService;

    /**
     * {@code coupon.check.answer} (env COUPON_CHECK_ANSWER): what the check tells the enrolment
     * page about a referral code that can be used. {@code full} (default) answers with the
     * source type and the source id of the code; for a referral code the source id is the member
     * it belongs to. {@code minimal} leaves the source id empty: the page needs to know that the
     * code can be used, and an enrolment finds the member from the code itself. Any other value
     * is read as {@code full}.
     */
    @Value("${coupon.check.answer:full}")
    String couponCheckAnswer = "full";

    @PostMapping("/verify")
    public ResponseEntity<CouponVerificationResponseDTO> verifyCouponCode(
        @RequestParam String couponCode,
        @RequestParam String referralOptionId,
        @RequestBody CouponVerificationRequestDTO request) {

        CouponVerificationResponseDTO response = referralOptionService.verifyCouponCode(
            couponCode,
            referralOptionId,
            request
        );
        // minimal: the page learns that the code can be used, not whose it is.
        if (response != null && "minimal".equalsIgnoreCase(couponCheckAnswer == null ? "" : couponCheckAnswer.trim())) {
            response.setSourceId(null);
        }

        return ResponseEntity.ok(response);
    }
}
