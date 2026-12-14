package vacademy.io.admin_core_service.features.syllabus.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import vacademy.io.admin_core_service.features.journey_status.service.JourneyStatusChangedEvent;

/**
 * Opens a syllabus "Return check" when a student comes back from a temporary break to an active
 * status. A journey pause (and Suspended) returns through Re-entry instead, so it opens nothing.
 * Never breaks the status change: any failure is logged.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ReturnCheckListener {

    private final LearnerCoverageService coverage;

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void on(JourneyStatusChangedEvent e) {
        if (!"BREAK".equals(e.fromKind()) || "journey_pause".equals(e.fromKey()) || !"ACTIVE".equals(e.toKind())) return;
        try {
            coverage.openReturnCheck(e.instituteId(), e.packageSessionId(), e.userId());
        } catch (Exception ex) {
            log.warn("[syllabus] return check not opened for {} in {}: {}", e.userId(), e.packageSessionId(), ex.getMessage());
        }
    }
}
