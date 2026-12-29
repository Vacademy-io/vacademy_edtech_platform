package vacademy.io.admin_core_service.features.counselor_pool.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import vacademy.io.admin_core_service.features.counselor_pool.dto.PoolNotificationSettingsDTO;
import vacademy.io.admin_core_service.features.counselor_pool.entity.CounselorPool;
import vacademy.io.admin_core_service.features.counselor_pool.enums.PoolMessageField;
import vacademy.io.common.exceptions.VacademyException;

import java.util.LinkedHashMap;
import java.util.Map;

/** Reads and validates the notification columns of a {@link CounselorPool}. */
final class PoolNotificationSettings {

    private static final ObjectMapper JSON = new ObjectMapper();

    private PoolNotificationSettings() {}

    static PoolNotificationSettingsDTO of(CounselorPool pool) {
        return PoolNotificationSettingsDTO.builder()
                .email(Boolean.TRUE.equals(pool.getNotifyEmail()))
                .whatsapp(Boolean.TRUE.equals(pool.getNotifyWhatsapp()))
                .whatsappTemplateName(pool.getWhatsappTemplateName())
                .whatsappTemplateLanguage(pool.getWhatsappTemplateLanguage())
                .whatsappTemplateVariables(variables(pool))
                .whatsappSender(pool.getWhatsappSender())
                .build();
    }

    static void apply(CounselorPool pool, PoolNotificationSettingsDTO in) {
        String template = in.getWhatsappTemplateName() == null || in.getWhatsappTemplateName().isBlank()
                ? null : in.getWhatsappTemplateName().trim();
        if (in.isWhatsapp() && template == null) {
            throw new VacademyException("Choose a WhatsApp template before switching WhatsApp on");
        }
        Map<String, String> variables = in.getWhatsappTemplateVariables() == null
                ? Map.of() : in.getWhatsappTemplateVariables();
        for (Map.Entry<String, String> e : variables.entrySet()) {
            if (PoolMessageField.fromKey(e.getValue()).isEmpty()) {
                throw new VacademyException("Unknown value for template placeholder {{" + e.getKey() + "}}");
            }
        }
        pool.setNotifyEmail(in.isEmail());
        pool.setNotifyWhatsapp(in.isWhatsapp());
        pool.setWhatsappTemplateName(template);
        pool.setWhatsappTemplateLanguage(template == null ? null : in.getWhatsappTemplateLanguage());
        pool.setWhatsappSender(template == null || in.getWhatsappSender() == null || in.getWhatsappSender().isBlank()
                ? null : in.getWhatsappSender().trim());
        try {
            pool.setWhatsappTemplateVariables(template == null || variables.isEmpty()
                    ? null : JSON.writeValueAsString(variables));
        } catch (Exception e) {
            throw new VacademyException("Could not save the template placeholders");
        }
    }

    static Map<String, String> variables(CounselorPool pool) {
        String raw = pool.getWhatsappTemplateVariables();
        if (raw == null || raw.isBlank()) return Map.of();
        try {
            return JSON.readValue(raw, new TypeReference<LinkedHashMap<String, String>>() {});
        } catch (Exception e) {
            return Map.of();
        }
    }
}
