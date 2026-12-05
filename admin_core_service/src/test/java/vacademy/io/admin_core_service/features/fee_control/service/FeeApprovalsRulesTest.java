package vacademy.io.admin_core_service.features.fee_control.service;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import vacademy.io.common.auth.dto.UserServiceDTO;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.exceptions.VacademyException;

import java.math.BigDecimal;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The decision rules of {@link FeeApprovals}: who decides, and what may be taken off without asking. */
class FeeApprovalsRulesTest {

    private static BigDecimal n(String value) {
        return new BigDecimal(value);
    }

    // ------------------------------------------------------------------ who decides

    @Test
    void withNoRolesConfiguredTheInstituteAdminDecides() {
        assertTrue(FeeApprovals.decides(List.of(), List.of("ADMIN"), true));
        assertTrue(FeeApprovals.decides(null, List.of("ADMIN"), true));
        assertFalse(FeeApprovals.decides(List.of(), List.of("TEACHER"), false));
        assertFalse(FeeApprovals.decides(List.of(), List.of(), false));
    }

    @Test
    void withRolesConfiguredOnlyAHolderDecides() {
        List<String> roles = List.of("ACCOUNTS HEAD", "Principal");
        assertTrue(FeeApprovals.decides(roles, List.of("TEACHER", "accounts head"), false));
        assertTrue(FeeApprovals.decides(roles, List.of(" PRINCIPAL "), false));
        assertFalse(FeeApprovals.decides(roles, List.of("TEACHER"), false));
        // The admin is not an approver unless the list names ADMIN.
        assertFalse(FeeApprovals.decides(roles, List.of("ADMIN"), true));
        assertTrue(FeeApprovals.decides(List.of("ADMIN"), List.of("ADMIN"), true));
    }

    @Test
    void aRequestIsNotDecidedByThePersonWhoRaisedIt() {
        CustomUserDetails maker = principal("u-1");
        VacademyException refused = assertThrows(VacademyException.class,
                () -> FeeApprovals.requireNotOwnRequest(maker, "u-1"));
        assertEquals(HttpStatus.BAD_REQUEST, refused.getStatus());
        assertDoesNotThrow(() -> FeeApprovals.requireNotOwnRequest(maker, "u-2"));
        assertDoesNotThrow(() -> FeeApprovals.requireNotOwnRequest(maker, null));
    }

    // ------------------------------------------------------------------ the free limit

    @Test
    void theCentreLimitAppliesOnlyWhenLower() {
        assertEquals(0, FeeApprovals.effectiveLimit(n("10"), null).compareTo(n("10")));
        assertEquals(0, FeeApprovals.effectiveLimit(n("10"), n("5")).compareTo(n("5")));
        assertEquals(0, FeeApprovals.effectiveLimit(n("10"), n("25")).compareTo(n("10")));
        assertEquals(0, FeeApprovals.effectiveLimit(n("0"), n("25")).compareTo(n("0")));
        assertEquals(0, FeeApprovals.effectiveLimit(null, null).compareTo(n("0")));
        assertEquals(0, FeeApprovals.effectiveLimit(n("-3"), n("-1")).compareTo(n("0")));
    }

    @Test
    void percentOffIsMeasuredAgainstTheFeeBeforeAnyDiscount() {
        assertEquals(0, FeeApprovals.percentOff(n("3000"), n("2700")).compareTo(n("10")));
        assertEquals(0, FeeApprovals.percentOff(n("3000"), n("3000")).compareTo(n("0")));
        assertEquals(0, FeeApprovals.percentOff(n("3000"), n("3300")).compareTo(n("0")));
        // Rounded up, so a discount a hair over the limit is over it.
        assertTrue(FeeApprovals.percentOff(n("3000"), n("2699.99")).compareTo(n("10")) > 0);
        // A plan with no fee cannot slip under a limit.
        assertEquals(0, FeeApprovals.percentOff(n("0"), n("0")).compareTo(n("100")));
        assertEquals(0, FeeApprovals.percentOff(null, n("0")).compareTo(n("100")));
    }

    @Test
    void aDiscountUpToTheLimitPassesAndAboveItIsRefused() {
        assertNull(FeeApprovals.directDiscountRefusal(n("10"), n("10")));
        assertNull(FeeApprovals.directDiscountRefusal(n("10"), n("9.5")));
        assertNull(FeeApprovals.directDiscountRefusal(n("10"), null));
        String refusal = FeeApprovals.directDiscountRefusal(n("10"), n("10.0004"));
        assertNotNull(refusal);
        assertTrue(refusal.contains("10%"), refusal);
        assertTrue(refusal.contains("concession request"), refusal);
    }

    @Test
    void withNoFreeLimitEveryDiscountNeedsARequest() {
        assertNull(FeeApprovals.directDiscountRefusal(n("0"), n("0")));
        String refusal = FeeApprovals.directDiscountRefusal(n("0"), n("0.5"));
        assertNotNull(refusal);
        assertTrue(refusal.contains("needs approval"), refusal);
    }

    @Test
    void theNewSettingsDefaultToOffAndAreRead() throws Exception {
        FeeControlSettings.Values defaults = FeeControlSettings.DEFAULTS;
        assertFalse(defaults.discountApproval());
        assertFalse(defaults.refunds());
        assertFalse(defaults.reverseLedgerOnRetract());
        assertFalse(defaults.fullVoidUnwind());
        FeeControlSettings.Values read = FeeControlSettings.parse(new com.fasterxml.jackson.databind.ObjectMapper().readTree(
                "{\"discountApproval\":true,\"discountAutoApprovePercent\":7.5,\"refunds\":true,"
                        + "\"reverseLedgerOnRetract\":true,\"fullVoidUnwind\":true}"));
        assertTrue(read.discountApproval());
        assertEquals(0, read.discountAutoApprovePercent().compareTo(n("7.5")));
        assertTrue(read.refunds());
        assertTrue(read.reverseLedgerOnRetract());
        assertTrue(read.fullVoidUnwind());
        // Still inert for the date rules.
        assertFalse(read.dayClose());
        assertFalse(read.limitsPaymentDates());
    }

    private static CustomUserDetails principal(String userId) {
        UserServiceDTO dto = new UserServiceDTO();
        dto.setUserId(userId);
        dto.setUsername(userId);
        dto.setAuthorities(List.of("TEACHER"));
        return new CustomUserDetails(dto);
    }
}
