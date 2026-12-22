package vacademy.io.admin_core_service.features.institute.dto.settings;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;
import java.util.Map;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class WhatsAppProviderStatusResponse {
    private String instituteId;
    private String activeProvider;
    private List<ProviderDetails> providers;

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class ProviderDetails {
        private String name;
        private boolean isConfigured;
        private boolean isActive;
        private Map<String, String> credentials;
        /** The keys that are stored, by field name; their values may be blank in {@link #credentials}. */
        private List<String> savedKeys;
    }
}
