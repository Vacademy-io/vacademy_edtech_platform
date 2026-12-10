package vacademy.io.admin_core_service.features.learner_reports.service;

import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;

/**
 * Sends a large batch report after the request has returned: one PDF and one message per parent
 * takes longer than the request may stay open. A separate bean so that {@code @Async} applies.
 */
@Slf4j
@Component
public class BatchReportSendRunner {

    @Async
    public void run(String batchId, Runnable send) {
        try {
            send.run();
        } catch (Exception e) {
            log.error("[batch-summary] background send for batch {} failed", batchId, e);
        }
    }
}
