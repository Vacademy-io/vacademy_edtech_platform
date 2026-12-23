package vacademy.io.notification_service.features.credential_text;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentCaptor;
import vacademy.io.notification_service.dto.SesEventDTO;
import vacademy.io.notification_service.features.bounced_emails.service.BouncedEmailService;
import vacademy.io.notification_service.features.notification_log.entity.NotificationLog;
import vacademy.io.notification_service.features.notification_log.repository.NotificationLogRepository;
import vacademy.io.notification_service.service.EmailEventService;
import vacademy.io.notification_service.service.EmailService;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** A delivery event is stored with the subject of its mail, unless the mail's own row leaves it out. */
class LoginMailEventTest {

    @ParameterizedTest
    @CsvSource({
            "NOTE_WITHOUT_SUBJECT, Subject: Login details",
            "NOTE, Subject: Login kestrel-42",
            "FULL, Subject: Login kestrel-42"})
    @DisplayName("the event names the subject its mail's row names")
    void theEventFollowsTheRowOfItsMail(KeptText kept, String line) {
        NotificationLogRepository logs = mock(NotificationLogRepository.class);
        NotificationLog mail = new NotificationLog();
        mail.setId("mail-1");
        mail.setInstituteId(MailRig.INST);
        mail.setNotificationDate(Instant.now());
        mail.setBody(kept.text("<p>Hi</p>"));
        mail.setMessagePayload("{\"subject\":\"" + kept.subject("Login kestrel-42") + "\"}");
        when(logs.findBySourceIdAndNotificationType(EmailService.messageIdOf("ref-1"), "EMAIL")).thenReturn(List.of(mail));
        when(logs.findBySourceAndNotificationType(any(), eq("EMAIL_EVENT"))).thenReturn(List.of());
        when(logs.findById("mail-1")).thenReturn(Optional.of(mail));

        new EmailEventService(logs, mock(BouncedEmailService.class)).processEmailEvent(delivery());

        ArgumentCaptor<NotificationLog> stored = ArgumentCaptor.forClass(NotificationLog.class);
        verify(logs).save(stored.capture());
        assertEquals("mail-1", stored.getValue().getSource());
        assertEquals(MailRig.INST, stored.getValue().getInstituteId());
        List<String> lines = stored.getValue().getBody().lines().toList();
        assertTrue(lines.contains(line), () -> lines.toString());
        assertTrue(lines.contains("To: learner@example.com"), () -> lines.toString());
        assertEquals(1, lines.stream().filter(l -> l.startsWith("Subject: ")).count());
    }

    private static SesEventDTO delivery() {
        SesEventDTO.CommonHeadersDTO headers = new SesEventDTO.CommonHeadersDTO();
        headers.setSubject("Login kestrel-42");
        headers.setTo(new String[]{"learner@example.com"});
        SesEventDTO.MailDTO mail = new SesEventDTO.MailDTO();
        mail.setMessageId("ses-1");
        mail.setCommonHeaders(headers);
        mail.setTags(Map.of(EmailService.SES_TAG_MESSAGE_REF, new String[]{"ref-1"}));
        SesEventDTO.DeliveryDTO delivered = new SesEventDTO.DeliveryDTO();
        delivered.setTimestamp(Instant.now().toString());
        SesEventDTO event = new SesEventDTO();
        event.setEventType("Delivery");
        event.setMail(mail);
        event.setDelivery(delivered);
        return event;
    }
}
