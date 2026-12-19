package vacademy.io.admin_core_service.features.learner.dto;

import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

/**
 * Request for the internal "profile columns of these learners" lookup, used by
 * assessment_service's result / not-attempted CSV exports when the admin ticks learner
 * system fields (City, Father's Name, …) or institute custom fields in the Export dialog.
 *
 * <p>Only the ticked keys and field ids are sent, so the answer carries exactly the
 * columns the file needs and nothing else.
 */
@Data
@AllArgsConstructor
@NoArgsConstructor
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public class LearnerExportFieldsRequest {
    private String instituteId;
    private List<String> userIds;
    /** System-field keys as Settings names them: CITY, FATHER_NAME, INSTITUTE_ENROLLMENT_ID, … */
    private List<String> systemFieldKeys;
    /** custom_fields.id of the institute custom fields to read. */
    private List<String> customFieldIds;
}
