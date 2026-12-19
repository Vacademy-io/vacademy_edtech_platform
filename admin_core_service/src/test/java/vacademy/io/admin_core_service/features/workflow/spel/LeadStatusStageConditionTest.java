package vacademy.io.admin_core_service.features.workflow.spel;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/** Lead-status conditions saved before sub-statuses existed must keep firing, and only once. */
class LeadStatusStageConditionTest {

    private static final String IS_LOST = "#ctx['newStatus'] == 'LOST'";

    private final SpelEvaluator evaluator = new SpelEvaluator(mock(WorkflowDateFunctions.class));

    private static Map<String, Object> change(String from, String fromStage, String to, String toStage) {
        Map<String, Object> ctx = new HashMap<>();
        ctx.put("oldStatus", from);
        ctx.put("oldStatusGroup", fromStage);
        ctx.put("newStatus", to);
        ctx.put("newStatusGroup", toStage);
        return ctx;
    }

    @Test
    @DisplayName("a check for the stage fires for any reason under it")
    void stageCheckFiresForSubStatus() {
        Map<String, Object> ctx = change("CONTACTED", "CONTACTED", "LOST_FEES", "LOST");
        assertThat(evaluator.evaluate(IS_LOST, ctx)).isEqualTo(true);
        assertThat(evaluator.evaluate("{'LOST','DNP'}.contains(#ctx['newStatus'])", ctx)).isEqualTo(true);
        assertThat(evaluator.evaluate("#ctx['newStatus'] == 'CONVERTED'", ctx)).isEqualTo(false);
        assertThat(ctx.get("newStatus")).as("the run context itself is untouched").isEqualTo("LOST_FEES");
    }

    @Test
    @DisplayName("a check for the exact reason still compares the exact reason")
    void exactCheck() {
        Map<String, Object> ctx = change("CONTACTED", "CONTACTED", "LOST_FEES", "LOST");
        assertThat(evaluator.evaluate("#ctx['newStatus'] == 'LOST_FEES'", ctx)).isEqualTo(true);
        assertThat(evaluator.evaluate("#ctx['newStatus'] == 'LOST_OTHER'", ctx)).isEqualTo(false);
    }

    @Test
    @DisplayName("changing the reason inside a stage does not fire the stage check again")
    void moveInsideStage() {
        Map<String, Object> ctx = change("LOST", "LOST", "LOST_FEES", "LOST");
        assertThat(evaluator.evaluate(IS_LOST, ctx)).isEqualTo(false);
        assertThat(evaluator.evaluate("#ctx['newStatus'] != 'LOST'", ctx)).isEqualTo(false);
    }

    @Test
    @DisplayName("leaving a stage is recognised from any reason under it")
    void oldStatus() {
        Map<String, Object> ctx = change("LOST_FEES", "LOST", "LEAD", "LEAD");
        assertThat(evaluator.evaluate("#ctx['oldStatus'] == 'LOST' && #ctx['newStatus'] == 'LEAD'", ctx)).isEqualTo(true);
    }

    @Test
    @DisplayName("without sub-statuses, or for other events, the context is passed through as is")
    void untouched() {
        Map<String, Object> flat = change("LEAD", "LEAD", "LOST", "LOST");
        assertThat(LeadStatusStageCondition.contextFor(IS_LOST, flat)).isSameAs(flat);
        Map<String, Object> other = new HashMap<>(Map.of("newStatus", "ACTIVE"));
        assertThat(LeadStatusStageCondition.contextFor("#ctx['newStatus'] == 'LOST'", other)).isSameAs(other);
        assertThat(LeadStatusStageCondition.contextFor(IS_LOST, null)).isNull();
    }
}
