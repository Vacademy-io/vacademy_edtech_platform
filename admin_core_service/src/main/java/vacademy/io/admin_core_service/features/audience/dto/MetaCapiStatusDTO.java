package vacademy.io.admin_core_service.features.audience.dto;

import lombok.Builder;
import lombok.Data;

import java.util.List;

/**
 * Meta Conversions API settings and health of one institute, for the settings dialog.
 * Never carries the access token, only whether one is stored.
 */
@Data
@Builder
public class MetaCapiStatusDTO {
    private String instituteId;
    private boolean enabled;
    private String datasetId;
    private boolean hasAccessToken;
    /** ACTIVE / TOKEN_INVALID / DISABLED, or null when never configured. */
    private String status;
    private String statusDetail;
    private String enabledAt;
    private String lastSentAt;
    private List<String> excludedStatusKeys;
    /** Name of the raw-lead stage sent for every new lead. */
    private String initialEventName;
    private long sentLast7Days;
    private long failedLast7Days;
    private long skippedLast7Days;
    /** Every active Meta lead form of the institute, and whether it is covered. */
    private List<Form> forms;

    @Data
    @Builder
    public static class Form {
        private String connectorId;
        private String formName;
        private String formId;
        /** False when the admin left this form out. New forms start included. */
        private boolean included;
    }
}
