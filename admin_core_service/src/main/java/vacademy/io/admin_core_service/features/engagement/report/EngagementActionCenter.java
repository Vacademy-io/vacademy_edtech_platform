package vacademy.io.admin_core_service.features.engagement.report;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * Stage 7 (plan M, N1, N2.8, L, H): the Engagement Dashboard's first page. What a person must do
 * today, the headline numbers against the period before, the demo pipeline, why AI calls fail, what
 * is stopped, and what to change. The daily report email is built from the same object, so the page
 * and the email always say the same thing.
 */
public record EngagementActionCenter(
        int days,
        Instant from,
        Instant to,
        String timezone,
        List<Card> headline,
        List<Task> needsYou,
        Pipeline demoPipeline,
        List<CallCause> callCauses,
        List<Health> health,
        List<Advice> recommendations,
        List<PositiveReply> positiveReplies) {

    /** N1: one headline number; {@code parts} split it (by channel, by result), {@code warn} is the part that needs a person. */
    public record Card(String key, long value, long previous, Map<String, Long> parts, long warn) {}

    /**
     * M1: one thing a person has to do. {@code kind}: INTERESTED_NOT_CONTACTED, SENSITIVE_REPLY,
     * UNANSWERED_REPLY, DEMO_RESULT_PENDING, NO_NEXT_STEP. {@code actionId} opens the task in the inbox,
     * {@code leadRowId} / {@code leadUserId} open the lead.
     */
    public record Task(String kind, String leadRowId, String leadUserId, String leadName, String ownerName,
                       String channel, String detail, Instant since, String actionId, String engineId) {}

    /** N2.8: booked, then held, then the result, with what is missing in red. */
    public record Pipeline(long booked, long held, long noShow, long cancelled, long positive, long needsTime,
                           long proposal, long notInterested, long won, long resultPending, long noNextStep) {}

    /** M2: connected AI calls by why they ended, with up to three calls to listen to. */
    public record CallCause(String bucket, long count, double share, List<CallSample> samples) {}

    public record CallSample(String leadName, Integer seconds, String summary, String recordingUrl, Instant at) {}

    /** L: a stage that stopped. {@code stage}: DECIDING, SENDING, AI_CALLS, WHATSAPP_FAILING, AUTOPILOT_PAUSED. */
    public record Health(String stage, String engineId, String engineName, String reason, Instant since, long count) {}

    /** H2 / M3: something to change, from what people asked for. {@code key} picks the wording on the page. */
    public record Advice(String key, long count, long affected) {}

    /** H section 2: a positive reply, who has it and whether anyone has acted. */
    public record PositiveReply(String actionId, String leadRowId, String leadUserId, String leadName, String channel,
                                String label, String status, String ownerName, Instant at) {}
}
