package vacademy.io.admin_core_service.features.workflow.spel;

import java.util.HashMap;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Keeps lead-status conditions written before sub-statuses existed working.
 *
 * <p>A workflow that checks {@code #ctx['newStatus'] == 'LOST'} was written when Lost was one
 * status. Once an institute adds reasons under Lost, the event carries the exact one
 * (LOST_FEES_TOO_HIGH), the check fails, and the automation stops without an error. So when a
 * condition names the STAGE and not the exact status, it is evaluated against the stage.</p>
 *
 * <ul>
 *   <li>A condition naming the exact status keeps comparing the exact status.</li>
 *   <li>A move inside one stage (Converted to Converted &gt; EMI) does not re-fire a check for
 *       entering it: the lead was already there, and the person would get the message twice.</li>
 *   <li>Without sub-statuses the status is its own stage, and nothing here applies.</li>
 * </ul>
 */
final class LeadStatusStageCondition {

    private static final Pattern NEW_STATUS = Pattern.compile("\\bnewStatus\\b");
    private static final Pattern OLD_STATUS = Pattern.compile("\\boldStatus\\b");

    private LeadStatusStageCondition() {
    }

    /** The context to evaluate this expression with: the same map, or a copy reading the stage. */
    static Map<String, Object> contextFor(String expression, Map<String, Object> ctx) {
        if (expression == null || ctx == null || ctx.get("newStatusGroup") == null) return ctx;
        String newStage = text(ctx.get("newStatusGroup"));
        String oldStage = text(ctx.get("oldStatusGroup"));

        boolean entersStage = !newStage.equals(oldStage);
        boolean readNewStage = namesStageOnly(expression, NEW_STATUS, text(ctx.get("newStatus")), newStage)
                // "!= LOST" must stay false while the lead moves from one Lost reason to another.
                && (entersStage || expression.contains("!="));
        boolean readOldStage = namesStageOnly(expression, OLD_STATUS, text(ctx.get("oldStatus")), oldStage);
        if (!readNewStage && !readOldStage) return ctx;

        Map<String, Object> copy = new HashMap<>(ctx);
        if (readNewStage) copy.put("newStatus", newStage);
        if (readOldStage) copy.put("oldStatus", oldStage);
        return copy;
    }

    private static boolean namesStageOnly(String expression, Pattern variable, String status, String stage) {
        return !status.isEmpty() && !stage.isEmpty() && !status.equals(stage)
                && variable.matcher(expression).find()
                && quotes(expression, stage) && !quotes(expression, status);
    }

    private static boolean quotes(String expression, String key) {
        return expression.contains("'" + key + "'") || expression.contains("\"" + key + "\"");
    }

    private static String text(Object value) {
        return value == null ? "" : String.valueOf(value);
    }
}
