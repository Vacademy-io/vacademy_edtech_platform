package vacademy.io.admin_core_service.features.fee_reminder;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class FeeReminderMessagesTest {

    private static final LocalDate NOV7 = LocalDate.of(2026, 11, 7);
    private static final LocalDate DEC7 = LocalDate.of(2026, 12, 7);

    @Test
    void singleOverdueInvoiceFillsEveryWordAndWhatsAppParamsInOrder() {
        var m = FeeReminderMessages.fill(Map.of(), "OVERDUE",
                List.of(new FeeReminderMessages.Due("PRO-12", new BigDecimal("2600"), "INR", NOV7, 6)),
                "Asha", "https://x.test/pay/dues/r");
        assertEquals("OVERDUE_SINGLE", m.key());
        assertEquals("fee_overdue_single", m.whatsappTemplate());
        assertTrue(m.text().contains("*6 day(s) overdue*"), m.text());
        assertTrue(m.text().contains("PRO-12"));
        assertTrue(m.text().contains("7 Nov 2026"));
        assertTrue(m.text().contains("₹2,600"));
        assertFalse(m.text().contains("{{"));
        // name, days_overdue, due_date, invoice_number, total_due, payment_link
        assertEquals(List.of("Asha", "6", "7 Nov 2026", "PRO-12", "₹2,600", "https://x.test/pay/dues/r"),
                m.whatsappParams());
        assertTrue(m.html().contains("<b>6 day(s) overdue</b>"));
        assertTrue(m.html().contains("<a href=\"https://x.test/pay/dues/r\">"));
    }

    @Test
    void severalInvoicesListTotalAndOldestOverdueOnOneLineForWhatsApp() {
        var dues = List.of(new FeeReminderMessages.Due("PRO-12", new BigDecimal("2600"), "INR", NOV7, 36),
                new FeeReminderMessages.Due("PRO-30", new BigDecimal("2600.50"), "INR", DEC7, 6));
        var m = FeeReminderMessages.fill(Map.of(), "OVERDUE", dues, "Asha", "L");
        assertEquals("OVERDUE_MULTI", m.key());
        assertTrue(m.text().contains("*36 day(s) overdue*"));
        assertTrue(m.text().contains("₹5,200.50"));
        assertTrue(m.text().contains("\n• PRO-12"));
        String list = m.whatsappParams().get(2);
        assertFalse(list.contains("\n"));
        assertTrue(list.contains("PRO-12 - ₹2,600, due 7 Nov 2026; PRO-30"), list);
    }

    @Test
    void institutesOwnWordingWinsAndBecomesTheWhatsAppBody() throws Exception {
        String own = "Namaskaram 🙏\nDue Date: {{due_date}}\nInvoice Number: {{invoice_number}}\nPayment Link: {{payment_link}}\nDue again: {{due_date}}";
        FeeReminderSettings s = FeeReminderSettings.from(new ObjectMapper().readTree(
                new ObjectMapper().writeValueAsString(Map.of("enabled", true, "messages", Map.of("before_single", own)))));
        assertEquals(own, FeeReminderMessages.template(s.messages(), "BEFORE_SINGLE"));
        assertEquals("Namaskaram 🙏\nDue Date: {{1}}\nInvoice Number: {{2}}\nPayment Link: {{3}}\nDue again: {{1}}",
                FeeReminderMessages.whatsappBody(own));
        var m = FeeReminderMessages.fill(s.messages(), "BEFORE",
                List.of(new FeeReminderMessages.Due("PRO-1", BigDecimal.TEN, "INR", DEC7, 0)), "A", "L");
        assertEquals(List.of("7 Dec 2026", "PRO-1", "L"), m.whatsappParams());
        assertTrue(m.text().startsWith("Namaskaram"));
    }

    @Test
    void moneyAndOneLine() {
        assertEquals("₹123,456", FeeReminderMessages.money(new BigDecimal("123456"), "INR"));
        assertEquals("AUD 40", FeeReminderMessages.money(new BigDecimal("40"), "AUD"));
        assertEquals("$40.50", FeeReminderMessages.money(new BigDecimal("40.5"), "USD"));
        assertEquals("a b", FeeReminderMessages.oneLine("a\n\tb"));
    }
}
