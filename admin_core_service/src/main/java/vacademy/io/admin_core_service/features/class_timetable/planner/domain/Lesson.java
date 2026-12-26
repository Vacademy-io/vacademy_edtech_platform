package vacademy.io.admin_core_service.features.class_timetable.planner.domain;

import ai.timefold.solver.core.api.domain.entity.PlanningEntity;
import ai.timefold.solver.core.api.domain.entity.PlanningPin;
import ai.timefold.solver.core.api.domain.lookup.PlanningId;
import ai.timefold.solver.core.api.domain.valuerange.ValueRangeProvider;
import ai.timefold.solver.core.api.domain.variable.PlanningVariable;

import java.util.List;

/**
 * One period of one subject for one batch. The solver picks its slot, teacher and room. A lesson the week cannot
 * hold stays without a slot, and is reported, rather than breaking a hard rule.
 */
@PlanningEntity
public class Lesson {

    @PlanningId
    private String id;
    private PlanBatch batch;
    private String subject;
    private List<PlanTeacher> allowedTeachers;
    @PlanningPin
    private boolean locked;

    @PlanningVariable(valueRangeProviderRefs = "slots", allowsUnassigned = true)
    private PlanSlot slot;
    @PlanningVariable(valueRangeProviderRefs = "lessonTeachers")
    private PlanTeacher teacher;
    @PlanningVariable(valueRangeProviderRefs = "rooms", allowsUnassigned = true)
    private PlanRoom room;

    public Lesson() {
    }

    public Lesson(String id, PlanBatch batch, String subject, List<PlanTeacher> allowedTeachers) {
        this.id = id;
        this.batch = batch;
        this.subject = subject;
        this.allowedTeachers = allowedTeachers;
    }

    @ValueRangeProvider(id = "lessonTeachers")
    public List<PlanTeacher> getAllowedTeachers() {
        return allowedTeachers;
    }

    /** Fixes this lesson where staff put it; the solver plans around it. */
    public void lock(PlanSlot slot, PlanTeacher teacher, PlanRoom room) {
        this.slot = slot;
        this.teacher = teacher;
        this.room = room;
        this.locked = true;
    }

    public String getId() {
        return id;
    }

    public PlanBatch getBatch() {
        return batch;
    }

    public String getSubject() {
        return subject;
    }

    public boolean isLocked() {
        return locked;
    }

    public PlanSlot getSlot() {
        return slot;
    }

    public void setSlot(PlanSlot slot) {
        this.slot = slot;
    }

    public PlanTeacher getTeacher() {
        return teacher;
    }

    public void setTeacher(PlanTeacher teacher) {
        this.teacher = teacher;
    }

    public PlanRoom getRoom() {
        return room;
    }

    public void setRoom(PlanRoom room) {
        this.room = room;
    }

    public int day() {
        return slot.day();
    }

    public int period() {
        return slot.period();
    }
}
