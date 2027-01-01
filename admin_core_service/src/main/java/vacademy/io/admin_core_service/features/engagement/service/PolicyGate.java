package vacademy.io.admin_core_service.features.engagement.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import vacademy.io.admin_core_service.features.engagement.entity.EngagementEngine;
import vacademy.io.admin_core_service.features.engagement.entity.EngagementMember;
import vacademy.io.admin_core_service.features.engagement.repository.EngagementActionRepository;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The safety layer, checked BEFORE the LLM call (gating after the LLM pays for decisions you
 * throw away). Because the prompt decides cadence (founder call, D13), the INSTITUTE-WIDE
 * CROSS-ENGINE per-subject cap here is the only hard cadence mechanism: three engines sharing
 * a learner share one cap, so "each engine behaved" can never add up to spam.
 */
@Service
@Slf4j
@RequiredArgsConstructor
public class PolicyGate {

    private final EngagementReadDao dao;
    private final EngagementActionRepository actionRepository;
    private final ObjectMapper objectMapper = new ObjectMapper();

    /** Hard institute-wide cross-engine cap: actions per subject per window. */
    @Value("${engagement.cap.actions-per-window:3}")
    private int actionsPerWindow;

    @Value("${engagement.cap.window-days:7}")
    private int capWindowDays;

    /** Institute compliance floor (IST cutoff convention): no outreach 21:00–08:00. */
    @Value("${engagement.quiet.start-hour:21}")
    private int quietStartHour;

    @Value("${engagement.quiet.end-hour:8}")
    private int quietEndHour;

    /** The floor's zone when the institute's own zone can't be read (and in tests without it). */
    @Value("${engagement.quiet.timezone:Asia/Kolkata}")
    private String quietTimezone;

    /** B9: the institute's time zone (Settings, Language); optional so a context without it still starts. */
    @Autowired(required = false)
    private vacademy.io.admin_core_service.features.institute.service.InstituteTimezoneService instituteTimezones;

    /** Institute zones for a few minutes: every decision and every due send asks. */
    private final Map<String, CachedZone> instituteZones = new ConcurrentHashMap<>();
    private static final Duration ZONE_TTL = Duration.ofMinutes(10);

    private record CachedZone(ZoneId zone, Instant until) {}

    /**
     * R7: minutes after the floor's quiet start (21:00) in which a fresh enquiry may still get one
     * email or WhatsApp acknowledgement. 0 turns it off.
     */
    @Value("${engagement.quiet.ack-grace-minutes:90}")
    private int ackGraceMinutes;

    /**
     * R7: how fresh the enquiry must be. The plan says 15 minutes; a lead is first looked at up to 15
     * minutes after it lands and the sweep adds a few, so a form filled at 21:10 still qualifies.
     */
    public static final Duration ACK_FRESH = Duration.ofMinutes(30);

    public enum Verdict { PROCEED, SKIP_OPTED_OUT, SKIP_CAPPED }

    /** Batch consent check for a cohort — one query. */
    public Set<String> optedOutUserIds(String instituteId, List<String> userIds) {
        return dao.optedOutUserIds(instituteId, userIds);
    }

    /**
     * Why a lead member must not be contacted any more. OPTED_OUT: the lead asked us to stop
     * (overall_status). EXITED: the admin removed the lead row (audience_status INACTIVE) or it
     * is gone; the nightly reconcile would exit it too, and revives it if the row comes back.
     * CONVERTED: the CRM marked the lead Converted; it stops only members the engine reaches as a
     * lead (see {@link #effectiveLeadBlock}), and the member leaves as EXITED. LOST: the CRM marked
     * the lead Lost or Not interested (L2); handled exactly like CONVERTED.
     */
    public enum LeadBlock { OPTED_OUT, EXITED, CONVERTED, LOST, DEMO }

    /** The lead's pipeline ended (Converted or Lost): stops the engine's own sends, not a human's. */
    public static boolean isLeadOutcome(LeadBlock block) {
        return block == LeadBlock.CONVERTED || block == LeadBlock.LOST || block == LeadBlock.DEMO;
    }

    private static final ObjectMapper AUDIENCE_READER = new ObjectMapper();

    /**
     * The block that applies to this member of this engine. A converted lead is done for an engine
     * that reaches it only as a lead. An engine that also targets learners (a batch or named users)
     * keeps a converted lead who has an account: enrolment marks a lead Converted, and a learner
     * engine must not lose the learners it exists for.
     */
    public static LeadBlock effectiveLeadBlock(LeadBlock block, EngagementEngine engine, EngagementMember member) {
        if (!isLeadOutcome(block)) return block;
        if (block == LeadBlock.DEMO && keepsLeadsWithMeetings(engine)) return null;
        return member == null || stopsAsLead(engine, member.getUserId()) ? block : null;
    }

    /**
     * N2.6: an engine whose admin set channels.exitOnMeetingBooked to false on purpose (to keep sending
     * before a meeting, such as reminders) keeps leads with a demo. Not set at all means the demo block applies.
     */
    public static boolean keepsLeadsWithMeetings(EngagementEngine engine) {
        if (engine == null || engine.getChannels() == null) return false;
        try {
            JsonNode flag = AUDIENCE_READER.readTree(engine.getChannels()).get("exitOnMeetingBooked");
            return flag != null && !flag.isNull() && !flag.asBoolean(false);
        } catch (Exception e) {
            return false;
        }
    }

    /**
     * True when a lead outcome (Converted, a clear "not interested") ends this member's place in
     * this engine: the member has no account, or the engine reaches people only as leads.
     */
    public static boolean stopsAsLead(EngagementEngine engine, String memberUserId) {
        return memberUserId == null || !targetsLearners(engine);
    }

    /** True when the engine's audience has a PACKAGE_SESSION or USER selector (or can't be read). */
    static boolean targetsLearners(EngagementEngine engine) {
        if (engine == null || engine.getAudience() == null) return true;
        try {
            for (JsonNode sel : AUDIENCE_READER.readTree(engine.getAudience())) {
                String type = sel.path("type").asText("");
                if ("PACKAGE_SESSION".equals(type) || "USER".equals(type)) return true;
            }
            return false;
        } catch (Exception e) {
            return true; // unreadable audience: keep today's behaviour, never stop on a guess
        }
    }

    /**
     * Batch lead consent for a cohort, by audience_response_id: one query, members without a
     * lead row are not looked up. Only blocked leads are in the result.
     */
    public Map<String, LeadBlock> blockedLeads(String instituteId, Collection<String> audienceResponseIds) {
        Map<String, LeadBlock> out = new HashMap<>();
        if (audienceResponseIds == null || audienceResponseIds.isEmpty()) return out;
        Set<String> ids = new HashSet<>(audienceResponseIds);
        Set<String> seen = new HashSet<>();
        for (Object[] row : dao.leadConsentRows(instituteId, ids)) {
            String id = (String) row[0];
            seen.add(id);
            if ("OPTED_OUT".equals(row[1])) {
                out.put(id, LeadBlock.OPTED_OUT);
            } else if (row.length > 4 && Boolean.TRUE.equals(row[4])) {
                // D10: the lead sits in an engine's interested-leads list, so a counsellor owns it and
                // no engine writes to or calls it, whichever engine reached it before.
                out.put(id, LeadBlock.EXITED);
            } else if (!"ACTIVE".equals(row[2])) {
                out.put(id, LeadBlock.EXITED);
            } else if (row.length > 3 && "CONVERTED".equals(row[3])) {
                out.put(id, LeadBlock.CONVERTED);
            } else if (row.length > 3 && "LOST".equals(row[3])) {
                out.put(id, LeadBlock.LOST);
            } else if (row.length > 5 && Boolean.TRUE.equals(row[5])) {
                // N2.6: a demo is booked or was held for this enquiry: sales owns it, and no engine that
                // reaches it as a lead writes to or calls it.
                out.put(id, LeadBlock.DEMO);
            }
        }
        for (String id : ids) {
            if (!seen.contains(id)) out.put(id, LeadBlock.EXITED);
        }
        return out;
    }

    /** {@link #blockedLeads} for one member at send time; null when the lead may be contacted. */
    public LeadBlock leadBlock(String instituteId, String audienceResponseId) {
        if (audienceResponseId == null) return null;
        return blockedLeads(instituteId, List.of(audienceResponseId)).get(audienceResponseId);
    }

    /** Per-member pre-LLM gate. Consent is checked at cohort level; this adds the cap. */
    public Verdict preDecision(EngagementMember member, Set<String> optedOut) {
        return preDecision(member, optedOut, actionsPerWindow);
    }

    /**
     * The same, with the engine's own weekly limit as a floor: the cross-engine cap is a backstop and
     * never holds a person before the engine's own setting would (a limit of 5 a week used to stop at the
     * hidden 3). {@code engineLimit} 0 or less skips the backstop: an engine set to count only its own
     * messages (a test or demo engine) is limited by that setting alone.
     */
    public Verdict preDecision(EngagementMember member, Set<String> optedOut, int engineLimit) {
        if (member.getUserId() != null && optedOut.contains(member.getUserId())) {
            return Verdict.SKIP_OPTED_OUT;
        }
        if (engineLimit <= 0) return Verdict.PROCEED;
        long recent = actionRepository.countRecentActionsForSubject(
                member.getInstituteId(), member.getUserId(), member.getAudienceResponseId(),
                Instant.now().minus(Duration.ofDays(capWindowDays)));
        if (recent >= Math.max(actionsPerWindow, engineLimit)) {
            return Verdict.SKIP_CAPPED;
        }
        return Verdict.PROCEED;
    }

    /** How a send's time is chosen; see {@link #scheduleSend}. */
    public enum SendTiming {
        /** Answering someone who wrote in: quiet hours only. */
        REPLY,
        /** Quiet hours and the engine's days (a new person's first touch, a resumed engine's due send). */
        ANYTIME,
        /** Planned outreach: the engine's send window, days and quiet hours. */
        PLANNED
    }

    /**
     * The time a send may go out at, at or after {@code proposed}. Quiet hours always apply (see
     * {@link #clampToAllowedWindow}); the engine's days apply except to replies; planned outreach
     * also waits for the engine's send window ({@link EngagementSendSchedule}).
     */
    public Instant scheduleSend(EngagementEngine engine, Instant proposed, SendTiming timing) {
        return scheduleSend(engine, proposed, timing, null);
    }

    /**
     * As above, with quiet hours in the person's own zone (Q9) when it is known; null = the institute's
     * zone (B9). The engine's send window and days stay in the zone the admin chose for the engine.
     */
    public Instant scheduleSend(EngagementEngine engine, Instant proposed, SendTiming timing, ZoneId leadZone) {
        ZoneId floor = floorZone(engine != null ? engine.getInstituteId() : null, leadZone);
        if (timing == SendTiming.REPLY) return clamp(engine, proposed, floor);
        EngagementSendSchedule schedule = EngagementSendSchedule.of(engine.getQuietHours(), objectMapper);
        Instant t = proposed;
        // Each pass moves forward by at least a day when it fails, so 8 passes cover a week.
        for (int i = 0; i < 8; i++) {
            if (timing == SendTiming.PLANNED) t = schedule.nextSendTime(t);
            t = clamp(engine, t, floor);
            if (schedule.allowsDay(t)) return t;
            t = schedule.startOfNextAllowedDay(t);
        }
        return clamp(engine, t, floor);
    }

    /**
     * The zone the quiet-hours floor is read in: the person's own (from their phone, Q9), else the
     * institute's (B9), else the configured default. Never throws.
     */
    public ZoneId floorZone(String instituteId, ZoneId leadZone) {
        if (leadZone != null) return leadZone;
        ZoneId fallback = defaultZone();
        if (instituteId == null || instituteTimezones == null) return fallback;
        Instant now = Instant.now();
        CachedZone cached = instituteZones.get(instituteId);
        if (cached != null && cached.until().isAfter(now)) return cached.zone();
        ZoneId zone;
        try {
            zone = vacademy.io.admin_core_service.features.institute.service.InstituteTimezoneService
                    .safeZone(instituteTimezones.getTimezoneId(instituteId));
        } catch (Exception e) {
            zone = fallback;
        }
        instituteZones.put(instituteId, new CachedZone(zone, now.plus(ZONE_TTL)));
        return zone;
    }

    private ZoneId defaultZone() {
        try {
            return ZoneId.of(quietTimezone);
        } catch (Exception e) {
            return ZoneId.of("Asia/Kolkata");
        }
    }

    /**
     * R7: whether a first-touch acknowledgement of a fresh enquiry may go out at {@code t} although
     * the institute floor is quiet: only in the first {@code ackGraceMinutes} after the floor starts
     * (21:00 to 22:30 by default), never in the engine's own quiet hours and only on its sending days.
     * The caller decides it is an acknowledgement (email or WhatsApp, never a call, a fresh inbound lead).
     */
    public boolean acknowledgementAllowedAt(EngagementEngine engine, Instant t) {
        return acknowledgementAllowedAt(engine, t, null);
    }

    /** As above, in the person's own zone when known (Q9). */
    public boolean acknowledgementAllowedAt(EngagementEngine engine, Instant t, ZoneId leadZone) {
        if (ackGraceMinutes <= 0 || t == null) return false;
        ZoneId floorZone = floorZone(engine != null ? engine.getInstituteId() : null, leadZone);
        int floorStart = quietStartHour * 60;
        int graceEnd = (floorStart + Math.min(ackGraceMinutes, 180)) % 1440;
        ZonedDateTime local = t.atZone(floorZone);
        if (!inInterval(local.getHour() * 60 + local.getMinute(), floorStart, graceEnd)) return false;
        try {
            JsonNode qh = objectMapper.readTree(engine.getQuietHours());
            if (qh.hasNonNull("startHour") && qh.hasNonNull("endHour")) {
                int es = qh.get("startHour").asInt() * 60;
                int ee = qh.get("endHour").asInt() * 60;
                ZoneId engineZone = floorZone;
                if (qh.hasNonNull("timezone")) {
                    try {
                        engineZone = ZoneId.of(qh.get("timezone").asText());
                    } catch (Exception badZone) {
                        // unknown zone id: the floor's zone
                    }
                }
                ZonedDateTime eng = t.atZone(engineZone);
                if (es != ee && es >= 0 && es < 1440 && ee >= 0 && ee < 1440
                        && inInterval(eng.getHour() * 60 + eng.getMinute(), es, ee)) {
                    return false;
                }
            }
        } catch (Exception ignored) {
            // unreadable engine quiet hours: the floor alone decides, as in clampToAllowedWindow
        }
        return EngagementSendSchedule.of(engine.getQuietHours(), objectMapper).allowsDay(t);
    }

    /**
     * Clamp a proposed action time out of quiet hours. Correctness matters here: an off-by-one
     * sends outreach at 2 AM. The institute floor (default 21:00→08:00, wrapping midnight) is
     * ALWAYS enforced; the engine's own quiet_hours can only ADD more quiet time, never remove
     * the floor — modelled as: a minute is blocked if it is floor-quiet OR engine-quiet (union).
     * The engine cannot move the floor's timezone. Replies are exempt (D10), but Phase 1a
     * creates tasks only, which respect the floor.
     */
    public Instant clampToAllowedWindow(EngagementEngine engine, Instant proposed) {
        return clamp(engine, proposed, floorZone(engine != null ? engine.getInstituteId() : null, null));
    }

    /** {@link #clampToAllowedWindow} with the floor in {@code floorZone} (the person's, else the institute's). */
    private Instant clamp(EngagementEngine engine, Instant proposed, ZoneId floorZone) {
        int floorStart = quietStartHour * 60;
        int floorEnd = quietEndHour * 60;

        Integer engStart = null, engEnd = null;
        // The engine's own hours are in the zone the admin picked in the wizard (quietHours.timezone),
        // not the floor's: reading "21-8 Europe/London" as IST let sends go out around 02:30 London.
        ZoneId engineZone = floorZone;
        try {
            JsonNode qh = objectMapper.readTree(engine.getQuietHours());
            if (qh.hasNonNull("startHour") && qh.hasNonNull("endHour")) {
                int es = qh.get("startHour").asInt() * 60;
                int ee = qh.get("endHour").asInt() * 60;
                // Ignore a degenerate/empty engine interval (start==end would be a no-op that
                // could otherwise be read as "disable" — the floor stays regardless).
                if (es != ee && es >= 0 && es < 1440 && ee >= 0 && ee < 1440) {
                    engStart = es;
                    engEnd = ee;
                }
            }
            if (qh.hasNonNull("timezone")) {
                try {
                    engineZone = ZoneId.of(qh.get("timezone").asText());
                } catch (Exception badZone) {
                    // unknown zone id → keep the floor's zone
                }
            }
        } catch (Exception ignored) {
            // unparseable engine quiet hours → institute floor alone applies
        }

        Instant slot = firstAllowed(proposed, floorZone, floorStart, floorEnd, engineZone, engStart, engEnd);
        if (slot != null) return slot;
        // The engine's hours plus the floor cover the whole day (e.g. an admin who read the
        // pickers as "active hours" and chose 8-21). Returning the proposed time here sent at
        // 2 AM; the floor is the compliance minimum, so fall back to it alone.
        log.warn("Engine {}: its quiet hours and the institute floor leave no free time; using the floor only",
                engine.getId());
        slot = firstAllowed(proposed, floorZone, floorStart, floorEnd, engineZone, null, null);
        return slot != null ? slot : proposed;
    }

    /**
     * The first 15-minute step within 24h that is neither floor-quiet (in the floor's zone) nor
     * engine-quiet (in the engine's zone), or null when every step is blocked.
     */
    private static Instant firstAllowed(Instant proposed, ZoneId floorZone, int floorStart, int floorEnd,
                                        ZoneId engineZone, Integer engStart, Integer engEnd) {
        ZonedDateTime t = proposed.atZone(floorZone);
        for (int i = 0; i <= 96; i++) {
            ZonedDateTime candidate = t.plusMinutes(15L * i).withSecond(0).withNano(0);
            int floorMinute = candidate.getHour() * 60 + candidate.getMinute();
            if (inInterval(floorMinute, floorStart, floorEnd)) continue;
            if (engStart != null) {
                ZonedDateTime local = candidate.withZoneSameInstant(engineZone);
                if (inInterval(local.getHour() * 60 + local.getMinute(), engStart, engEnd)) continue;
            }
            return candidate.toInstant();
        }
        return null;
    }

    /** [start, end) minutes-of-day membership, wrapping past midnight when start > end. */
    private static boolean inInterval(int minute, int start, int end) {
        return start > end ? (minute >= start || minute < end) : (minute >= start && minute < end);
    }
}
