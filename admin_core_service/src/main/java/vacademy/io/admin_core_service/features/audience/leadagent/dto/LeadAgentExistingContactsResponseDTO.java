package vacademy.io.admin_core_service.features.audience.leadagent.dto;

import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

/**
 * The asked-for contacts that already belong to a live lead of the institute: phones as their
 * last 10 digits, emails lower-cased.
 *
 * <p>The customer fields are filled only for a platform seller institute: the asked-for phones,
 * emails and domains that belong to another institute on this platform (an existing customer),
 * and those institutes' names. Empty for every other institute.
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public class LeadAgentExistingContactsResponseDTO {
    private List<String> phones;
    private List<String> emails;
    private List<String> customerPhones;
    private List<String> customerEmails;
    private List<String> customerDomains;
    private List<String> customers;
}
