package vacademy.io.admin_core_service.features.live_session.autoextend;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.LocalDate;

/**
 * Every hour, so a class is topped up soon after the setting is switched on. Most runs find nothing:
 * a class needs one new date a week. With no institute on the setting this is one query.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class WeeklyClassExtensionJob {

    private final WeeklyClassExtensionService service;

    @Scheduled(cron = "${weekly.class.extension.cron:0 40 * * * ?}")
    @SchedulerLock(name = "WeeklyClassExtension", lockAtMostFor = "PT50M", lockAtLeastFor = "PT1M")
    public void run() {
        for (WeeklyClassExtensionService.Institute institute : service.enabledInstitutes()) {
            try {
                service.extend(institute, LocalDate.now());
            } catch (Exception e) {
                log.error("[weekly-classes] failed for institute {}: {}", institute.id(), e.getMessage(), e);
            }
        }
    }
}
