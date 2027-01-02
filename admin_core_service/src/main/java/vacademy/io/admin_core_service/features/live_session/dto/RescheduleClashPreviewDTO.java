package vacademy.io.admin_core_service.features.live_session.dto;

import vacademy.io.admin_core_service.features.class_timetable.dto.ClassTimetableDtos.Clash;

import java.util.List;

/**
 * What moving one class date to a new time would run into: other classes of its teacher or its
 * batches at that time. {@code blocked} = the institute stops such a save unless an admin gives a reason.
 * {@code shareableScheduleIds} = the clashing dates whose meeting room this date could use instead.
 */
public record RescheduleClashPreviewDTO(List<Clash> clashes, boolean blocked, List<String> shareableScheduleIds) {
}
