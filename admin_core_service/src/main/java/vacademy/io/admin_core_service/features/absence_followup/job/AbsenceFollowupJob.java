package vacademy.io.admin_core_service.features.absence_followup.job;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import vacademy.io.admin_core_service.features.absence_followup.service.AbsenceFollowupService;

import java.time.LocalTime;

/**
 * Every 5 minutes: the pre-class reminders and staff alerts (so they land close to "N minutes before").
 * Every 15 minutes: the count of missed classes (a class is judged once its attendance is in).
 * One replica runs it (ShedLock). With no institute on the feature this is one query.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class AbsenceFollowupJob {

    private final AbsenceFollowupService service;

    @Scheduled(cron = "0 2/5 * * * ?")
    @SchedulerLock(name = "AbsenceFollowupJob", lockAtMostFor = "PT4M", lockAtLeastFor = "PT30S")
    public void run() {
        boolean count = LocalTime.now().getMinute() % 15 < 5;
        for (AbsenceFollowupService.InstituteRow inst : service.enabledInstitutes()) {
            if (count) {
                try {
                    service.evaluate(inst, false);
                } catch (Exception e) {
                    log.error("[absence] count failed for institute {}: {}", inst.id(), e.getMessage(), e);
                }
            }
            try {
                service.sweep(inst);
            } catch (Exception e) {
                log.error("[absence] pre-class step failed for institute {}: {}", inst.id(), e.getMessage(), e);
            }
        }
    }
}
