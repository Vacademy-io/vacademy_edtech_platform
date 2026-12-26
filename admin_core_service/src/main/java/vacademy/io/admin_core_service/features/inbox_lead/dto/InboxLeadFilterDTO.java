package vacademy.io.admin_core_service.features.inbox_lead.dto;

import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;

import java.util.List;

/**
 * Which leads' chats to keep. Values inside one field widen it, fields narrow each other.
 *
 * @param tiers         marks a person gave (HOT, WARM, …)
 * @param notMarked     leads nobody has marked; together with {@code tiers}, either one
 * @param audienceIds   lead lists
 * @param statusKeys    lead statuses
 * @param counsellorIds counsellors
 * @param unassigned    leads without a counsellor; together with {@code counsellorIds}, either one
 * @param name          part of the lead's name
 */
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public record InboxLeadFilterDTO(
        String instituteId,
        List<String> tiers,
        boolean notMarked,
        List<String> audienceIds,
        List<String> statusKeys,
        List<String> counsellorIds,
        boolean unassigned,
        String name) {
}
