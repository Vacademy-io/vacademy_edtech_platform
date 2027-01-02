package vacademy.io.admin_core_service.features.telephony.core;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/**
 * Picks up completed calls whose recording link is stored but whose recording was never
 * saved, and hands them to the normal fetch ladder. MCUBE only: AI calls save their audio
 * through their own path, and the other providers have no known backlog. The live path only fetches when the
 * provider posts its callback, so a call that missed that moment (for example every MCUBE
 * call before WAV recordings were accepted) would otherwise stay without audio for good.
 *
 * <p>Gentle by design: a small batch per run, newest calls first, nothing younger than the
 * live ladder could still be working on, and calls that already used all their fetch rounds
 * are left alone. Several pods run this job, so a transaction-scoped advisory lock lets only
 * one of them pick a batch at a time.
 */
@Component
public class RecordingRetrySweepJob {

    private static final Logger log = LoggerFactory.getLogger(RecordingRetrySweepJob.class);

    /** Calls handed to the fetch ladder per run. */
    private static final int BATCH = 20;
    /** Only calls from the last N days; older recording links are usually gone. */
    private static final int LOOKBACK_DAYS = 30;
    /** Arbitrary constant identifying this job's advisory lock. */
    private static final long LOCK_KEY = 7_204_113_001L;

    @Autowired private RecordingPersistenceService persistence;
    @PersistenceContext private EntityManager entityManager;

    @Scheduled(initialDelayString = "PT3M", fixedDelayString = "PT5M")
    @Transactional
    @SuppressWarnings("unchecked")
    public void sweep() {
        try {
            Boolean locked = (Boolean) entityManager
                    .createNativeQuery("SELECT pg_try_advisory_xact_lock(:k)")
                    .setParameter("k", LOCK_KEY)
                    .getSingleResult();
            if (!Boolean.TRUE.equals(locked)) return;   // another pod is on it

            // updated_at grace: don't race the live ladder (up to ~3 min) of a fresh call.
            List<String> ids = entityManager.createNativeQuery(
                    "SELECT id FROM telephony_call_log "
                    + "WHERE provider_type = 'MCUBE' "
                    + "AND status = 'COMPLETED' "
                    + "AND duration_seconds > 0 "
                    + "AND recording_url IS NOT NULL AND recording_url <> '' "
                    + "AND recording_logged = false "
                    + "AND recording_fetch_attempts < " + RecordingTxOps.MAX_FETCH_ROUNDS + " "
                    + "AND created_at >= now() - interval '" + LOOKBACK_DAYS + " days' "
                    + "AND updated_at < now() - interval '10 minutes' "
                    + "ORDER BY created_at DESC LIMIT " + BATCH)
                    .getResultList();
            if (ids.isEmpty()) return;
            log.info("recording retry sweep: {} call(s) without a saved recording", ids.size());
            for (String id : ids) persistence.persistAsync(id);
        } catch (Exception e) {
            log.error("recording retry sweep failed: {}", e.getMessage());
        }
    }
}
