package vacademy.io.admin_core_service.features.whatsapp_account_alert.service;

import org.junit.jupiter.api.Test;
import vacademy.io.admin_core_service.features.whatsapp_account_alert.dto.WhatsAppAccountAlertRequest;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class WhatsAppAccountAlertServiceTest {

    @Test
    void paymentCodeGetsPaymentText() {
        WhatsAppAccountAlertService.Problem p = WhatsAppAccountAlertService.problemFor(" 131042 ");
        assertThat(p.title()).contains("payment problem");
        assertThat(p.bellBody()).contains("Login OTPs");
        assertThat(p.steps()).anyMatch(s -> s.contains("Billing"));
    }

    @Test
    void unknownOrMissingCodeFallsBackToGenericText() {
        assertThat(WhatsAppAccountAlertService.problemFor("999999").title())
                .isEqualTo("WhatsApp messages are not being delivered");
        assertThat(WhatsAppAccountAlertService.problemFor(null).title())
                .isEqualTo("WhatsApp messages are not being delivered");
    }

    @Test
    void placeholdersAreEscapedAndFilled() {
        WhatsAppAccountAlertRequest r = WhatsAppAccountAlertRequest.builder()
                .instituteId("inst-1").errorCode("131042").errorMessage("<b>bad</b>")
                .businessPhoneNumber("919000000000").failedAt("2026-01-05T05:00:00Z").build();
        Map<String, String> v = WhatsAppAccountAlertService.placeholders(r, "A & B Academy", "#123456",
                WhatsAppAccountAlertService.problemFor("131042"));

        assertThat(v.get("institute_name")).isEqualTo("A &amp; B Academy");
        assertThat(v.get("error_message")).isEqualTo("&lt;b&gt;bad&lt;/b&gt;");
        assertThat(v.get("whatsapp_number")).isEqualTo("+919000000000");
        assertThat(v.get("failed_at")).isEqualTo("5 Jan 2026, 10:30 AM IST");
        assertThat(v.get("fix_steps_html")).startsWith("<ol").contains("<li").endsWith("</ol>");
    }

    @Test
    void missingNumberReadsNaturally() {
        assertThat(WhatsAppAccountAlertService.formatNumber(null)).isEqualTo("your WhatsApp Business number");
    }

    @Test
    void applyReplacesEveryPlaceholder() {
        assertThat(WhatsAppAccountAlertService.apply("Hi {{a}}, {{a}} {{b}}", Map.of("a", "x", "b", "y")))
                .isEqualTo("Hi x, x y");
    }
}
