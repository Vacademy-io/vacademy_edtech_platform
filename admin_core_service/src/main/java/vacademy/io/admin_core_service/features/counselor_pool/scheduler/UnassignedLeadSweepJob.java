package vacademy.io.admin_core_service.features.counselor_pool.scheduler;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import vacademy.io.admin_core_service.features.audience.service.AudienceService;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

/**
 * S7: a lead that arrived when its list's pool had nobody to give it to (a shift-aware pool at night,
 * every counsellor inactive) used to stay unowned: the only signal was one bell to the pool's creator and
 * nothing tried again. Every 15 minutes this gives such leads (from the last 3 days, in lists that assign
 * on intake) to the pool's next counsellor, as soon as one is on shift.
 */
@Component
@Slf4j
@RequiredArgsConstructor
public class UnassignedLeadSweepJob {

    static final Duration LOOK_BACK = Duration.ofDays(3);
    static final int BATCH = 200;

    private final AudienceService audienceService;

    @PersistenceContext
    private EntityManager em;

    /** Master switch. Only lists an engine reads, with "pick up leads with no counsellor" on, are swept. */
    @org.springframework.beans.factory.annotation.Value("${counselor-pool.unassigned-sweep.enabled:true}")
    private boolean enabled;

    @Scheduled(fixedDelayString = "${counselor-pool.unassigned-sweep.delay-ms:900000}")
    @SchedulerLock(name = "UnassignedLeadSweep", lockAtMostFor = "PT10M", lockAtLeastFor = "PT1M")
    public void sweep() {
        if (!enabled) return;
        List<Object[]> leads;
        try {
            leads = unassigned(Instant.now().minus(LOOK_BACK));
        } catch (Exception e) {
            log.warn("Unassigned-lead sweep: lookup failed: {}", e.getMessage());
            return;
        }
        int assigned = 0;
        for (Object[] r : leads) {
            try {
                String who = audienceService.assignFromPoolLater((String) r[0], (String) r[1], (String) r[2],
                        r[3] != null ? r[3].toString() : null);
                if (who != null) assigned++;
            } catch (Exception e) {
                log.warn("Unassigned-lead sweep: lead of user {} not assigned: {}", r[0], e.getMessage());
            }
        }
        if (assigned > 0) log.info("Unassigned-lead sweep: {} of {} lead(s) given to a counsellor", assigned, leads.size());
    }

    /** [user_id, institute_id, audience_id, parent_name] of recent unowned leads in lists that assign on intake. */
    @SuppressWarnings("unchecked")
    List<Object[]> unassigned(Instant since) {
        // Random order: a lead no counsellor can take right now (all off shift) must not hold the batch.
        return em.createNativeQuery("""
                SELECT user_id, institute_id, audience_id, parent_name FROM (
                    SELECT DISTINCT ON (ar.user_id, a.institute_id)
                           ar.user_id, a.institute_id, ar.audience_id, ar.parent_name
                    FROM audience_response ar
                    JOIN counselor_pool_audience cpa ON cpa.audience_id = ar.audience_id AND cpa.assign_on_intake = true
                    JOIN counselor_pool cp ON cp.id = cpa.pool_id AND cp.assignment_mode <> 'MANUAL'
                    JOIN audience a ON a.id = ar.audience_id
                    LEFT JOIN lead_status ls ON ls.id = ar.lead_status_id
                    WHERE ar.user_id IS NOT NULL
                  AND EXISTS (SELECT 1 FROM engagement_engine e
                               WHERE e.institute_id = a.institute_id AND e.status NOT IN ('ARCHIVED', 'DRAFT')
                                 AND e.channels -> 'automations' -> 'sweep' ->> 'on' = 'true'
                                 AND CAST(e.audience AS jsonb) @> jsonb_build_array(
                                         jsonb_build_object('type', 'AUDIENCE', 'id', ar.audience_id)))
                      AND ar.created_at >= :since
                      AND ar.audience_status = 'ACTIVE'
                      AND COALESCE(ls.group_key, '') NOT IN ('CONVERTED', 'LOST', 'NOT_INTERESTED')
                      AND NOT EXISTS (SELECT 1 FROM user_lead_profile p
                                       WHERE p.user_id = ar.user_id AND p.institute_id = a.institute_id
                                         AND p.assigned_counselor_id IS NOT NULL)
                    ORDER BY ar.user_id, a.institute_id, ar.created_at DESC
                ) pending
                ORDER BY random()
                LIMIT :batch
                """)
                .setParameter("since", since)
                .setParameter("batch", BATCH)
                .getResultList();
    }
}
