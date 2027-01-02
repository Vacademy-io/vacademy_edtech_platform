package vacademy.io.admin_core_service.features.telephony.providers.plivo;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.junit.jupiter.api.Test;

class PlivoNumbersTest {

    @Test
    void bareIndianNumbersGetTheCountryCode() {
        assertEquals("919876543210", PlivoNumbers.dial("9876543210"));
        assertEquals("919876543210", PlivoNumbers.dial(" 98765 43210 "));
        assertEquals("919876543210", PlivoNumbers.dial("98765-43210"));
        assertEquals("919876543210", PlivoNumbers.dial("09876543210"));
        assertEquals("919876543210", PlivoNumbers.dial("9876543210.0"));
        // A bare number that happens to start with 91 is still ten digits.
        assertEquals("919123456789", PlivoNumbers.dial("9123456789"));
    }

    @Test
    void numbersThatAlreadyCarryTheCountryCodeAreUnchanged() {
        assertEquals("919876543210", PlivoNumbers.dial("919876543210"));
        assertEquals("919876543210", PlivoNumbers.dial("+919876543210"));
        assertEquals("918000000000", PlivoNumbers.dial("+91 8000000000"));
        assertEquals("912200000000", PlivoNumbers.dial("912200000000"));
    }

    @Test
    void foreignNumbersAreNeverMadeIndian() {
        // Ten digits including the country code, which the '+' announces.
        assertEquals("6581234567", PlivoNumbers.dial("+65 8123 4567"));
        assertEquals("15550100123", PlivoNumbers.dial("15550100123"));
        assertEquals("15550100123", PlivoNumbers.dial("+1 (555) 010-0123"));
        assertEquals("966500000000", PlivoNumbers.dial("966500000000"));
        assertEquals("0066812345678", PlivoNumbers.dial("0066812345678"));
    }

    @Test
    void otherValuesPassThrough() {
        assertNull(PlivoNumbers.dial(null));
        assertEquals("", PlivoNumbers.dial("  "));
        assertEquals("91987654321", PlivoNumbers.dial("91987654321"));
        assertEquals("100", PlivoNumbers.dial("100"));
        assertEquals("sip:agent@example.com", PlivoNumbers.dial("sip:agent@example.com"));
    }
}
