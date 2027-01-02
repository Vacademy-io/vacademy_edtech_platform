package vacademy.io.admin_core_service.features.invoice.service;

import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** What the payment part of a GST item row's Description cell shows, per INVOICE_SETTING switches. */
class InvoiceItemPaymentDetailsTest {

    private static Map<String, Object> settings(Object showMode, Object showReference) {
        Map<String, Object> s = new HashMap<>();
        if (showMode != null) s.put(InvoiceService.ITEM_SHOWS_PAYMENT_MODE_KEY, showMode);
        if (showReference != null) s.put(InvoiceService.ITEM_SHOWS_TRANSACTION_ID_KEY, showReference);
        return s;
    }

    @Test
    void withoutTheSwitchesBothPartsShowAsBefore() {
        assertEquals("UPI<br/>pay_1", InvoiceService.itemPaymentDetails("UPI", "pay_1", settings(null, null)));
        assertEquals("UPI<br/>pay_1", InvoiceService.itemPaymentDetails("UPI", "pay_1", null));
        assertEquals("UPI", InvoiceService.itemPaymentDetails("UPI", "", settings(null, null)));
    }

    @Test
    void eachPartCanBeSwitchedOff() {
        assertEquals("pay_1", InvoiceService.itemPaymentDetails("UPI", "pay_1", settings(false, true)));
        assertEquals("UPI", InvoiceService.itemPaymentDetails("UPI", "pay_1", settings(true, false)));
        assertEquals("", InvoiceService.itemPaymentDetails("UPI", "pay_1", settings(false, false)));
    }

    @Test
    void aStoredStringFalseCountsAsOff() {
        assertEquals("", InvoiceService.itemPaymentDetails("UPI", "pay_1", settings("false", " FALSE ")));
        assertEquals("UPI<br/>pay_1", InvoiceService.itemPaymentDetails("UPI", "pay_1", settings("true", "yes")));
    }

    @Test
    void aMissingModeLeavesNoStrayLineBreak() {
        assertEquals("pay_1", InvoiceService.itemPaymentDetails("", "pay_1", settings(null, null)));
        assertEquals("", InvoiceService.itemPaymentDetails(null, null, settings(null, null)));
    }
}
