package vacademy.io.admin_core_service.features.institute_learner.dto.batch_enrollment;

import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;

/**
 * One enrolment row of a learner: the batch it is for and the status stored on it.
 *
 * <p>The status is the stored text, whatever it is and however it is spelled; the caller
 * decides what counts as active. A learner with several rows for one batch comes back once
 * per row.
 */
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public interface UserEnrolmentDto {
    String getPackageSessionId();

    String getStatus();
}
