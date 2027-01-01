package vacademy.io.admin_core_service.features.content_protection;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.Map;

/** Every two minutes, so a new upload is open for a short time at most. See {@link LessonFileProtectionService}. */
@Slf4j
@Component
@RequiredArgsConstructor
public class LessonFileProtectionJob {

    private static final int FILES_PER_RUN = 60;

    private final LessonFileProtectionService service;

    @Scheduled(cron = "30 */2 * * * ?")
    @SchedulerLock(name = "LessonFileProtectionJob", lockAtMostFor = "PT30M", lockAtLeastFor = "PT20S")
    public void run() {
        try {
            Map<String, Integer> counts = service.sweep(FILES_PER_RUN);
            if (!counts.isEmpty()) {
                log.info("[lesson-files] {}", counts);
            }
        } catch (Exception e) {
            log.error("[lesson-files] sweep failed", e);
        }
    }
}
