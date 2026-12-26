package vacademy.io.admin_core_service.features.onboarding.interview;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.transaction.PlatformTransactionManager;
import vacademy.io.admin_core_service.features.auth_service.service.AuthService;
import vacademy.io.admin_core_service.features.booking.entity.BookingInstance;
import vacademy.io.admin_core_service.features.booking.entity.BookingPage;
import vacademy.io.admin_core_service.features.booking.repository.BookingInstanceRepository;
import vacademy.io.admin_core_service.features.booking.repository.BookingPageRepository;
import vacademy.io.admin_core_service.features.booking.service.PublicBookingService;
import vacademy.io.admin_core_service.features.notification_service.service.NotificationService;
import vacademy.io.admin_core_service.features.onboarding.entity.OnboardingInstance;
import vacademy.io.admin_core_service.features.onboarding.entity.OnboardingStep;
import vacademy.io.admin_core_service.features.onboarding.entity.OnboardingStepInstance;
import vacademy.io.admin_core_service.features.onboarding.enums.OnboardingStepInstanceStatus;
import vacademy.io.admin_core_service.features.onboarding.repository.OnboardingInstanceRepository;
import vacademy.io.admin_core_service.features.onboarding.repository.OnboardingStepInstanceRepository;
import vacademy.io.admin_core_service.features.onboarding.repository.OnboardingStepRepository;
import vacademy.io.common.auth.dto.UserDTO;
import vacademy.io.common.exceptions.ConflictException;
import vacademy.io.common.exceptions.ForbiddenException;
import vacademy.io.common.exceptions.InvalidRequestException;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class OnboardingInterviewStepTest {

    private static final String LATER = Instant.now().plusSeconds(86400).toString();

    private final BookingPageRepository pages = mock(BookingPageRepository.class);
    private final BookingInstanceRepository bookingRows = mock(BookingInstanceRepository.class);
    private final PublicBookingService booking = mock(PublicBookingService.class);
    private final AuthService auth = mock(AuthService.class);
    private final NotificationService bell = mock(NotificationService.class);
    private final OnboardingStepInstanceRepository stepInstances = mock(OnboardingStepInstanceRepository.class);
    private final OnboardingInstanceRepository instances = mock(OnboardingInstanceRepository.class);
    private final OnboardingStepRepository steps = mock(OnboardingStepRepository.class);
    private final List<Object> events = new ArrayList<>();
    @SuppressWarnings("unchecked")
    private final InterviewBookings bookings = new InterviewBookings(pages, bookingRows, mock(ObjectProvider.class));
    private final OnboardingInterviewService service = new OnboardingInterviewService(bookings, booking, auth, bell,
            stepInstances, instances, steps, events::add, mock(PlatformTransactionManager.class));
    private final InterviewStepTypeHandler handler = new InterviewStepTypeHandler(bookings, pages, instances, events::add);

    private final BookingPage page = BookingPage.builder().id("p").instituteId("i").hostUserId("host").status("ACTIVE").durationMinutes(30).build();
    private final OnboardingStep step = OnboardingStep.builder().id("st").stepName("Interview").stepType("INTERVIEW")
            .stepTypeConfig("{\"booking_page_id\":\"p\",\"place\":\"Room 4\",\"max_score\":10}").build();
    private final OnboardingStepInstance si = OnboardingStepInstance.builder().id("si").stepId("st")
            .onboardingInstanceId("in").status("IN_PROGRESS").build();

    @BeforeEach
    void setUp() {
        UserDTO person = new UserDTO();
        person.setId("u1");
        when(pages.findById("p")).thenReturn(Optional.of(page));
        when(stepInstances.findById("si")).thenReturn(Optional.of(si));
        when(stepInstances.findByIdForUpdate("si")).thenReturn(Optional.of(si));
        when(steps.findById("st")).thenReturn(Optional.of(step));
        when(instances.findById("in")).thenReturn(Optional.of(
                OnboardingInstance.builder().id("in").instituteId("i").subjectUserId("u1").build()));
        when(auth.getUsersFromAuthServiceByUserIds(any())).thenReturn(List.of(person));
    }

    private BookingInstance meeting(String id, String status, int startsInHours) {
        Instant start = Instant.now().plusSeconds(startsInHours * 3600L);
        BookingInstance b = BookingInstance.builder().id(id).hostUserId("host").status(status)
                .scheduledStartUtc(Timestamp.from(start)).scheduledEndUtc(Timestamp.from(start.plusSeconds(1800))).build();
        when(bookingRows.findById(id)).thenReturn(Optional.of(b));
        return b;
    }

    private InterviewTimeRequest at(String time) {
        return new InterviewTimeRequest(time, "Asia/Kolkata", null, null);
    }

    private String state() {
        return service.view("si", true, true).getState();
    }

    @Test
    void theFamilyBooksThenStaffDecide() {
        assertEquals("host", handler.defaultOwner(step));
        assertTrue(handler.awaitsLearner(si, step));
        BookingInstance b = meeting("b1", "CONFIRMED", 24);
        when(booking.bookForPerson(any(), any(), any(), any())).thenReturn(b);
        service.book("si", at(LATER));
        assertEquals("SCHEDULED", state());
        assertEquals(b.getScheduledEndUtc(), si.getDueAt());
        assertFalse(handler.awaitsLearner(si, step));

        meeting("b1", "CONFIRMED", -2);
        assertEquals("AWAITING_DECISION", state());
        assertEquals(OnboardingStepInstanceStatus.COMPLETED,
                handler.onSubmit(si, step, Map.of("score", "8", "note", "Good"), "ADMIN", "s", true));
        si.setStatus("COMPLETED");
        assertEquals(8.0, service.view("si", true, true).getScore());
        assertNull(service.view("si", false, true).getScore());
        assertNull(service.view("si", false, true).getNote());
        assertEquals("DECIDED", state());
    }

    @Test
    void pickingAgainMovesTheMeetingAndAMissedOneIsBookedAfresh() {
        BookingInstance first = meeting("b1", "CONFIRMED", 24);
        si.setStepData("{\"booking_id\":\"b1\"}");
        BookingInstance moved = meeting("b2", "CONFIRMED", 48);
        when(booking.rescheduleInstance(any(), any())).thenReturn(moved);
        service.book("si", at(LATER));
        verify(booking).rescheduleInstance(same(first), any());
        verify(booking, never()).bookForPerson(any(), any(), any(), any());

        meeting("b2", "CONFIRMED", -1);
        BookingInstance afresh = meeting("b3", "CONFIRMED", 24);
        when(booking.bookForPerson(any(), any(), any(), any())).thenReturn(afresh);
        service.book("si", at(LATER));
        assertTrue(si.getStepData().contains("b3"));
    }

    @Test
    void aMoveFromTheInviteIsFollowedAndACancelledMeetingMeansBookAgain() {
        si.setStepData("{\"booking_id\":\"b1\"}");
        meeting("b1", "RESCHEDULED", 24);
        BookingInstance moved = meeting("b2", "CONFIRMED", 48);
        when(bookingRows.findFirstByRescheduleOfInstanceIdOrderByCreatedAtDesc("b1")).thenReturn(Optional.of(moved));
        service.refresh("si");
        assertEquals(moved.getScheduledEndUtc(), si.getDueAt());
        assertEquals("SCHEDULED", state());
        moved.setStatus("CANCELLED");
        assertEquals("TO_BOOK", state());
        assertTrue(handler.awaitsLearner(si, step));
    }

    @Test
    void twoPeopleBookingAtOnceLeavesOneMeeting() {
        when(booking.bookForPerson(any(), any(), any(), any())).thenAnswer(c -> {
            si.setStepData("{\"booking_id\":\"other\"}");
            return meeting("b9", "CONFIRMED", 24);
        });
        assertThrows(ConflictException.class, () -> service.book("si", at(LATER)));
        assertEquals(List.of(new InterviewCalledOff("b9")), events);
        assertTrue(si.getStepData().contains("other"));
    }

    @Test
    void aTimeSetByHandReplacesTheMeetingAndTellsThePerson() {
        si.setStepData("{\"booking_id\":\"b1\"}");
        service.setTime("si", new InterviewTimeRequest(LATER, null, "Main office", "https://meet.example/x"));
        assertEquals(List.of(new InterviewCalledOff("b1")), events);
        assertEquals("SCHEDULED", state());
        assertEquals("Main office", service.view("si", false, true).getPlace());
        verify(bell).createSystemAlertAnnouncement(any(), any(), any(), any(), any(), any(), any(), any());
        assertThrows(InvalidRequestException.class, () -> service.setTime("si", at("tomorrow")));
        assertThrows(InvalidRequestException.class, () -> service.setTime("si",
                new InterviewTimeRequest(LATER, null, null, "javascript:alert(1)")));
    }

    @Test
    void withoutAWorkingBookingPageStaffSetTheTime() {
        page.setInstituteId("another");
        assertFalse(handler.awaitsLearner(si, step));
        assertFalse(service.view("si", false, true).isCanPickTime());
        assertThrows(InvalidRequestException.class, () -> service.book("si", at(LATER)));
    }

    @Test
    void endingTheStepCallsTheMeetingOffAndFamilyCannotDecide() {
        si.setStepData("{\"booking_id\":\"b1\"}");
        handler.onSkip(si, step, "Not selected", "s");
        assertEquals(List.of(new InterviewCalledOff("b1")), events);
        assertThrows(ForbiddenException.class, () -> handler.onSubmit(si, step, Map.of(), "PARENT", "u", true));
        assertThrows(InvalidRequestException.class, () -> handler.onSubmit(si, step, Map.of("score", 11), "ADMIN", "s", true));
        assertThrows(InvalidRequestException.class, () -> handler.onSubmit(si, step, Map.of("score", "NaN"), "ADMIN", "s", true));
    }
}
