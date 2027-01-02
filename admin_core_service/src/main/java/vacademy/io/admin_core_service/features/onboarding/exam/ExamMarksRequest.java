package vacademy.io.admin_core_service.features.onboarding.exam;

import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;

@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public record ExamMarksRequest(Double marks, Double maxMarks) {
}
