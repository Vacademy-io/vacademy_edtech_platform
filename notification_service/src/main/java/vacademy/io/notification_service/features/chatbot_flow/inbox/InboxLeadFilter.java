package vacademy.io.notification_service.features.chatbot_flow.inbox;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The lead half of the Inbox filters. Leads live in admin_core, so these are passed on to it as they
 * are; see its InboxLeadFilterDTO for what each one means. Lists arrive comma separated.
 */
public record InboxLeadFilter(List<String> tiers, boolean notMarked, List<String> audienceIds,
                              List<String> statusKeys, List<String> counsellorIds, boolean unassigned) {

    public static InboxLeadFilter of(String tiers, Boolean notMarked, String audienceIds, String statusKeys,
                                     String counsellorIds, Boolean unassigned) {
        return new InboxLeadFilter(split(tiers), Boolean.TRUE.equals(notMarked), split(audienceIds),
                split(statusKeys), split(counsellorIds), Boolean.TRUE.equals(unassigned));
    }

    public boolean isEmpty() {
        return tiers.isEmpty() && !notMarked && audienceIds.isEmpty() && statusKeys.isEmpty()
                && counsellorIds.isEmpty() && !unassigned;
    }

    Map<String, Object> toRequest(String instituteId) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("institute_id", instituteId);
        body.put("tiers", tiers);
        body.put("not_marked", notMarked);
        body.put("audience_ids", audienceIds);
        body.put("status_keys", statusKeys);
        body.put("counsellor_ids", counsellorIds);
        body.put("unassigned", unassigned);
        return body;
    }

    private static List<String> split(String csv) {
        return csv == null ? List.of()
                : Arrays.stream(csv.split(",")).map(String::trim).filter(v -> !v.isEmpty()).toList();
    }
}
