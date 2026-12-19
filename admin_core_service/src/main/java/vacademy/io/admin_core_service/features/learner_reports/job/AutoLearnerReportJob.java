package vacademy.io.admin_core_service.features.learner_reports.job;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import vacademy.io.admin_core_service.features.learner_reports.service.AutoLearnerReportService;

import java.time.Instant;

/**
 * Hourly tick for the automatic learner and parent reports. Hourly because each institute sends
 * at its own local hour; the lock keeps it to one server, and report_run to one send per batch.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class AutoLearnerReportJob {

    private final AutoLearnerReportService service;

    @Scheduled(cron = "0 10 * * * ?")
    @SchedulerLock(name = "AutoLearnerReportTick", lockAtMostFor = "PT55M", lockAtLeastFor = "PT30S")
    public void tick() {
        try {
            service.sendDue(Instant.now());
        } catch (Exception e) {
            log.error("[auto-report] tick failed", e);
        }
    }
}
