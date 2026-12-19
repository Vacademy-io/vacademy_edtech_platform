package vacademy.io.admin_core_service.features.live_session.service;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import vacademy.io.admin_core_service.features.class_timetable.service.ClassScheduleGuard;
import vacademy.io.admin_core_service.features.hr_attendance.repository.HolidayRepository;
import vacademy.io.admin_core_service.features.live_session.dto.LiveSessionStep1RequestDTO;
import vacademy.io.admin_core_service.features.live_session.entity.SessionSchedule;
import vacademy.io.admin_core_service.features.live_session.repository.LiveSessionRepository;
import vacademy.io.admin_core_service.features.live_session.repository.ScheduleNotificationRepository;
import vacademy.io.admin_core_service.features.live_session.repository.SessionScheduleRepository;
import vacademy.io.admin_core_service.features.workflow.service.WorkflowTriggerService;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

/**
 * Saving the edit form sends one link per weekday in updated_schedules, for every occurrence of
 * that weekday. A class that already has its own Vacademy Meet room must keep it.
 */
@ExtendWith(MockitoExtension.class)
class Step1SingleScheduleLinkGuardTest {

    private static final String OWN = "https://meet.vacademy.io/bigbluebutton/api/join?meetingID=own-1";
    private static final String OTHER = "https://meet.vacademy.io/bigbluebutton/api/join?meetingID=other-2";

    @Mock private LiveSessionRepository sessionRepository;
    @Mock private ClassScheduleGuard classScheduleGuard;
    @Mock private SessionScheduleRepository scheduleRepository;
    @Mock private ScheduleNotificationRepository scheduleNotificationRepository;
    @Mock private WorkflowTriggerService workflowTriggerService;
    @Mock private LiveSessionInstructorService instructorService;
    @Mock private HolidayRepository holidayRepository;
    @InjectMocks private Step1Service service;

    private SessionSchedule provisioned() {
        SessionSchedule s = new SessionSchedule();
        s.setId("sch-1");
        s.setProviderMeetingId("own-1");
        s.setCustomMeetingLink(OWN);
        s.setLinkType("bbb");
        when(scheduleRepository.findById("sch-1")).thenReturn(Optional.of(s));
        return s;
    }

    private LiveSessionStep1RequestDTO.ScheduleDTO dto(String link) {
        LiveSessionStep1RequestDTO.ScheduleDTO d = new LiveSessionStep1RequestDTO.ScheduleDTO();
        d.setId("sch-1");
        d.setDay("MONDAY");
        d.setStartTime("09:00:00");
        d.setDuration("15");
        d.setLink(link);
        return d;
    }

    private LiveSessionStep1RequestDTO request() {
        LiveSessionStep1RequestDTO r = new LiveSessionStep1RequestDTO();
        r.setLinkType("bbb");
        return r;
    }

    @Test
    @DisplayName("a weekday link pointing at another Vacademy Meet room does not replace this class's own room")
    void keepsOwnMeeting() {
        SessionSchedule s = provisioned();
        service.updateSingleSchedule(dto(OTHER), request());
        assertThat(s.getCustomMeetingLink()).isEqualTo(OWN);
        assertThat(s.getLinkType()).isEqualTo("bbb");
    }

    @Test
    @DisplayName("the session default link (one room) does not replace this class's own room either")
    void keepsOwnMeetingAgainstDefaultLink() {
        SessionSchedule s = provisioned();
        LiveSessionStep1RequestDTO r = request();
        r.setDefaultMeetLink(OTHER);
        service.updateSingleSchedule(dto(null), r);
        assertThat(s.getCustomMeetingLink()).isEqualTo(OWN);
    }

    @Test
    @DisplayName("a link for its own room, or a deliberate switch to another provider, is still applied")
    void stillAppliesLegitimateChanges() {
        SessionSchedule s = provisioned();
        service.updateSingleSchedule(dto(OWN), request());
        assertThat(s.getCustomMeetingLink()).isEqualTo(OWN);

        service.updateSingleSchedule(dto("https://meet.google.com/abc-defg-hij"), request());
        assertThat(s.getCustomMeetingLink()).isEqualTo("https://meet.google.com/abc-defg-hij");
        assertThat(s.getLinkType()).isEqualTo("google meet");
    }

    @Test
    @DisplayName("a class that has no room yet still takes the link from the form")
    void notYetProvisionedTakesLink() {
        SessionSchedule s = new SessionSchedule();
        s.setId("sch-1");
        when(scheduleRepository.findById("sch-1")).thenReturn(Optional.of(s));
        service.updateSingleSchedule(dto(OTHER), request());
        assertThat(s.getCustomMeetingLink()).isEqualTo(OTHER);
    }
}
