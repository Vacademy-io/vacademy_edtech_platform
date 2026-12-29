package vacademy.io.admin_core_service.features.live_session.dto;

import com.fasterxml.jackson.databind.PropertyNamingStrategy;
import com.fasterxml.jackson.databind.annotation.JsonNaming;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/** Moves ONE date of a recurring class to another date and time. */
@Data
@NoArgsConstructor
@AllArgsConstructor
@JsonNaming(PropertyNamingStrategy.SnakeCaseStrategy.class)
public class RescheduleClassRequestDTO {
    private String scheduleId;
    /** yyyy-MM-dd, in the class's own timezone. */
    private String meetingDate;
    /** HH:mm or HH:mm:ss, in the class's own timezone. */
    private String startTime;
    /** Optional; the class keeps its length when absent. */
    private Integer durationMinutes;
    /** Email the enrolled learners about the new time. */
    private boolean notifyLearners;
    /**
     * Only for an institute that blocks double bookings: an admin's reason for moving the date into a
     * slot where its teacher or batch already has a class. Kept with the override, as on create and edit.
     */
    private String clashOverrideReason;
    /**
     * The date of another class already at the new time whose meeting room this date should use, so its
     * learners join that class's room (the teacher runs one room). Null = a room of its own, as before.
     */
    private String joinScheduleId;
}
