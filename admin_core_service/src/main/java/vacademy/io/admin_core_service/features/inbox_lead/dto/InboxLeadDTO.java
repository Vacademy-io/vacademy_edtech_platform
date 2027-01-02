package vacademy.io.admin_core_service.features.inbox_lead.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;

import java.time.Instant;
import java.util.List;

/**
 * The lead behind one WhatsApp chat, as the caller may see it.
 *
 * @param phone          the number as the caller sent it
 * @param state          LEAD: {@code entries} holds what they may see; ASSIGNED_ELSEWHERE: a lead
 *                       exists but is outside the caller's leads, only {@code counsellorName} is
 *                       given; NONE: the number is not a lead
 * @param counsellorName who has the lead, for ASSIGNED_ELSEWHERE; null when nobody does
 * @param entries        one per list the person is in, the one to show first at the front
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public record InboxLeadDTO(String phone, State state, String counsellorName, List<Entry> entries) {

    public enum State {LEAD, ASSIGNED_ELSEWHERE, NONE}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record Entry(
            String responseId,
            String userId,
            /** Called lead_name on the wire so the dashboard's name masking covers it. */
            String leadName,
            String audienceId,
            String listName,
            /** Set by a person; null when nobody has marked the lead. */
            String leadTier,
            /** What the lead's score alone would make it. */
            Integer bestScore,
            String statusKey,
            String statusLabel,
            String statusColor,
            String counsellorId,
            String counsellorName,
            boolean optedOut,
            Instant submittedAt,
            Instant nextFollowUpAt,
            String lastNote,
            String lastNoteBy,
            Instant lastNoteAt) {
    }
}
