package vacademy.io.notification_service.service;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SenderHostsTest {

    private final SenderHosts hosts = new SenderHosts("email-smtp.*.amazonaws.com, smtp.example.com");

    @ParameterizedTest
    @ValueSource(strings = {"email-smtp.ap-south-1.amazonaws.com", " Email-SMTP.eu-west-1.amazonaws.com ",
            "smtp.example.com"})
    void listedServersAreAllowed(String host) {
        assertTrue(hosts.allows(host));
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"mail.example.com", "smtp.example.com.example.org", "xsmtp.example.com",
            "smtpXexample.com", "email-smtp..amazonaws.com", "email-smtp.a.b.amazonaws.com",
            "email-smtp.ap-south-1.amazonaws.com.example.org"})
    void anythingElseIsNot(String host) {
        assertFalse(hosts.allows(host));
    }

    @Test
    void anEmptyListAllowsNothing() {
        assertFalse(new SenderHosts("").allows("smtp.example.com"));
        assertFalse(new SenderHosts(null).allows(""));
    }
}
