package vacademy.io.admin_core_service.features.class_timetable.dto;

import java.time.LocalDate;
import java.util.List;

/** Request and response shapes of {@code /class-timetable/v1}. Times are the class's own clock time. */
public final class ClassTimetableDtos {

    private ClassTimetableDtos() {
    }

    public enum DeliveryMode {
        ONLINE, IN_PERSON, BOTH;

        /** Anything unknown or missing is ONLINE, which is what every older class is. */
        public static DeliveryMode of(String value) {
            for (DeliveryMode mode : values()) {
                if (mode.name().equalsIgnoreCase(value)) {
                    return mode;
                }
            }
            return ONLINE;
        }

        public boolean hasRoom() {
            return this != ONLINE;
        }
    }

    public enum ClashPolicy { OFF, WARN, BLOCK }

    public enum ClashKind { TEACHER, ROOM, BATCH }

    public enum RollCallStatus { PRESENT, LATE, ABSENT, LEAVE }

    public record Venue(String id, String subOrgId, String name, String building, String floor, Integer capacity,
                        Double latitude, Double longitude, Integer radiusM, String classroomRoomId) {
    }

    public record Named(String id, String name) {
    }

    /** {@code scheduleId} is empty for a date that is not saved yet. */
    public record Slot(String scheduleId, LocalDate date, String startTime, String endTime) {
    }

    /** A day without classes, and how many are still planned on it. */
    public record ClassHoliday(LocalDate date, String name, int classes) {
    }

    public record CancelDayRequest(String instituteId, LocalDate date, Boolean notifyStudents) {
    }

    /** With no slots, the saved dates of {@code sessionId} are checked. */
    public record ClashCheckRequest(String instituteId, String sessionId, String timezone, List<Slot> slots,
                                    List<String> teacherUserIds, List<String> batchIds, String venueId) {
    }

    /** One clash: what is double-booked ({@code resource}), when, and by which other class. */
    public record Clash(ClashKind kind, Named resource, LocalDate date, String startTime, String endTime,
                        String otherSessionId, String otherScheduleId, String otherTitle,
                        String otherStartTime, String otherEndTime) {
    }

    /** {@code blocked}: the institute does not allow at least one of these. */
    public record ClashResult(List<Clash> clashes, boolean blocked) {
    }

    /**
     * Change one date. A null field is left as it is. An empty teacher list, venue or mode goes back to
     * what the series says.
     */
    public record DateChangeRequest(List<String> teacherUserIds, String deliveryMode, String venueId,
                                    String reason, String clashOverrideReason) {
    }

    public record TimetableClass(String scheduleId, String sessionId, String title, String subject, LocalDate date,
                                 String startTime, String endTime, String timezone, DeliveryMode deliveryMode,
                                 Venue venue, List<Named> teachers, boolean substituted, List<Named> batches,
                                 boolean rollCallTaken) {
    }

    /** A date of a series that differs from it, and would be lost if the date were recreated. */
    public record ChangedDate(String scheduleId, LocalDate date, String startTime, boolean teacherChanged,
                              boolean placeChanged) {
    }

    public record RollCallEntry(String userId, String name, RollCallStatus status, Integer lateMinutes, String note) {
    }

    /** {@code taken}: somebody has already saved this roll call. A null status is not marked yet. */
    public record RollCall(TimetableClass classDetails, boolean taken, List<RollCallEntry> entries) {
    }

    public record RollCallSaveRequest(List<RollCallEntry> entries) {
    }
}
