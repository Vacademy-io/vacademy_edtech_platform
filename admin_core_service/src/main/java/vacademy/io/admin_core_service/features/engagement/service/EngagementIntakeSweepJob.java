package vacademy.io.admin_core_service.features.engagement.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import vacademy.io.admin_core_service.features.engagement.entity.EngagementEngine;
import vacademy.io.admin_core_service.features.engagement.repository.EngagementEngineRepository;
import vacademy.io.admin_core_service.features.engagement.repository.EngagementMemberRepository;

import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;

/**
 * New leads join their engines within a minute, whatever way they arrived (form, admin "Add lead",
 * webhook, import). Only the Lead Agent intake called {@link EngagementEngineService#enrollNewLead};
 * every other lead waited for the 02:30 UTC reconcile, so an engine set to "reach them right away"
 * met a lead added at 6 pm the next morning.
 *
 * Reads the lists targeted by live engines for leads submitted since the previous run (with an
 * overlap). A lead row already in any engine is skipped: enrollNewLead re-activates an EXITED
 * membership, and someone who left (booked a meeting, said no) must not be pulled back in.
 *
 * <p>B5: also leads MOVED into those lists (a move keeps submitted_at, and a bulk move used to wait
 * for the nightly reconcile). A moved row is enrolled unless it already has a membership in an engine
 * that targets its new list; one it left in another engine does not stop it joining this one.
 *
 * <p>The cursors live in memory, so after a restart both reads look back a day: rows already enrolled
 * are skipped, so nothing joins twice, and leads that arrived during a deploy are not lost.
 */
@Component
@Slf4j
@RequiredArgsConstructor
public class EngagementIntakeSweepJob {

    static final Duration FIRST_LOOKBACK = Duration.ofHours(24);
    private static final Duration OVERLAP = Duration.ofMinutes(2);
    /** Moved rows read per run; a bigger bulk move carries on at the next run from where this one stopped. */
    static final int MOVED_PAGE = 1000;
    /** A bulk move is one transaction: its events can commit minutes after their created_at. */
    static final Duration MOVE_OVERLAP = Duration.ofMinutes(30);

    private final EngagementEngineRepository engineRepository;
    private final EngagementMemberRepository memberRepository;
    private final EngagementReadDao dao;
    private final EngagementEngineService engineService;
    private final ObjectMapper objectMapper = new ObjectMapper();

    private final AtomicReference<Instant> lastRunStart = new AtomicReference<>();
    private final AtomicReference<MoveCursor> moveCursor = new AtomicReference<>();

    @Scheduled(fixedDelayString = "${engagement.intake.delay-ms:60000}",
            initialDelayString = "${engagement.intake.initial-delay-ms:45000}")
    @SchedulerLock(name = "EngagementIntakeSweep", lockAtMostFor = "PT5M", lockAtLeastFor = "PT10S")
    public void sweep() {
        Instant now = Instant.now();
        Instant previous = lastRunStart.get();
        Instant since = previous != null ? previous.minus(OVERLAP) : now.minus(FIRST_LOOKBACK);
        try {
            Set<String> lists = new LinkedHashSet<>();
            Map<String, Set<String>> enginesByList = new HashMap<>();
            for (String instituteId : memberRepository.institutesWithLiveEngines()) {
                for (EngagementEngine e : engineRepository.findByInstituteIdOrderByCreatedAtDesc(instituteId)) {
                    if (e.isSystemManaged()) continue;
                    if (!"ACTIVE".equals(e.getStatus()) && !"DRY_RUN".equals(e.getStatus())) continue;
                    for (String list : audienceIds(e.getAudience())) {
                        lists.add(list);
                        enginesByList.computeIfAbsent(list, k -> new HashSet<>()).add(e.getId());
                    }
                }
            }
            int joined = 0;
            List<Object[]> leads = dao.leadsSubmittedSince(lists, since);
            if (!leads.isEmpty()) {
                Set<String> already = new HashSet<>(memberRepository.responsesWithMembership(
                        leads.stream().map(r -> (String) r[0]).toList()));
                for (Object[] r : leads) {
                    String responseId = (String) r[0];
                    if (already.contains(responseId)) continue;
                    try {
                        joined += engineService.enrollNewLead((String) r[2], (String) r[1], responseId, (String) r[3]);
                    } catch (Exception ex) {
                        log.warn("Intake: lead {} not enrolled: {}", responseId, ex.getMessage());
                    }
                }
            }
            joined += sweepMoved(lists, enginesByList, now);
            if (joined > 0) log.info("Intake sweep: {} new lead membership(s) across {} list(s)", joined, lists.size());
            lastRunStart.set(now);
        } catch (Exception e) {
            // Keep the old cursor: the next run re-reads this window.
            log.warn("Intake sweep failed: {}", e.getMessage());
        }
    }

    /** Where the moved-lead read resumes: the last event read, or a time with an empty id. */
    record MoveCursor(Instant at, String afterId) {}

    /**
     * Leads moved into a targeted list since the move cursor. Its own cursor, so a failure here re-reads
     * its window without holding back new submissions. A full page resumes right after its last event;
     * otherwise the next run re-reads the last MOVE_OVERLAP, so a long bulk move that commits after a
     * run has looked is still seen (rows already enrolled are skipped).
     */
    int sweepMoved(Set<String> lists, Map<String, Set<String>> enginesByList, Instant now) {
        MoveCursor cursor = moveCursor.get();
        if (cursor == null) cursor = new MoveCursor(now.minus(FIRST_LOOKBACK), "");
        List<Object[]> moved;
        try {
            moved = dao.leadsMovedSince(lists, cursor.at(), cursor.afterId(), MOVED_PAGE);
        } catch (Exception e) {
            log.warn("Intake sweep: moved leads not read: {}", e.getMessage());
            return 0;
        }
        int joined = 0;
        if (!moved.isEmpty()) {
            Map<String, Set<String>> enginesOfRow = new HashMap<>();
            for (Object[] m : memberRepository.membershipsOfResponses(moved.stream().map(r -> (String) r[0]).toList())) {
                enginesOfRow.computeIfAbsent((String) m[0], k -> new HashSet<>()).add((String) m[1]);
            }
            for (Object[] r : moved) {
                String responseId = (String) r[0];
                Set<String> targeting = enginesByList.getOrDefault((String) r[1], Set.of());
                Set<String> holding = enginesOfRow.getOrDefault(responseId, Set.of());
                if (holding.stream().anyMatch(targeting::contains)) continue;
                try {
                    joined += engineService.enrollMovedLead((String) r[2], (String) r[1], responseId, (String) r[3]);
                } catch (Exception ex) {
                    log.warn("Intake: moved lead {} not enrolled: {}", responseId, ex.getMessage());
                }
            }
        }
        MoveCursor next = new MoveCursor(now.minus(MOVE_OVERLAP), "");
        if (moved.size() >= MOVED_PAGE) {
            Object[] last = moved.get(moved.size() - 1);
            Instant lastAt = toInstant(last[4]);
            if (lastAt != null && last[5] != null) next = new MoveCursor(lastAt, (String) last[5]);
        } else if (next.at().isBefore(cursor.at())) {
            next = cursor; // never step back behind where a full page left off
        }
        moveCursor.set(next);
        return joined;
    }

    private static Instant toInstant(Object v) {
        if (v instanceof java.sql.Timestamp t) return t.toInstant();
        if (v instanceof Instant i) return i;
        if (v instanceof java.time.OffsetDateTime o) return o.toInstant();
        if (v instanceof java.time.LocalDateTime l) return l.toInstant(java.time.ZoneOffset.UTC);
        return null;
    }

    Set<String> audienceIds(String audienceJson) {
        Set<String> ids = new LinkedHashSet<>();
        try {
            JsonNode arr = objectMapper.readTree(audienceJson == null ? "[]" : audienceJson);
            for (JsonNode sel : arr) {
                if ("AUDIENCE".equals(sel.path("type").asText()) && !sel.path("id").asText("").isBlank()) {
                    ids.add(sel.path("id").asText());
                }
            }
        } catch (Exception ignored) {
            // an unreadable audience targets no list
        }
        return ids;
    }
}
