package vacademy.io.admin_core_service.features.slide_simulation;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.TextNode;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import vacademy.io.admin_core_service.core.security.InstituteAccessValidator;
import vacademy.io.admin_core_service.features.auth_service.service.AuthService;
import vacademy.io.admin_core_service.features.discussion.repository.DiscussionPostRepository;
import vacademy.io.admin_core_service.features.learner_quiz.service.LearnerQuizAccessService;
import vacademy.io.common.auth.dto.UserDTO;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.exceptions.ForbiddenException;
import vacademy.io.common.exceptions.VacademyException;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * The record of a simulation: what a learner did in it, step by step.
 *
 * <p>A simulation is, for now, an HTML document slide whose page posts {@code vacademy:sim}
 * messages; the learner app passes them here in small batches. (A Game slide is accepted
 * as well, for when the app listens to its page too.) One
 * attempt is one run of one part (a story, a case, a level) and is named by a key the page
 * makes, so a batch sent twice lands once. Staff read the attempts of a slide, what the
 * class did step by step, and one attempt in full.
 *
 * <p>Everything is reported by the page in the learner's browser, as a game score is. The
 * simulation's own judgement of a step ({@code mark}) is kept beside the facts, never in
 * place of them. Nothing here completes the slide or pays points: the page's
 * {@code vacademy:complete} still does that.
 */
@Service
@Slf4j
@RequiredArgsConstructor
public class SlideSimService {

    static final int MAX_EVENTS_PER_CALL = 100;
    static final int MAX_EVENTS_PER_ATTEMPT = 3000;
    /** Attempts one learner may start on one slide in 24 hours. */
    static final int MAX_ATTEMPTS_PER_DAY = 30;
    /** Events one learner may save in 24 hours, on every slide together. */
    static final long MAX_EVENTS_PER_DAY = 20_000;
    static final int MAX_SEQ = 100_000;
    static final long MAX_AT_MS = Duration.ofHours(24).toMillis();
    static final int MAX_JSON_CHARS = 2000;
    static final String TOO_LONG_JSON = "{\"truncated\":true}";
    static final Pattern ATTEMPT_KEY = Pattern.compile("[A-Za-z0-9_-]{8,64}");
    static final Set<String> BLOCKS = Set.of("look", "say", "decide", "point", "amount", "step", "control",
            "system");
    static final Set<String> MARKS = Set.of("good", "unsafe", "late", "missed", "info");
    static final Set<String> DOCUMENT_TYPES = Set.of("HTML", "GAME");
    static final String ATTEMPT_LIMIT = "ATTEMPT_LIMIT";
    static final String DAILY_LIMIT = "DAILY_LIMIT";
    static final String EVENT_LIMIT = "EVENT_LIMIT";
    private static final Pattern CONTROL = Pattern.compile("\\p{Cntrl}+");
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final SlideSimStore store;
    private final DiscussionPostRepository slideRepository;
    private final LearnerQuizAccessService learnerAccessService;
    private final InstituteAccessValidator instituteAccessValidator;
    private final AuthService authService;

    // ── what the learner app sends ───────────────────────────────────────────

    /** One thing that happened. {@code n} orders the attempt; {@code t} is ms since the learner could act. */
    public record EventIn(Integer n, Long t, String block, String action, String target, String label,
                          JsonNode value, JsonNode state, String mark) {
    }

    /** The attempt is over, and how it ended. */
    public record EndIn(String outcome, String label) {
    }

    public record Batch(String slideId, String packageSessionId, String chapterId, String attempt, String version,
                        String part, String partLabel, List<EventIn> events, EndIn end) {
    }

    /**
     * @param received events of this batch that were kept (ones already saved count too)
     * @param stop     nothing more of this attempt will be saved: the app should stop sending it
     * @param reason   why, when {@code stop}
     */
    public record Saved(String attemptId, int received, boolean stop, String reason) {
    }

    public Saved record(CustomUserDetails user, String clientInstituteId, Batch batch) {
        if (batch == null || !StringUtils.hasText(batch.slideId())) {
            throw new VacademyException(HttpStatus.BAD_REQUEST, "slideId is required");
        }
        if (batch.attempt() == null || !ATTEMPT_KEY.matcher(batch.attempt()).matches()) {
            throw new VacademyException(HttpStatus.BAD_REQUEST, "attempt must be 8 to 64 letters, digits, - or _");
        }
        if (user == null || !StringUtils.hasText(user.getUserId())) {
            throw new ForbiddenException(LearnerQuizAccessService.NOT_ENROLLED);
        }
        String userId = user.getUserId();
        Timestamp now = Timestamp.from(Instant.now());
        String version = text(batch.version(), 60);
        String part = text(batch.part(), 80);
        String partLabel = text(batch.partLabel(), 200);

        SlideSimStore.Attempt attempt = store.findAttempt(userId, batch.slideId(), batch.attempt()).orElse(null);
        if (attempt == null) {
            // Who may play is decided once, when the attempt starts.
            LearnerQuizAccessService.Access access = learnerAccessService.requireAccess(user, batch.slideId(),
                    clientInstituteId, batch.packageSessionId(), batch.chapterId());
            SlideSimStore.SlideKind kind = requireSlide(batch.slideId());
            boolean published = "PUBLISHED".equals(kind.status()) || "UNSYNC".equals(kind.status());
            if (!published) {
                try {
                    instituteAccessValidator.requireInstituteStaff(user, access.instituteId());
                } catch (RuntimeException notStaff) {
                    throw new ForbiddenException("This slide is not published yet");
                }
            }
            Timestamp dayAgo = Timestamp.from(now.toInstant().minus(Duration.ofHours(24)));
            if (store.attemptsSince(userId, batch.slideId(), dayAgo) >= MAX_ATTEMPTS_PER_DAY) {
                log.info("[slide-sim] attempt limit: user {} slide {}", userId, batch.slideId());
                return new Saved(null, 0, true, ATTEMPT_LIMIT);
            }
            if (store.eventsSince(userId, dayAgo) >= MAX_EVENTS_PER_DAY) {
                log.info("[slide-sim] daily event limit: user {}", userId);
                return new Saved(null, 0, true, DAILY_LIMIT);
            }
            store.insertAttempt(UUID.randomUUID().toString(), batch.slideId(), access.instituteId(),
                    access.packageSessionId(), userId, batch.attempt(), version, part, partLabel, now);
            // Two first batches can race on the unique key; both read the row that won.
            attempt = store.findAttempt(userId, batch.slideId(), batch.attempt())
                    .orElseThrow(() -> new VacademyException("The attempt could not be saved"));
        } else if ((attempt.simVersion() == null && version != null) || (attempt.part() == null && part != null)
                || (attempt.partLabel() == null && partLabel != null)) {
            store.describe(attempt.id(), version, part, partLabel);
        }

        List<SlideSimStore.Event> events = clean(batch.events());
        boolean stop = false;
        String reason = null;
        int room = MAX_EVENTS_PER_ATTEMPT - attempt.eventCount();
        if (!events.isEmpty() && events.size() > room) {
            events = room <= 0 ? List.of() : events.subList(0, room);
            stop = true;
            reason = EVENT_LIMIT;
        }
        if (!events.isEmpty()) {
            store.insertEvents(attempt.id(), events, now);
            store.refreshCounts(attempt.id(), now);
        }
        if (batch.end() != null) {
            store.finish(attempt.id(), text(batch.end().outcome(), 80), text(batch.end().label(), 300), now);
        }
        return new Saved(attempt.id(), events.size(), stop, reason);
    }

    /** Events fit to store: numbered, named, capped; a number repeated in the batch is kept once. */
    static List<SlideSimStore.Event> clean(List<EventIn> in) {
        List<SlideSimStore.Event> out = new ArrayList<>();
        if (in == null) return out;
        Set<Integer> seen = new HashSet<>();
        for (EventIn e : in) {
            if (out.size() >= MAX_EVENTS_PER_CALL) break;
            if (e == null || e.n() == null || e.n() < 1 || e.n() > MAX_SEQ) continue;
            String action = text(e.action(), 60);
            if (action == null || !seen.add(e.n())) continue;
            String block = word(e.block());
            String mark = word(e.mark());
            Long at = e.t() == null || e.t() < 0 ? null : Long.valueOf(Math.min(e.t(), MAX_AT_MS));
            out.add(new SlideSimStore.Event(e.n(), at, BLOCKS.contains(block) ? block : "other", action,
                    text(e.target(), 120), text(e.label(), 300), json(e.value()), json(e.state()),
                    MARKS.contains(mark) ? mark : null, null));
        }
        return out;
    }

    /** Trimmed, control characters out, at most {@code max} characters; null when nothing is left. */
    static String text(String s, int max) {
        if (s == null) return null;
        String t = CONTROL.matcher(s).replaceAll(" ").strip();
        if (t.isEmpty()) return null;
        if (t.length() <= max) return t;
        // Never end on half of a two-unit character.
        int end = Character.isHighSurrogate(t.charAt(max - 1)) ? max - 1 : max;
        return t.substring(0, end).stripTrailing();
    }

    private static String word(String s) {
        return s == null ? "" : s.strip().toLowerCase(Locale.ROOT);
    }

    /** The value as compact JSON; one too long to keep is replaced, never cut into invalid JSON. */
    static String json(JsonNode node) {
        if (node == null || node.isNull() || node.isMissingNode()) return null;
        String s = node.toString();
        return s.length() > MAX_JSON_CHARS ? TOO_LONG_JSON : s;
    }

    private SlideSimStore.SlideKind requireSlide(String slideId) {
        SlideSimStore.SlideKind kind = store.slideKind(slideId)
                .orElseThrow(() -> new VacademyException(HttpStatus.NOT_FOUND, "Slide not found"));
        if (!"DOCUMENT".equals(kind.sourceType()) || kind.documentType() == null
                || !DOCUMENT_TYPES.contains(kind.documentType()) || "DELETED".equals(kind.status())) {
            throw new VacademyException(HttpStatus.NOT_FOUND, "Slide not found");
        }
        return kind;
    }

    // ── staff ────────────────────────────────────────────────────────────────

    public record BatchName(String packageSessionId, String name) {
    }

    public record AttemptRow(String attemptId, String userId, String name, String packageSessionId, String version,
                             String part, String partLabel, String status, String outcome, String outcomeLabel,
                             int events, int steps, int flagged, Long activeMs, String startedAt,
                             String lastEventAt, String finishedAt) {
    }

    /**
     * @param attempts      the newest attempts, newest first
     * @param parts         each part with how many learners tried and finished it
     * @param steps         what the class did, per part, most learners first
     * @param learners      learners with at least one attempt
     * @param totalAttempts every attempt, also those beyond {@code attempts}
     */
    public record SlideRecord(List<AttemptRow> attempts, List<SlideSimStore.Part> parts,
                              List<SlideSimStore.Step> steps, List<BatchName> batches, long learners,
                              long totalAttempts) {
    }

    public record EventRow(int n, Long atMs, String block, String action, String target, String label,
                           JsonNode value, JsonNode state, String mark, String at) {
    }

    public record AttemptDetail(AttemptRow attempt, List<EventRow> events) {
    }

    public SlideRecord slideRecord(CustomUserDetails user, String slideId, String instituteId,
                                   String packageSessionId, int limit) {
        List<BatchName> batches = requireStaffOfSlide(user, slideId, instituteId);
        String batch = StringUtils.hasText(packageSessionId) ? packageSessionId : "";
        List<SlideSimStore.Attempt> rows = store.attemptsOfSlide(slideId, instituteId, batch,
                Math.max(1, Math.min(500, limit)));
        Map<String, String> names = names(rows.stream().map(SlideSimStore.Attempt::userId).distinct().toList());
        List<AttemptRow> attempts = new ArrayList<>();
        for (SlideSimStore.Attempt a : rows) attempts.add(row(a, names.get(a.userId())));
        SlideSimStore.Totals totals = store.totalsOfSlide(slideId, instituteId, batch);
        return new SlideRecord(attempts, store.partsOfSlide(slideId, instituteId, batch),
                store.stepsOfSlide(slideId, instituteId, batch, 2000, 300), batches,
                totals == null ? 0 : totals.learners(), totals == null ? 0 : totals.attempts());
    }

    public AttemptDetail attemptDetail(CustomUserDetails user, String attemptId, String instituteId) {
        instituteAccessValidator.requireInstituteStaff(user, instituteId);
        SlideSimStore.Attempt a = !StringUtils.hasText(attemptId) ? null
                : store.findAttemptById(attemptId).filter(x -> x.instituteId().equals(instituteId)).orElse(null);
        if (a == null) throw new VacademyException(HttpStatus.NOT_FOUND, "Attempt not found");
        List<EventRow> events = new ArrayList<>();
        for (SlideSimStore.Event e : store.eventsOfAttempt(a.id(), MAX_EVENTS_PER_ATTEMPT)) {
            events.add(new EventRow(e.seq(), e.atMs(), e.block(), e.action(), e.target(), e.label(),
                    parse(e.valueJson()), parse(e.stateJson()), e.mark(), iso(e.createdAt())));
        }
        return new AttemptDetail(row(a, names(List.of(a.userId())).get(a.userId())), events);
    }

    /** Staff of the institute, and the slide in one of its courses. @return the batches that have it */
    private List<BatchName> requireStaffOfSlide(CustomUserDetails user, String slideId, String instituteId) {
        if (!StringUtils.hasText(slideId)) throw new VacademyException(HttpStatus.BAD_REQUEST, "slideId is required");
        instituteAccessValidator.requireInstituteStaff(user, instituteId);
        List<DiscussionPostRepository.BatchRow> rows = slideRepository.findBatchesOfSlide(slideId, instituteId);
        if (rows.isEmpty()) throw new ForbiddenException("This slide does not belong to your institute");
        List<BatchName> out = new ArrayList<>();
        for (DiscussionPostRepository.BatchRow b : rows) {
            List<String> parts = new ArrayList<>();
            for (String p : new String[] {b.getPackageName(), b.getSessionName(), b.getLevelName()}) {
                if (p != null && !p.isBlank() && !"DEFAULT".equalsIgnoreCase(p.strip())) parts.add(p.strip());
            }
            out.add(new BatchName(b.getPackageSessionId(),
                    parts.isEmpty() ? b.getPackageName() : String.join(" · ", parts)));
        }
        return out;
    }

    private Map<String, String> names(List<String> userIds) {
        Map<String, String> names = new HashMap<>();
        if (userIds.isEmpty()) return names;
        try {
            for (UserDTO u : authService.getUsersFromAuthServiceByUserIds(userIds)) {
                if (u != null && u.getId() != null) names.put(u.getId(), u.getFullName());
            }
        } catch (Exception e) {
            log.warn("[slide-sim] name lookup failed for {} learners", userIds.size(), e);
        }
        return names;
    }

    private static AttemptRow row(SlideSimStore.Attempt a, String name) {
        return new AttemptRow(a.id(), a.userId(), name, a.packageSessionId(), a.simVersion(), a.part(),
                a.partLabel(), a.status(), a.outcome(), a.outcomeLabel(), a.eventCount(), a.stepCount(),
                a.flaggedCount(), a.activeMs(), iso(a.startedAt()), iso(a.lastEventAt()), iso(a.finishedAt()));
    }

    private static String iso(Timestamp t) {
        return t == null ? null : t.toInstant().toString();
    }

    private static JsonNode parse(String json) {
        if (json == null) return null;
        try {
            return MAPPER.readTree(json);
        } catch (Exception e) {
            return TextNode.valueOf(json);
        }
    }
}
