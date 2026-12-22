package vacademy.io.admin_core_service.features.user_subscription.controller;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.test.util.ReflectionTestUtils;
import vacademy.io.admin_core_service.core.security.InstituteAccessValidator;
import vacademy.io.admin_core_service.features.shortlink.service.ShortUrlManagementService;
import vacademy.io.admin_core_service.features.user_subscription.dto.CouponCodeResponseDTO;
import vacademy.io.admin_core_service.features.user_subscription.entity.CouponCode;
import vacademy.io.admin_core_service.features.user_subscription.service.CouponCodeService;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.exceptions.ForbiddenException;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Who may read or change a coupon through the lookups by source and by code. */
class CouponCodeControllerAccessTest {

    private static final String INSTITUTE_A = "institute-a";
    private static final String INSTITUTE_B = "institute-b";

    private CouponCodeService coupons;
    private InstituteAccessValidator validator;
    private CouponCodeController controller;

    private CustomUserDetails learner;
    private CustomUserDetails staffOfA;

    @BeforeEach
    void setUp() {
        coupons = mock(CouponCodeService.class);
        validator = mock(InstituteAccessValidator.class);
        ShortUrlManagementService shortUrls = mock(ShortUrlManagementService.class);
        controller = new CouponCodeController();
        ReflectionTestUtils.setField(controller, "couponCodeService", coupons);
        ReflectionTestUtils.setField(controller, "shortUrlManagementService", shortUrls);
        ReflectionTestUtils.setField(controller, "validator", validator);

        learner = mock(CustomUserDetails.class);
        when(learner.getUserId()).thenReturn("learner-1");
        staffOfA = mock(CustomUserDetails.class);
        when(staffOfA.getUserId()).thenReturn("staff-1");
        when(validator.isStaffOfInstitute(staffOfA, INSTITUTE_A)).thenReturn(true);
        when(validator.isStaffPrincipal(staffOfA)).thenReturn(true);
    }

    private static CouponCode coupon(String sourceType, String sourceId, String instituteId) {
        CouponCode coupon = new CouponCode();
        coupon.setId("c-" + sourceId);
        coupon.setCode("CODE-" + sourceId);
        coupon.setSourceType(sourceType);
        coupon.setSourceId(sourceId);
        coupon.setInstituteId(instituteId);
        return coupon;
    }

    @Test
    @DisplayName("a learner reads their own referral coupon")
    void ownReferralCoupon() {
        when(coupons.getCouponCodesBySource("learner-1", "USER"))
                .thenReturn(List.of(coupon("USER", "learner-1", INSTITUTE_A)));

        ResponseEntity<List<CouponCodeResponseDTO>> answer =
                controller.getCouponCodesBySource(learner, "learner-1", "USER", INSTITUTE_A);

        assertEquals(1, answer.getBody().size());
    }

    @Test
    @DisplayName("a learner is refused an institute's coupons, their own institute included")
    void learnerCannotListInstituteCoupons() {
        when(coupons.getCouponCodesBySource(INSTITUTE_A, "INSTITUTE"))
                .thenReturn(List.of(coupon("INSTITUTE", INSTITUTE_A, INSTITUTE_A)));

        assertThrows(ForbiddenException.class,
                () -> controller.getCouponCodesBySource(learner, INSTITUTE_A, "INSTITUTE", INSTITUTE_A));
    }

    @Test
    @DisplayName("a learner is refused another person's referral coupon, found or not")
    void learnerCannotReadAnotherPersonsCoupon() {
        when(coupons.getCouponCodesBySource("learner-2", "USER"))
                .thenReturn(List.of(coupon("USER", "learner-2", INSTITUTE_A)));
        when(coupons.getCouponCodesBySource("nobody", "USER")).thenReturn(List.of());

        assertThrows(ForbiddenException.class,
                () -> controller.getCouponCodesBySource(learner, "learner-2", "USER", INSTITUTE_A));
        assertThrows(ForbiddenException.class,
                () -> controller.getCouponCodesBySource(learner, "nobody", "USER", INSTITUTE_A));
    }

    @Test
    @DisplayName("staff list their own institute's coupons and are refused another institute's")
    void staffOnlyTheirOwnInstitute() {
        when(coupons.getCouponCodesBySource(INSTITUTE_A, "INSTITUTE"))
                .thenReturn(List.of(coupon("INSTITUTE", INSTITUTE_A, INSTITUTE_A)));
        when(coupons.getCouponCodesBySource(INSTITUTE_B, "INSTITUTE"))
                .thenReturn(List.of(coupon("INSTITUTE", INSTITUTE_B, INSTITUTE_B)));

        assertEquals(1, controller.getCouponCodesBySource(staffOfA, INSTITUTE_A, "INSTITUTE", INSTITUTE_A)
                .getBody().size());
        assertThrows(ForbiddenException.class,
                () -> controller.getCouponCodesBySource(staffOfA, INSTITUTE_B, "INSTITUTE", INSTITUTE_B));
    }

    @Test
    @DisplayName("an institute with no coupons is still refused to someone who is not its staff")
    void emptyInstituteListIsRefusedToo() {
        when(coupons.getCouponCodesBySource(INSTITUTE_B, "INSTITUTE")).thenReturn(List.of());

        assertThrows(ForbiddenException.class,
                () -> controller.getCouponCodesBySource(staffOfA, INSTITUTE_B, "INSTITUTE", INSTITUTE_B));
    }

    @Test
    @DisplayName("a coupon read by its code answers 'not found' to a caller who may not read it")
    void byCodeHidesWhatTheCallerMayNotRead() {
        when(coupons.getCouponCodeByCode("SAVE10", INSTITUTE_A))
                .thenReturn(Optional.of(coupon("INSTITUTE", INSTITUTE_A, INSTITUTE_A)));
        when(coupons.getCouponCodeByCode("SAVE10", INSTITUTE_B))
                .thenReturn(Optional.of(coupon("INSTITUTE", INSTITUTE_B, INSTITUTE_B)));

        assertEquals(HttpStatus.NOT_FOUND, controller.getCouponCodeByCode(learner, "SAVE10", INSTITUTE_A).getStatusCode());
        assertEquals(HttpStatus.NOT_FOUND, controller.getCouponCodeByCode(staffOfA, "SAVE10", INSTITUTE_B).getStatusCode());
        assertEquals(HttpStatus.OK, controller.getCouponCodeByCode(staffOfA, "SAVE10", INSTITUTE_A).getStatusCode());
    }

    @Test
    @DisplayName("a referral coupon read by its owner's id: the owner and staff only")
    void bySourceId() {
        when(coupons.getCouponCodeBySource(anyString(), any(vacademy.io.admin_core_service.features.user_subscription.enums.CouponSourceType.class)))
                .thenAnswer(call -> Optional.of(coupon("USER", call.getArgument(0), INSTITUTE_A)));

        assertEquals(HttpStatus.OK, controller.getCouponCodeBySourceId(learner, "learner-1", INSTITUTE_A).getStatusCode());
        assertEquals(HttpStatus.NOT_FOUND, controller.getCouponCodeBySourceId(learner, "learner-2", INSTITUTE_A).getStatusCode());
        assertEquals(HttpStatus.OK, controller.getCouponCodeBySourceId(staffOfA, "learner-2", INSTITUTE_A).getStatusCode());
    }

    @Test
    @DisplayName("a coupon's status is changed only by staff of the institute that owns it")
    void updateStatusNeedsStaffOfTheOwningInstitute() {
        CouponCode ofB = coupon("INSTITUTE", INSTITUTE_B, INSTITUTE_B);
        CouponCode ofA = coupon("INSTITUTE", INSTITUTE_A, INSTITUTE_A);
        when(coupons.getCouponCodeByCode("SAVE10", INSTITUTE_B)).thenReturn(Optional.of(ofB));
        when(coupons.getCouponCodeByCode("SAVE10", INSTITUTE_A)).thenReturn(Optional.of(ofA));
        when(coupons.updateCouponCodeStatus(ofA, "INACTIVE")).thenReturn(ofA);

        assertEquals(HttpStatus.NOT_FOUND,
                controller.updateCouponCodeStatus(staffOfA, "SAVE10", "INACTIVE", INSTITUTE_B).getStatusCode());
        assertEquals(HttpStatus.NOT_FOUND,
                controller.updateCouponCodeStatus(learner, "SAVE10", "INACTIVE", INSTITUTE_A).getStatusCode());
        verify(coupons, never()).updateCouponCodeStatus(any(), anyString());

        assertEquals(HttpStatus.OK,
                controller.updateCouponCodeStatus(staffOfA, "SAVE10", "INACTIVE", INSTITUTE_A).getStatusCode());
        verify(coupons).updateCouponCodeStatus(ofA, "INACTIVE");
    }
}
