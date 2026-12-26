package vacademy.io.admin_core_service.features.fee_control.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.persistence.EntityManager;
import jakarta.persistence.Query;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import vacademy.io.admin_core_service.features.fee_control.repository.FeeDayCloseRepository;
import vacademy.io.admin_core_service.features.user_subscription.entity.PaymentLog;
import vacademy.io.common.exceptions.VacademyException;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** The date rules on hand-recorded payments: what each one refuses, and what an institute with none pays for them. */
class FeeControlGuardTest {

    private static final String INSTITUTE = "inst-1";
    private static final ZoneId ZONE = ZoneId.of("Asia/Kolkata");
    private static final LocalDate TODAY = LocalDate.of(2026, 11, 15);
    private static final FeeControlSettings.Values OFF = FeeControlSettings.DEFAULTS;

    private final FeeDayCloseRepository closes = mock(FeeDayCloseRepository.class);
    private final EntityManager entityManager = mock(EntityManager.class);
    private final Query stateQuery = mock(Query.class);
    private FeeControlGuard guard;

    @BeforeEach
    void setUp() {
        guard = new FeeControlGuard(closes, new ObjectMapper());
        ReflectionTestUtils.setField(guard, "entityManager", entityManager);
        when(entityManager.createNativeQuery(anyString())).thenReturn(stateQuery);
        when(stateQuery.setParameter(anyString(), any())).thenReturn(stateQuery);
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(new MockHttpServletRequest()));
    }

    @AfterEach
    void clearRequest() {
        RequestContextHolder.resetRequestAttributes();
    }

    private void institute(String settingJson, LocalDate lockedThrough) {
        when(stateQuery.getResultList()).thenReturn(Collections.singletonList(
                new Object[] { settingJson, lockedThrough == null ? null : java.sql.Date.valueOf(lockedThrough) }));
    }

    private static String settings(String feeControlData) {
        return "{\"setting\":{\"LANGUAGE_SETTING\":{\"data\":{\"timezone\":\"Asia/Kolkata\"}},"
                + "\"FEE_CONTROL_SETTING\":{\"data\":" + feeControlData + "}}}";
    }

    private static FeeControlSettings.Values values(boolean dayClose, Integer maxBackdateDays, boolean allowFuture) {
        return new FeeControlSettings.Values(dayClose, maxBackdateDays, allowFuture, false, java.math.BigDecimal.ZERO, false);
    }

    private static Date day(LocalDate day) {
        return java.sql.Date.valueOf(day);
    }

    // ------------------------------------------------------------------ the decisions

    @Test
    void nothingConfiguredRefusesNothing() {
        assertNull(FeeControlGuard.newPaymentRefusal(OFF, null, TODAY, TODAY, TODAY));
        assertNull(FeeControlGuard.newPaymentRefusal(OFF, null, TODAY, TODAY.minusYears(3), TODAY.minusYears(3)));
        assertNull(FeeControlGuard.newPaymentRefusal(OFF, null, TODAY, TODAY.plusDays(40), TODAY));
        assertNull(FeeControlGuard.lockRefusal(null, TODAY.minusYears(3)));
        assertNull(FeeControlGuard.closedRefusal(Set.of(), List.of("centre-a"), TODAY));
    }

    @Test
    void lockRefusesTheLockedDayAndEarlierAndAcceptsTheDayAfter() {
        LocalDate lock = LocalDate.of(2026, 10, 31);
        assertEquals("Payments dated on or before 31 Oct 2026 are locked.",
                FeeControlGuard.newPaymentRefusal(OFF, lock, TODAY, lock, lock));
        assertEquals("Payments dated on or before 31 Oct 2026 are locked.",
                FeeControlGuard.newPaymentRefusal(OFF, lock, TODAY, lock.minusDays(200), lock.minusDays(200)));
        assertNull(FeeControlGuard.newPaymentRefusal(OFF, lock, TODAY, lock.plusDays(1), lock.plusDays(1)));
        assertNull(FeeControlGuard.newPaymentRefusal(OFF, lock, TODAY, TODAY, TODAY));
    }

    @Test
    void lockRefusesADateTypedInsideItEvenWhenTheReportsWouldCountItToday() {
        // A date more than ten years back is counted on the day it is entered; it is still a locked date.
        LocalDate lock = LocalDate.of(2026, 10, 31);
        assertEquals("Payments dated on or before 31 Oct 2026 are locked.",
                FeeControlGuard.newPaymentRefusal(OFF, lock, TODAY, LocalDate.of(2010, 1, 1), TODAY));
    }

    @Test
    void backdateLimitCountsWholeDaysBackFromToday() {
        FeeControlSettings.Values three = values(false, 3, true);
        assertNull(FeeControlGuard.newPaymentRefusal(three, null, TODAY, TODAY, TODAY));
        assertNull(FeeControlGuard.newPaymentRefusal(three, null, TODAY, TODAY.minusDays(3), TODAY.minusDays(3)));
        assertEquals("A payment can be dated at most 3 days back (earliest 12 Nov 2026).",
                FeeControlGuard.newPaymentRefusal(three, null, TODAY, TODAY.minusDays(4), TODAY.minusDays(4)));
        assertEquals("A payment can be dated at most 1 day back (earliest 14 Nov 2026).",
                FeeControlGuard.newPaymentRefusal(values(false, 1, true), null, TODAY, TODAY.minusDays(2), TODAY.minusDays(2)));
        assertEquals("A payment can only be dated today (15 Nov 2026).",
                FeeControlGuard.newPaymentRefusal(values(false, 0, true), null, TODAY, TODAY.minusDays(1), TODAY.minusDays(1)));
        // A limit says nothing about later dates.
        assertNull(FeeControlGuard.newPaymentRefusal(three, null, TODAY, TODAY.plusDays(9), TODAY));
    }

    @Test
    void futureDatesAreRefusedOnlyWhenTheInstituteSaysSo() {
        assertNull(FeeControlGuard.newPaymentRefusal(values(false, null, true), null, TODAY, TODAY.plusDays(1), TODAY.plusDays(1)));
        FeeControlSettings.Values noFuture = values(false, null, false);
        assertEquals("A payment cannot be dated after today (15 Nov 2026).",
                FeeControlGuard.newPaymentRefusal(noFuture, null, TODAY, TODAY.plusDays(1), TODAY.plusDays(1)));
        assertNull(FeeControlGuard.newPaymentRefusal(noFuture, null, TODAY, TODAY, TODAY));
        assertNull(FeeControlGuard.newPaymentRefusal(noFuture, null, TODAY, TODAY.minusDays(30), TODAY.minusDays(30)));
    }

    @Test
    void aClosedDayRefusesItsOwnCentreOnly() {
        Set<String> closed = Set.of("centre-a");
        assertEquals("12 Nov 2026 is closed for this centre.",
                FeeControlGuard.closedRefusal(closed, List.of("centre-a"), LocalDate.of(2026, 11, 12)));
        assertNull(FeeControlGuard.closedRefusal(closed, List.of("centre-b"), LocalDate.of(2026, 11, 12)));
        assertNull(FeeControlGuard.closedRefusal(closed, Collections.singletonList((String) null), LocalDate.of(2026, 11, 12)));
        assertNull(FeeControlGuard.closedRefusal(closed, null, LocalDate.of(2026, 11, 12)));
    }

    @Test
    void aDayClosedForTheInstituteItselfRefusesPaymentsWithNoCentre() {
        Set<String> closed = Set.of("");
        assertEquals("12 Nov 2026 is closed.",
                FeeControlGuard.closedRefusal(closed, Collections.singletonList((String) null), LocalDate.of(2026, 11, 12)));
        assertEquals("12 Nov 2026 is closed.", FeeControlGuard.closedRefusal(closed, null, LocalDate.of(2026, 11, 12)));
        assertEquals("12 Nov 2026 is closed.", FeeControlGuard.closedRefusal(closed, List.of(" "), LocalDate.of(2026, 11, 12)));
        assertNull(FeeControlGuard.closedRefusal(closed, List.of("centre-a"), LocalDate.of(2026, 11, 12)));
    }

    @Test
    void aPaymentThatMayBeFiledUnderSeveralCentresIsRefusedWhenAnyOfThemIsClosed() {
        assertEquals("12 Nov 2026 is closed for this centre.",
                FeeControlGuard.closedRefusal(Set.of("centre-b"), Arrays.asList("centre-a", "centre-b", null),
                        LocalDate.of(2026, 11, 12)));
    }

    // ------------------------------------------------------------------ the guard itself

    @Test
    void anInstituteWithNoSettingAndNoLockCostsOneReadAndIsNeverRefused() {
        institute("{\"setting\":{\"CENTRE_SETTING\":{\"data\":{\"centreCollection\":true}}}}", null);
        AtomicInteger centresAsked = new AtomicInteger();
        Supplier<Collection<String>> centres = () -> {
            centresAsked.incrementAndGet();
            return List.of("centre-a");
        };
        assertDoesNotThrow(() -> guard.requirePaymentDateAllowed(INSTITUTE, centres, day(LocalDate.of(2001, 1, 1))));
        assertDoesNotThrow(() -> guard.requirePaymentDateAllowed(INSTITUTE, centres, day(LocalDate.now().plusYears(2))));
        assertDoesNotThrow(() -> guard.requirePaymentDateAllowed(INSTITUTE, "centre-a", null));
        assertDoesNotThrow(() -> guard.requirePaymentChangeAllowed(INSTITUTE, payment("OFFLINE", "centre-a", LocalDate.of(2020, 1, 1))));
        assertDoesNotThrow(() -> guard.requireChangeAllowed(INSTITUTE, null, LocalDate.of(2020, 1, 1)));
        assertFalse(guard.applies(INSTITUTE));
        assertFalse(guard.dayCloseEnabled(INSTITUTE));

        verify(entityManager, times(1)).createNativeQuery(anyString());
        verifyNoInteractions(closes);
        assertEquals(0, centresAsked.get());
    }

    @Test
    void anInstituteWithNoSettingsAtAllIsNeverRefused() {
        institute(null, null);
        assertDoesNotThrow(() -> guard.requirePaymentDateAllowed(INSTITUTE, "centre-a", day(LocalDate.of(2001, 1, 1))));
        when(stateQuery.getResultList()).thenReturn(List.of());
        assertDoesNotThrow(() -> guard.requirePaymentDateAllowed("unknown-institute", "centre-a", day(LocalDate.of(2001, 1, 1))));
        verifyNoInteractions(closes);
    }

    @Test
    void noInstituteMeansNoReadAndNoRefusal() {
        assertDoesNotThrow(() -> guard.requirePaymentDateAllowed(null, "centre-a", day(LocalDate.of(2001, 1, 1))));
        assertDoesNotThrow(() -> guard.requirePaymentDateAllowed(" ", "centre-a", null));
        verifyNoInteractions(entityManager, closes);
    }

    @Test
    void aStateThatCannotBeReadRefusesNothing() {
        when(stateQuery.getResultList()).thenThrow(new IllegalStateException("unavailable"));
        assertDoesNotThrow(() -> guard.requirePaymentDateAllowed(INSTITUTE, "centre-a", day(LocalDate.of(2001, 1, 1))));
    }

    @Test
    void aLockAloneIsEnforcedWithoutReadingClosedDays() {
        LocalDate today = LocalDate.now(ZONE);
        institute(null, today.minusDays(10));
        VacademyException refused = assertThrows(VacademyException.class,
                () -> guard.requirePaymentDateAllowed(INSTITUTE, "centre-a", day(today.minusDays(10))));
        assertEquals(HttpStatus.BAD_REQUEST, refused.getStatus());
        assertTrue(refused.getMessage().startsWith("Payments dated on or before "), refused.getMessage());
        assertDoesNotThrow(() -> guard.requirePaymentDateAllowed(INSTITUTE, "centre-a", day(today.minusDays(9))));
        assertDoesNotThrow(() -> guard.requirePaymentDateAllowed(INSTITUTE, "centre-a", null));
        assertTrue(guard.applies(INSTITUTE));
        verifyNoInteractions(closes);
        verify(entityManager, times(1)).createNativeQuery(anyString());
    }

    @Test
    void aLockRefusesVoidAndDeleteOfAPaymentInsideIt() {
        LocalDate today = LocalDate.now(ZONE);
        institute(null, today.minusDays(10));
        assertThrows(VacademyException.class,
                () -> guard.requirePaymentChangeAllowed(INSTITUTE, payment("OFFLINE", null, today.minusDays(12))));
        assertThrows(VacademyException.class,
                () -> guard.requirePaymentChangeAllowed(INSTITUTE, payment("RAZORPAY", null, today.minusDays(12))));
        assertDoesNotThrow(() -> guard.requirePaymentChangeAllowed(INSTITUTE, payment("OFFLINE", null, today.minusDays(3))));
        assertDoesNotThrow(() -> guard.requirePaymentChangeAllowed(INSTITUTE, null));
    }

    @Test
    void dateLimitsFromTheSettingAreEnforced() {
        LocalDate today = LocalDate.now(ZONE);
        institute(settings("{\"maxBackdateDays\":2,\"allowFutureDatedPayments\":false}"), null);
        assertThrows(VacademyException.class,
                () -> guard.requirePaymentDateAllowed(INSTITUTE, "centre-a", day(today.minusDays(3))));
        assertThrows(VacademyException.class,
                () -> guard.requirePaymentDateAllowed(INSTITUTE, "centre-a", day(today.plusDays(1))));
        assertDoesNotThrow(() -> guard.requirePaymentDateAllowed(INSTITUTE, "centre-a", day(today.minusDays(2))));
        assertDoesNotThrow(() -> guard.requirePaymentDateAllowed(INSTITUTE, "centre-a", null));
        // The limits are about new payments: an older payment can still be voided.
        assertDoesNotThrow(() -> guard.requirePaymentChangeAllowed(INSTITUTE, payment("OFFLINE", null, today.minusDays(40))));
        verifyNoInteractions(closes);
    }

    @Test
    void aClosedDayRefusesANewPaymentAndAVoidForThatCentreAndIsReadOncePerDay() {
        LocalDate today = LocalDate.now(ZONE);
        LocalDate closedDay = today.minusDays(1);
        institute(settings("{\"dayClose\":true}"), null);
        when(closes.findClosedCentres(INSTITUTE, closedDay)).thenReturn(List.of("centre-a"));
        when(closes.findClosedCentres(INSTITUTE, today)).thenReturn(List.of());

        VacademyException refused = assertThrows(VacademyException.class,
                () -> guard.requirePaymentDateAllowed(INSTITUTE, "centre-a", day(closedDay)));
        assertTrue(refused.getMessage().endsWith(" is closed for this centre."), refused.getMessage());
        assertEquals(refused.getMessage(), guard.paymentDateRefusal(INSTITUTE, "centre-a", day(closedDay)));
        assertDoesNotThrow(() -> guard.requirePaymentDateAllowed(INSTITUTE, "centre-b", day(closedDay)));
        assertDoesNotThrow(() -> guard.requirePaymentDateAllowed(INSTITUTE, (String) null, day(closedDay)));
        assertDoesNotThrow(() -> guard.requirePaymentDateAllowed(INSTITUTE, "centre-a", day(today)));

        assertThrows(VacademyException.class,
                () -> guard.requirePaymentChangeAllowed(INSTITUTE, payment("OFFLINE", "centre-a", closedDay)));
        assertDoesNotThrow(() -> guard.requirePaymentChangeAllowed(INSTITUTE, payment("OFFLINE", "centre-b", closedDay)));
        // A day close counts hand-recorded payments only.
        assertDoesNotThrow(() -> guard.requirePaymentChangeAllowed(INSTITUTE, payment("RAZORPAY", "centre-a", closedDay)));

        verify(closes, times(1)).findClosedCentres(INSTITUTE, closedDay);
        verify(entityManager, times(1)).createNativeQuery(anyString());
    }

    @Test
    void closedDaysAreIgnoredWhileDayCloseIsOff() {
        LocalDate today = LocalDate.now(ZONE);
        institute(settings("{\"dayClose\":false,\"maxBackdateDays\":30}"), null);
        assertDoesNotThrow(() -> guard.requirePaymentDateAllowed(INSTITUTE, "centre-a", day(today.minusDays(1))));
        verify(closes, never()).findClosedCentres(eq(INSTITUTE), any());
    }

    @Test
    void forgetMakesTheNextCheckReadAgain() {
        institute(null, null);
        guard.requirePaymentDateAllowed(INSTITUTE, "centre-a", null);
        guard.forget(INSTITUTE);
        guard.requirePaymentDateAllowed(INSTITUTE, "centre-a", null);
        verify(entityManager, times(2)).createNativeQuery(anyString());
    }

    private static PaymentLog payment(String vendor, String centre, LocalDate day) {
        PaymentLog payment = new PaymentLog();
        payment.setVendor(vendor);
        payment.setSubOrgId(centre);
        payment.setDate(java.sql.Date.valueOf(day));
        // Written on the day it is dated, at noon UTC: its business date is that day in IST.
        payment.setCreatedAt(LocalDateTime.of(day, java.time.LocalTime.NOON));
        return payment;
    }
}
