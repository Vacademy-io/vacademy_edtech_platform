package vacademy.io.admin_core_service.features.fee_control.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The fee control setting's defaults, and the day a payment counts on. */
class FeeControlSettingsAndDatesTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final ZoneId IST = ZoneId.of("Asia/Kolkata");

    private static FeeControlSettings.Values parse(String json) throws Exception {
        return FeeControlSettings.parse(JSON.readTree(json));
    }

    @Test
    void everyDefaultIsTheBehaviourBeforeTheSettingExisted() throws Exception {
        for (FeeControlSettings.Values values : new FeeControlSettings.Values[] {
                FeeControlSettings.DEFAULTS, FeeControlSettings.parse(null), parse("{}"), parse("[]"), parse("\"on\"") }) {
            assertFalse(values.dayClose());
            assertNull(values.maxBackdateDays());
            assertTrue(values.allowFutureDatedPayments());
            assertFalse(values.limitsPaymentDates());
            assertFalse(values.discountApproval());
            assertEquals(0, values.discountAutoApprovePercent().signum());
            assertFalse(values.refunds());
        }
    }

    @Test
    void theKeysAreRead() throws Exception {
        FeeControlSettings.Values values = parse("{\"dayClose\":true,\"maxBackdateDays\":7,"
                + "\"allowFutureDatedPayments\":false,\"discountApproval\":true,"
                + "\"discountAutoApprovePercent\":12.5,\"refunds\":true}");
        assertTrue(values.dayClose());
        assertEquals(7, values.maxBackdateDays());
        assertFalse(values.allowFutureDatedPayments());
        assertTrue(values.limitsPaymentDates());
        assertTrue(values.discountApproval());
        assertEquals(0, new BigDecimal("12.5").compareTo(values.discountAutoApprovePercent()));
        assertTrue(values.refunds());
    }

    @Test
    void aBackdateLimitThatIsNotAWholeNumberOfDaysIsNoLimit() throws Exception {
        assertNull(parse("{\"maxBackdateDays\":null}").maxBackdateDays());
        assertNull(parse("{\"maxBackdateDays\":-1}").maxBackdateDays());
        assertNull(parse("{\"maxBackdateDays\":\"soon\"}").maxBackdateDays());
        assertNull(parse("{\"maxBackdateDays\":2.5}").maxBackdateDays());
        assertNull(parse("{\"maxBackdateDays\":true}").maxBackdateDays());
        assertEquals(0, parse("{\"maxBackdateDays\":0}").maxBackdateDays());
        assertEquals(3, parse("{\"maxBackdateDays\":\"3\"}").maxBackdateDays());
        assertTrue(parse("{\"maxBackdateDays\":0}").limitsPaymentDates());
    }

    @Test
    void theAutoApprovePercentStaysBetweenZeroAndAHundred() throws Exception {
        assertEquals(0, parse("{\"discountAutoApprovePercent\":-5}").discountAutoApprovePercent().signum());
        assertEquals(0, BigDecimal.valueOf(100).compareTo(parse("{\"discountAutoApprovePercent\":250}").discountAutoApprovePercent()));
    }

    // ------------------------------------------------------------------ business date

    @Test
    void aPaymentEnteredOnItsOwnDateCountsOnTheDayItWasWrittenInTheInstituteZone() {
        // 20:00 UTC on the 12th is 01:30 on the 13th in IST.
        assertEquals(LocalDate.of(2026, 11, 13),
                BusinessDates.of(LocalDate.of(2026, 11, 12), LocalDateTime.of(2026, 11, 12, 20, 0), IST));
        assertEquals(LocalDate.of(2026, 11, 12),
                BusinessDates.of(LocalDate.of(2026, 11, 12), LocalDateTime.of(2026, 11, 12, 9, 0), IST));
        assertEquals(LocalDate.of(2026, 11, 12),
                BusinessDates.of(null, LocalDateTime.of(2026, 11, 12, 9, 0), IST));
    }

    @Test
    void aBackDatedPaymentCountsOnItsDate() {
        assertEquals(LocalDate.of(2026, 6, 1),
                BusinessDates.of(LocalDate.of(2026, 6, 1), LocalDateTime.of(2026, 10, 23, 9, 0), IST));
        // The day after the row's UTC day: an entry made just past midnight in IST.
        assertEquals(LocalDate.of(2026, 11, 13),
                BusinessDates.of(LocalDate.of(2026, 11, 13), LocalDateTime.of(2026, 11, 12, 19, 0), IST));
    }

    @Test
    void aDateOutsideTheTrustedWindowCountsOnTheDayItWasWritten() {
        LocalDateTime written = LocalDateTime.of(2026, 11, 12, 9, 0);
        assertEquals(LocalDate.of(2026, 11, 12), BusinessDates.of(LocalDate.of(2010, 1, 1), written, IST));
        assertEquals(LocalDate.of(2026, 11, 12), BusinessDates.of(LocalDate.of(2026, 11, 20), written, IST));
        assertEquals(LocalDate.of(2026, 11, 12), BusinessDates.of(LocalDate.of(26, 11, 12), written, IST));
    }

    @Test
    void theStartOfADayIsItsMidnightInTheZoneAsAUtcTime() {
        assertEquals(LocalDateTime.of(2026, 11, 11, 18, 30), BusinessDates.startOfDayUtc(LocalDate.of(2026, 11, 12), IST));
        assertEquals(LocalDate.of(2026, 11, 12), BusinessDates.dayOf(java.sql.Date.valueOf("2026-11-12")));
        assertNull(BusinessDates.dayOf(null));
    }
}
