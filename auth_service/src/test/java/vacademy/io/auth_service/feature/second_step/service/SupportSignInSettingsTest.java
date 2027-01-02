package vacademy.io.auth_service.feature.second_step.service;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The list of support addresses and the size of a pass, read so that no value stops the service. */
@ExtendWith(OutputCaptureExtension.class)
class SupportSignInSettingsTest {

    private static SupportSignInSettings emails(String emails) {
        return new SupportSignInSettings(emails, "5", "5");
    }

    @Test
    void emptyMeansOff() {
        for (String none : new String[] { null, "", "  ", ",", " , \u200B, " }) {
            SupportSignInSettings settings = emails(none);
            assertFalse(settings.on());
            assertFalse(settings.listed("dev@example.com"));
            assertFalse(settings.listed(null));
            assertFalse(settings.listed(""));
            assertThat(settings.addressFor(SupportSignInSettings.key("dev@example.com"))).isEmpty();
            assertThat(settings.addressFor(null)).isEmpty();
        }
    }

    @Test
    void addressesAreCleanedOnBothSides() {
        SupportSignInSettings settings = emails(" \u200BDev@Example.com\u00A0, second@example.com,,dev@example.com ");
        assertTrue(settings.on());
        assertTrue(settings.listed("dev@example.com"));
        assertTrue(settings.listed("\uFEFFDEV@example.COM "));
        assertTrue(settings.listed("second@example.com"));
        assertFalse(settings.listed("third@example.com"));
        assertThat(settings.addressFor(SupportSignInSettings.key("DEV@example.com"))).contains("dev@example.com");
    }

    @Test
    void entriesThatAreNoAddressAreLeftOut(CapturedOutput output) {
        SupportSignInSettings settings = emails("dev, @example.com, dev@example, a b, dev@example.com");
        assertTrue(settings.on());
        assertFalse(settings.listed("dev"));
        assertThat(output).contains("TWO_STEP_SUPPORT_SETTINGS addresses=1 skipped=4 hours=5 accounts=5");
        assertFalse(emails("nobody").on());
    }

    @Test
    void theStartUpLinesCarryNoAddress(CapturedOutput output) {
        emails("dev@example.com,wrong-entry");
        new SupportSignInSettings("dev@example.com", "dev@example.com", "dev@example.com");
        assertThat(output).contains("addresses=1").doesNotContain("example.com").doesNotContain("wrong-entry");
    }

    @Test
    void aNumberOutOfRangeOrUnreadableIsFive(CapturedOutput output) {
        for (String bad : new String[] { "0", "-1", "25", "five", "5.5", "99999999999" }) {
            SupportSignInSettings settings = new SupportSignInSettings("", bad, bad.equals("25") ? "51" : bad);
            assertEquals(Duration.ofHours(5), settings.passLife(), bad);
            assertEquals(5, settings.passAccounts(), bad);
        }
        assertThat(output).contains("security.two-step.support.pass-hours is not a whole number from 1 to 24; 5 is used");
        assertThat(output).contains("security.two-step.support.pass-accounts is not a whole number from 1 to 50");
        SupportSignInSettings blank = new SupportSignInSettings("", " ", null);
        assertEquals(Duration.ofHours(5), blank.passLife());
        assertEquals(5, blank.passAccounts());
        SupportSignInSettings set = new SupportSignInSettings("", " 24 ", "50");
        assertEquals(Duration.ofHours(24), set.passLife());
        assertEquals(50, set.passAccounts());
    }

    @Test
    void theTagIsTheStartOfTheKey() {
        String key = SupportSignInSettings.key("dev@example.com");
        assertEquals(64, key.length());
        assertEquals(key.substring(0, 12), SupportSignInSettings.tag(key));
    }
}
