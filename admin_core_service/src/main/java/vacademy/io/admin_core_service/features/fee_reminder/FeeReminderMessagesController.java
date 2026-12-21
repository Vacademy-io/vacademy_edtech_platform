package vacademy.io.admin_core_service.features.fee_reminder;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import vacademy.io.admin_core_service.core.security.InstituteAccessValidator;
import vacademy.io.common.auth.model.CustomUserDetails;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Settings → Payment reminders: the default wording of each message, and the WhatsApp templates
 * to register with Meta for the institute's current wording (name, body with {{1}}…, and what
 * each number stands for).
 */
@RestController
@RequestMapping("/admin-core-service/v1/fee-reminders")
@RequiredArgsConstructor
public class FeeReminderMessagesController {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final InstituteAccessValidator instituteAccessValidator;
    private final JdbcTemplate jdbc;

    public record WhatsAppTemplate(String key, String name, String body, List<String> params) {}

    public record Messages(Map<String, String> defaults, Map<String, String> current,
                           List<WhatsAppTemplate> whatsapp, List<String> placeholders) {}

    @GetMapping("/messages")
    public Messages messages(@RequestAttribute("user") CustomUserDetails user, @RequestParam String instituteId) {
        instituteAccessValidator.requireInstituteStaffOrSuperAdmin(user, instituteId);
        FeeReminderSettings s = FeeReminderSettings.off();
        List<String> json = jdbc.queryForList("SELECT setting_json FROM institutes WHERE id = ?", String.class, instituteId);
        if (!json.isEmpty() && json.get(0) != null) {
            try {
                JsonNode data = MAPPER.readTree(json.get(0)).path("setting").path(FeeReminderSettings.SETTING_KEY).path("data");
                s = FeeReminderSettings.from(data);
            } catch (Exception ignored) {
                // unreadable setting: show the defaults
            }
        }
        Map<String, String> current = new LinkedHashMap<>();
        List<WhatsAppTemplate> wa = new ArrayList<>();
        for (String key : FeeReminderMessages.KEYS) {
            String text = FeeReminderMessages.template(s.messages(), key);
            current.put(key, text);
            wa.add(new WhatsAppTemplate(key, "fee_" + key.toLowerCase(), FeeReminderMessages.whatsappBody(text),
                    FeeReminderMessages.placeholders(text)));
        }
        for (String key : FeeReminderMessages.POPUP_KEYS) current.put(key, FeeReminderMessages.template(s.messages(), key));
        return new Messages(FeeReminderMessages.DEFAULTS, current, wa, List.of("name", "due_date", "invoice_number",
                "payment_link", "total_due", "amount", "days_overdue", "max_days_overdue", "invoice_list", "invoice_count"));
    }
}
