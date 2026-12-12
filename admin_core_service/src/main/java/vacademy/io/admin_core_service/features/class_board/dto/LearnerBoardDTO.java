package vacademy.io.admin_core_service.features.class_board.dto;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;

/**
 * A shared board as a learner of its batch reads it. Sent only when the board is available;
 * every other case is exactly {@code {"available": false}}, built by the controller, so the
 * answer never tells a learner whether a board exists. No teacher ids.
 */
@Data
@NoArgsConstructor
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public class LearnerBoardDTO {
    private boolean available = true;
    private String id;
    private String name;
    @JsonFormat(shape = JsonFormat.Shape.STRING)
    private Instant updatedAt;
    /** {@code null} when the board was shared before anything was saved on it. */
    private String sceneJson;
}
