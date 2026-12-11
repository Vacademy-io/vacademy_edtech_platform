package vacademy.io.notification_service.features.whatsapp_calling.dto;

import lombok.Builder;
import lombok.Data;
import vacademy.io.notification_service.features.whatsapp_calling.entity.WhatsAppCall;

import java.sql.Timestamp;
import java.time.Instant;

@Data
@Builder
public class CallDTO {
    private String id;
    private String phone;
    private String direction;
    private String status;
    /** Meta's answer to the browser's offer, once it arrives (outgoing calls). */
    private String sdpAnswer;
    /** The caller's offer, for a call a learner placed that is still ringing. */
    private String sdpOffer;
    private Instant startedAt;
    private Instant endedAt;
    private Integer durationSeconds;
    private String errorCode;
    private String errorMessage;
    private Instant createdAt;

    public static CallDTO from(WhatsAppCall c, boolean withSdp) {
        return CallDTO.builder()
                .id(c.getId())
                .phone(c.getPhone())
                .direction(c.getDirection())
                .status(c.getStatus())
                .sdpAnswer(withSdp ? c.getSdpAnswer() : null)
                .sdpOffer(withSdp ? c.getSdpOffer() : null)
                .startedAt(instant(c.getStartedAt()))
                .endedAt(instant(c.getEndedAt()))
                .durationSeconds(c.getDurationSeconds())
                .errorCode(c.getErrorCode())
                .errorMessage(c.getErrorMessage())
                .createdAt(instant(c.getCreatedAt()))
                .build();
    }

    private static Instant instant(Timestamp t) {
        return t == null ? null : t.toInstant();
    }
}
