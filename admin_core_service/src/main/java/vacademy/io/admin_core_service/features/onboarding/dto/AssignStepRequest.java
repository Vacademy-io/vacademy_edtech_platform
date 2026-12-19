package vacademy.io.admin_core_service.features.onboarding.dto;

import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;

import java.util.Date;

/** Both are set as sent: null takes the owner or the due date away. */
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public record AssignStepRequest(String ownerUserId, Date dueAt) {
}
