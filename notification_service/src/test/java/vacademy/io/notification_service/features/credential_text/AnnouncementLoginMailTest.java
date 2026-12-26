package vacademy.io.notification_service.features.credential_text;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;
import vacademy.io.common.auth.dto.UserCredentials;
import vacademy.io.common.auth.entity.User;
import vacademy.io.notification_service.features.announcements.client.AdminCoreServiceClient;
import vacademy.io.notification_service.features.announcements.client.AuthServiceClient;
import vacademy.io.notification_service.features.announcements.entity.Announcement;
import vacademy.io.notification_service.features.announcements.entity.AnnouncementMedium;
import vacademy.io.notification_service.features.announcements.entity.RecipientMessage;
import vacademy.io.notification_service.features.announcements.entity.RichTextData;
import vacademy.io.notification_service.features.announcements.enums.MediumType;
import vacademy.io.notification_service.features.announcements.enums.MessageStatus;
import vacademy.io.notification_service.features.announcements.repository.AnnouncementMediumRepository;
import vacademy.io.notification_service.features.announcements.repository.AnnouncementRepository;
import vacademy.io.notification_service.features.announcements.repository.RecipientMessageRepository;
import vacademy.io.notification_service.features.announcements.repository.RichTextDataRepository;
import vacademy.io.notification_service.features.announcements.service.AnnouncementDeliveryService;
import vacademy.io.notification_service.features.announcements.service.UserAnnouncementPreferenceService;
import vacademy.io.notification_service.features.email_billing.BlockedEmailStore;
import vacademy.io.notification_service.features.email_sending_controls.entity.DeferredEmail;
import vacademy.io.notification_service.features.email_sending_controls.repository.DeferredEmailRepository;
import vacademy.io.notification_service.features.firebase_notifications.service.PushNotificationService;
import vacademy.io.notification_service.features.notification_log.entity.NotificationLog;
import vacademy.io.notification_service.features.notification_log.repository.NotificationLogRepository;
import vacademy.io.notification_service.institute.InstituteInternalService;
import vacademy.io.notification_service.service.EmailService;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** An announcement by mail that tells every person their own login: its tags are filled in before the send. */
class AnnouncementLoginMailTest {

    private static final String NOTE = EmailService.CONFIDENTIAL_NOTE;
    private static final List<String> TEXTS = List.of("<p>name-1 / kestrel-42</p>", "<p>name-2 / heron-17</p>");

    private DeferredEmailRepository waiting;
    private AuthServiceClient people;
    private NotificationLogRepository ownRows;
    private List<RecipientMessage> messages;

    @BeforeEach
    void setUp() {
        waiting = mock(DeferredEmailRepository.class);
        people = mock(AuthServiceClient.class);
        when(people.getUsersByIdsInBatches(any(), anyInt())).thenReturn(List.of(person(1), person(2)));
        when(people.getUsersCredentialsForViewer(any(), eq("author-1"))).thenReturn(List.of(
                new UserCredentials("name-1", "kestrel-42", "u-1", null),
                new UserCredentials("name-2", "heron-17", "u-2", null)));
    }

    private static User person(int n) {
        User user = new User();
        user.setId("u-" + n);
        user.setUsername("name-" + n);
        user.setEmail("learner-" + n + "@example.com");
        return user;
    }

    private static RecipientMessage message(int n) {
        RecipientMessage message = new RecipientMessage();
        message.setId("m-" + n);
        message.setUserId("u-" + n);
        return message;
    }

    /** Delivers an announcement with this text to two people; the sender's day is full, or not. */
    private MailRig delivered(String value, String text, boolean full) throws Exception {
        MailRig rig = new MailRig(waiting, mock(BlockedEmailStore.class)).oneMailADay(full);
        CredentialMailText credentialMailText = new CredentialMailText(value);
        rig.send.setCredentialMailText(credentialMailText);

        Announcement announcement = new Announcement();
        announcement.setId("a-1");
        announcement.setTitle("Start of term");
        announcement.setInstituteId(MailRig.INST);
        announcement.setCreatedBy("author-1");
        announcement.setRichTextId("t-1");
        AnnouncementMedium byMail = new AnnouncementMedium();
        byMail.setMediumType(MediumType.EMAIL);
        byMail.setMediumConfig(Map.of("subject", "Welcome back"));
        AnnouncementRepository announcements = mock(AnnouncementRepository.class);
        when(announcements.findById("a-1")).thenReturn(Optional.of(announcement));
        RichTextDataRepository texts = mock(RichTextDataRepository.class);
        when(texts.findById("t-1")).thenReturn(Optional.of(new RichTextData("html", text)));
        AnnouncementMediumRepository mediums = mock(AnnouncementMediumRepository.class);
        when(mediums.findByAnnouncementIdAndIsActive("a-1", true)).thenReturn(List.of(byMail));
        messages = List.of(message(1), message(2));
        RecipientMessageRepository recipients = mock(RecipientMessageRepository.class);
        when(recipients.findByAnnouncementIdAndStatusAndMediumTypeAndIdGreaterThanOrderByIdAsc(
                eq("a-1"), eq(MessageStatus.PENDING), eq(MediumType.EMAIL), anyString(), any())).thenReturn(messages);
        ownRows = mock(NotificationLogRepository.class);

        AnnouncementDeliveryService service = new AnnouncementDeliveryService(recipients, mediums, announcements, texts,
                ownRows, rig.mail, mock(PushNotificationService.class), rig.send, rig.gate,
                mock(BlockedEmailStore.class), mock(UserAnnouncementPreferenceService.class),
                mock(InstituteInternalService.class), people, mock(AdminCoreServiceClient.class));
        service.setCredentialMailText(credentialMailText);
        ReflectionTestUtils.setField(service, "userBatchSize", 100);
        ReflectionTestUtils.setField(service, "deliveryBatchSize", 500);
        ReflectionTestUtils.setField(service, "emailRateLimit", 50d);
        service.deliverAnnouncement("a-1");
        return rig;
    }

    private static List<String> bodies(MailRig rig) {
        return rig.rows.stream().map(NotificationLog::getBody).toList();
    }

    @ParameterizedTest
    @ValueSource(strings = {"{{password}}", "{{user_password}}", "{{ your_password }}", "%7B%7Bpassword%7D%7D"})
    @DisplayName("drop: a note for each person; each still gets the mail with their own password")
    void aNoteForEachPerson(String tag) throws Exception {
        String text = "<p>{{username}} / " + tag + "</p>";
        MailRig keep = delivered("keep", text, false);
        MailRig drop = delivered("drop", text, false);

        assertEquals(TEXTS, keep.sent.stream().map(MailRig.Sent::text).toList());
        assertEquals(keep.sent, drop.sent);
        assertEquals(TEXTS, bodies(keep));
        assertEquals(List.of(NOTE, NOTE), bodies(drop));
        for (int i = 0; i < 2; i++) {
            Map<String, Object> expected = MailRig.row(keep.rows.get(i));
            expected.put("body", NOTE);
            assertEquals(expected, MailRig.row(drop.rows.get(i)));
        }

        // The announcement's own rows name its title and nothing of the mail.
        ArgumentCaptor<NotificationLog> own = ArgumentCaptor.forClass(NotificationLog.class);
        verify(ownRows, times(2)).save(own.capture());
        assertEquals(List.of("Start of term", "Start of term"),
                own.getAllValues().stream().map(NotificationLog::getBody).toList());
        assertEquals(List.of(MessageStatus.DELIVERED, MessageStatus.DELIVERED),
                messages.stream().map(RecipientMessage::getStatus).toList());
    }

    @ParameterizedTest
    @ValueSource(strings = {"keep", "drop"})
    @DisplayName("the sender's day holds these mails back with either value; each waits with its text")
    void theDayOfTheSenderCounts(String value) throws Exception {
        MailRig rig = delivered(value, "<p>{{username}} / {{password}}</p>", true);

        assertEquals(List.of(), rig.sent);
        assertEquals(List.of(), rig.rows);
        ArgumentCaptor<DeferredEmail> queued = ArgumentCaptor.forClass(DeferredEmail.class);
        verify(waiting, times(2)).save(queued.capture());
        assertEquals(TEXTS, queued.getAllValues().stream().map(DeferredEmail::getBody).toList());
        KeptText kept = "drop".equals(value) ? KeptText.NOTE : KeptText.FULL;
        assertEquals(List.of(kept, kept),
                queued.getAllValues().stream().map(d -> KeptText.ofRowId(d.getId())).toList());
    }

    @ParameterizedTest
    @ValueSource(strings = {"keep", "drop"})
    @DisplayName("an announcement without a login that waits: with drop its rows say it was decided, with keep nothing")
    void anAnnouncementWithoutALoginWaits(String value) throws Exception {
        MailRig rig = delivered(value, "<p>Dear {{username}}, the exam password: 4411</p>", true);

        assertEquals(List.of(), rig.sent);
        ArgumentCaptor<DeferredEmail> queued = ArgumentCaptor.forClass(DeferredEmail.class);
        verify(waiting, times(2)).save(queued.capture());
        assertEquals(List.of("<p>Dear name-1, the exam password: 4411</p>", "<p>Dear name-2, the exam password: 4411</p>"),
                queued.getAllValues().stream().map(DeferredEmail::getBody).toList());
        KeptText kept = "drop".equals(value) ? KeptText.FULL_DECIDED : KeptText.FULL;
        assertEquals(List.of(kept, kept),
                queued.getAllValues().stream().map(d -> KeptText.ofRowId(d.getId())).toList());
    }

    @Test
    @DisplayName("drop: an announcement without a login is stored as with keep, and no login is looked up for it")
    void anAnnouncementWithoutALogin() throws Exception {
        String text = "<p>Dear {{username}}, forgot your password? Ask the office.</p>";
        MailRig keep = delivered("keep", text, false);
        MailRig drop = delivered("drop", text, false);

        assertEquals(keep.sent, drop.sent);
        assertEquals(bodies(keep), bodies(drop));
        assertTrue(bodies(drop).get(0).contains("Dear name-1, forgot your password?"));
        assertFalse(bodies(drop).contains(NOTE));
        verify(people, never()).getUsersCredentialsForViewer(any(), any());
        verify(people, never()).getUsersCredentials(any());
    }
}
