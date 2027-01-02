package vacademy.io.admin_core_service.features.class_timetable.dto;

import vacademy.io.admin_core_service.features.class_timetable.dto.ClassTimetableDtos.DeliveryMode;
import vacademy.io.admin_core_service.features.class_timetable.dto.ClassTimetableDtos.Named;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

/** What teachers taught, read by the teacher report and by teaching pay. */
public final class TeachingReportDtos {

    private TeachingReportDtos() {
    }

    public enum TeachingStatus {
        /** Not over yet. */
        UPCOMING,
        TAUGHT,
        /** An admin said this teacher did not teach it. */
        NOT_TAUGHT,
        /** Over, and nothing shows whether this teacher took it. Not the same as missed. */
        NO_RECORD,
        /** Somebody else took it for this teacher. */
        COVERED
    }

    /** Where the taught time comes from. */
    public enum TimeBasis {
        /** Time in the online room, as the meeting platform reported it. */
        MEASURED,
        /** The scheduled length: the class was held, but nobody measured how long. */
        SCHEDULED,
        /** Entered by an admin. */
        CORRECTED
    }

    /**
     * One teacher on one date of a class. Anything the platform did not measure is null, never zero.
     *
     * @param covering       the regular teacher this one stood in for, when known
     * @param lateMinutes    minutes after the start they came in; 0 when on time
     * @param earlyMinutes   minutes before the end they left; 0 when they stayed
     * @param overMinutes    minutes past the end they stayed
     * @param rollCallAt     when the roll was taken. Often mid-class, so never used as an arrival time
     * @param reportPending  the meeting platform has not sent this class's times yet
     */
    public record TeachingRecord(String scheduleId, String sessionId, String title, String subject, LocalDate date,
                                 String startTime, String endTime, String timezone, DeliveryMode deliveryMode,
                                 Named teacher, boolean substitute, Named covering, List<String> batchIds,
                                 TeachingStatus status, long scheduledMinutes, Long taughtSeconds, TimeBasis basis,
                                 Instant joinedAt, Instant leftAt, Integer lateMinutes, Integer earlyMinutes,
                                 Integer overMinutes, Instant rollCallAt, boolean reportPending,
                                 String correctionReason) {

        public Long getTaughtMinutes() {
            return taughtSeconds == null ? null : Math.round(taughtSeconds / 60.0);
        }
    }

    /**
     * A teacher's totals. {@code classes}, {@code taught}, {@code noRecord} and {@code scheduledMinutes}
     * count classes that are over; {@code onTime} is out of {@code arrivalsMeasured}, not out of all.
     */
    public record TeacherSummary(Named teacher, int classes, int taught, int noRecord, int upcoming, int coveredByOthers,
                                 int coveredForOthers, long scheduledMinutes, long taughtMinutes, int arrivalsMeasured,
                                 int onTime) {
    }

    /** {@code canCorrect}: the caller may enter teaching time. */
    public record TeacherReport(int graceMinutes, boolean canCorrect, List<TeacherSummary> teachers,
                                List<TeachingRecord> records) {
    }

    /** {@code minutes} empty takes an earlier correction back. */
    public record TeachingCorrectionRequest(String scheduleId, String userId, Integer minutes, String reason) {
    }
}
