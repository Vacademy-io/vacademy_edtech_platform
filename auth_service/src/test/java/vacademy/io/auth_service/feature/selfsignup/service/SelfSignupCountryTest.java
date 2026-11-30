package vacademy.io.auth_service.feature.selfsignup.service;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/** The institute's country at sign-up: it decides rupees with GST (India) or dollars. */
class SelfSignupCountryTest {

    @Test
    void theFormsCountryWins() {
        assertEquals("United Arab Emirates", SelfSignupManager.countryOf(" United Arab Emirates ", "919425677707"));
        assertEquals("India", SelfSignupManager.countryOf("India", "971501234567"));
    }

    @Test
    void anIndianPhoneMeansIndiaWhenTheFormSaysNothing() {
        assertEquals("India", SelfSignupManager.countryOf(null, "919425677707"));
        assertEquals("India", SelfSignupManager.countryOf("  ", "919425677707"));
    }

    @Test
    void anyOtherPhoneLeavesTheCountryUnknown() {
        assertNull(SelfSignupManager.countryOf(null, "971501234567"));
        assertNull(SelfSignupManager.countryOf(null, "14155550123"));
        // 91 followed by fewer or more digits is not an Indian mobile number
        assertNull(SelfSignupManager.countryOf(null, "9194256777"));
        assertNull(SelfSignupManager.countryOf(null, null));
    }

    @Test
    void aVeryLongCountryIsCut() {
        assertEquals(80, SelfSignupManager.countryOf("x".repeat(200), null).length());
    }
}
