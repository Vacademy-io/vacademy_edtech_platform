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

/**
 * What a learner sees of their own class. When there is nothing to show the body is
 * exactly {@code {"available": false}}, whatever the reason, so it never tells a
 * learner whether another batch has a record.
 */
@Data
@NoArgsConstructor
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
@JsonInclude(JsonInclude.Include.NON_NULL)
public class LearnerClassRecordDTO {
    private boolean available;
    private Integer totalSlides;
    private Integer maxSlideReached;
    @JsonFormat(shape = JsonFormat.Shape.STRING)
    private Instant lastTaughtAt;
    private List<ClassInkDTO> ink;
    /**
     * Sent to a learner of the batch whether or not there are notes yet: the institute shows
     * slide decks as plain pages (each slide fully built) and keeps the notes on them fresh.
     * {@code CLASS_NOTES_SETTING.learnerPagesView}; absent when off.
     */
    private Boolean pagesView;

    public static LearnerClassRecordDTO unavailable() {
        return new LearnerClassRecordDTO();
    }
}
