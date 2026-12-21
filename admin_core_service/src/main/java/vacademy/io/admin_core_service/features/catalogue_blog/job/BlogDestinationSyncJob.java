package vacademy.io.admin_core_service.features.catalogue_blog.job;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import vacademy.io.admin_core_service.features.catalogue_blog.entity.CatalogueBlogDestination;
import vacademy.io.admin_core_service.features.catalogue_blog.service.BlogDestinationService;

import java.time.Instant;

/**
 * Every minute: rebuilds the external blog websites that are due, i.e. a post
 * changed at least a minute ago (so a run of edits is one rebuild) or a
 * scheduled post has just reached its publish time. One replica runs it
 * (ShedLock). With no website waiting this is one indexed query.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class BlogDestinationSyncJob {

    /** How long after the first change the site is rebuilt. */
    static final long QUIET_SECONDS = 60;

    private final BlogDestinationService service;

    @Scheduled(cron = "30 * * * * ?")
    @SchedulerLock(name = "BlogDestinationSyncJob", lockAtMostFor = "PT5M", lockAtLeastFor = "PT20S")
    public void run() {
        for (CatalogueBlogDestination d : service.due(Instant.now(), QUIET_SECONDS)) {
            try {
                service.sync(d, d.getPendingSince() != null ? "POST_CHANGED" : "SCHEDULED_POST");
            } catch (Exception e) {
                log.error("[blog-destination] rebuild of {} failed: {}", d.getId(), e.getMessage(), e);
            }
        }
    }
}
