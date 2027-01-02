package vacademy.io.admin_core_service.features.syllabus.job;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import vacademy.io.admin_core_service.features.syllabus.service.SyllabusAlertService;

/**
 * Daily at 07:30 IST: alerts teachers (and later admins) about units past their planned end that the
 * batch has not completed. One replica runs it (ShedLock). Institutes without syllabus tracking cost
 * one query. Bell alerts only.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class SyllabusAlertJob {

    public static final String LOCK_NAME = "SyllabusAlertJob";

    private final SyllabusAlertService service;

    @Scheduled(cron = "0 0 2 * * ?", zone = "UTC")
    @SchedulerLock(name = LOCK_NAME, lockAtMostFor = "PT50M", lockAtLeastFor = "PT1M")
    public void run() {
        try {
            int[] r = service.run();
            if (r[0] > 0 || r[1] > 0) log.info("[syllabus] unit alerts: {} to teachers, {} to admins", r[0], r[1]);
        } catch (Exception e) {
            log.error("[syllabus] unit alerts failed", e);
        }
    }
}
