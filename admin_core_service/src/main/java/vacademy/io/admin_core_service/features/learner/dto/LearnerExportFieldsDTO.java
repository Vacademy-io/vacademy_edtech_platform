package vacademy.io.admin_core_service.features.learner.dto;

import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.util.Map;

/**
 * Profile columns for a set of learners, keyed by user id. Blank values are left out, so a
 * learner with nothing to report is simply absent and the caller writes an empty cell.
 */
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public class LearnerExportFieldsDTO {
    /** userId -> (system-field key -> value). */
    private Map<String, Map<String, String>> systemFields;
    /** userId -> (custom_fields.id -> value). */
    private Map<String, Map<String, String>> customFields;
}
