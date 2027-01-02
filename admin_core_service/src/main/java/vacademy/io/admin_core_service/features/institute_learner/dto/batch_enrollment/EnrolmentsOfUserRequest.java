package vacademy.io.admin_core_service.features.institute_learner.dto.batch_enrollment;

import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

/**
 * Request for the internal "which of these batches is this learner enrolled in, and with
 * what status" lookup. There is no status filter: every enrolment row of the learner in the
 * named batches at the institute is answered.
 */
@Data
@AllArgsConstructor
@NoArgsConstructor
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public class EnrolmentsOfUserRequest {
    private String userId;
    private String instituteId;
    private List<String> packageSessionIds;
}
