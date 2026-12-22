package vacademy.io.notification_service.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.mail.internet.MimeMessage;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.test.util.ReflectionTestUtils;
import vacademy.io.notification_service.features.announcements.service.EmailConfigurationService;
import vacademy.io.notification_service.features.announcements.service.InstituteAnnouncementSettingsService;
import vacademy.io.notification_service.features.bounced_emails.service.BouncedEmailService;
import vacademy.io.notification_service.features.email_billing.BlockedEmailStore;
import vacademy.io.notification_service.features.email_billing.EmailBillingClass;
import vacademy.io.notification_service.features.email_billing.EmailBillingGate;
import vacademy.io.notification_service.features.email_billing.EmailUsageStore;
import vacademy.io.notification_service.features.email_sending_controls.service.DeferredEmailService;
import vacademy.io.notification_service.features.email_sending_controls.service.EmailDailyQuotaService;
import vacademy.io.notification_service.features.email_sending_controls.service.EmailUnsubscribeService;
import vacademy.io.notification_service.features.email_sending_controls.service.UnsubscribeMailer;
import vacademy.io.notification_service.features.notification_log.entity.NotificationLog;
import vacademy.io.notification_service.features.notification_log.repository.NotificationLogRepository;
import vacademy.io.notification_service.institute.InstituteInfoDTO;
import vacademy.io.notification_service.institute.InstituteInternalService;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** Login details reach their reader and are kept nowhere else, and only our mail servers carry them. */
class EmailServiceConfidentialTest {

    private static final String INST = "inst-1";
    private static final String TO = "person37@example.com";
    private static final String TEXT = "<p>Your password: kestrel-42</p>";
    private static final String PLATFORM_FROM = "Platform <noreply@example.com>";

    private final JavaMailSender platform = mock(JavaMailSender.class);
    private final InstituteInternalService institutes = mock(InstituteInternalService.class);
    private final EmailBillingGate gate = mock(EmailBillingGate.class);
    private final EmailDailyQuotaService quota = mock(EmailDailyQuotaService.class);
    private final DeferredEmailService deferred = mock(DeferredEmailService.class);
    private final BlockedEmailStore blocked = mock(BlockedEmailStore.class);
    private final NotificationLogRepository logs = mock(NotificationLogRepository.class);
    private EmailService service;

    @BeforeEach
    void setUp() throws Exception {
        EmailDispatcher dispatcher = mock(EmailDispatcher.class);
        service = new EmailService(platform, institutes, new ObjectMapper(), dispatcher,
                mock(InstituteAnnouncementSettingsService.class), mock(EmailConfigurationService.class),
                mock(BouncedEmailService.class), logs, quota, deferred, mock(EmailUnsubscribeService.class),
                mock(UnsubscribeMailer.class), gate, mock(EmailUsageStore.class), blocked);
        ReflectionTestUtils.setField(service, "from", PLATFORM_FROM);
        ReflectionTestUtils.setField(service, "sesConfigurationSet", "cs");
        ReflectionTestUtils.setField(service, "awsSqsEnabled", false);
        doAnswer(inv -> {
            ((Runnable) inv.getArgument(0)).run();
            return null;
        }).when(dispatcher).sendEmail(any());
        // An institute out of credits: only free mail goes.
        when(gate.allows(any(), eq(EmailBillingClass.FREE), anyInt())).thenReturn(true);
    }

    private void sender(String fields) {
        InstituteInfoDTO institute = new InstituteInfoDTO();
        institute.setSetting("{\"setting\":{\"EMAIL_SETTING\":{\"data\":{\"UTILITY_EMAIL\":{" + fields + "}}}}}");
        when(institutes.getInstituteByInstituteIdCached(INST)).thenReturn(institute);
    }

    private EmailService.SendOutcome sendConfidential() {
        return service.sendConfidentialHtmlEmail(TO, "Your login", "unified-send", TEXT, INST, null, null,
                "UTILITY_EMAIL", null, null, Map.of());
    }

    @Test
    void theLogKeepsANoteInsteadOfTheText() {
        assertEquals(EmailService.SendOutcome.SENT, sendConfidential());

        verify(platform).send(any(MimeMessage.class));
        ArgumentCaptor<NotificationLog> row = ArgumentCaptor.forClass(NotificationLog.class);
        verify(logs).save(row.capture());
        assertEquals(EmailService.CONFIDENTIAL_NOTE, row.getValue().getBody());
    }

    @Test
    void itIsNotHeldForLaterWhenTheDayIsFullOrCreditsAreOut() {
        sender("\"from\":\"School <school@example.com>\",\"max_per_day\":1");
        when(quota.tryReserve(any(), any(), eq(1))).thenReturn(false);

        assertEquals(EmailService.SendOutcome.SENT, sendConfidential());

        verify(platform).send(any(MimeMessage.class));
        verifyNoInteractions(deferred, blocked);
    }

    @Test
    void anOrdinaryMailIsStillStored() {
        service.sendHtmlEmail(TO, "Class today", "unified-send", "<p>hi</p>", INST, null, null, "UTILITY_EMAIL",
                null, null, null, null, EmailBillingClass.FREE);
        ArgumentCaptor<NotificationLog> row = ArgumentCaptor.forClass(NotificationLog.class);
        verify(logs).save(row.capture());
        assertEquals("<p>hi</p>", row.getValue().getBody());

        assertEquals(EmailService.SendOutcome.SKIPPED_NO_CREDITS, service.sendHtmlEmail(TO, "Offer", "unified-send",
                "<p>offer</p>", INST, null, null, "UTILITY_EMAIL", null, null, null, null,
                EmailBillingClass.BILLABLE));
        verify(blocked).save(eq(INST), eq(TO), any(), any(), eq("Offer"), eq("<p>offer</p>"), any(), any(), any(),
                any(), any(), any(), anyInt());
    }

    @Test
    void anInstitutesLoginIsUsedOnOurServersOnly() {
        String login = "\"from\":\"School <school@example.com>\",\"port\":587,\"username\":\"school-login\","
                + "\"password\":\"kestrel-42\",\"host\":";

        sender(login + "\"email-smtp.ap-south-1.amazonaws.com\"");
        assertNotSame(platform, resolved().getKey());

        sender(login + "\"mail.example.org\"");
        assertSame(platform, resolved().getKey());
        assertEquals(PLATFORM_FROM, resolved().getValue());

        service.setSenderHosts("mail.example.org");
        assertNotSame(platform, resolved().getKey());
    }

    private EmailService.ResolvedSender resolved() {
        EmailService.ResolvedSender sender =
                ReflectionTestUtils.invokeMethod(service, "getMailSenderConfig", INST, "UTILITY_EMAIL");
        assertFalse(sender == null);
        return sender;
    }
}
