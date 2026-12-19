package vacademy.io.admin_core_service.features.audience;

import org.junit.jupiter.api.Test;
import vacademy.io.admin_core_service.features.audience.strategy.GenericFormWebhookStrategy;
import vacademy.io.admin_core_service.features.audience.util.LeadPhone;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/** A lead's phone gets "91" only when it is a bare Indian mobile; every other country keeps its own digits. */
class LeadPhoneTest {

    @Test
    void bareIndianMobileGetsCountryCode() {
        assertEquals("919876543210", LeadPhone.normalize("9876543210"));
        assertEquals("919876543210", LeadPhone.normalize(" 98765 43210 "));
        assertEquals("916123456789", LeadPhone.normalize("6123456789"));
    }

    @Test
    void numberAlreadyWithIndiaCodeIsUnchanged() {
        assertEquals("919876543210", LeadPhone.normalize("919876543210"));
        assertEquals("919876543210", LeadPhone.normalize("+91 98765 43210"));
    }

    @Test
    void tenDigitNumbersThatNoIndianMobileStartWithAreNotGivenIndiaCode() {
        // UAE local "050 612 9089" was stored as 91 0506129089.
        assertEquals("0506129089", LeadPhone.normalize("0506129089"));
        assertEquals("5061290890", LeadPhone.normalize("5061290890"));
        assertEquals("1234567890", LeadPhone.normalize("1234567890"));
    }

    @Test
    void numberWrittenWithPlusKeepsItsOwnCountryCodeEvenAtTenDigits() {
        assertEquals("6581234567", LeadPhone.normalize("+65 8123 4567"));
        assertEquals("14155550123", LeadPhone.normalize("+1 415 555 0123"));
        assertEquals("447700900123", LeadPhone.normalize("+44 7700 900123"));
    }

    @Test
    void otherLengthsAreKeptAsDigits() {
        assertEquals("971506129089", LeadPhone.normalize("971506129089"));
        assertEquals("557109287", LeadPhone.normalize("557109287"));
        assertEquals("", LeadPhone.normalize("abc"));
        assertNull(LeadPhone.normalize(null));
    }

    @Test
    void genericWebhookStoresTheNormalizedPhoneInTheFormFieldToo() {
        var data = new GenericFormWebhookStrategy().processWebhookPayload(
                Map.of("Full Name", "A B", "phone_number", "0506129089"));
        assertEquals("0506129089", data.getPhone());
        assertEquals("0506129089", data.getFormFields().get("phone_number"));

        var indian = new GenericFormWebhookStrategy().processWebhookPayload(
                Map.of("Full Name", "A B", "phone_number", "9876543210"));
        assertEquals("919876543210", indian.getPhone());
        assertEquals("919876543210", indian.getFormFields().get("phone_number"));
    }
}
