package vacademy.io.admin_core_service.features.applications.dto;

import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;

import java.time.LocalDate;
import java.util.List;

/** One applicant for one programme. rank and score are null until there is a mark to rank by. */
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public record MeritRowDTO(Integer rank, Double score, String applicationId, long number, String onboardingInstanceId, String userId,
                          String name, int preference, String decision, LocalDate offerExpiresOn, boolean expired,
                          String currentStepName, boolean ready, List<Mark> marks) {

    /** One exam or interview, out of 100. */
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record Mark(String stepName, double percent) {
    }
}
