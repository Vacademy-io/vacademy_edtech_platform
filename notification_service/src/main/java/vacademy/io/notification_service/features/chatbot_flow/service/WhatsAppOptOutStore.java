package vacademy.io.notification_service.features.chatbot_flow.service;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Phone numbers that replied STOP to an institute, whether or not they have an account here. */
@Repository
@RequiredArgsConstructor
public class WhatsAppOptOutStore {

    private final JdbcTemplate jdbc;

    public void optOut(String instituteId, String phone) {
        String digits = digits(phone);
        if (instituteId == null || digits.isEmpty()) return;
        jdbc.update("INSERT INTO whatsapp_opt_out (institute_id, phone) VALUES (?, ?) ON CONFLICT DO NOTHING",
                instituteId, digits);
    }

    public void optIn(String instituteId, String phone) {
        jdbc.update("DELETE FROM whatsapp_opt_out WHERE institute_id = ? AND phone = ?", instituteId, digits(phone));
    }

    public boolean isOptedOut(String instituteId, String phone) {
        Integer n = jdbc.queryForObject("SELECT count(*) FROM whatsapp_opt_out WHERE institute_id = ? AND phone = ?",
                Integer.class, instituteId, digits(phone));
        return n != null && n > 0;
    }

    private static String digits(String phone) {
        String d = phone == null ? "" : phone.replaceAll("[^0-9]", "");
        return d.length() > 20 ? "" : d;
    }
}
