package vacademy.io.admin_core_service.features.class_timetable.planner.domain;

import ai.timefold.solver.core.api.domain.lookup.PlanningId;

/**
 * A room; {@code capacity} 0 means unknown, which fits any batch. {@code branch} null means any batch may use it.
 */
public record PlanRoom(@PlanningId String id, String name, int capacity, String branch) {

    /** Whether a batch at {@code batchBranch} may use this room. A batch whose branch is not known may use any. */
    public boolean serves(String batchBranch) {
        return branch == null || batchBranch == null || branch.equals(batchBranch);
    }
}
