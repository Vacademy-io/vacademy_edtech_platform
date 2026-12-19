package vacademy.io.admin_core_service.features.class_timetable.planner.domain;

import ai.timefold.solver.core.api.score.buildin.hardmediumsoft.HardMediumSoftScore;
import ai.timefold.solver.core.api.score.stream.Constraint;
import ai.timefold.solver.core.api.score.stream.ConstraintCollectors;
import ai.timefold.solver.core.api.score.stream.ConstraintFactory;
import ai.timefold.solver.core.api.score.stream.ConstraintProvider;
import ai.timefold.solver.core.api.score.stream.Joiners;
import ai.timefold.solver.core.api.score.stream.uni.UniConstraintStream;

/**
 * The planner's rules. Hard ones never break in a published week: a lesson that cannot fit is left out instead
 * (medium) and listed for staff. Soft ones make the week pleasant: few gaps, a subject spread across the week, one
 * branch a day per teacher, one teacher per subject per batch where possible.
 */
public class PlanRules implements ConstraintProvider {

    public static final String TEACHER_CLASH = "Teacher in two places";
    public static final String BATCH_CLASH = "Batch in two places";
    public static final String ROOM_CLASH = "Room used twice";
    public static final String ROOM_TOO_SMALL = "Room too small";
    public static final String ROOM_OTHER_BRANCH = "Room at another branch";
    public static final String TEACHER_UNAVAILABLE = "Teacher not free";
    public static final String TEACHER_WEEK_LIMIT = "Teacher over weekly limit";
    public static final String TEACHER_DAY_LIMIT = "Teacher over daily limit";
    public static final String LEFT_OUT = "Lesson left out";
    public static final String NO_ROOM = "Lesson without a room";
    public static final String SUBJECT_TWICE_A_DAY = "Subject twice in a day";
    public static final String BATCH_GAPS = "Free periods for a batch";
    public static final String TEACHER_GAPS = "Free periods for a teacher";
    public static final String TWO_BRANCHES = "Teacher at two branches in a day";
    public static final String MANY_TEACHERS = "Subject split between teachers";

    /** Soft points per counted miss, so a result can say "5 free periods" rather than "15 points". */
    public static final java.util.Map<String, Integer> SOFT_WEIGHT = java.util.Map.of(
            SUBJECT_TWICE_A_DAY, 2, BATCH_GAPS, 3, TEACHER_GAPS, 1, TWO_BRANCHES, 5, MANY_TEACHERS, 1);

    @Override
    public Constraint[] defineConstraints(ConstraintFactory f) {
        return new Constraint[]{
                teacherClash(f), batchClash(f), roomClash(f), roomTooSmall(f), roomOtherBranch(f),
                teacherUnavailable(f),
                teacherWeekLimit(f), teacherDayLimit(f),
                leftOut(f), noRoom(f),
                subjectTwiceADay(f), batchGaps(f), teacherGaps(f), twoBranches(f), manyTeachers(f)
        };
    }

    /** Lessons with a slot. Room may be empty, so the plain forEach (which drops unassigned) is not used. */
    private static UniConstraintStream<Lesson> placed(ConstraintFactory f) {
        return f.forEachIncludingUnassigned(Lesson.class).filter(l -> l.getSlot() != null);
    }

    Constraint teacherClash(ConstraintFactory f) {
        return placed(f).join(placed(f),
                        Joiners.equal(Lesson::getSlot), Joiners.equal(Lesson::getTeacher),
                        Joiners.lessThan(Lesson::getId))
                .penalize(HardMediumSoftScore.ONE_HARD).asConstraint(TEACHER_CLASH);
    }

    Constraint batchClash(ConstraintFactory f) {
        return placed(f).join(placed(f),
                        Joiners.equal(Lesson::getSlot), Joiners.equal(l -> l.getBatch().id()),
                        Joiners.lessThan(Lesson::getId))
                .penalize(HardMediumSoftScore.ONE_HARD).asConstraint(BATCH_CLASH);
    }

    Constraint roomClash(ConstraintFactory f) {
        UniConstraintStream<Lesson> inRoom = placed(f).filter(l -> l.getRoom() != null);
        return inRoom.join(placed(f).filter(l -> l.getRoom() != null),
                        Joiners.equal(Lesson::getSlot), Joiners.equal(Lesson::getRoom),
                        Joiners.lessThan(Lesson::getId))
                .penalize(HardMediumSoftScore.ONE_HARD).asConstraint(ROOM_CLASH);
    }

    Constraint roomOtherBranch(ConstraintFactory f) {
        return placed(f)
                .filter(l -> l.getRoom() != null && !l.getRoom().serves(l.getBatch().branch()))
                .penalize(HardMediumSoftScore.ONE_HARD).asConstraint(ROOM_OTHER_BRANCH);
    }

    Constraint roomTooSmall(ConstraintFactory f) {
        return placed(f)
                .filter(l -> l.getRoom() != null && l.getRoom().capacity() > 0
                        && l.getBatch().size() > l.getRoom().capacity())
                .penalize(HardMediumSoftScore.ONE_HARD).asConstraint(ROOM_TOO_SMALL);
    }

    Constraint teacherUnavailable(ConstraintFactory f) {
        return placed(f).filter(l -> l.getTeacher().unavailable().contains(l.getSlot()))
                .penalize(HardMediumSoftScore.ONE_HARD).asConstraint(TEACHER_UNAVAILABLE);
    }

    Constraint teacherWeekLimit(ConstraintFactory f) {
        return placed(f).groupBy(Lesson::getTeacher, ConstraintCollectors.count())
                .filter((t, n) -> t.maxPerWeek() > 0 && n > t.maxPerWeek())
                .penalize(HardMediumSoftScore.ONE_HARD, (t, n) -> n - t.maxPerWeek())
                .asConstraint(TEACHER_WEEK_LIMIT);
    }

    Constraint teacherDayLimit(ConstraintFactory f) {
        return placed(f).groupBy(Lesson::getTeacher, Lesson::day, ConstraintCollectors.count())
                .filter((t, d, n) -> t.maxPerDay() > 0 && n > t.maxPerDay())
                .penalize(HardMediumSoftScore.ONE_HARD, (t, d, n) -> n - t.maxPerDay())
                .asConstraint(TEACHER_DAY_LIMIT);
    }

    Constraint leftOut(ConstraintFactory f) {
        return f.forEachIncludingUnassigned(Lesson.class).filter(l -> l.getSlot() == null)
                .penalize(HardMediumSoftScore.ONE_MEDIUM).asConstraint(LEFT_OUT);
    }

    Constraint noRoom(ConstraintFactory f) {
        return placed(f).filter(l -> l.getRoom() == null)
                .join(PlanSettings.class)
                .filter((l, s) -> s.roomsPlanned())
                .penalize(HardMediumSoftScore.ONE_MEDIUM).asConstraint(NO_ROOM);
    }

    Constraint subjectTwiceADay(ConstraintFactory f) {
        return placed(f).join(placed(f),
                        Joiners.equal(l -> l.getBatch().id()), Joiners.equal(Lesson::getSubject),
                        Joiners.equal(Lesson::day), Joiners.lessThan(Lesson::getId))
                .penalize(HardMediumSoftScore.ofSoft(SOFT_WEIGHT.get(SUBJECT_TWICE_A_DAY))).asConstraint(SUBJECT_TWICE_A_DAY);
    }

    record BatchDay(String batchId, int day) {
    }

    record TeacherDay(PlanTeacher teacher, int day) {
    }

    Constraint batchGaps(ConstraintFactory f) {
        return placed(f).groupBy(l -> new BatchDay(l.getBatch().id(), l.day()),
                        ConstraintCollectors.min(Lesson::period), ConstraintCollectors.max(Lesson::period),
                        ConstraintCollectors.count())
                .filter((k, lo, hi, n) -> hi - lo + 1 > n)
                .penalize(HardMediumSoftScore.ofSoft(SOFT_WEIGHT.get(BATCH_GAPS)), (k, lo, hi, n) -> hi - lo + 1 - n)
                .asConstraint(BATCH_GAPS);
    }

    Constraint teacherGaps(ConstraintFactory f) {
        return placed(f).groupBy(l -> new TeacherDay(l.getTeacher(), l.day()),
                        ConstraintCollectors.min(Lesson::period), ConstraintCollectors.max(Lesson::period),
                        ConstraintCollectors.count())
                .filter((k, lo, hi, n) -> hi - lo + 1 > n)
                .penalize(HardMediumSoftScore.ONE_SOFT, (k, lo, hi, n) -> hi - lo + 1 - n)
                .asConstraint(TEACHER_GAPS);
    }

    Constraint twoBranches(ConstraintFactory f) {
        return placed(f).filter(l -> l.getBatch().branch() != null)
                .groupBy(l -> new TeacherDay(l.getTeacher(), l.day()),
                        ConstraintCollectors.countDistinct(l -> l.getBatch().branch()))
                .filter((k, n) -> n > 1)
                .penalize(HardMediumSoftScore.ofSoft(SOFT_WEIGHT.get(TWO_BRANCHES)), (k, n) -> n - 1)
                .asConstraint(TWO_BRANCHES);
    }

    Constraint manyTeachers(ConstraintFactory f) {
        return placed(f).groupBy(l -> l.getBatch().id(), Lesson::getSubject,
                        ConstraintCollectors.countDistinct(Lesson::getTeacher))
                .filter((b, s, n) -> n > 1)
                .penalize(HardMediumSoftScore.ONE_SOFT, (b, s, n) -> n - 1)
                .asConstraint(MANY_TEACHERS);
    }
}
