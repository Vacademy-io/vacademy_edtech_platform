package vacademy.io.admin_core_service.features.class_board.dto;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;

/** One board in a batch's list, and the answer to create and rename. Never carries the scene. */
@Data
@NoArgsConstructor
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public class ClassBoardDTO {
    private String id;
    private String name;
    private boolean sharedWithLearners;
    private int version;
    @JsonFormat(shape = JsonFormat.Shape.STRING)
    private Instant updatedAt;
    private String updatedBy;
    @JsonFormat(shape = JsonFormat.Shape.STRING)
    private Instant createdAt;
}
