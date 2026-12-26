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

/** One lecture in a batch log, with every sitting. Carries no ink. */
@Data
@NoArgsConstructor
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public class ClassLogEntryDTO {
    private String id;
    private String slideId;
    private String slideTitle;
    private String chapterId;
    private String subOrgId;
    private int positionIndex;
    private int positionSlide;
    private Integer totalSlides;
    private int maxSlideReached;
    private boolean sharedWithLearners;
    private String lastTeacherUserId;
    @JsonFormat(shape = JsonFormat.Shape.STRING)
    private Instant lastTaughtAt;
    /** Newest first. */
    private List<ClassSittingDTO> sittings;
}
