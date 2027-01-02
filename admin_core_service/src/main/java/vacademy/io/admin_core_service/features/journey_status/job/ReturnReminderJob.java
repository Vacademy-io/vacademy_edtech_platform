package vacademy.io.admin_core_service.features.journey_status.job;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import vacademy.io.admin_core_service.features.journey_status.service.ReturnReminderService;

/**
 * Return reminders (see {@link ReturnReminderService}). Hourly, so each institute is handled from
 * its own 09:00; every learner and return date goes out once (return_reminder_log). One replica runs
 * it (ShedLock). With no institute on the rule this is a single query an hour.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ReturnReminderJob {

    private final ReturnReminderService service;

    @Scheduled(cron = "0 25 * * * ?")
    @SchedulerLock(name = "ReturnReminderJob", lockAtMostFor = "PT50M", lockAtLeastFor = "PT1M")
    public void run() {
        try {
            int n = service.run();
            if (n > 0) log.info("[return-reminder] {} return(s) handled", n);
        } catch (Exception e) {
            log.error("[return-reminder] run failed", e);
        }
    }
}
