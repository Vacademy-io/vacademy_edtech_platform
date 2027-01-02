package vacademy.io.admin_core_service.features.institute.dto.settings;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.Map;

/**
 * A further WhatsApp number of a provider: META, COMBOT or WATI, with the same keys that
 * provider's own slot takes. A key sent blank keeps the stored one.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class WhatsAppNumberRequest {
    private String provider;
    /** What staff call the number in the sender picker, e.g. "Admissions". */
    private String label;
    private Map<String, String> credentials;
}
