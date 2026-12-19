package vacademy.io.admin_core_service.features.class_timetable.planner;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/** What staff give the planner, what it answers, and saved drafts. Days and periods are indexes into the input. */
public final class PlannerDtos {

    private PlannerDtos() {
    }

    public record Period(String start, String end) {
    }

    public record SlotRef(int day, int period) {
    }

    /** {@code teacherIds} empty means any teacher who teaches the subject. */
    public record SubjectNeed(String subject, int perWeek, List<String> teacherIds) {
    }

    public record BatchInput(String batchId, String name, Integer size, String branch, List<SubjectNeed> needs) {
    }

    /** {@code maxPerWeek} and {@code maxPerDay} count periods; null or 0 means no limit. */
    public record TeacherInput(String userId, String name, List<String> subjects, Integer maxPerWeek,
                               Integer maxPerDay, List<SlotRef> unavailable) {
    }

    /**
     * {@code branch} is the room's branch id (the institute's own id for head office); null means any batch may use it.
     * A batch's {@code branch} uses the same ids; null means not known, and then no branch rule applies to it.
     */
    public record RoomInput(String roomId, String name, Integer capacity, String branch) {
        public RoomInput(String roomId, String name, Integer capacity) {
            this(roomId, name, capacity, null);
        }
    }

    public record Placement(String batchId, String subject, String teacherId, String roomId, int day, int period,
                            boolean locked) {
    }

    /** {@code days} are names such as MONDAY. {@code locks} are placements to keep while planning around them. */
    public record PlanInput(List<String> days, List<Period> periods, List<BatchInput> batches,
                            List<TeacherInput> teachers, List<RoomInput> rooms, List<Placement> locks,
                            Integer seconds) {
    }

    public enum ProblemKind {
        NO_TEACHER, SUBJECT_SHORT, TEACHERS_SHORT, BATCH_OVERFULL, TEACHER_OVERBOOKED, ROOMS_SHORT,
        NO_ROOM_BIG_ENOUGH, LOCK_UNUSABLE, NO_ROOM_AT_BRANCH, ROOMS_SHORT_AT_BRANCH
    }

    /** One reason the week may not fit. Fields not relevant to the kind are null. */
    public record Problem(ProblemKind kind, String subject, String batchId, String teacherId, Integer needed,
                         Integer available, String branchId) {
        public Problem(ProblemKind kind, String subject, String batchId, String teacherId, Integer needed,
                       Integer available) {
            this(kind, subject, batchId, teacherId, needed, available, null);
        }
    }

    public record SubjectLoad(String subject, int needed, int available, int teachers) {
    }

    public record BatchLoad(String batchId, String name, int needed, int periods) {
    }

    public record CheckResult(boolean fits, List<Problem> problems, List<SubjectLoad> subjects,
                              List<BatchLoad> batches) {
    }

    public record LeftOut(String batchId, String subject, int count) {
    }

    /**
     * {@code broken} counts hard-rule breaks and is empty in any plan the planner returns as {@code complete}.
     * {@code quality} counts the soft-rule misses (free periods and so on).
     */
    public record PlanResult(boolean complete, List<Placement> placements, List<LeftOut> leftOut,
                             Map<String, Integer> broken, Map<String, Integer> quality, CheckResult check,
                             long millis) {
    }

    /** The branch most of a batch's current students joined at: a branch id, or the institute's id for head office. */
    public record BatchBranch(String batchId, String branchId) { }

    /** What a teacher is known to teach, from their classes and course assignments; most used first. */
    public record TeacherSubjects(String userId, List<String> subjects) { }

    public record SavedPlanSummary(String id, String name, String status, Instant updatedAt, Instant publishedAt) {
    }

    public record SavedPlan(String id, String name, String status, PlanInput input, PlanResult result,
                            Instant updatedAt, Instant publishedAt, List<String> sessionIds) {
    }

    public record SavePlanRequest(String instituteId, String name, PlanInput input, PlanResult result) {
    }

    public record PublishedRequest(String instituteId, List<String> sessionIds) {
    }
}
