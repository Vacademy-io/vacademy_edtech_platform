package vacademy.io.community_service.feature.session.dto.participant;

import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.List;

@Data
@NoArgsConstructor
@AllArgsConstructor
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public class MarkResponseRequestDto {
    public static final int MAX_TEXT_ANSWER_LENGTH = 2000;

    @NotBlank
    private String username;
    private String participantToken;
    /** Accepted for old clients and ignored: the server times the answer itself. */
    private Long timeToResponseMillis;
    /** Accepted for old clients and ignored: the server takes the type from the question. */
    private String responseType;
    @Size(max = 50)
    private List<String> selectedOptionIds;
    @Size(max = MAX_TEXT_ANSWER_LENGTH)
    private String textAnswer;
}