package vacademy.io.admin_core_service.features.live_session.scheduler;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import vacademy.io.common.institute.entity.Institute;
import vacademy.io.admin_core_service.features.class_timetable.dto.ClassTimetableDtos.DeliveryMode;
import vacademy.io.admin_core_service.features.class_timetable.dto.ClassTimetableDtos.Venue;
import vacademy.io.admin_core_service.features.class_timetable.service.ClassPlaceService;
import vacademy.io.admin_core_service.features.institute.service.InstituteService;
import vacademy.io.admin_core_service.features.live_session.entity.LiveSession;
import vacademy.io.admin_core_service.features.live_session.entity.LiveSessionNotificationConfig;
import vacademy.io.admin_core_service.features.live_session.entity.SessionSchedule;
import vacademy.io.admin_core_service.features.live_session.repository.LiveSessionNotificationConfigRepository;
import vacademy.io.admin_core_service.features.live_session.repository.LiveSessionRepository;
import vacademy.io.admin_core_service.features.live_session.repository.SessionScheduleRepository;
import vacademy.io.admin_core_service.features.live_session.service.LiveClassGuestLinkBuilder;
import vacademy.io.admin_core_service.features.live_session.service.LiveClassGuestRecipientService;
import vacademy.io.admin_core_service.features.live_session.service.LiveClassGuestRecipientService.GuestRecipient;
import vacademy.io.admin_core_service.features.live_session.service.LiveClassTemplateService;
import vacademy.io.admin_core_service.features.live_session.service.LiveSessionAttendanceOnlyModeService;
import vacademy.io.admin_core_service.features.live_session.service.TimezoneSettingService;
import vacademy.io.admin_core_service.features.notification.dto.NotificationDTO;
import vacademy.io.admin_core_service.features.notification.dto.NotificationToUserDTO;
import vacademy.io.admin_core_service.features.notification.enums.NotificationEventType;
import vacademy.io.admin_core_service.features.notification_service.service.NotificationService;

import java.sql.Time;
import java.time.LocalDate;
import java.util.Date;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class RegistrationConfirmationTest {

    private static final String SESSION_ID = "session-1";
    private static final String INSTITUTE_ID = "institute-1";
    private static final String REGISTRATION_ID = "reg-1";
    private static final String LINK = "https://learn.example.com/register/live-class?sessionId=session-1&rid=reg-1";

    @Mock private LiveClassGuestRecipientService guestRecipientService;
    @Mock private LiveClassGuestLinkBuilder guestLinkBuilder;
    @Mock private LiveSessionNotificationConfigRepository notificationConfigRepository;
    @Mock private LiveSessionRepository liveSessionRepository;
    @Mock private SessionScheduleRepository sessionScheduleRepository;
    @Mock private LiveSessionAttendanceOnlyModeService attendanceOnlyModeService;
    @Mock private LiveClassTemplateService liveClassTemplateService;
    @Mock private TimezoneSettingService timezoneSettingService;
    @Mock private InstituteService instituteService;
    @Mock private NotificationService notificationService;
    @Mock private ClassPlaceService classPlaceService;

    @InjectMocks
    private LiveSessionNotificationProcessor processor;

    @Test
    @DisplayName("A class held only in a room: the email names the room and never says join")
    void inPersonConfirmationNamesTheRoom() {
        givenRegistration(true, "EMAIL");
        when(classPlaceService.placeOf(any(), any(), any())).thenReturn(new ClassPlaceService.Place(
                DeliveryMode.IN_PERSON, new Venue("v1", null, "Lab <1>", "Main Block", null, null, null, null, null, null)));

        processor.sendRegistrationConfirmation(REGISTRATION_ID);

        ArgumentCaptor<NotificationDTO> sent = ArgumentCaptor.forClass(NotificationDTO.class);
        verify(notificationService).sendEmailViaUnified(sent.capture(), eq(INSTITUTE_ID));
        assertEquals("You're registered - {{SESSION_TITLE}}", sent.getValue().getSubject());
        String body = sent.getValue().getBody();
        assertTrue(body.contains("Lab &lt;1&gt;, Main Block"), body);
        assertFalse(body.toLowerCase().contains("join") || body.contains("[WHERE]") || body.contains("[BUTTON]"), body);
    }

    private void givenRegistration(boolean confirmationOn, String channels) {
        when(classPlaceService.placeOf(any(), any(), any()))
                .thenReturn(new ClassPlaceService.Place(DeliveryMode.ONLINE, null));
        when(guestRecipientService.findSessionId(REGISTRATION_ID)).thenReturn(Optional.of(SESSION_ID));
        LiveSessionNotificationConfig config = LiveSessionNotificationConfig.builder()
                .sessionId(SESSION_ID).notificationType("ON_REGISTRATION")
                .channels(channels).enabled(confirmationOn).build();
        when(notificationConfigRepository.findBySessionIdAndNotificationType(SESSION_ID, "ON_REGISTRATION"))
                .thenReturn(Optional.of(config));
        when(guestRecipientService.findRecipient(REGISTRATION_ID)).thenReturn(Optional.of(
                new GuestRecipient(REGISTRATION_ID, "Asha Rao", "asha@example.com", "919876543210")));

        LiveSession session = new LiveSession();
        session.setId(SESSION_ID);
        session.setInstituteId(INSTITUTE_ID);
        session.setTitle("Physics Masterclass");
        session.setAccessLevel("public");
        when(liveSessionRepository.findById(SESSION_ID)).thenReturn(Optional.of(session));

        SessionSchedule schedule = new SessionSchedule();
        schedule.setId("schedule-1");
        schedule.setSessionId(SESSION_ID);
        // JPA hands back a Timestamp for a schedule read in its own request (not java.sql.Date).
        schedule.setMeetingDate(java.sql.Timestamp.valueOf(LocalDate.now().plusDays(3).atStartOfDay()));
        schedule.setStartTime(Time.valueOf("10:00:00"));
        when(sessionScheduleRepository.findBySessionId(SESSION_ID)).thenReturn(List.of(schedule));

        when(liveClassTemplateService.resolveTemplate(INSTITUTE_ID, NotificationEventType.LIVE_CLASS_ON_REGISTRATION))
                .thenReturn(new LiveClassTemplateService.ResolvedTemplate("subject", "body {{LINK}}"));
        when(timezoneSettingService.createTimezoneDisplayString(any(Date.class), any(Date.class), anyString(), any()))
                .thenReturn("<strong>India:</strong> 10:00 AM");
        Institute institute = new Institute();
        institute.setInstituteName("Example Academy");
        when(instituteService.findById(INSTITUTE_ID)).thenReturn(institute);
        when(guestLinkBuilder.guestJoinLink(INSTITUTE_ID, SESSION_ID, REGISTRATION_ID)).thenReturn(Optional.of(LINK));
    }

    @Test
    @DisplayName("Switched on: the registrant gets the confirmation email with their personal join link")
    void sendsConfirmationWithPersonalLink() {
        givenRegistration(true, "EMAIL");

        processor.sendRegistrationConfirmation(REGISTRATION_ID);

        ArgumentCaptor<NotificationDTO> sent = ArgumentCaptor.forClass(NotificationDTO.class);
        verify(notificationService).sendEmailViaUnified(sent.capture(), eq(INSTITUTE_ID));
        assertEquals(1, sent.getValue().getUsers().size());
        NotificationToUserDTO user = sent.getValue().getUsers().get(0);
        assertEquals("asha@example.com", user.getChannelId());
        assertEquals(LINK, user.getPlaceholders().get("LINK"));
        assertEquals("Asha Rao", user.getPlaceholders().get("NAME"));
        assertEquals("Physics Masterclass", user.getPlaceholders().get("SESSION_TITLE"));
        assertEquals("Example Academy", user.getPlaceholders().get("INSTITUTE_NAME"));
    }

    @Test
    @DisplayName("Switched off for the class: nothing is sent")
    void silentWhenSwitchedOff() {
        givenRegistration(false, "EMAIL");

        processor.sendRegistrationConfirmation(REGISTRATION_ID);

        verify(notificationService, never()).sendEmailViaUnified(any(), anyString());
    }

    @Test
    @DisplayName("Private class: nothing is sent (its registrations are in-app payers, already messaged as learners)")
    void silentForPrivateClass() {
        givenRegistration(true, "EMAIL");
        liveSessionRepository.findById(SESSION_ID).get().setAccessLevel("private");

        processor.sendRegistrationConfirmation(REGISTRATION_ID);

        verify(notificationService, never()).sendEmailViaUnified(any(), anyString());
    }

    @Test
    @DisplayName("Not cleared yet (unpaid on a paid class): nothing is sent")
    void silentWhenRegistrationNotCleared() {
        givenRegistration(true, "EMAIL");
        when(guestRecipientService.findRecipient(REGISTRATION_ID)).thenReturn(Optional.empty());

        processor.sendRegistrationConfirmation(REGISTRATION_ID);

        verify(notificationService, never()).sendEmailViaUnified(any(), anyString());
    }
}
