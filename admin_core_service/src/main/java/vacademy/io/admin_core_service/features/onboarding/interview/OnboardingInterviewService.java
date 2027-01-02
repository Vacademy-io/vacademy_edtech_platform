package vacademy.io.admin_core_service.features.onboarding.interview;

import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.StringUtils;
import vacademy.io.admin_core_service.features.auth_service.service.AuthService;
import vacademy.io.admin_core_service.features.booking.dto.PublicBookingDTOs;
import vacademy.io.admin_core_service.features.booking.entity.BookingInstance;
import vacademy.io.admin_core_service.features.booking.entity.BookingPage;
import vacademy.io.admin_core_service.features.booking.service.PublicBookingService;
import vacademy.io.admin_core_service.features.notification_service.service.NotificationService;
import vacademy.io.admin_core_service.features.onboarding.entity.OnboardingInstance;
import vacademy.io.admin_core_service.features.onboarding.entity.OnboardingStep;
import vacademy.io.admin_core_service.features.onboarding.entity.OnboardingStepInstance;
import vacademy.io.admin_core_service.features.onboarding.enums.OnboardingStepInstanceStatus;
import vacademy.io.admin_core_service.features.onboarding.enums.OnboardingStepTypeEnum;
import vacademy.io.admin_core_service.features.onboarding.repository.OnboardingInstanceRepository;
import vacademy.io.admin_core_service.features.onboarding.repository.OnboardingStepInstanceRepository;
import vacademy.io.admin_core_service.features.onboarding.repository.OnboardingStepRepository;
import vacademy.io.admin_core_service.features.onboarding.steptype.StepData;
import vacademy.io.common.auth.dto.UserDTO;
import vacademy.io.common.exceptions.ConflictException;
import vacademy.io.common.exceptions.InvalidRequestException;
import vacademy.io.common.exceptions.ResourceNotFoundException;

import java.time.DateTimeException;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;

/** Finding, setting and moving the time of an interview. The decision goes through completing the step. */
@Slf4j
@Service
@RequiredArgsConstructor
public class OnboardingInterviewService {

    private static final String TO_BOOK = "TO_BOOK";
    private static final String SCHEDULED = "SCHEDULED";
    private static final String AWAITING_DECISION = "AWAITING_DECISION";
    private static final String DECIDED = "DECIDED";
    private static final String DEFAULT_ZONE = "Asia/Kolkata";

    private final InterviewBookings bookings;
    private final PublicBookingService publicBookingService;
    private final AuthService authService;
    private final NotificationService notificationService;
    private final OnboardingStepInstanceRepository stepInstanceRepository;
    private final OnboardingInstanceRepository instanceRepository;
    private final OnboardingStepRepository stepRepository;
    private final ApplicationEventPublisher eventPublisher;
    private final PlatformTransactionManager transactionManager;

    public PublicBookingDTOs.SlotsResponseDTO slots(String stepInstanceId, String from, String to, String timezone) {
        Interview interview = load(stepInstanceId, false);
        BookingPage page = requirePage(interview);
        return publicBookingService.getSlots(page.getInstituteId(), page.getSlug(), from, to, timezone, null);
    }

    /** Books the slot, or moves the meeting there if there is one still ahead. */
    public void book(String stepInstanceId, InterviewTimeRequest request) {
        Interview interview = load(stepInstanceId, true);
        BookingPage page = requirePage(interview);
        if (request == null || !StringUtils.hasText(request.startTime())) throw new InvalidRequestException("Choose a time.");
        String before = StepData.text(interview.data(), InterviewData.BOOKING);
        Optional<BookingInstance> ahead = bookings.current(before).filter(InterviewBookings::ahead);

        BookingInstance booked;
        if (ahead.isPresent()) {
            PublicBookingDTOs.PublicRescheduleRequestDTO move = new PublicBookingDTOs.PublicRescheduleRequestDTO();
            move.setStartTime(request.startTime());
            move.setInviteeTimezone(request.timezone());
            booked = publicBookingService.rescheduleInstance(ahead.get(), move);
        } else {
            booked = publicBookingService.bookForPerson(page, request.startTime(), request.timezone(), person(interview));
        }
        // Two people choosing a time at once: the second one's meeting is called off again.
        boolean kept = change(stepInstanceId, (si, data) -> {
            if (!Objects.equals(before, StepData.text(data, InterviewData.BOOKING))) return false;
            InterviewData.clearTime(data);
            data.put(InterviewData.BOOKING, booked.getId());
            si.setDueAt(booked.getScheduledEndUtc());
            return true;
        });
        if (!kept) {
            eventPublisher.publishEvent(new InterviewCalledOff(booked.getId()));
            throw new ConflictException("This interview was changed by someone else just now. Please look again.");
        }
    }

    /** A time agreed by phone, or an interview without a booking page. */
    public void setTime(String stepInstanceId, InterviewTimeRequest request) {
        Interview interview = load(stepInstanceId, true);
        Date at;
        try {
            at = Date.from(OffsetDateTime.parse(request.startTime()).toInstant());
        } catch (DateTimeException | NullPointerException e) {
            throw new InvalidRequestException("Choose a date and time.");
        }
        String link = StringUtils.hasText(request.link()) ? request.link().trim() : null;
        if (link != null && !link.matches("(?i)https?://\\S{3,1000}")) {
            throw new InvalidRequestException("The meeting link must start with https://");
        }
        String place = StepData.note(request.place());
        boolean changed = change(stepInstanceId, (si, data) -> {
            callOff(data);
            InterviewData.clearTime(data);
            data.put(InterviewData.AT, at.getTime());
            if (place != null) data.put(InterviewData.PLACE, place);
            if (link != null) data.put(InterviewData.LINK, link);
            si.setDueAt(at);
            return true;
        });
        if (changed && at.after(new Date())) tell(interview, at, place, request.timezone());
    }

    /** Takes the time away, so another can be picked. */
    public void cancelTime(String stepInstanceId) {
        load(stepInstanceId, true);
        change(stepInstanceId, (si, data) -> {
            callOff(data);
            InterviewData.clearTime(data);
            return true;
        });
    }

    /** The due date follows a meeting that was moved from the invite. Never throws. */
    public void refresh(String stepInstanceId) {
        try {
            OnboardingStepInstance si = stepInstanceRepository.findById(stepInstanceId).orElse(null);
            if (si == null || !isOpen(si)) return;
            BookingInstance booking = bookings.current(StepData.text(StepData.read(si), InterviewData.BOOKING)).orElse(null);
            if (booking == null || (si.getDueAt() != null
                    && si.getDueAt().getTime() == booking.getScheduledEndUtc().getTime())) return;
            change(stepInstanceId, (open, data) -> {
                open.setDueAt(booking.getScheduledEndUtc());
                return true;
            });
        } catch (Exception e) {
            log.warn("onboarding.interview_refresh_failed stepInstanceId={}: {}", stepInstanceId, e.getMessage());
        }
    }

    public OnboardingInterviewDTO view(String stepInstanceId, boolean staff, boolean canEdit) {
        Interview interview = load(stepInstanceId, false);
        ObjectNode data = interview.data();
        BookingPage page = bookings.page(interview.config(), interview.instance().getInstituteId()).orElse(null);
        BookingInstance booking = bookings.current(StepData.text(data, InterviewData.BOOKING)).orElse(null);
        Date start = booking != null ? booking.getScheduledStartUtc() : InterviewData.at(data);
        String place = StepData.text(data, InterviewData.PLACE);
        String link = booking != null ? booking.getMeetLink() : StepData.text(data, InterviewData.LINK);
        OnboardingInterviewDTO dto = OnboardingInterviewDTO.builder()
                .stepInstanceId(stepInstanceId)
                .title(interview.step().getStepName())
                .state(!isOpen(interview.si()) ? DECIDED : start == null ? TO_BOOK
                        : start.after(new Date()) ? SCHEDULED : AWAITING_DECISION)
                .instructions(interview.config().instructions())
                .canPickTime(page != null)
                .durationMinutes(page == null ? null : page.getDurationMinutes())
                .timezone(page == null ? null : page.getTimezone())
                .bookingHorizonDays(page == null ? null : page.getBookingHorizonDays())
                .startsAt(start)
                .endsAt(booking == null ? null : booking.getScheduledEndUtc())
                .awaitingApproval(booking != null && "PENDING".equals(booking.getStatus()))
                .place(place != null ? place : link == null ? interview.config().place() : null)
                .link(link)
                .hostName(booking == null ? null : name(booking.getHostUserId()))
                .canEdit(canEdit)
                .build();
        if (staff) {
            dto.setScore(StepData.number(data, InterviewData.SCORE));
            dto.setMaxScore(interview.config().maxScore());
            dto.setNote(StepData.text(data, InterviewData.NOTE));
        }
        return dto;
    }

    private void tell(Interview interview, Date at, String place, String timezone) {
        try {
            ZoneId zone;
            try {
                zone = ZoneId.of(timezone);
            } catch (DateTimeException | NullPointerException e) {
                zone = ZoneId.of(DEFAULT_ZONE);
            }
            String when = DateTimeFormatter.ofPattern("EEE d MMM 'at' h:mm a", Locale.ENGLISH)
                    .format(ZonedDateTime.ofInstant(at.toInstant(), zone)) + " (" + zone.getId() + ")";
            notificationService.createSystemAlertAnnouncement(interview.instance().getInstituteId(), List.of(interview.userId()),
                    interview.step().getStepName(), "Your interview is on " + when + (place == null ? "." : ", " + place + "."),
                    "SYSTEM", "Onboarding", "ADMIN", null);
        } catch (Exception e) {
            log.warn("onboarding.interview_alert_failed stepInstanceId={}: {}", interview.si().getId(), e.getMessage());
        }
    }

    private void callOff(ObjectNode data) {
        String bookingId = StepData.text(data, InterviewData.BOOKING);
        if (bookingId != null) eventPublisher.publishEvent(new InterviewCalledOff(bookingId));
    }

    private interface Change {
        boolean apply(OnboardingStepInstance stepInstance, ObjectNode data);
    }

    /** False when the step was finished meanwhile or the change declined. */
    private boolean change(String stepInstanceId, Change change) {
        return Boolean.TRUE.equals(new TransactionTemplate(transactionManager).execute(tx -> {
            OnboardingStepInstance si = stepInstanceRepository.findByIdForUpdate(stepInstanceId).orElse(null);
            if (si == null || !isOpen(si)) return false;
            ObjectNode data = StepData.read(si);
            if (!change.apply(si, data)) return false;
            StepData.write(si, data);
            stepInstanceRepository.save(si);
            return true;
        }));
    }

    private record Interview(OnboardingStepInstance si, OnboardingInstance instance, OnboardingStep step,
                             InterviewStepConfig config, ObjectNode data) {
        String userId() {
            return instance.getEffectiveSubjectUserId();
        }
    }

    private Interview load(String stepInstanceId, boolean mustBeOpen) {
        OnboardingStepInstance si = stepInstanceRepository.findById(stepInstanceId)
                .orElseThrow(() -> new ResourceNotFoundException("Onboarding step not found"));
        OnboardingStep step = stepRepository.findById(si.getStepId())
                .orElseThrow(() -> new ResourceNotFoundException("Onboarding step not found"));
        if (!OnboardingStepTypeEnum.INTERVIEW.name().equalsIgnoreCase(step.getStepType())) {
            throw new InvalidRequestException("This is not an interview step.");
        }
        if (mustBeOpen && !isOpen(si)) throw new InvalidRequestException("This step is not open.");
        OnboardingInstance instance = instanceRepository.findById(si.getOnboardingInstanceId())
                .orElseThrow(() -> new ResourceNotFoundException("Onboarding not found"));
        return new Interview(si, instance, step, InterviewStepConfig.of(step), StepData.read(si));
    }

    private BookingPage requirePage(Interview interview) {
        return bookings.page(interview.config(), interview.instance().getInstituteId())
                .orElseThrow(() -> new InvalidRequestException("Times cannot be picked for this interview. The institute will set one."));
    }

    private UserDTO person(Interview interview) {
        return authService.getUsersFromAuthServiceByUserIds(new ArrayList<>(List.of(interview.userId()))).stream()
                .findFirst().orElseThrow(() -> new ResourceNotFoundException("Person not found"));
    }

    private String name(String userId) {
        try {
            return authService.getUsersFromAuthServiceByUserIds(new ArrayList<>(List.of(userId))).stream()
                    .findFirst().map(UserDTO::getFullName).orElse(null);
        } catch (Exception e) {
            return null;
        }
    }

    private static boolean isOpen(OnboardingStepInstance si) {
        return OnboardingStepInstanceStatus.IN_PROGRESS.name().equals(si.getStatus());
    }
}
