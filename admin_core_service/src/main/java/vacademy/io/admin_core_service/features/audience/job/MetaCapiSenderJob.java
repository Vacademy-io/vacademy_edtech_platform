package vacademy.io.admin_core_service.features.audience.job;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import vacademy.io.admin_core_service.features.audience.service.MetaCapiSenderService;
import vacademy.io.common.logging.SentryLogger;

import java.util.Map;

/**
 * Sends Meta lead stages to the Conversions API every 15 minutes (Meta needs at least
 * one upload a day). Reads lead_status_history rather than hooking every status-change
 * path, so manual, bulk, workflow and mirrored changes are all covered, and a status
 * change never waits on Meta. One pod at a time via ShedLock. Each run is capped by
 * meta.capi.max-events-per-run and HTTP timeouts so it holds a shared scheduler thread
 * only briefly.
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class MetaCapiSenderJob {

    private final MetaCapiSenderService senderService;

    @Value("${meta.capi.enabled:true}")
    private boolean enabled;

    @Scheduled(cron = "${meta.capi.cron:0 */15 * * * ?}")
    @SchedulerLock(name = "MetaCapiSenderJob", lockAtMostFor = "PT14M", lockAtLeastFor = "PT30S")
    public void sendPendingEvents() {
        if (!enabled) return;
        try {
            senderService.runOnce();
        } catch (Exception e) {
            log.error("MetaCapiSenderJob: run failed", e);
            SentryLogger.logWarning("Meta CAPI sender run failed: " + e.getMessage(),
                    Map.of("feature", "meta_capi", "issue", "run_failed"));
        }
    }
}
