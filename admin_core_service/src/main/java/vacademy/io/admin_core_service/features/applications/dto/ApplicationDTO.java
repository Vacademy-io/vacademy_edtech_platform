package vacademy.io.admin_core_service.features.applications.dto;

import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;

import java.util.Date;
import java.util.List;

/** One application as staff see it. state is worked out from the run and the choices, see ApplicationReader. */
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public record ApplicationDTO(String id, long number, String intakeId, String intakeName, String onboardingInstanceId,
                             String userId, String name, String email, String mobile, String state,
                             String currentStepName, Date createdAt, List<ChoiceDTO> choices) {
}
