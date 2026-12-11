package vacademy.io.admin_core_service.features.onboarding.interview;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.util.StringUtils;
import vacademy.io.admin_core_service.features.booking.entity.BookingInstance;
import vacademy.io.admin_core_service.features.booking.entity.BookingPage;
import vacademy.io.admin_core_service.features.booking.repository.BookingInstanceRepository;
import vacademy.io.admin_core_service.features.booking.repository.BookingPageRepository;
import vacademy.io.admin_core_service.features.booking.service.PublicBookingService;

import java.util.Date;
import java.util.Optional;

/** The booking page an interview step names, and the meeting someone has on it. */
@Slf4j
@Component
@RequiredArgsConstructor
public class InterviewBookings {

    private static final int MAX_MOVES = 50;

    private final BookingPageRepository pageRepository;
    private final BookingInstanceRepository bookingRepository;
    private final ObjectProvider<PublicBookingService> publicBookingService;

    /** Empty when the step has none, or it was switched off since: staff then set the time by hand. */
    public Optional<BookingPage> page(InterviewStepConfig config, String instituteId) {
        if (!StringUtils.hasText(config.bookingPageId())) return Optional.empty();
        return pageRepository.findById(config.bookingPageId())
                .filter(p -> "ACTIVE".equals(p.getStatus()) && p.getInstituteId().equals(instituteId));
    }

    /** The meeting as it stands: follows moves made from the invite, and is empty once cancelled. */
    public Optional<BookingInstance> current(String bookingId) {
        if (!StringUtils.hasText(bookingId)) return Optional.empty();
        Optional<BookingInstance> booking = bookingRepository.findById(bookingId);
        for (int i = 0; i < MAX_MOVES && booking.isPresent() && "RESCHEDULED".equals(booking.get().getStatus()); i++) {
            booking = bookingRepository.findFirstByRescheduleOfInstanceIdOrderByCreatedAtDesc(booking.get().getId());
        }
        return booking.filter(b -> !"CANCELLED".equals(b.getStatus()) && !"RESCHEDULED".equals(b.getStatus()));
    }

    public static boolean ahead(BookingInstance booking) {
        return booking.getScheduledStartUtc().after(new Date());
    }

    @Async("taskExecutor")
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void on(InterviewCalledOff event) {
        try {
            current(event.bookingId()).filter(InterviewBookings::ahead)
                    .ifPresent(b -> publicBookingService.getObject().cancelInstance(b, "The interview is no longer needed."));
        } catch (Exception e) {
            log.warn("onboarding.interview_cancel_failed bookingId={}: {}", event.bookingId(), e.getMessage());
        }
    }
}
