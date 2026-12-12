package vacademy.io.admin_core_service.features.class_timetable.planner.domain;

import ai.timefold.solver.core.api.domain.solution.PlanningEntityCollectionProperty;
import ai.timefold.solver.core.api.domain.solution.PlanningScore;
import ai.timefold.solver.core.api.domain.solution.PlanningSolution;
import ai.timefold.solver.core.api.domain.solution.ProblemFactCollectionProperty;
import ai.timefold.solver.core.api.domain.solution.ProblemFactProperty;
import ai.timefold.solver.core.api.domain.valuerange.ValueRangeProvider;
import ai.timefold.solver.core.api.score.buildin.hardmediumsoft.HardMediumSoftScore;

import java.util.List;

/**
 * The week to fill. Hard score: rules that must never break. Medium: lessons left out, and lessons without a room
 * when rooms are planned. Soft: how good the week is.
 */
@PlanningSolution
public class Plan {

    @ValueRangeProvider(id = "slots")
    @ProblemFactCollectionProperty
    private List<PlanSlot> slots;
    @ProblemFactCollectionProperty
    private List<PlanTeacher> teachers;
    @ValueRangeProvider(id = "rooms")
    @ProblemFactCollectionProperty
    private List<PlanRoom> rooms;
    @ProblemFactProperty
    private PlanSettings settings;
    @PlanningEntityCollectionProperty
    private List<Lesson> lessons;
    @PlanningScore
    private HardMediumSoftScore score;

    public Plan() {
    }

    public Plan(List<PlanSlot> slots, List<PlanTeacher> teachers, List<PlanRoom> rooms, PlanSettings settings,
                List<Lesson> lessons) {
        this.slots = slots;
        this.teachers = teachers;
        this.rooms = rooms;
        this.settings = settings;
        this.lessons = lessons;
    }

    public List<PlanSlot> getSlots() {
        return slots;
    }

    public List<PlanTeacher> getTeachers() {
        return teachers;
    }

    public List<PlanRoom> getRooms() {
        return rooms;
    }

    public PlanSettings getSettings() {
        return settings;
    }

    public List<Lesson> getLessons() {
        return lessons;
    }

    public HardMediumSoftScore getScore() {
        return score;
    }

    public void setScore(HardMediumSoftScore score) {
        this.score = score;
    }
}
