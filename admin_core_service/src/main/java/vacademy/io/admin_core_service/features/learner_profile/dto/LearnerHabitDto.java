package vacademy.io.admin_core_service.features.learner_profile.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

/** One learning habit or learning emotion, levelled from habit moments (kind DISPOSITION). */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class LearnerHabitDto {
    /** CURIOSITY, CREATIVITY, ... (LearnerHabitScorer.DIMENSIONS). */
    private String dimension;
    /** THINKING (learning habits) or EMOTION (learning emotions). */
    private String group;
    /** STRONG | DEVELOPING | EMERGING, or NOT_ENOUGH until there are enough moments. */
    private String level;
    /** -1..1 weighted balance of + and - moments; null when NOT_ENOUGH. */
    private Double score;
    private int moments;
    private int positive;
    private int negative;
    /** Distinct chats the moments come from. */
    private int chats;
    /** Epoch millis of the latest moment, null when none. */
    private Long lastObservedAt;
    /** Latest moments first (at most LearnerHabitScorer.EXAMPLES). */
    private List<LearnerProfileSignalDto> examples;
}
