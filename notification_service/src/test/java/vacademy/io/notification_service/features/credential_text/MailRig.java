package vacademy.io.notification_service.features.credential_text;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.mail.internet.MimeMessage;
import jakarta.mail.internet.MimeMultipart;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.util.ReflectionUtils;
import vacademy.io.notification_service.features.announcements.client.AdminCoreServiceClient;
import vacademy.io.notification_service.features.announcements.service.EmailConfigurationService;
import vacademy.io.notification_service.features.announcements.service.InstituteAnnouncementSettingsService;
import vacademy.io.notification_service.features.announcements.service.UserAnnouncementPreferenceService;
import vacademy.io.notification_service.features.bounced_emails.service.BouncedEmailService;
import vacademy.io.notification_service.features.chatbot_flow.repository.NotificationTemplateRepository;
import vacademy.io.notification_service.features.email_billing.BlockedEmailStore;
import vacademy.io.notification_service.features.email_billing.EmailBillingGate;
import vacademy.io.notification_service.features.email_billing.EmailUsageStore;
import vacademy.io.notification_service.features.email_sending_controls.repository.DeferredEmailRepository;
import vacademy.io.notification_service.features.email_sending_controls.service.DeferredEmailService;
import vacademy.io.notification_service.features.email_sending_controls.service.EmailDailyQuotaService;
import vacademy.io.notification_service.features.email_sending_controls.service.EmailUnsubscribeService;
import vacademy.io.notification_service.features.email_sending_controls.service.UnsubscribeMailer;
import vacademy.io.notification_service.features.firebase_notifications.service.PushNotificationService;
import vacademy.io.notification_service.features.notification_log.entity.NotificationLog;
import vacademy.io.notification_service.features.notification_log.repository.NotificationLogRepository;
import vacademy.io.notification_service.features.notification_log.service.NotificationLogAttachmentStore;
import vacademy.io.notification_service.features.send.dto.UnifiedSendRequest;
import vacademy.io.notification_service.features.send.dto.UnifiedSendResponse;
import vacademy.io.notification_service.features.send.repository.SendBatchRepository;
import vacademy.io.notification_service.features.send.service.BatchProcessorService;
import vacademy.io.notification_service.features.send.service.BulkEmailDailyBudget;
import vacademy.io.notification_service.features.send.service.BulkEmailLanes;
import vacademy.io.notification_service.features.send.service.EmailCcResolver;
import vacademy.io.notification_service.features.send.service.UnifiedSendService;
import vacademy.io.notification_service.institute.InstituteInfoDTO;
import vacademy.io.notification_service.institute.InstituteInternalService;
import vacademy.io.notification_service.service.EmailDispatcher;
import vacademy.io.notification_service.service.EmailService;
import vacademy.io.notification_service.service.WhatsAppService;

import java.io.ByteArrayOutputStream;
import java.lang.reflect.Modifier;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * The way of a mail from its sender's request to its log row: the real send and mail services, with
 * what leaves and what is stored collected.
 */
final class MailRig {

    static final String INST = "inst-1";
    static final String OFFICE = "office@example.com";
    static final ObjectMapper JSON = new ObjectMapper();

    /** One mail as it left: the whole message but for its time and its random parts, and its text. */
    record Sent(String message, String text) {

        private static Sent of(MimeMessage mail) throws Exception {
            mail.saveChanges();
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            mail.writeTo(out);
            return new Sent(out.toString(StandardCharsets.UTF_8)
                    // The random number is not always of one length, and a longer line is folded.
                    .replaceAll("\\s+boundary=", " boundary=")
                    .replaceAll("=_Part_[0-9_.]+", "=_Part")
                    .replaceAll("(?m)^(Date|Message-ID|X-SES-MESSAGE-TAGS): .*$", "$1: -"),
                    (String) ((MimeMultipart) mail.getContent()).getBodyPart(0).getContent());
        }
    }

    final EmailBillingGate gate = mock(EmailBillingGate.class);
    final EmailUsageStore usage = mock(EmailUsageStore.class);
    final EmailDailyQuotaService quota = mock(EmailDailyQuotaService.class);
    final NotificationTemplateRepository templates = mock(NotificationTemplateRepository.class);
    final NotificationLogAttachmentStore files = mock(NotificationLogAttachmentStore.class);
    final SendBatchRepository batches = mock(SendBatchRepository.class);
    final DeferredEmailService deferred;
    final EmailService mail;
    final UnifiedSendService send;
    final List<NotificationLog> rows = new ArrayList<>();
    final List<Sent> sent = new ArrayList<>();
    /** The switch of the services, see {@link #switchedTo}. */
    CredentialMailText text = CredentialMailText.keeping();
    private final InstituteInternalService institutes = mock(InstituteInternalService.class);

    MailRig() throws Exception {
        this(mock(DeferredEmailRepository.class), mock(BlockedEmailStore.class));
    }

    MailRig(DeferredEmailRepository waiting, BlockedEmailStore blocked) throws Exception {
        JavaMailSender server = mock(JavaMailSender.class);
        doAnswer(inv -> sent.add(Sent.of(inv.getArgument(0)))).when(server).send(any(MimeMessage.class));
        EmailDispatcher dispatcher = mock(EmailDispatcher.class);
        doAnswer(inv -> {
            ((Runnable) inv.getArgument(0)).run();
            return null;
        }).when(dispatcher).sendEmail(any());
        NotificationLogRepository logs = mock(NotificationLogRepository.class);
        when(logs.save(any(NotificationLog.class))).thenAnswer(inv -> {
            rows.add(inv.getArgument(0));
            return inv.getArgument(0);
        });
        when(gate.allows(any(), any(), anyInt())).thenReturn(true);
        // The office of the institute gets a copy of the enrolment mail, as its settings say.
        EmailCcResolver copies = mock(EmailCcResolver.class);
        when(copies.resolve(any(), any())).thenReturn(EmailCcResolver.CopyRecipients.none());
        when(copies.resolve(INST, "LEARNER_ENROLL"))
                .thenReturn(new EmailCcResolver.CopyRecipients(List.of(OFFICE), "BCC"));

        deferred = new DeferredEmailService(waiting, JSON);
        // Engine outreach carries the unsubscribe footer (Q1): here it leaves the mail as it is.
        UnsubscribeMailer unsubscribe = mock(UnsubscribeMailer.class);
        when(unsubscribe.withFooter(any(), any(), any(), any(), any())).thenAnswer(inv -> inv.getArgument(0));
        mail = new EmailService(server, institutes, JSON, dispatcher,
                mock(InstituteAnnouncementSettingsService.class), mock(EmailConfigurationService.class),
                mock(BouncedEmailService.class), logs, quota, deferred, mock(EmailUnsubscribeService.class),
                unsubscribe, gate, usage, blocked);
        ReflectionTestUtils.setField(mail, "from", "Platform <noreply@example.com>");
        ReflectionTestUtils.setField(mail, "sesConfigurationSet", "cs");
        ReflectionTestUtils.setField(mail, "awsSqsEnabled", false);
        mail.setAttachmentStore(files);
        send = new UnifiedSendService(mock(WhatsAppService.class), mail, mock(PushNotificationService.class),
                batches, JSON, new BatchProcessorService(batches, JSON, mock(BulkEmailLanes.class), logs,
                mock(BulkEmailDailyBudget.class)), templates,
                mock(UserAnnouncementPreferenceService.class), copies, logs, mock(AdminCoreServiceClient.class),
                gate, blocked);
        send.setNotificationLogAttachmentStore(files);
        send.init();
    }

    /** From now on the services run with this value of credential-mails.text. */
    MailRig switchedTo(String value) {
        text = new CredentialMailText(value);
        send.setCredentialMailText(text);
        mail.setCredentialMailText(text);
        return this;
    }

    /** The institute's main sender goes out from its own address, one mail a day; the day is full, or not. */
    MailRig oneMailADay(boolean full) {
        InstituteInfoDTO institute = new InstituteInfoDTO();
        institute.setSetting("{\"setting\":{\"EMAIL_SETTING\":{\"data\":{\"UTILITY_EMAIL\":"
                + "{\"from\":\"School <school@example.com>\",\"max_per_day\":1}}}}}");
        when(institutes.getInstituteByInstituteIdCached(INST)).thenReturn(institute);
        when(quota.tryReserve(any(), any(), eq(1))).thenReturn(!full);
        return this;
    }

    /** Sends the request and answers with the status of its one recipient. */
    String send(String request) throws Exception {
        UnifiedSendResponse response = send.send(JSON.readValue(request, UnifiedSendRequest.class));
        return response.getResults().get(0).getStatus();
    }

    /** The one log row written so far. */
    Map<String, Object> row() throws Exception {
        assertEquals(1, rows.size());
        return row(rows.get(0));
    }

    /** Every stored value of a log row by its field, but for the time and the random ids. */
    static Map<String, Object> row(NotificationLog log) throws Exception {
        Map<String, Object> values = values(log);
        values.keySet().removeAll(List.of("id", "sourceId", "notificationDate"));
        values.computeIfPresent("messagePayload", (field, json) -> {
            try {
                return JSON.readValue((String) json, TreeMap.class);
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        });
        return values;
    }

    /** Every value of an object by its field. */
    static Map<String, Object> values(Object row) {
        Map<String, Object> values = new TreeMap<>();
        ReflectionUtils.doWithFields(row.getClass(), field -> {
            field.setAccessible(true);
            if (field.get(row) != null) values.put(field.getName(), field.get(row));
        }, field -> !Modifier.isStatic(field.getModifiers()));
        return values;
    }
}
