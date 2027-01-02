package vacademy.io.admin_core_service.features.user_subscription.controller;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import vacademy.io.admin_core_service.core.security.InstituteAccessValidator;
import vacademy.io.admin_core_service.features.user_subscription.dto.CouponCodeResponseDTO;
import vacademy.io.admin_core_service.features.user_subscription.entity.CouponCode;
import vacademy.io.admin_core_service.features.user_subscription.enums.CouponSourceType;
import vacademy.io.admin_core_service.features.user_subscription.service.CouponCodeService;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.exceptions.ForbiddenException;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Coupon lookups by source and by code.
 *
 * <p>A person may read the referral coupon that is their own (source type USER, source = their
 * user id). Every other coupon is for staff of the institute that owns it, here as on the
 * coupon management routes. A caller who may not read a coupon gets the answer of a coupon
 * that does not exist, so a code cannot be confirmed by asking.
 */
@RestController
@RequestMapping("/admin-core-service/coupon/v1")
public class CouponCodeController {

    @Autowired
    private CouponCodeService couponCodeService;

    @Autowired
    private vacademy.io.admin_core_service.features.shortlink.service.ShortUrlManagementService shortUrlManagementService;

    @Autowired
    private InstituteAccessValidator validator;

    /** The caller's own referral coupon. */
    private static boolean isOwn(CustomUserDetails caller, String sourceId, String sourceType) {
        return caller != null && caller.getUserId() != null
                && CouponSourceType.USER.getValue().equalsIgnoreCase(sourceType)
                && caller.getUserId().equals(sourceId);
    }

    /** The institute a coupon belongs to; for an institute's own coupon the source names it too. */
    private static String instituteOf(CouponCode coupon) {
        if (coupon.getInstituteId() != null && !coupon.getInstituteId().isBlank()) {
            return coupon.getInstituteId();
        }
        return CouponSourceType.INSTITUTE.getValue().equalsIgnoreCase(coupon.getSourceType())
                ? coupon.getSourceId() : null;
    }

    private boolean mayRead(CustomUserDetails caller, CouponCode coupon) {
        if (isOwn(caller, coupon.getSourceId(), coupon.getSourceType())) {
            return true;
        }
        String institute = instituteOf(coupon);
        return caller != null && institute != null && validator.isStaffOfInstitute(caller, institute);
    }

    /**
     * Get coupon codes by source ID and source type
     * @param sourceId The source ID to search for
     * @param sourceType The source type to search for
     * @return List of matching coupon codes
     */
    @GetMapping("/by-source")
    public ResponseEntity<List<CouponCodeResponseDTO>> getCouponCodesBySource(
            @RequestAttribute(name = "user", required = false) CustomUserDetails caller,
            @RequestParam String sourceId,
            @RequestParam String sourceType,
            @RequestHeader(value = "x-institute-id", required = false) String instituteId) {

        List<CouponCode> couponCodes = couponCodeService.getCouponCodesBySource(sourceId, sourceType);
        if (!isOwn(caller, sourceId, sourceType)) {
            // Not the caller's own referral coupon: staff of every institute concerned.
            Set<String> institutes = new LinkedHashSet<>();
            if (CouponSourceType.INSTITUTE.getValue().equalsIgnoreCase(sourceType)) {
                institutes.add(sourceId);
            }
            for (CouponCode coupon : couponCodes) {
                institutes.add(instituteOf(coupon));
            }
            for (String institute : institutes) {
                if (caller == null || institute == null || !validator.isStaffOfInstitute(caller, institute)) {
                    throw new ForbiddenException("Access denied: staff role required");
                }
            }
            if (institutes.isEmpty() && (caller == null || !validator.isStaffPrincipal(caller))) {
                throw new ForbiddenException("Access denied: staff role required");
            }
        }
        List<CouponCodeResponseDTO> responseDTOs = couponCodes.stream()
                .map(c -> {
                    String shortCode = couponCodeService.getOrGenerateShortUrl(c, instituteId);
                    CouponCodeResponseDTO dto = CouponCodeResponseDTO.fromEntity(c);
                    dto.setShortReferralLink(
                            shortUrlManagementService.getAbsoluteShortUrl(instituteId, shortCode));
                    return dto;
                })
                .collect(Collectors.toList());
        
        return ResponseEntity.ok(responseDTOs);
    }


    /**
     * Get coupon code by actual code string
     * @param code The coupon code string
     * @return The matching coupon code
     */
    @GetMapping("/by-code")
    public ResponseEntity<CouponCodeResponseDTO> getCouponCodeByCode(
            @RequestAttribute(name = "user", required = false) CustomUserDetails caller,
            @RequestParam String code,
            @RequestHeader("x-institute-id") String instituteId) {
        // V309 dropped the global uniqueness on `code`, so the institute header
        // is mandatory — without it, a lookup could return a coupon owned by a
        // different institute (cross-tenant read).
        Optional<CouponCode> couponCode = couponCodeService.getCouponCodeByCode(code, instituteId)
                .filter(coupon -> mayRead(caller, coupon));
        
        if (couponCode.isPresent()) {
            CouponCode c = couponCode.get();
            String shortCode = couponCodeService.getOrGenerateShortUrl(c, instituteId);
            CouponCodeResponseDTO dto = CouponCodeResponseDTO.fromEntity(c);
            dto.setShortReferralLink(
                    shortUrlManagementService.getAbsoluteShortUrl(instituteId, shortCode));
            return ResponseEntity.ok(dto);
        } else {
            return ResponseEntity.notFound().build();
        }
    }


    /**
     * Get coupon code by source ID (for USER source type)
     * @param sourceId The source ID (user ID)
     * @return The coupon code for the user
     */
    @GetMapping("/by-source-id")
    public ResponseEntity<CouponCodeResponseDTO> getCouponCodeBySourceId(
            @RequestAttribute(name = "user", required = false) CustomUserDetails caller,
            @RequestParam String sourceId,
            @RequestHeader(value = "x-institute-id", required = false) String instituteId) {
        Optional<CouponCode> couponCode = couponCodeService.getCouponCodeBySource(sourceId, CouponSourceType.USER)
                .filter(coupon -> mayRead(caller, coupon));

        if (couponCode.isPresent()) {
            CouponCode c = couponCode.get();
            String shortCode = couponCodeService.getOrGenerateShortUrl(c, instituteId);
            CouponCodeResponseDTO dto = CouponCodeResponseDTO.fromEntity(c);
            dto.setShortReferralLink(
                    shortUrlManagementService.getAbsoluteShortUrl(instituteId, shortCode));
            return ResponseEntity.ok(dto);
        } else {
            return ResponseEntity.notFound().build();
        }
    }

    /**
     * Update coupon code status
     * @param code The coupon code string
     * @param status The new status
     * @return Updated coupon code
     */
    @PutMapping("/update-status")
    public ResponseEntity<CouponCodeResponseDTO> updateCouponCodeStatus(
            @RequestAttribute(name = "user", required = false) CustomUserDetails caller,
            @RequestParam String code,
            @RequestParam String status,
            @RequestHeader("x-institute-id") String instituteId) {

        // Staff of the institute that owns the coupon, whichever institute the request names.
        Optional<CouponCode> couponCodeOpt = couponCodeService.getCouponCodeByCode(code, instituteId)
                .filter(coupon -> {
                    String institute = instituteOf(coupon);
                    return caller != null && institute != null && validator.isStaffOfInstitute(caller, institute);
                });

        if (couponCodeOpt.isPresent()) {
            CouponCode updatedCouponCode = couponCodeService.updateCouponCodeStatus(couponCodeOpt.get(), status);
            String shortCode = couponCodeService.getOrGenerateShortUrl(updatedCouponCode, instituteId);
            CouponCodeResponseDTO dto = CouponCodeResponseDTO.fromEntity(updatedCouponCode);
            dto.setShortReferralLink(
                    shortUrlManagementService.getAbsoluteShortUrl(instituteId, shortCode));
            return ResponseEntity.ok(dto);
        } else {
            return ResponseEntity.notFound().build();
        }
    }
}
