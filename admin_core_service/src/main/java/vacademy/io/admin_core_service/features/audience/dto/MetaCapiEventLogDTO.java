package vacademy.io.admin_core_service.features.audience.dto;

import lombok.Builder;
import lombok.Data;
import vacademy.io.admin_core_service.features.audience.entity.MetaCapiEventLog;

/** One row of the Meta Conversions API send log, for the settings dialog. */
@Data
@Builder
public class MetaCapiEventLogDTO {
    private String audienceResponseId;
    private String connectorId;
    /** Meta form the lead came from. Filled by the controller. */
    private String formName;
    private String eventName;
    private String eventTime;
    private String status;
    private String matchKey;
    private Integer attempts;
    private String lastError;
    private String fbtraceId;
    private String sentAt;
    private String updatedAt;

    public static MetaCapiEventLogDTO from(MetaCapiEventLog l) {
        return MetaCapiEventLogDTO.builder()
                .audienceResponseId(l.getAudienceResponseId())
                .connectorId(l.getConnectorId())
                .eventName(l.getEventName())
                .eventTime(l.getEventTime() != null ? l.getEventTime().toInstant().toString() : null)
                .status(l.getStatus())
                .matchKey(l.getMatchKey())
                .attempts(l.getAttempts())
                .lastError(l.getLastError())
                .fbtraceId(l.getFbtraceId())
                .sentAt(l.getSentAt() != null ? l.getSentAt().toInstant().toString() : null)
                .updatedAt(l.getUpdatedAt() != null ? l.getUpdatedAt().toInstant().toString() : null)
                .build();
    }
}
