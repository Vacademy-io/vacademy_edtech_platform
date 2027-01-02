package vacademy.io.admin_core_service.features.class_notes.dto;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;
import java.util.List;

/** The staff view of one batch and lecture. {@code sitting_id} is only sent by sitting/start. */
@Data
@NoArgsConstructor
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public class ClassRecordDTO {
    private boolean exists = true;
    private String id;
    private String instituteId;
    private String packageSessionId;
    private String slideId;
    private String chapterId;
    private String subOrgId;
    private int positionIndex;
    private int positionSlide;
    private Integer totalSlides;
    private int maxSlideReached;
    private boolean sharedWithLearners;
    @JsonFormat(shape = JsonFormat.Shape.STRING)
    private Instant lastTaughtAt;
    private List<ClassInkDTO> ink;
    /** Newest first, at most 20. */
    private List<ClassSittingDTO> sittings;
    @JsonInclude(JsonInclude.Include.NON_NULL)
    private String sittingId;
}
