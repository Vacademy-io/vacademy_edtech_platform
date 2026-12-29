package vacademy.io.admin_core_service.features.engagement.report;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Service;
import vacademy.io.admin_core_service.features.auth_service.service.AuthService;
import vacademy.io.admin_core_service.features.engagement.report.EngagementActionCenter.Advice;
import vacademy.io.admin_core_service.features.engagement.report.EngagementActionCenter.CallCause;
import vacademy.io.admin_core_service.features.engagement.report.EngagementActionCenter.CallSample;
import vacademy.io.admin_core_service.features.engagement.report.EngagementActionCenter.Card;
import vacademy.io.admin_core_service.features.engagement.report.EngagementActionCenter.Health;
import vacademy.io.admin_core_service.features.engagement.report.EngagementActionCenter.Pipeline;
import vacademy.io.admin_core_service.features.engagement.report.EngagementActionCenter.PositiveReply;
import vacademy.io.admin_core_service.features.engagement.report.EngagementActionCenter.Task;
import vacademy.io.admin_core_service.features.institute.service.InstituteTimezoneService;
import vacademy.io.common.auth.dto.UserDTO;
import vacademy.io.common.exceptions.VacademyException;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Builds the {@link EngagementActionCenter} for one institute over the last 1, 7 or 30 days, compared
 * with the same length before it. Kept for two minutes per institute and period, so the page and its
 * refreshes do not repeat the reads.
 */
@Service
@Slf4j
@RequiredArgsConstructor
public class EngagementActionCenterService {

    public static final Set<Integer> PERIODS = Set.of(1, 7, 30);
    static final Set<String> SENSITIVE = Set.of("complaint", "refund_or_legal");
    static final Set<String> INTEREST = Set.of("interested", "wants_pricing", "wants_details", "wants_call",
            "wants_demo", "shared_contact");
    static final Duration ANSWER_WITHIN = Duration.ofHours(2);
    static final Duration STALL = Duration.ofHours(6);
    private static final Duration CACHE_FOR = Duration.ofMinutes(2);

    private final EngagementActionCenterDao dao;
    private final InstituteTimezoneService timezoneService;
    @Autowired @Lazy private AuthService authService;

    private record Cached(Instant at, EngagementActionCenter value) {}
    private final Map<String, Cached> cache = new ConcurrentHashMap<>();

    public EngagementActionCenter build(String instituteId, int days, boolean fresh) {
        if (!PERIODS.contains(days)) throw new VacademyException("days must be 1, 7 or 30");
        String key = instituteId + ":" + days;
        Instant now = Instant.now();
        Cached hit = cache.get(key);
        if (!fresh && hit != null && hit.at().plus(CACHE_FOR).isAfter(now)) return hit.value();
        EngagementActionCenter built = build(instituteId, days, now);
        cache.put(key, new Cached(now, built));
        if (cache.size() > 500) cache.clear();
        return built;
    }

    EngagementActionCenter build(String instituteId, int days, Instant now) {
        return build(instituteId, days, now, dao.engineIds(instituteId));
    }

    /** One engine's view (its own daily email); the demo and won numbers stay the institute's. */
    public EngagementActionCenter buildForEngine(String instituteId, String engineId, int days) {
        return build(instituteId, days, Instant.now(), List.of(engineId));
    }

    EngagementActionCenter build(String instituteId, int days, Instant now, List<String> engines) {
        Instant from = now.minus(Duration.ofDays(days));
        Instant prevFrom = from.minus(Duration.ofDays(days));
        Map<String, Long> cur = dao.counts(instituteId, engines, from, now, now);
        Map<String, Long> prev = dao.counts(instituteId, engines, prevFrom, from, from);

        List<Object[]> pending = dao.demosWithoutResult(instituteId, now);
        List<Object[]> noNext = dao.heldWithoutNextStep(instituteId, now);

        List<Card> headline = headline(cur, prev, pending.size());
        Pipeline pipeline = new Pipeline(get(cur, "demosBooked"), get(cur, "demosHeld"), get(cur, "demosNoShow"),
                get(cur, "demosCancelled"), get(cur, "result.POSITIVE"), get(cur, "result.NEEDS_TIME"),
                get(cur, "result.WANTS_PROPOSAL"), get(cur, "result.NOT_INTERESTED"), get(cur, "won"),
                pending.size(), noNext.size());

        List<Task> tasks = new ArrayList<>();
        Map<String, String> userNames = new LinkedHashMap<>();
        tasks.addAll(handovers(engines, now, userNames));
        tasks.addAll(replies(engines, now));
        tasks.addAll(demoTasks("DEMO_RESULT_PENDING", pending, userNames));
        tasks.addAll(demoTasks("NO_NEXT_STEP", noNext, userNames));
        fillOwnerNames(tasks, userNames);

        List<CallCause> causes = callCauses(dao.engineCalls(engines, from, now));
        List<Health> health = health(instituteId, now);
        List<Advice> advice = advice(dao.asksAndHolding(engines, from, now), get(cur, "positiveWaiting"),
                get(cur, "interestedNotContacted"), causes);
        List<PositiveReply> positives = positives(engines, from, now);
        return new EngagementActionCenter(days, from, now, timezoneService.getTimezoneId(instituteId), headline,
                tasks, pipeline, causes, health, advice, positives);
    }

    // ── headline (N1) ───────────────────────────────────────────────────────

    static List<Card> headline(Map<String, Long> cur, Map<String, Long> prev, long resultPending) {
        List<Card> out = new ArrayList<>();
        out.add(new Card("interested", get(cur, "interested"), get(prev, "interested"),
                parts(cur, "interested.", "AI_CALL", "WHATSAPP", "EMAIL"), get(cur, "interestedNotContacted")));
        out.add(new Card("demosBooked", get(cur, "demosBooked"), get(prev, "demosBooked"), Map.of(), 0));
        Map<String, Long> done = new LinkedHashMap<>();
        done.put("noShow", get(cur, "demosNoShow"));
        done.put("cancelled", get(cur, "demosCancelled"));
        out.add(new Card("demosHeld", get(cur, "demosHeld"), get(prev, "demosHeld"), done, 0));
        Map<String, Long> results = new LinkedHashMap<>();
        for (String r : List.of("POSITIVE", "NEEDS_TIME", "WANTS_PROPOSAL", "NOT_INTERESTED", "NOT_DECISION_MAKER")) {
            results.put(r, get(cur, "result." + r));
        }
        long resultsNow = results.values().stream().mapToLong(Long::longValue).sum();
        long resultsBefore = prev.entrySet().stream().filter(e -> e.getKey().startsWith("result."))
                .mapToLong(Map.Entry::getValue).sum();
        out.add(new Card("demoResults", resultsNow, resultsBefore, results, resultPending));
        Map<String, Long> replies = parts(cur, "replies.", "EMAIL", "WHATSAPP", "AI_CALL");
        out.add(new Card("replies", sum(replies), sum(parts(prev, "replies.", "EMAIL", "WHATSAPP", "AI_CALL")),
                replies, 0));
        Map<String, Long> positive = parts(cur, "positive.", "EMAIL", "WHATSAPP");
        positive.put("AI_CALL", get(cur, "interested.AI_CALL"));
        long positivePrev = get(prev, "positive.EMAIL") + get(prev, "positive.WHATSAPP") + get(prev, "interested.AI_CALL");
        out.add(new Card("positiveReplies", sum(positive), positivePrev, positive, 0));
        out.add(new Card("whatsappPositive", get(cur, "positive.WHATSAPP"), get(prev, "positive.WHATSAPP"), Map.of(), 0));
        Map<String, Long> answered = new LinkedHashMap<>();
        answered.put("ai", get(cur, "positiveAnsweredByAi"));
        answered.put("person", get(cur, "positiveHandled"));
        answered.put("waiting", get(cur, "positiveWaiting"));
        out.add(new Card("answered", get(cur, "positiveAnsweredByAi") + get(cur, "positiveHandled"),
                get(prev, "positiveAnsweredByAi") + get(prev, "positiveHandled"), answered, get(cur, "positiveWaiting")));
        out.add(new Card("won", get(cur, "won"), get(prev, "won"), Map.of(), 0));
        return out;
    }

    private static Map<String, Long> parts(Map<String, Long> m, String prefix, String... keys) {
        Map<String, Long> out = new LinkedHashMap<>();
        for (String k : keys) out.put(k, get(m, prefix + k));
        return out;
    }

    private static long sum(Map<String, Long> m) {
        return m.values().stream().mapToLong(Long::longValue).sum();
    }

    private static long get(Map<String, Long> m, String k) {
        Long v = m.get(k);
        return v == null ? 0 : v;
    }

    // ── needs you (M1) ──────────────────────────────────────────────────────

    private List<Task> handovers(List<String> engines, Instant now, Map<String, String> userNames) {
        List<Object[]> rows = dao.interestedNotContacted(engines, now);
        Set<String> leadIds = new HashSet<>();
        for (Object[] r : rows) if (r[2] != null) leadIds.add((String) r[2]);
        Map<String, Object[]> leads = dao.leadRows(leadIds);
        List<Task> out = new ArrayList<>();
        for (Object[] r : rows) {
            String leadRowId = (String) r[2];
            Object[] lead = leadRowId == null ? null : leads.get(leadRowId);
            String counsellor = (String) r[3];
            if (counsellor != null) userNames.putIfAbsent(counsellor, null);
            out.add(new Task("INTERESTED_NOT_CONTACTED", leadRowId, lead == null ? null : (String) lead[0],
                    lead == null ? null : (String) lead[1],
                    lead != null && lead[2] != null ? (String) lead[2] : counsellor == null ? null : "@" + counsellor,
                    (String) r[4], null, instant(r[5]), (String) r[0], (String) r[1]));
        }
        return out;
    }

    private List<Task> replies(List<String> engines, Instant now) {
        List<Object[]> rows = dao.openReplies(engines, now);
        Set<String> members = new HashSet<>();
        for (Object[] r : rows) members.add((String) r[2]);
        Map<String, Object[]> leads = dao.leadsOfMembers(members);
        List<Task> out = new ArrayList<>();
        Instant late = now.minus(ANSWER_WITHIN);
        for (Object[] r : rows) {
            String label = (String) r[4];
            Instant at = instant(r[5]);
            String kind;
            if (label != null && SENSITIVE.contains(label)) kind = "SENSITIVE_REPLY";
            else if (at != null && at.isBefore(late)) kind = "UNANSWERED_REPLY";
            else continue;
            Object[] lead = leads.get((String) r[2]);
            out.add(new Task(kind, lead == null ? null : (String) lead[0], lead == null ? null : (String) lead[1],
                    lead == null ? null : (String) lead[2], lead == null ? null : (String) lead[3], (String) r[3],
                    label == null ? null : label + ": " + shorten((String) r[6], 160), at, (String) r[0], (String) r[1]));
        }
        return out;
    }

    private static List<Task> demoTasks(String kind, List<Object[]> rows, Map<String, String> userNames) {
        List<Task> out = new ArrayList<>();
        for (Object[] r : rows) {
            String host = (String) r[4];
            if (host != null) userNames.putIfAbsent(host, null);
            out.add(new Task(kind, (String) r[1], (String) r[2], (String) r[3], host == null ? null : "@" + host,
                    null, null, instant(r[5]), null, null));
        }
        return out;
    }

    /** Owners only known by id (written as "@id") get their names; unknown ones are left blank. */
    private void fillOwnerNames(List<Task> tasks, Map<String, String> userNames) {
        if (userNames.isEmpty()) return;
        try {
            for (UserDTO u : authService.getUsersFromAuthServiceByUserIds(new ArrayList<>(userNames.keySet()))) {
                if (u != null && u.getId() != null) userNames.put(u.getId(), u.getFullName());
            }
        } catch (Exception e) {
            log.warn("Action Center: could not read owner names: {}", e.getMessage());
        }
        for (int i = 0; i < tasks.size(); i++) {
            Task t = tasks.get(i);
            if (t.ownerName() != null && t.ownerName().startsWith("@")) {
                tasks.set(i, new Task(t.kind(), t.leadRowId(), t.leadUserId(), t.leadName(),
                        userNames.get(t.ownerName().substring(1)), t.channel(), t.detail(), t.since(), t.actionId(),
                        t.engineId()));
            }
        }
    }

    private List<PositiveReply> positives(List<String> engines, Instant from, Instant to) {
        List<Object[]> rows = dao.positiveReplies(engines, from, to);
        Set<String> members = new HashSet<>();
        for (Object[] r : rows) members.add((String) r[1]);
        Map<String, Object[]> leads = dao.leadsOfMembers(members);
        List<PositiveReply> out = new ArrayList<>();
        for (Object[] r : rows) {
            Object[] lead = leads.get((String) r[1]);
            out.add(new PositiveReply((String) r[0], lead == null ? null : (String) lead[0],
                    lead == null ? null : (String) lead[1], lead == null ? null : (String) lead[2], (String) r[2],
                    (String) r[3], (String) r[4], lead == null ? null : (String) lead[3], instant(r[5])));
        }
        return out;
    }

    // ── AI call causes (M2) ─────────────────────────────────────────────────

    /** Buckets, most actionable first; {@link #bucketOf} picks one per call. */
    static final List<String> BUCKETS = List.of("TECHNICAL", "NO_CONVERSATION", "WRONG_PERSON", "GREETING_HANGUP",
            "PITCH_HANGUP", "GOOD_NO_OUTCOME", "OUTCOME");

    /**
     * Why one connected call ended. Technical first (the caller heard silence or was not heard: not a
     * pitch problem), then no real conversation (voicemail, a menu, nobody spoke), a wrong number, a
     * hang-up in the opening line (under 10 s), a hang-up during the pitch (10 to 40 s), a long call
     * with no outcome, and calls that ended with interest or a booking.
     */
    static String bucketOf(Integer seconds, Integer callerWords, String health, String disposition, String interest) {
        int s = seconds == null ? 0 : seconds;
        // Not measured (older calls) is not zero words: those calls are judged on length and outcome only.
        boolean measured = callerWords != null;
        int words = measured ? callerWords : 0;
        String d = disposition == null ? "" : disposition.toLowerCase(Locale.ROOT);
        if ("RED".equalsIgnoreCase(health)) return "TECHNICAL";
        if ((measured && words == 0) || d.contains("voicemail") || d.contains("ivr") || d.contains("machine")) {
            return "NO_CONVERSATION";
        }
        if (d.contains("wrong")) return "WRONG_PERSON";
        boolean refused = d.contains("not_interest") || d.contains("not interest") || d.contains("no_interest")
                || d.contains("uninterest");
        if (!refused && (d.contains("interest") || d.contains("book") || d.contains("demo") || d.contains("callback")
                || d.contains("call_back") || "HIGH".equalsIgnoreCase(interest))) {
            return "OUTCOME";
        }
        if (s < 10 && (!measured || words <= 3)) return "GREETING_HANGUP";
        if (s < 40) return "PITCH_HANGUP";
        if (s >= 60) return "GOOD_NO_OUTCOME";
        return "PITCH_HANGUP";
    }

    static List<CallCause> callCauses(List<Object[]> rows) {
        Map<String, List<CallSample>> samples = new LinkedHashMap<>();
        Map<String, Long> counts = new LinkedHashMap<>();
        for (String b : BUCKETS) {
            samples.put(b, new ArrayList<>());
            counts.put(b, 0L);
        }
        for (Object[] r : rows) {
            Integer seconds = r[0] == null ? null : ((Number) r[0]).intValue();
            Integer words = r[1] == null ? null : ((Number) r[1]).intValue();
            String bucket = bucketOf(seconds, words, (String) r[2], (String) r[4], (String) r[10]);
            counts.merge(bucket, 1L, Long::sum);
            List<CallSample> s = samples.get(bucket);
            if (s.size() < 3 && r[7] != null) {
                s.add(new CallSample((String) r[8], seconds, shorten((String) r[6], 200), (String) r[7], instant(r[9])));
            }
        }
        long total = rows.size();
        List<CallCause> out = new ArrayList<>();
        for (String b : BUCKETS) {
            long c = counts.get(b);
            if (c == 0) continue;
            out.add(new CallCause(b, c, total == 0 ? 0 : Math.round(c * 1000.0 / total) / 10.0, samples.get(b)));
        }
        return out;
    }

    // ── health (L) ──────────────────────────────────────────────────────────

    List<Health> health(String instituteId, Instant now) {
        List<Health> out = new ArrayList<>();
        for (Object[] r : dao.enginePulse(instituteId, now)) {
            String id = (String) r[0];
            String name = (String) r[1];
            boolean killed = Boolean.TRUE.equals(r[3]);
            long due = num(r[4]);
            Instant lastDecision = instant(r[5]);
            Instant oldestOverdue = instant(r[6]);
            long overdue = num(r[7]);
            long waSends = num(r[8]);
            long waFailed = num(r[9]);
            if (killed) out.add(new Health("AUTOPILOT_PAUSED", id, name, "KILL_SWITCH", null, 0));
            if (due > 0 && (lastDecision == null || lastDecision.isBefore(now.minus(STALL)))) {
                out.add(new Health("DECIDING", id, name, "NO_DECISIONS", lastDecision, due));
            }
            if (overdue > 0 && !killed) out.add(new Health("SENDING", id, name, "NOT_SENT", oldestOverdue, overdue));
            if (waSends >= 20 && waFailed * 5 > waSends) {
                out.add(new Health("WHATSAPP_FAILING", id, name, "FAILED_SHARE", null, waFailed));
            }
        }
        Object[] calls = dao.stuckCalls(instituteId, now);
        if (calls != null && num(calls[1]) > 0) {
            out.add(new Health("AI_CALLS", null, null, calls[2] == null ? "NOT_DIALLED" : shorten((String) calls[2], 160),
                    instant(calls[0]), num(calls[1])));
        }
        return out;
    }

    // ── recommendations (H2) ────────────────────────────────────────────────

    static List<Advice> advice(Map<String, long[]> asks, long unanswered, long notContacted, List<CallCause> causes) {
        List<Advice> out = new ArrayList<>();
        long[] pricing = asks.get("wants_pricing");
        if (pricing != null && pricing[1] > 0) out.add(new Advice("UPLOAD_PRICE_SHEET", pricing[0], pricing[1]));
        long[] details = asks.get("wants_details");
        if (details != null && details[1] > 0) out.add(new Advice("UPLOAD_BROCHURE", details[0], details[1]));
        long[] question = asks.get("question");
        if (question != null && question[1] > 0) out.add(new Advice("ADD_TO_BRIEF", question[0], question[1]));
        if (unanswered > 0) out.add(new Advice("ANSWER_REPLIES", unanswered, unanswered));
        if (notContacted > 0) out.add(new Advice("CONTACT_INTERESTED", notContacted, notContacted));
        long connected = causes.stream().mapToLong(CallCause::count).sum();
        for (CallCause c : causes) {
            if (connected >= 20 && c.share() >= 30 && (c.bucket().equals("PITCH_HANGUP") || c.bucket().equals("GREETING_HANGUP")
                    || c.bucket().equals("TECHNICAL"))) {
                out.add(new Advice("CALLS_" + c.bucket(), c.count(), connected));
            }
        }
        return out;
    }

    // ── helpers ─────────────────────────────────────────────────────────────

    static Instant instant(Object o) {
        if (o == null) return null;
        if (o instanceof Timestamp t) return t.toInstant();
        if (o instanceof Instant i) return i;
        if (o instanceof java.time.OffsetDateTime odt) return odt.toInstant();
        if (o instanceof java.time.LocalDateTime ldt) return ldt.toInstant(java.time.ZoneOffset.UTC);
        return null;
    }

    private static long num(Object o) {
        return o == null ? 0 : ((Number) o).longValue();
    }

    static String shorten(String s, int max) {
        if (s == null) return null;
        String t = s.replaceAll("\\s+", " ").trim();
        return t.length() <= max ? t : t.substring(0, max - 1) + "…";
    }

    /** For the alert job: ids of the institute's live engines. */
    Collection<String> engines(String instituteId) {
        return dao.engineIds(instituteId);
    }
}
