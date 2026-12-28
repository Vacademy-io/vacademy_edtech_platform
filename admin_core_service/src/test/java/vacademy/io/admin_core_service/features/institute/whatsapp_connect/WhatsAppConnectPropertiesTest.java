package vacademy.io.admin_core_service.features.institute.whatsapp_connect;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class WhatsAppConnectPropertiesTest {

    private static WhatsAppConnectProperties with(String secret, String config, String institutes) {
        return new WhatsAppConnectProperties("1", secret, config, "https://h", institutes, "https://a, https://b");
    }

    /** The same value notification_service's WhatsAppConnectWebhookControllerTest expects. */
    @Test
    void theVerifyTokenIsTheOneTheWebhookExpects() {
        assertThat(with("test-secret", "c", "*").verifyToken())
                .isEqualTo("60a1bd1fe5d0857d9cab22c63d5ccc8aa08b488ee9dc146d54dc02395d8739b4");
    }

    @Test
    void thePinIsSixDigitsAndDependsOnTheNumberAndTheSecret() {
        String pin = with("s", "c", "*").pinFor("22222222");
        assertThat(pin).matches("\\d{6}").isEqualTo(with("s", "", "").pinFor("22222222"))
                .isNotEqualTo(with("s", "c", "*").pinFor("33333333")).isNotEqualTo(with("other", "c", "*").pinFor("22222222"));
    }

    @Test
    void offUntilEverythingIsSet() {
        assertThat(with("s", "c", "i1, i2").isOnFor("i2")).isTrue();
        assertThat(with("s", "c", "i1").isOnFor("i2")).isFalse();
        assertThat(with("s", "", "*").isOnFor("i1")).isFalse();
        assertThat(with("", "c", "*").isOnFor("i1")).isFalse();
        assertThat(with("s", "c", "*").isOnFor(null)).isFalse();
        assertThat(with("s", "c", "*").origins()).containsExactly("https://a", "https://b");
    }
}
