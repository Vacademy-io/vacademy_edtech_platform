package vacademy.io.admin_core_service.features.workflow.engine;

import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.function.Supplier;

/**
 * The workflow this thread is running: its id, the institute it belongs to as its own row says, and
 * the people the event that started it is about.
 *
 * <p>A step that acts for "the institute of this workflow" asks here. The run context cannot answer
 * that: every node of a workflow may put any key on it, {@code instituteId} included.
 *
 * @param people user ids named by {@link #forPeople}; empty for a run that a person, a schedule or a
 *               webhook started
 */
public record WorkflowRun(String workflowId, String instituteId, Set<String> people) {

    private static final ThreadLocal<WorkflowRun> CURRENT = new ThreadLocal<>();
    private static final ThreadLocal<Named> NEXT = new ThreadLocal<>();

    /** Whom {@link #forPeople} named, and the institute it named them in. */
    private record Named(String instituteId, Set<String> people) {
    }

    public WorkflowRun(String workflowId, String instituteId) {
        this(workflowId, instituteId, Set.of());
    }

    /** The run of this thread, or null outside one. */
    public static WorkflowRun current() {
        return CURRENT.get();
    }

    /** Makes {@code run} the run of this thread; null ends it. A run inside a run puts the outer one back. */
    public static void set(WorkflowRun run) {
        if (run == null) {
            CURRENT.remove();
        } else {
            CURRENT.set(run);
        }
    }

    /**
     * Starts a run for something that happened to these people in an institute. That can be their first
     * row there, still being stored: until it is, a look into the database finds them in their other
     * institutes only.
     *
     * @param instituteId the institute it happened in; a workflow of another one starts without them
     * @param people      user ids; null ones are left out
     * @param start       the call that runs the workflow on this thread
     */
    public static <T> T forPeople(String instituteId, Collection<String> people, Supplier<T> start) {
        Set<String> ids = new LinkedHashSet<>(people);
        ids.remove(null);
        NEXT.set(new Named(instituteId, ids));
        try {
            return start.get();
        } finally {
            NEXT.remove();
        }
    }

    /** The run that starts now on this thread, with the people {@link #forPeople} named for it and for no other. */
    public static WorkflowRun starting(String workflowId, String instituteId) {
        Named next = NEXT.get();
        NEXT.remove();
        boolean here = next != null && next.instituteId() != null && next.instituteId().equals(instituteId);
        return new WorkflowRun(workflowId, instituteId, here ? Set.copyOf(next.people()) : Set.of());
    }
}
