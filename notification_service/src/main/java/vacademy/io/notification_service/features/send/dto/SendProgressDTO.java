package vacademy.io.notification_service.features.send.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/** Where one bulk send stands, summed over its parts, with the time it has left. */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class SendProgressDTO {

    /** The send: the caller's sourceId, or the batch id for a single batch sent without one. */
    private String sendId;
    private String source;

    /**
     * QUEUED (waiting for its turn, nothing sent yet), SENDING, PAUSED (the platform's daily bulk limit
     * is reached; it carries on by itself), COMPLETED, PARTIAL (finished, some failed), STOPPED (stopped
     * automatically because recent mail bounced), FAILED.
     */
    private String status;

    private int total;
    private int sent;
    private int failed;
    private int parts;

    /** While QUEUED: about how long until its first email goes out. */
    private Long startsInSeconds;
    /** While PAUSED: about how long until it carries on. */
    private Long resumesInSeconds;
    /** While not finished: about how long until its last email goes out. */
    private Long finishInSeconds;
    /** This send's current speed, in emails a minute. */
    private Integer ratePerMinute;
    /** Other institutes sending bulk email right now. */
    private int otherInstitutesSending;
    /** True when the shared platform budget, not the institute's own limit, sets the speed. */
    private boolean platformBusy;

    /** Why it stopped or failed, when it did. */
    private String message;
    private LocalDateTime createdAt;
    private LocalDateTime completedAt;
}
