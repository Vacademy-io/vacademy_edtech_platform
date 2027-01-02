package vacademy.io.assessment_service.features.assessment.dto;

import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;
import vacademy.io.assessment_service.features.assessment.dto.export.ExportProfileColumn;

import java.util.List;
import java.util.Map;

@Data
@AllArgsConstructor
@NoArgsConstructor
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public class AssessmentUserFilter {
    private String name;
    private String assessmentType;
    private List<String> attemptType;
    private String registrationSource;
    private List<String> batches;
    private List<String> status;
    // Optional filter on the attempt's evaluation state (student_attempt.result_status),
    // e.g. ["PENDING"] to show only submissions a teacher still needs to grade.
    private List<String> evaluationStatus;
    // Optional filter on whether the attempt has a submitted answer-sheet file
    // (manual evaluation assessments): values "SUBMITTED" / "NOT_SUBMITTED".
    private List<String> submissionStatus;
    // Optional: which registration-form custom fields to add as extra columns in the
    // result CSV export. null = every active field of the assessment (default), an
    // empty list = none. Ignored by the non-export endpoints that share this filter.
    private List<String> customFieldIds;
    // Optional, export only: learner profile columns from admin_core appended after the
    // registration-form ones — system fields (City, Father's Name, …) and institute
    // custom fields. null or empty = none, so admin_core is never called unless the
    // admin ticked at least one. Ignored by the non-export endpoints.
    private List<ExportProfileColumn> systemFieldColumns;
    private List<ExportProfileColumn> learnerCustomFieldColumns;
    private Map<String, String> sortColumns;
}
