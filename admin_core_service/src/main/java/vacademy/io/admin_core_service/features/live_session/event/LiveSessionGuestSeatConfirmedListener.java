package vacademy.io.admin_core_service.features.live_session.event;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import vacademy.io.admin_core_service.features.live_session.scheduler.LiveSessionNotificationProcessor;

/**
 * Sends the registration confirmation once a registrant's seat is confirmed.
 *
 * <p>Runs only after the registering (or paying) transaction commits, so a rolled-back
 * registration never gets a message, and off the request thread, so a slow mail or WhatsApp
 * provider never delays the registration response or a payment webhook. It uses the app's
 * default executor ({@code taskExecutor}: bounded, caller-runs when full, so nothing is
 * dropped) rather than {@code workflowTaskExecutor}, whose small queue rejects work and is
 * shared with lead capture and registration workflows during a webinar burst.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class LiveSessionGuestSeatConfirmedListener {

    private final LiveSessionNotificationProcessor notificationProcessor;

    @Async("taskExecutor")
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onSeatConfirmed(LiveSessionGuestSeatConfirmedEvent event) {
        try {
            notificationProcessor.sendRegistrationConfirmation(event.registrationId());
        } catch (Exception e) {
            log.warn("Registration confirmation failed for registration {}: {}",
                    event.registrationId(), e.getMessage(), e);
        }
    }
}
