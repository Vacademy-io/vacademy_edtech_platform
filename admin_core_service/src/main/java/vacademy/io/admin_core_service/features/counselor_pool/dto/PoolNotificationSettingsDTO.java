package vacademy.io.admin_core_service.features.counselor_pool.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.Map;

/**
 * How a pool's counsellors hear about a lead assigned to them, on top of the bell alert
 * (which is always sent). Sent and saved as a whole.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class PoolNotificationSettingsDTO {

    private boolean email;

    private boolean whatsapp;

    /** Approved WhatsApp template. Required when {@link #whatsapp} is on. */
    @JsonProperty("whatsapp_template_name")
    private String whatsappTemplateName;

    @JsonProperty("whatsapp_template_language")
    private String whatsappTemplateLanguage;

    /** Template placeholder (e.g. "1" or "name") to a PoolMessageField key (e.g. "lead_name"). */
    @JsonProperty("whatsapp_template_variables")
    private Map<String, String> whatsappTemplateVariables;

    /** Channel id of the WhatsApp number to send from; blank = the default number. */
    @JsonProperty("whatsapp_sender")
    private String whatsappSender;
}
