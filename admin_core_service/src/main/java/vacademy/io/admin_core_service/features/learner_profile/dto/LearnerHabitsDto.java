package vacademy.io.admin_core_service.features.learner_profile.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

/** A learner's habit profile for staff. visible=false while the institute is not in the pilot. */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class LearnerHabitsDto {
    private boolean visible;
    /** Moments older than this many days are not counted. */
    private int windowDays;
    /** A level needs at least this many moments ... */
    private int minMoments;
    /** ... from at least this many different chats. */
    private int minChats;
    /** Every dimension, in display order (empty when not visible). */
    private List<LearnerHabitDto> habits;
}
