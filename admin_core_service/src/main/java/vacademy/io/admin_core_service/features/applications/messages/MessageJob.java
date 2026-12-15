package vacademy.io.admin_core_service.features.applications.messages;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;

/** Every ten minutes, for the processes that have a message switched on. Off with admission.messages.enabled=false. */
@Slf4j
@Component
@RequiredArgsConstructor
public class MessageJob {

    private static final Duration LONGEST = Duration.ofMinutes(8);

    private final MessagePlanRepository plans;
    private final MessageRunner runner;

    @Value("${admission.messages.enabled:true}")
    private boolean enabled;

    @Scheduled(cron = "${admission.messages.cron:30 */10 * * * *}")
    @SchedulerLock(name = "AdmissionMessageJob", lockAtMostFor = "PT15M", lockAtLeastFor = "PT1M")
    public void run() {
        if (!enabled) return;
        Instant end = Instant.now().plus(LONGEST);
        for (MessagePlan plan : plans.findSending()) {
            if (Instant.now().isAfter(end)) return;
            try {
                runner.run(plan, Instant.now());
            } catch (Exception e) {
                log.error("admission_messages.run_failed flowId={}", plan.getFlowId(), e);
            }
        }
    }
}
