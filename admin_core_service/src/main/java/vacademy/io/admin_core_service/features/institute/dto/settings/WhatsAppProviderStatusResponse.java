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
    /** Numbers added after a provider's first one, which stays in {@link #providers}. */
    private List<NumberDetails> numbers;

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class NumberDetails {
        private String id;
        private String provider;
        private String label;
        /** Phone number id (Meta, Com.bot) or number (WATI): what a send names to go from it. */
        private String channelId;
        private Map<String, String> credentials;
        private List<String> savedKeys;
    }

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
