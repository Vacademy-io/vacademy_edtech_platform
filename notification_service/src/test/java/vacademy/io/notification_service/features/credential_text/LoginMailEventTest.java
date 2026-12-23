package vacademy.io.notification_service.features.credential_text;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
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

/**
 * An event is stored with the subject of its mail, and a click with its link. Where the mail's own row has
 * a note, the event names no more of it than that row.
 */
class LoginMailEventTest {

    private static final String LINK = "https://learner.example.com/login/start?username=name-1&password=kestrel-42#top";

    /** The lines of the row that {@code event} leaves, for a mail of which {@code kept} is kept. */
    private static List<String> stored(KeptText kept, String value, SesEventDTO event) {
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

        EmailEventService events = new EmailEventService(logs, mock(BouncedEmailService.class));
        if (value != null) events.setCredentialMailText(new CredentialMailText(value));
        events.processEmailEvent(event);

        ArgumentCaptor<NotificationLog> row = ArgumentCaptor.forClass(NotificationLog.class);
        verify(logs).save(row.capture());
        assertEquals("mail-1", row.getValue().getSource());
        assertEquals(MailRig.INST, row.getValue().getInstituteId());
        return row.getValue().getBody().lines().toList();
    }

    @ParameterizedTest
    @CsvSource({
            "NOTE_WITHOUT_SUBJECT, Subject: Login details",
            "NOTE, Subject: Login kestrel-42",
            "FULL, Subject: Login kestrel-42"})
    @DisplayName("the event names the subject its mail's row names")
    void theEventFollowsTheRowOfItsMail(KeptText kept, String line) {
        for (String value : new String[] {null, "keep", "drop"}) {
            List<String> lines = stored(kept, value, delivery());
            assertTrue(lines.contains(line), () -> lines.toString());
            assertTrue(lines.contains("To: learner@example.com"), () -> lines.toString());
            assertEquals(1, lines.stream().filter(l -> l.startsWith("Subject: ")).count());
        }
    }

    @ParameterizedTest
    @CsvSource({
            "NOTE, drop, https://learner.example.com/login/start",
            "NOTE_WITHOUT_SUBJECT, drop, https://learner.example.com/login/start",
            "FULL, drop, " + LINK,
            "NOTE, keep, " + LINK,
            "NOTE,, " + LINK})
    @DisplayName("drop: a click on a link of a mail kept as a note is stored without the values in the link")
    void aClick(KeptText kept, String value, String link) {
        List<String> lines = stored(kept, value, click(LINK));
        assertTrue(lines.contains("Link: " + link), () -> lines.toString());
        // Every other line is the one of a mail kept whole.
        List<String> expected = stored(KeptText.FULL, "keep", click(LINK)).stream()
                .map(l -> l.startsWith("Link: ") ? "Link: " + link
                        : l.startsWith("Subject: ") ? "Subject: " + kept.subject("Login kestrel-42") : l)
                .toList();
        assertEquals(expected, lines);
    }

    @Test
    @DisplayName("drop: a link without values is stored as it is")
    void aClickOnALinkWithoutValues() {
        assertTrue(stored(KeptText.NOTE, "drop", click("https://learner.example.com/login"))
                .contains("Link: https://learner.example.com/login"));
    }

    private static SesEventDTO click(String link) {
        SesEventDTO.ClickDTO clicked = new SesEventDTO.ClickDTO();
        clicked.setTimestamp("2026-01-01T10:00:00.000Z");
        clicked.setIpAddress("192.0.2.1");
        clicked.setUserAgent("Browser");
        clicked.setLink(link);
        SesEventDTO event = delivery();
        event.setEventType("Click");
        event.setDelivery(null);
        event.setClick(clicked);
        return event;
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
