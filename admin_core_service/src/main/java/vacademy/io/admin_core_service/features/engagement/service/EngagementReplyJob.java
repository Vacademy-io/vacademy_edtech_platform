package vacademy.io.admin_core_service.features.engagement.service;

import com.fasterxml.jackson.databind.JsonNode;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import vacademy.io.admin_core_service.features.engagement.client.EngagementInternalClients;
import vacademy.io.admin_core_service.features.engagement.repository.EngagementMemberRepository;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

/**
 * Reply-ingestion sweep (design §10, the durable half). A best-effort webhook wake is the fast
 * path (later sub-phase); this backstop guarantees a reply is never lost for days: every 2 minutes
 * it pulls recent inbound WhatsApp replies per live-engine institute and promotes matching members
 * to tier 0 (due now, 24h window open) so the copilot surfaces a reply-response task quickly.
 * Inbound emails come in the same feed (channel=EMAIL); each one goes to
 * {@link EngagementReplyResponder#handleEmailReply}, never to the WhatsApp promotion.
 *
 * Idempotent: promoting an already-tier-0 member is a no-op-ish UPDATE; overlapping windows just
 * re-stamp the same values. A slightly-overlapping lookback is deliberate (no missed replies at the
 * boundary); the deterministic wake gate collapses the duplicate promotions into one decision.
 */
@Component
@Slf4j
@RequiredArgsConstructor
public class EngagementReplyJob {

    private final EngagementInternalClients clients;
    private final EngagementMemberRepository memberRepository;
    private final EngagementReplyResponder replyResponder;

    /** Field-injected (optional) so the constructor is unchanged. */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private vacademy.io.admin_core_service.features.engagement.repository.EngagementReplyMemberQueries replyQueries;

    /** Minimum lookback, and the overlap kept with the previous sweep's window. */
    private static final Duration LOOKBACK = Duration.ofMinutes(3);
    private static final Duration OVERLAP = Duration.ofMinutes(1);
    /** Upper bound after a restart or when another replica ran the recent sweeps. */
    private static final Duration MAX_LOOKBACK = Duration.ofMinutes(30);
    private static final Duration REPLY_WINDOW = Duration.ofHours(24);

    /**
     * Start of the last completed sweep on this replica. Windows chain from it: a fixed 3-minute
     * lookback with a fixed delay counted from the END of the previous sweep left a gap nobody read
     * whenever a sweep ran over about a minute (each reply can wait on an LLM call). Re-reading the
     * overlap is safe: handleReply dedups per wamid and promotion is idempotent.
     */
    private final java.util.concurrent.atomic.AtomicReference<Instant> lastSweepStart =
            new java.util.concurrent.atomic.AtomicReference<>();

    /**
     * D7: an institute whose fetch failed keeps the start of the window it could not read, and the next
     * sweep reads from there (at most {@link #MAX_CATCH_UP} back). Before, the shared cursor moved on and
     * that institute's replies in the gap were never read.
     */
    private final java.util.concurrent.ConcurrentHashMap<String, Instant> failedSince =
            new java.util.concurrent.ConcurrentHashMap<>();
    static final Duration MAX_CATCH_UP = Duration.ofHours(2);

    @Scheduled(fixedDelayString = "${engagement.reply.delay-ms:120000}")
    @SchedulerLock(name = "EngagementReplySweep", lockAtMostFor = "PT5M", lockAtLeastFor = "PT10S")
    public void sweep() {
        List<String> institutes = memberRepository.institutesWithLiveEngines();
        if (institutes.isEmpty()) return;

        Instant now = Instant.now();
        Instant since = now.minus(LOOKBACK);
        Instant previous = lastSweepStart.get();
        if (previous != null && previous.minus(OVERLAP).isBefore(since)) since = previous.minus(OVERLAP);
        if (since.isBefore(now.minus(MAX_LOOKBACK))) since = now.minus(MAX_LOOKBACK);
        int promoted = 0;
        int answered = 0;

        for (String instituteId : institutes) {
            Instant from = instituteSince(instituteId, since, now);
            try {
                JsonNode replies = clients.inboundSince(instituteId, from.toEpochMilli());
                failedSince.remove(instituteId);
                if (replies == null || !replies.isArray() || replies.isEmpty()) continue;
                // Windows overlap, so a message is often read twice. One already handled must not pull its
                // members due again: that would undo a hold (a "not interested" reply) or re-wake someone
                // a human is answering.
                replies = withoutHandled(instituteId, replies);
                // Before the promotion below: a bot's greeting must not wake anyone or open a reply window.
                replies = withoutAutomatedWhatsApp(instituteId, replies);
                // D8: several WhatsApp messages from one person in the window are read as one message.
                replies = burstsCombined(replies);
                if (replies.isEmpty()) continue;
                // Batch all this institute's reply phones into ONE promotion (avoids 2 unindexable
                // full scans of student + audience_response PER reply every 2 minutes). This MUST run
                // before the auto-reply pass — it opens the 24h window the responder gates on.
                java.util.LinkedHashSet<String> phones = new java.util.LinkedHashSet<>();
                for (JsonNode reply : replies) {
                    String p = last10(reply.path("phone").asText(null));
                    if (p != null) phones.add(p);
                }
                if (!phones.isEmpty()) {
                    // Meta's window runs 24h from the learner's message, not from this sweep. With a
                    // longer lookback "now + 24h" would overstate it, so take the earliest reply in the
                    // batch: never later than any phone's real window (at worst a few minutes short).
                    Instant windowUntil = earliestReceivedAt(replies, now).plus(REPLY_WINDOW);
                    promoted += memberRepository.promoteByPhones(
                            instituteId, new java.util.ArrayList<>(phones), now, windowUntil);
                }
                // Auto-reply pass (opt-in): per message, the responder answers or escalates for
                // autoReply-enabled engines only (its candidate query filters them; a no-op otherwise).
                for (JsonNode reply : replies) {
                    try {
                        if ("EMAIL".equals(reply.path("channel").asText(""))) {
                            // An email reply: no WhatsApp window, no auto-reply; read on its own.
                            if (replyResponder.handleEmailReply(instituteId, reply.path("email").asText(null),
                                    reply.path("subject").asText(null), reply.path("text").asText(null),
                                    reply.path("wamid").asText(null),
                                    reply.path("repliedToActionId").asText(null), reply.path("mailbox").asText(null),
                                    reply.path("autoSubmitted").asBoolean(false))) {
                                answered++;
                            }
                            continue;
                        }
                        List<String> earlier = new java.util.ArrayList<>();
                        reply.path("earlierWamids").forEach(w -> earlier.add(w.asText()));
                        boolean acted = replyResponder.handleReply(instituteId,
                                reply.path("phone").asText(null), reply.path("text").asText(null),
                                reply.path("wamid").asText(null), earlier);
                        if (acted) {
                            answered++;
                            // The earlier messages of the burst were part of this answer: never answer them alone.
                            for (JsonNode w : reply.path("earlierWamids")) {
                                memberRepository.claimHandledReply(instituteId, w.asText(), now);
                            }
                        }
                    } catch (Exception e) {
                        log.warn("Auto-reply failed for a message in institute {}: {}", instituteId, e.getMessage());
                    }
                }
            } catch (Exception e) {
                // One institute's notification-service hiccup must not stall the others; its window is kept.
                failedSince.merge(instituteId, from, (a, b) -> a.isBefore(b) ? a : b);
                log.warn("Reply sweep failed for institute {}: {}", instituteId, e.getMessage());
            }
        }
        if (promoted > 0 || answered > 0) {
            log.info("Reply sweep: promoted {} members, auto-handled {} replies across {} institutes",
                    promoted, answered, institutes.size());
        }

        lastSweepStart.set(now);

        // Prune the handled-reply dedup set (rows older than 2× the reply window are dead weight).
        try {
            memberRepository.pruneHandledReplies(now.minus(Duration.ofHours(48)));
        } catch (Exception e) {
            log.warn("Handled-reply prune failed: {}", e.getMessage());
        }
    }

    /** D7: where this institute's window starts: the shared one, or earlier when its last fetch failed. */
    Instant instituteSince(String instituteId, Instant since, Instant now) {
        Instant failed = failedSince.get(instituteId);
        if (failed == null || !failed.isBefore(since)) return since;
        Instant floor = now.minus(MAX_CATCH_UP);
        return failed.isBefore(floor) ? floor : failed;
    }

    /**
     * D8: notification-service returns every WhatsApp message in the window (it used to return only each
     * sender's latest, so "hi" + "fees?" + "send brochure" lost the first two). Messages from one phone are
     * joined in order into one reply with the latest message's id; the earlier ids ride along so they are
     * claimed once that reply is handled. Emails are left as they are.
     */
    static JsonNode burstsCombined(JsonNode replies) {
        com.fasterxml.jackson.databind.node.ArrayNode out =
                com.fasterxml.jackson.databind.node.JsonNodeFactory.instance.arrayNode();
        java.util.Map<String, List<JsonNode>> byPhone = new java.util.LinkedHashMap<>();
        for (JsonNode r : replies) {
            String phone = "EMAIL".equals(r.path("channel").asText("")) ? null : last10(r.path("phone").asText(null));
            if (phone == null) {
                out.add(r);
                continue;
            }
            byPhone.computeIfAbsent(phone, k -> new java.util.ArrayList<>()).add(r);
        }
        for (List<JsonNode> burst : byPhone.values()) {
            if (burst.size() == 1) {
                out.add(burst.get(0));
                continue;
            }
            List<JsonNode> ordered = new java.util.ArrayList<>(burst);
            ordered.sort(java.util.Comparator.comparing(r -> r.path("receivedAt").asText("")));
            JsonNode latest = ordered.get(ordered.size() - 1);
            com.fasterxml.jackson.databind.node.ObjectNode joined = ((com.fasterxml.jackson.databind.node.ObjectNode) latest).deepCopy();
            StringBuilder text = new StringBuilder();
            com.fasterxml.jackson.databind.node.ArrayNode earlier = joined.putArray("earlierWamids");
            for (JsonNode r : ordered) {
                String t = r.path("text").asText("").trim();
                if (!t.isEmpty()) {
                    if (text.length() > 0) text.append('\n');
                    text.append(t);
                }
                if (r != latest && r.hasNonNull("wamid")) earlier.add(r.get("wamid").asText());
            }
            joined.put("text", text.toString());
            // Meta's window runs from the first message: the promotion below reads the earliest time.
            joined.put("firstReceivedAt", ordered.get(0).path("receivedAt").asText(null));
            out.add(joined);
        }
        return out;
    }

    /** Emails stay: the responder reads them, because their members must be marked as handled. */
    private JsonNode withoutAutomatedWhatsApp(String instituteId, JsonNode replies) {
        com.fasterxml.jackson.databind.node.ArrayNode out =
                com.fasterxml.jackson.databind.node.JsonNodeFactory.instance.arrayNode();
        for (JsonNode r : replies) {
            if ("EMAIL".equals(r.path("channel").asText(""))
                    || !EngagementAutomatedReply.isAutomated(r.path("text").asText(null))) {
                out.add(r);
            }
        }
        if (out.size() < replies.size()) {
            log.info("Reply sweep: ignored {} automated WhatsApp message(s) in institute {}",
                    replies.size() - out.size(), instituteId);
        }
        return out;
    }

    private JsonNode withoutHandled(String instituteId, JsonNode replies) {
        if (replyQueries == null) return replies;
        List<String> wamids = new java.util.ArrayList<>();
        for (JsonNode r : replies) {
            String w = r.path("wamid").asText(null);
            if (w != null && !w.isBlank()) wamids.add(w);
        }
        if (wamids.isEmpty()) return replies;
        java.util.Set<String> handled;
        try {
            handled = new java.util.HashSet<>(replyQueries.handledWamids(instituteId, wamids));
        } catch (Exception e) {
            return replies; // lookup failed: keep the old behaviour rather than drop replies
        }
        if (handled.isEmpty()) return replies;
        com.fasterxml.jackson.databind.node.ArrayNode out =
                com.fasterxml.jackson.databind.node.JsonNodeFactory.instance.arrayNode();
        for (JsonNode r : replies) {
            if (!handled.contains(r.path("wamid").asText(""))) out.add(r);
        }
        return out;
    }

    private static Instant earliestReceivedAt(JsonNode replies, Instant fallback) {
        Instant earliest = fallback;
        for (JsonNode reply : replies) {
            try {
                String at = reply.hasNonNull("firstReceivedAt") ? reply.path("firstReceivedAt").asText(null)
                        : reply.path("receivedAt").asText(null);
                if (at != null) {
                    Instant t = Instant.parse(at);
                    if (t.isBefore(earliest)) earliest = t;
                }
            } catch (Exception ignored) {
                // unparseable timestamp: keep the fallback for this row
            }
        }
        return earliest;
    }

    private static String last10(String phone) {
        if (phone == null) return null;
        String d = phone.replaceAll("[^0-9]", "");
        if (d.isEmpty()) return null;
        return d.length() <= 10 ? d : d.substring(d.length() - 10);
    }
}
