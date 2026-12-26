package vacademy.io.admin_core_service.features.certificate.job;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import vacademy.io.admin_core_service.features.certificate.service.ScoreCertificateAutoIssueService;

/**
 * Every 15 minutes, issues the certificates that learners have already earned by test
 * marks but have not asked for yet. See {@link ScoreCertificateAutoIssueService}.
 *
 * <p>ShedLock keeps it to one pod at a time. The switch
 * {@code certificate.score-auto-issue.enabled} (default on) turns the whole sweep off
 * without a deploy of code.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ScoreCertificateAutoIssueJob {

    private final ScoreCertificateAutoIssueService autoIssueService;

    @Value("${certificate.score-auto-issue.enabled:true}")
    private boolean enabled;

    @Scheduled(cron = "0 7/15 * * * *", zone = "UTC")
    @SchedulerLock(name = "ScoreCertificateAutoIssueJob", lockAtMostFor = "PT14M", lockAtLeastFor = "PT1M")
    public void run() {
        if (!enabled) {
            return;
        }
        try {
            autoIssueService.runOnce();
        } catch (Exception e) {
            log.warn("Score certificate auto-issue run failed", e);
        }
    }
}
