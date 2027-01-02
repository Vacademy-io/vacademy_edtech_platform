package vacademy.io.admin_core_service.features.institute_learner.dto.student_list_dto;

import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

/** Every learner id the learner list shows for a filter, in list order. "Select all", step one. */
@Data
@NoArgsConstructor
@AllArgsConstructor
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public class MatchingUserIdsResponse {
    private List<String> userIds;
    private int total;
    /**
     * True when rows by id would not be the list's rows, so the caller must page through the list
     * itself (and userIds is empty). Under custom-field, payment-status or invite filters, or a
     * custom-field sort, the list shows one row per matching enrollment, with payment status and
     * invite name; rows by id show one row per learner without them.
     */
    private boolean useListPages;

    public static MatchingUserIdsResponse of(List<String> userIds) {
        return new MatchingUserIdsResponse(userIds, userIds.size(), false);
    }

    public static MatchingUserIdsResponse listPagesNeeded() {
        return new MatchingUserIdsResponse(List.of(), 0, true);
    }
}
