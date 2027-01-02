package vacademy.io.admin_core_service.features.applications.link;

import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;
import vacademy.io.admin_core_service.features.intake.dto.IntakeChoicesDTO;

import java.time.LocalDate;
import java.util.List;

/**
 * What the apply page shows. Anyone holding the link sees this, so it carries a first name and nothing else
 * about the person.
 */
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public record ApplyPageDTO(State state, String instituteId, String instituteName, String firstName, LocalDate closesOn,
                           IntakeChoicesDTO choices, List<String> chosen, String username) {

    public enum State {
        OPEN,
        /** They have an application already; username says who signs in to continue it. */
        APPLIED,
        CLOSED
    }
}
