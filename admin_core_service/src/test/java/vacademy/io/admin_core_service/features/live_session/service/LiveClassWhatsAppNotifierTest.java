package vacademy.io.admin_core_service.features.live_session.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import vacademy.io.admin_core_service.features.class_timetable.dto.ClassTimetableDtos.DeliveryMode;
import vacademy.io.admin_core_service.features.class_timetable.dto.ClassTimetableDtos.Venue;
import vacademy.io.admin_core_service.features.class_timetable.service.ClassPlaceService;
import vacademy.io.admin_core_service.features.institute.repository.InstituteRepository;
import vacademy.io.admin_core_service.features.institute.service.setting.InstituteSettingService;
import vacademy.io.admin_core_service.features.live_session.entity.LiveSession;
import vacademy.io.admin_core_service.features.live_session.entity.SessionSchedule;
import vacademy.io.admin_core_service.features.notification.dto.UnifiedSendRequest;
import vacademy.io.admin_core_service.features.notification_service.service.NotificationService;
import vacademy.io.common.institute.entity.Institute;

import java.sql.Time;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class LiveClassWhatsAppNotifierTest {

    @Mock private InstituteRepository instituteRepository;
    @Mock private InstituteSettingService instituteSettingService;
    @Mock private NotificationService notificationService;
    @Mock private TimezoneSettingService timezoneSettingService;
    @Mock private ClassPlaceService classPlaceService;

    private LiveClassWhatsAppNotifier notifier() {
        return new LiveClassWhatsAppNotifier(instituteRepository, instituteSettingService, notificationService,
                timezoneSettingService, new ObjectMapper(), classPlaceService);
    }

    @BeforeEach
    void online() {
        givenPlace(DeliveryMode.ONLINE, null);
    }

    private void givenPlace(DeliveryMode mode, Venue venue) {
        when(classPlaceService.placeOf(any(), any(), any())).thenReturn(new ClassPlaceService.Place(mode, venue));
    }

    @Test
    @DisplayName("A class held only in a room uses its own template, and never the online one")
    void inPersonClassUsesItsOwnTemplate() {
        givenPlace(DeliveryMode.IN_PERSON, new Venue("v1", null, "Room 4", "Main Block", "2", null, null, null, null, null));
        Institute institute = institute("India");
        Map<String, Object> online = Map.of("name", "join_now", "language", "en", "params", List.of("NAME", "LINK"));
        Map<String, Object> inPerson = Map.of("name", "come_to_room", "language", "en", "params", List.of("NAME", "PLACE"));
        List<LiveClassWhatsAppNotifier.Recipient> asha = List.of(
                new LiveClassWhatsAppNotifier.Recipient("u1", "919876543210", "Asha", "learn.example.com/x"));

        when(instituteSettingService.getSettingData(institute, "LIVE_SESSION_SETTING"))
                .thenReturn(Map.of("whatsappTemplates", Map.of("ON_LIVE", online)));
        notifier().send(session(), schedule(), LiveClassWhatsAppNotifier.Message.ON_LIVE, asha);
        verify(notificationService, never()).sendUnified(any());

        when(instituteSettingService.getSettingData(institute, "LIVE_SESSION_SETTING"))
                .thenReturn(Map.of("whatsappTemplates", Map.of("ON_LIVE", online, "ON_LIVE_IN_PERSON", inPerson)));
        notifier().send(session(), schedule(), LiveClassWhatsAppNotifier.Message.ON_LIVE, asha);
        ArgumentCaptor<UnifiedSendRequest> sent = ArgumentCaptor.forClass(UnifiedSendRequest.class);
        verify(notificationService).sendUnified(sent.capture());
        assertEquals("come_to_room", sent.getValue().getTemplateName());
        assertEquals(Map.of("1", "Asha", "2", "Room 4, Main Block, Floor 2"),
                sent.getValue().getRecipients().get(0).getVariables());
    }

    private static LiveSession session() {
        LiveSession session = new LiveSession();
        session.setId("session-1");
        session.setInstituteId("institute-1");
        session.setTitle("Physics Masterclass");
        return session;
    }

    private static SessionSchedule schedule() {
        SessionSchedule schedule = new SessionSchedule();
        schedule.setMeetingDate(Timestamp.valueOf(LocalDateTime.of(2026, 12, 7, 0, 0)));
        schedule.setStartTime(Time.valueOf("16:00:00"));
        return schedule;
    }

    private Institute institute(String country) {
        Institute institute = new Institute();
        institute.setId("institute-1");
        institute.setInstituteName("Example Academy");
        institute.setCountry(country);
        when(instituteRepository.findById("institute-1")).thenReturn(Optional.of(institute));
        return institute;
    }

    @Test
    @DisplayName("Fills {{1}}..{{n}} in the admin's chosen order, with a tappable personal link")
    void sendsPositionalVariablesFromChosenTemplate() {
        Institute institute = institute("India");
        when(instituteSettingService.getSettingData(institute, "LIVE_SESSION_SETTING")).thenReturn(Map.of(
                "whatsappTemplates", Map.of("ON_REGISTRATION", Map.of(
                        "name", "class_seat_confirmed",
                        "language", "en_US",
                        "params", List.of("NAME", "SESSION_TITLE", "DATE_TIME", "LINK")))));

        notifier().send(session(), schedule(), LiveClassWhatsAppNotifier.Message.ON_REGISTRATION, List.of(
                new LiveClassWhatsAppNotifier.Recipient(null, "98765 43210", "Asha Rao",
                        "https://learn.example.com/register/live-class?sessionId=session-1&rid=reg-1")));

        ArgumentCaptor<UnifiedSendRequest> sent = ArgumentCaptor.forClass(UnifiedSendRequest.class);
        verify(notificationService).sendUnified(sent.capture());
        UnifiedSendRequest request = sent.getValue();
        assertEquals("WHATSAPP", request.getChannel());
        assertEquals("class_seat_confirmed", request.getTemplateName());
        assertEquals("en_US", request.getLanguageCode());
        UnifiedSendRequest.Recipient recipient = request.getRecipients().get(0);
        // India-based institute: a bare 10-digit number gets the 91 country code.
        assertEquals("919876543210", recipient.getPhone());
        assertEquals(Map.of(
                "1", "Asha Rao",
                "2", "Physics Masterclass",
                "3", "Monday, December 7, 2026 at 4:00 PM",
                "4", "https://learn.example.com/register/live-class?sessionId=session-1&rid=reg-1"),
                recipient.getVariables());
    }

    @Test
    @DisplayName("No template picked for the message: nothing is sent")
    void skipsWhenNoTemplateChosen() {
        Institute institute = institute("India");
        when(instituteSettingService.getSettingData(institute, "LIVE_SESSION_SETTING"))
                .thenReturn(Map.of("whatsappTemplates", Map.of()));

        notifier().send(session(), schedule(), LiveClassWhatsAppNotifier.Message.ON_LIVE, List.of(
                new LiveClassWhatsAppNotifier.Recipient("u1", "919876543210", "Asha", "learn.example.com/x")));

        verify(notificationService, never()).sendUnified(any());
    }

    @Test
    @DisplayName("Time-zone HTML becomes one line; blank values become '-'")
    void whatsAppParamsAreSingleLineAndNeverEmpty() {
        assertEquals("India: 4:00 PM | UK: 10:30 AM", LiveClassWhatsAppNotifier.toWhatsAppParam(
                "<strong>India:</strong> 4:00 PM<br><strong>UK:</strong>\n 10:30 AM"));
        assertEquals("-", LiveClassWhatsAppNotifier.toWhatsAppParam("   "));
        assertEquals("-", LiveClassWhatsAppNotifier.toWhatsAppParam(null));
    }

    @Test
    @DisplayName("A learner link stored without a scheme is sent as https")
    void learnerLinkGetsScheme() {
        Institute institute = institute("India");
        when(instituteSettingService.getSettingData(eq(institute), anyString())).thenReturn(Map.of(
                "whatsappTemplates", Map.of("BEFORE_LIVE", Map.of(
                        "name", "class_reminder", "language", "en", "params", List.of("LINK")))));
        when(timezoneSettingService.createTimezoneDisplayString(any(Date.class), any(Date.class), anyString(), any()))
                .thenReturn("India: 4:00 PM");

        notifier().send(session(), schedule(), LiveClassWhatsAppNotifier.Message.BEFORE_LIVE, List.of(
                new LiveClassWhatsAppNotifier.Recipient("u1", "+91 98765-43210", "Asha",
                        "learn.example.com/study-library/live-class/asha")));

        ArgumentCaptor<UnifiedSendRequest> sent = ArgumentCaptor.forClass(UnifiedSendRequest.class);
        verify(notificationService).sendUnified(sent.capture());
        assertEquals("https://learn.example.com/study-library/live-class/asha",
                sent.getValue().getRecipients().get(0).getVariables().get("1"));
    }
}
