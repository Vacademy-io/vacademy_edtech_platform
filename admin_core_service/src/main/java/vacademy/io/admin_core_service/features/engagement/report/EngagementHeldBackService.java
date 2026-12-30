package vacademy.io.admin_core_service.features.engagement.report;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vacademy.io.admin_core_service.features.engagement.entity.EngagementEngine;
import vacademy.io.admin_core_service.features.engagement.repository.EngagementEngineRepository;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** The dashboard's Held back view (EngagementHeldBack). Institute admins only (the controller checks). */
@Service
@RequiredArgsConstructor
public class EngagementHeldBackService {

    /** Rows per kind; the counts still cover everything. */
    static final int MAX_ROWS = 300;
    /** How far back a skipped engine call is shown. */
    static final Duration SKIPPED_WINDOW = Duration.ofDays(7);
    static final Set<String> CALL_REASONS = Set.of("CALL_WAITING", "CALL_SKIPPED");

    private final EngagementEngineRepository engineRepository;
    private final EngagementHeldBackDao dao;

    /**
     * @param engineId one engine, or null for all of the institute's live engines
     * @param reason   one reason (a HOLD_* code, CALL_WAITING or CALL_SKIPPED), or null for all
     */
    @Transactional(readOnly = true)
    public EngagementHeldBack build(String instituteId, String engineId, String reason) {
        Instant now = Instant.now();
        List<String> engines = new ArrayList<>();
        for (EngagementEngine e : engineRepository.findByInstituteIdOrderByCreatedAtDesc(instituteId)) {
            if ("ARCHIVED".equals(e.getStatus()) || "DRAFT".equals(e.getStatus())) continue;
            if (engineId != null && !engineId.isBlank() && !engineId.equals(e.getId())) continue;
            engines.add(e.getId());
        }
        Map<String, Long> counts = new LinkedHashMap<>(dao.heldCounts(engines, now));
        List<EngagementHeldBack.Row> waiting = dao.calls(instituteId, engines, true, now, now.minus(SKIPPED_WINDOW), MAX_ROWS);
        List<EngagementHeldBack.Row> skipped = dao.calls(instituteId, engines, false, now, now.minus(SKIPPED_WINDOW), MAX_ROWS);
        counts.put("CALL_WAITING", (long) waiting.size());
        counts.put("CALL_SKIPPED", (long) skipped.size());

        List<EngagementHeldBack.Row> rows = new ArrayList<>();
        boolean wantAll = reason == null || reason.isBlank();
        if (wantAll || !CALL_REASONS.contains(reason)) {
            rows.addAll(dao.held(engines, wantAll ? null : reason, now, MAX_ROWS));
        }
        if (wantAll || "CALL_WAITING".equals(reason)) rows.addAll(waiting);
        if (wantAll || "CALL_SKIPPED".equals(reason)) rows.addAll(skipped);
        long total = counts.values().stream().mapToLong(Long::longValue).sum();
        return new EngagementHeldBack(now, counts, rows, rows.size() < total);
    }
}
