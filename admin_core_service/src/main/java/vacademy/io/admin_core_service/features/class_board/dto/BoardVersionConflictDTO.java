package vacademy.io.admin_core_service.features.class_board.dto;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;

/** The 409 body of a scene save that started from a version the board is no longer at. */
@Data
@NoArgsConstructor
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public class BoardVersionConflictDTO {
    public static final String CODE = "BOARD_VERSION_CONFLICT";

    private String code = CODE;
    /** The version the board is at now. */
    private int version;

    public BoardVersionConflictDTO(int version) {
        this.version = version;
    }
}
