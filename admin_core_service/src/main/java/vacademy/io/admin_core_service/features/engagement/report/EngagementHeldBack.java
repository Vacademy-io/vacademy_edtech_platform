package vacademy.io.admin_core_service.features.engagement.report;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * The dashboard's Held back view: every lead an engine is not contacting right now and why, with when it is
 * contacted next. Three kinds of row: HELD (the engine waits: weekly limit, another engine, a campaign, a
 * waiting draft, a finished sequence, no channel), CALL_WAITING (an engine AI call the call queue holds:
 * the gap between calls, the daily limit, its time) and CALL_SKIPPED (an engine AI call dropped in the
 * last 7 days).
 *
 * @param counts rows per reason, over everything held, not only the rows returned
 */
public record EngagementHeldBack(Instant generatedAt, Map<String, Long> counts, List<Row> rows, boolean truncated) {

    /**
     * @param kind      HELD, CALL_WAITING or CALL_SKIPPED
     * @param reason    the hold reason (EngagementDecisionService.HOLD_*), CALL_WAITING or CALL_SKIPPED
     * @param nextAt    when the lead is contacted or looked at next; null when nothing is planned
     * @param since     when it was held (or the call skipped)
     */
    public record Row(String kind, String reason, String detail, String engineId, String engineName,
                      String leadRowId, String leadUserId, String name, String contact, Instant nextAt, Instant since) {}
}
