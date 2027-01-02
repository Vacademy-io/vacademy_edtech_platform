package vacademy.io.admin_core_service.features.booking.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;
import vacademy.io.admin_core_service.features.audience.dto.CreateLeadFollowupRequest;
import vacademy.io.admin_core_service.features.audience.dto.LeadFollowupDto;
import vacademy.io.admin_core_service.features.audience.service.LeadFollowupService;
import vacademy.io.admin_core_service.features.audience.service.LeadStatusService;
import vacademy.io.admin_core_service.features.booking.entity.BookingInstance;
import vacademy.io.admin_core_service.features.booking.repository.BookingInstanceRepository;
import vacademy.io.admin_core_service.features.timeline.service.TimelineEventService;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.exceptions.VacademyException;

import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** N2.1/N2.2: recording what happened at a demo. */
class MeetingOutcomeServiceTest {

    private BookingInstanceRepository bookings;
    private LeadStatusService statuses;
    private LeadFollowupService followups;
    private TimelineEventService timeline;
    private PublicBookingService publicBooking;
    private MeetingOutcomeService service;
    private CustomUserDetails user;
    private BookingInstance booking;

    @BeforeEach
    void setUp() {
        bookings = mock(BookingInstanceRepository.class);
        statuses = mock(LeadStatusService.class);
        followups = mock(LeadFollowupService.class);
        timeline = mock(TimelineEventService.class);
        publicBooking = mock(PublicBookingService.class);
        service = new MeetingOutcomeService(bookings);
        ReflectionTestUtils.setField(service, "leadStatusService", statuses);
        ReflectionTestUtils.setField(service, "leadFollowupService", followups);
        ReflectionTestUtils.setField(service, "timelineEventService", timeline);
        ReflectionTestUtils.setField(service, "publicBookingService", publicBooking);
        user = mock(CustomUserDetails.class);
        when(user.getUserId()).thenReturn("u1");
        when(user.getFullName()).thenReturn("Ravi");

        booking = new BookingInstance();
        booking.setId("b1");
        booking.setInstituteId("i1");
        booking.setStatus("CONFIRMED");
        booking.setAudienceResponseId("lead1");
        when(bookings.findById("b1")).thenReturn(Optional.of(booking));
        LeadFollowupDto created = new LeadFollowupDto();
        created.setId("f1");
        when(followups.create(any(), any(), anyBoolean())).thenReturn(created);
    }

    private static MeetingOutcomeService.Outcome outcome(String happened, String result, String statusId,
                                                         String nextStep, String nextDate) {
        return new MeetingOutcomeService.Outcome(happened, null, result, null, statusId, nextStep, nextDate, null);
    }

    @Test
    @DisplayName("Held and positive: booking completed, status set, follow-up booked, timeline written")
    void heldPositive() {
        var r = service.record("b1", "i1",
                outcome("held", "positive", "st-hot", "Send the enrolment link", "2027-01-05T05:30:00Z"), user);

        assertEquals("COMPLETED", booking.getStatus());
        assertEquals("COMPLETED", r.bookingStatus());
        assertTrue(r.statusChanged());
        assertEquals("f1", r.followupId());
        verify(statuses).changeLeadStatus("lead1", "st-hot", "u1", "MANUAL");
        ArgumentCaptor<CreateLeadFollowupRequest> f = ArgumentCaptor.forClass(CreateLeadFollowupRequest.class);
        verify(followups).create(f.capture(), eq(user), eq(true));
        assertEquals("lead1", f.getValue().getAudienceResponseId());
        assertEquals("Send the enrolment link", f.getValue().getContent());

        @SuppressWarnings("unchecked")
        ArgumentCaptor<Map<String, Object>> meta = ArgumentCaptor.forClass(Map.class);
        verify(timeline).logEvent(eq("AUDIENCE_RESPONSE"), eq("lead1"), eq("MEETING"), eq("USER"), eq("u1"),
                eq("Ravi"), eq("Meeting held: positive"), anyString(), meta.capture(), any());
        assertEquals("b1", meta.getValue().get("booking_instance_id"));
        assertEquals("DEMO_OUTCOME", meta.getValue().get("via"));
    }

    @Test
    @DisplayName("A next step with a date is required unless the lead is not interested or it was cancelled")
    void nextStepRequired() {
        assertThrows(VacademyException.class,
                () -> service.record("b1", "i1", outcome("HELD", "NEEDS_TIME", null, null, null), user));
        assertThrows(VacademyException.class,
                () -> service.record("b1", "i1", outcome("NO_SHOW", null, null, "Call", null), user));
        assertEquals("CONFIRMED", booking.getStatus(), "nothing saved when refused");

        var r = service.record("b1", "i1", outcome("HELD", "NOT_INTERESTED", null, null, null), user);
        assertEquals("COMPLETED", r.bookingStatus());
        assertNull(r.followupId());
        verify(followups, never()).create(any(), any(), anyBoolean());
        verify(statuses, never()).changeLeadStatus(any(), any(), any(), any());
    }

    @Test
    @DisplayName("Held needs a result; an unknown answer is refused")
    void heldNeedsResult() {
        assertThrows(VacademyException.class,
                () -> service.record("b1", "i1", outcome("HELD", null, null, "x", "2027-01-05T05:30:00Z"), user));
        assertThrows(VacademyException.class,
                () -> service.record("b1", "i1", outcome("MAYBE", null, null, null, null), user));
    }

    @Test
    @DisplayName("No-show: booking marked, next step booked")
    void noShow() {
        var r = service.record("b1", "i1",
                outcome("NO_SHOW", "POSITIVE", null, "Call to rebook", "2027-01-05T05:30:00Z"), user);
        assertEquals("NO_SHOW", booking.getStatus());
        assertEquals("f1", r.followupId());
        verify(timeline).logEvent(any(), any(), eq("MEETING"), any(), any(), any(), eq("Meeting: no-show"),
                any(), any(), any());
    }

    @Test
    @DisplayName("Another institute's meeting is not found")
    void otherInstitute() {
        assertThrows(VacademyException.class,
                () -> service.record("b1", "i2", outcome("CANCELLED", null, null, null, null), user));
    }

    @Test
    @DisplayName("Moved: the meeting is rebooked by staff even though its time has passed")
    void rescheduledByStaff() {
        BookingInstance next = new BookingInstance();
        next.setId("b2");
        when(publicBooking.rescheduleByStaff(booking, "2027-01-06T05:30:00Z", user)).thenReturn(next);
        var r = service.record("b1", "i1", new MeetingOutcomeService.Outcome("RESCHEDULED", "2027-01-06T05:30:00Z",
                null, null, null, null, null, null), user);
        assertEquals("b2", r.bookingId());
        assertEquals("RESCHEDULED", r.bookingStatus());
        verify(followups, never()).create(any(), any(), anyBoolean());
    }

    @Test
    @DisplayName("Cancelled: the session, reminders and calendar event are retired")
    void cancelledRetires() {
        service.record("b1", "i1", new MeetingOutcomeService.Outcome("CANCELLED", null, null, "fees", null,
                null, null, null), user);
        verify(publicBooking).cancelByStaff(booking, "fees");
    }

    @Test
    @DisplayName("A meeting already cancelled or moved takes no result")
    void closedMeetingRefused() {
        booking.setStatus("RESCHEDULED");
        assertThrows(VacademyException.class, () -> service.record("b1", "i1",
                outcome("HELD", "POSITIVE", null, "x", "2027-01-05T05:30:00Z"), user));
    }
}
