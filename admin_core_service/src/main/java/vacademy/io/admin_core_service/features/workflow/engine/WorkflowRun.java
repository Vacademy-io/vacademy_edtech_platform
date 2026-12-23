package vacademy.io.admin_core_service.features.workflow.engine;

/**
 * The workflow this thread is running: its id, and the institute it belongs to as its own row says.
 *
 * <p>A step that acts for "the institute of this workflow" asks here. The run context cannot answer
 * that: every node of a workflow may put any key on it, {@code instituteId} included.
 */
public record WorkflowRun(String workflowId, String instituteId) {

    private static final ThreadLocal<WorkflowRun> CURRENT = new ThreadLocal<>();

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
}
