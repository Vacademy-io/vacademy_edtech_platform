package vacademy.io.admin_core_service.features.class_board.dto;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;

/** A board that has a given slide placed on it. The batch fields are sent to staff only. */
@Data
@NoArgsConstructor
@AllArgsConstructor
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
@JsonInclude(JsonInclude.Include.NON_NULL)
public class SlideBoardDTO {
    private String id;
    private String name;
    /** When the board was last used: saved, renamed or shared. */
    @JsonFormat(shape = JsonFormat.Shape.STRING)
    private Instant updatedAt;
    private String packageSessionId;
    private String batchName;
}
