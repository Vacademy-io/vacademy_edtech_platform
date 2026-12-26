package vacademy.io.admin_core_service.features.audience.service;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import lombok.extern.slf4j.Slf4j;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Lazy;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import vacademy.io.admin_core_service.features.timeline.entity.TimelineEvent;
import vacademy.io.admin_core_service.features.timeline.service.TimelineEventHook;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * P12: keeps lead scores current. The score was computed when the lead arrived and again only by hand,
 * so recency stayed at 100 for ever and a lead who wrote back or enquired again kept its first score.
 * <ul>
 *   <li>After a lead action (a re-enquiry, a callback request, a payment: LeadEngagementSignals) the
 *       lead's score is recalculated within a few minutes. The timeline hook only notes the lead row;
 *       the work runs here, outside the writer's transaction.</li>
 *   <li>Nightly, leads that arrived in the last {@code recencyDays} days and leads that wrote to the
 *       institute in the last day are recalculated, oldest calculation first, at most {@code nightlyLimit}.
 *       That is what makes recency decay.</li>
 * </ul>
 * Recalculations are quiet: the journey shows a score line only when the tier changes.
 */
@Component
@Slf4j
public class LeadScoreRefreshJob implements TimelineEventHook {

    /** Lead rows waiting for a recalculation on this pod. A restart loses them; the nightly pass is the net. */
    private final Set<String> dirty = ConcurrentHashMap.newKeySet();
    static final int MAX_DIRTY = 20_000;

    @Autowired
    @Lazy
    private LeadScoringService scoring;

    @PersistenceContext
    private EntityManager em;

    @Value("${lead-score.refresh.enabled:true}")
    private boolean enabled = true;

    @Value("${lead-score.refresh.recency-days:45}")
    private int recencyDays = 45;

    @Value("${lead-score.refresh.nightly-limit:3000}")
    private int nightlyLimit = 3000;

    @Override
    public void onEventSaved(TimelineEvent e) {
        if (e == null || e.getActionType() == null || !LeadEngagementSignals.LEAD_ACTIONS.contains(e.getActionType())) {
            return;
        }
        String type = e.getType() == null ? "" : e.getType();
        if (("AUDIENCE_RESPONSE".equals(type) || "LEAD".equals(type)) && e.getTypeId() != null
                && dirty.size() < MAX_DIRTY) {
            dirty.add(e.getTypeId());
        }
    }

    /** The leads that did something since the last run. */
    @Scheduled(fixedDelayString = "${lead-score.refresh.delay-ms:180000}", initialDelay = 120_000)
    public void refreshDirty() {
        if (!enabled || dirty.isEmpty()) return;
        List<String> ids = new ArrayList<>(dirty);
        ids.forEach(dirty::remove);
        recalculate(ids);
    }

    /** Recency decay, and the leads that wrote in yesterday. 21:15 UTC is 02:45 IST. */
    @Scheduled(cron = "${lead-score.refresh.nightly-cron:0 15 21 * * *}", zone = "UTC")
    @SchedulerLock(name = "LeadScoreNightlyRefresh", lockAtMostFor = "PT2H", lockAtLeastFor = "PT5M")
    public void nightly() {
        if (!enabled) return;
        List<String> ids = nightlyCandidates();
        log.info("Lead score nightly refresh: {} lead(s)", ids.size());
        recalculate(ids);
    }

    List<String> nightlyCandidates() {
        Set<String> out = new LinkedHashSet<>();
        try {
            @SuppressWarnings("unchecked")
            List<Object> recent = em.createNativeQuery("""
                    SELECT ls.audience_response_id FROM lead_score ls
                      JOIN audience_response ar ON ar.id = ls.audience_response_id
                     WHERE COALESCE(ls.is_manual_override, false) = false
                       AND ls.last_calculated_at < now() - interval '20 hours'
                       AND ar.submitted_at > now() - make_interval(days => :days)
                       AND COALESCE(ar.audience_status, 'ACTIVE') = 'ACTIVE'
                     ORDER BY ls.last_calculated_at
                     LIMIT :lim
                    """)
                    .setParameter("days", recencyDays)
                    .setParameter("lim", nightlyLimit)
                    .getResultList();
            recent.forEach(r -> out.add(r.toString()));
            @SuppressWarnings("unchecked")
            List<Object> wrote = em.createNativeQuery("""
                    SELECT DISTINCT m.audience_response_id FROM engagement_action a
                      JOIN engagement_member m ON m.id = a.member_id
                     WHERE a.kind = 'REPLY' AND a.created_at > now() - interval '1 day'
                       AND m.audience_response_id IS NOT NULL
                     LIMIT :lim
                    """)
                    .setParameter("lim", nightlyLimit)
                    .getResultList();
            wrote.forEach(r -> out.add(r.toString()));
        } catch (Exception e) {
            log.warn("Lead score nightly refresh: candidates not read: {}", e.getMessage());
        }
        return new ArrayList<>(out);
    }

    private void recalculate(List<String> ids) {
        int failed = 0;
        for (String id : ids) {
            try {
                scoring.recalculateQuietly(id);
            } catch (Exception e) {
                failed++;
                log.debug("Lead score refresh for {} failed: {}", id, e.getMessage());
            }
        }
        if (failed > 0) log.warn("Lead score refresh: {} of {} lead(s) failed", failed, ids.size());
    }

    int dirtyCount() {
        return dirty.size();
    }
}
