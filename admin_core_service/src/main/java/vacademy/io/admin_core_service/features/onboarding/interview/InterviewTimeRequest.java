package vacademy.io.admin_core_service.features.onboarding.interview;

import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;

/** startTime is ISO-8601 with an offset. Place and link are read only when staff set the time by hand. */
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public record InterviewTimeRequest(String startTime, String timezone, String place, String link) {
}
