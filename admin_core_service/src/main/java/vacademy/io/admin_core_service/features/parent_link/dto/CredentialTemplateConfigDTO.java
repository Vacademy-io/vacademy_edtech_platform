package vacademy.io.admin_core_service.features.parent_link.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/** The EMAIL template currently selected for the GUARDIAN_ACCOUNT_CREATED event, if any. */
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
@JsonIgnoreProperties(ignoreUnknown = true)
public class CredentialTemplateConfigDTO {
    private String templateId;
    private String templateName;
    private String templateSubject;
    /** WhatsApp only: channel id of the number it goes from; null = the default number. */
    private String whatsappSender;
}
