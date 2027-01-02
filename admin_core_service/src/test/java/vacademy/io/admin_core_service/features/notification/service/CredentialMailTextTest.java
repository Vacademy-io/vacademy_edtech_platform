package vacademy.io.admin_core_service.features.notification.service;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.PropertiesPropertySource;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.test.util.ReflectionTestUtils;
import vacademy.io.admin_core_service.features.enroll_invite.repository.EnrollInviteRepository;
import vacademy.io.admin_core_service.features.institute.entity.Template;
import vacademy.io.admin_core_service.features.institute.repository.TemplateRepository;
import vacademy.io.admin_core_service.features.institute.service.InstituteService;
import vacademy.io.admin_core_service.features.learner.service.LearnerInvitationLinkService;
import vacademy.io.admin_core_service.features.notification.dto.UnifiedSendRequest;
import vacademy.io.admin_core_service.features.notification.dto.UnifiedSendResponse;
import vacademy.io.admin_core_service.features.notification.entity.NotificationEventConfig;
import vacademy.io.admin_core_service.features.notification.enums.NotificationEventType;
import vacademy.io.admin_core_service.features.notification.enums.NotificationSourceType;
import vacademy.io.admin_core_service.features.notification.enums.NotificationTemplateType;
import vacademy.io.admin_core_service.features.notification.repository.NotificationEventConfigRepository;
import vacademy.io.admin_core_service.features.notification_service.service.NotificationService;
import vacademy.io.admin_core_service.features.notification_service.service.SendUniqueLinkService;
import vacademy.io.admin_core_service.features.packages.repository.PackageSessionRepository;
import vacademy.io.admin_core_service.features.shortlink.service.ShortUrlManagementService;
import vacademy.io.admin_core_service.features.user_subscription.service.CouponCodeService;
import vacademy.io.common.auth.dto.UserDTO;

import java.io.InputStream;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Properties;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * {@code credential-mails.text}: with {@code drop} the e-mails of two events (learner credentials
 * shared, guardian account created) carry the {@code confidential} option of the unified send;
 * with {@code keep} the request is the one sent without the switch. The real
 * {@link DynamicNotificationService} builds the request; the client that posts it is mocked.
 */
class CredentialMailTextTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String INSTITUTE = "inst-1";
    private static final String TEMPLATE = "template-1";

    private final NotificationEventConfigRepository bindings = mock(NotificationEventConfigRepository.class);
    private final SendUniqueLinkService otherPath = mock(SendUniqueLinkService.class);
    private final NotificationService client = mock(NotificationService.class);
    private final TemplateRepository templates = mock(TemplateRepository.class);

    @BeforeEach
    void setUp() {
        Template template = new Template();
        template.setId(TEMPLATE);
        template.setInstituteId(INSTITUTE);
        template.setName("login_details");
        template.setSubject("Your login");
        template.setContent("<p>{{username}} / {{password}}</p>");
        when(templates.findById(TEMPLATE)).thenReturn(Optional.of(template));
        when(otherPath.buildVariablesMap(any(Template.class), any())).thenAnswer(inv -> {
            Map<String, String> variables = new HashMap<>();
            variables.put("user_name", "name-learner-1");
            variables.put("user_password", "stored-pw");
            return variables;
        });
        when(client.sendUnified(any())).thenReturn(new UnifiedSendResponse());
        // Every event has the same template bound for the institute, on every channel.
        when(bindings.findFirstByEventNameAndSourceTypeAndSourceIdAndTemplateTypeAndIsActiveTrueOrderByUpdatedAtDesc(
                any(), eq(NotificationSourceType.INSTITUTE), eq(INSTITUTE), any()))
                .thenAnswer(inv -> {
                    NotificationEventType event = inv.getArgument(0);
                    NotificationTemplateType channel = inv.getArgument(3);
                    NotificationEventConfig binding = new NotificationEventConfig(event,
                            NotificationSourceType.INSTITUTE, INSTITUTE, channel, TEMPLATE);
                    binding.setTemplateName("login_details");
                    return Optional.of(binding);
                });
    }

    /** The sender as the service builds it; {@code value} null leaves the switch out altogether. */
    private DynamicNotificationService sender(String value) {
        DynamicNotificationService sender = new DynamicNotificationService(bindings,
                mock(PackageSessionRepository.class), otherPath, client, templates,
                mock(LearnerInvitationLinkService.class), mock(InstituteService.class),
                mock(WatiContactAttributeService.class), mock(CouponCodeService.class),
                mock(ShortUrlManagementService.class), mock(EnrollInviteRepository.class));
        if (value != null) {
            ReflectionTestUtils.setField(sender, "credentialMailText", new CredentialMailText(value));
        }
        return sender;
    }

    private static UserDTO learner() {
        UserDTO learner = new UserDTO();
        learner.setId("learner-1");
        learner.setFullName("Person learner-1");
        learner.setEmail("learner-1@example.com");
        learner.setMobileNumber("15550100");
        return learner;
    }

    /** The one request posted since the last call of this method. */
    private UnifiedSendRequest posted() {
        ArgumentCaptor<UnifiedSendRequest> request = ArgumentCaptor.forClass(UnifiedSendRequest.class);
        verify(client).sendUnified(request.capture());
        clearInvocations(client);
        return request.getValue();
    }

    private UnifiedSendRequest learnerCredentials(String value, NotificationTemplateType channel) {
        assertTrue(sender(value).sendLearnerCredentialsNotification(INSTITUTE, channel, learner(),
                "name-learner-1", "stored-pw", null));
        return posted();
    }

    private UnifiedSendRequest guardianAccountCreated(String value) {
        sender(value).sendGuardianAccountCreatedNotification(INSTITUTE, "Person guardian-1", "name-guardian-1",
                "guardian-1@example.com", "guardian-pw", "Person learner-1", "learner-1@example.com", "GUARDIAN");
        return posted();
    }

    private UnifiedSendRequest passwordReset(String value) {
        assertTrue(sender(value).sendLearnerPasswordResetNotification(INSTITUTE, NotificationTemplateType.EMAIL,
                learner(), "name-learner-1", "https://portal.example.com/reset", "https://portal.example.com/{username}",
                null));
        return posted();
    }

    private static ObjectNode json(UnifiedSendRequest request) {
        return JSON.valueToTree(request);
    }

    @Test
    @DisplayName("keep: the request of a credentials e-mail has no confidential option, in the object or in its JSON")
    void keepSendsTheRequestWithoutTheOption() {
        for (String value : Arrays.asList("keep", null)) {
            for (UnifiedSendRequest request : List.of(learnerCredentials(value, NotificationTemplateType.EMAIL),
                    guardianAccountCreated(value))) {
                assertEquals("EMAIL", request.getChannel());
                assertNull(request.getOptions().getConfidential());
                assertFalse(json(request).get("options").has("confidential"));
                // The message itself: the address, the template text and the password it is handed.
                assertEquals("Your login", request.getOptions().getEmailSubject());
                assertEquals("stored-pw", request.getRecipients().get(0).getVariables().get("password"));
            }
        }
    }

    @Test
    @DisplayName("drop: the same request with confidential=true, and nothing else changed")
    void dropSendsTheSameRequestMarkedConfidential() {
        UnifiedSendRequest kept = learnerCredentials("keep", NotificationTemplateType.EMAIL);
        UnifiedSendRequest dropped = learnerCredentials("drop", NotificationTemplateType.EMAIL);
        assertEquals(Boolean.TRUE, dropped.getOptions().getConfidential());
        assertEquals("event:LEARNER_CREDENTIALS_SHARED", dropped.getOptions().getSource());
        assertSameButForTheOption(kept, dropped);

        UnifiedSendRequest keptForGuardian = guardianAccountCreated("keep");
        UnifiedSendRequest droppedForGuardian = guardianAccountCreated("drop");
        assertEquals(Boolean.TRUE, droppedForGuardian.getOptions().getConfidential());
        assertEquals("event:GUARDIAN_ACCOUNT_CREATED", droppedForGuardian.getOptions().getSource());
        assertEquals("guardian-1@example.com", droppedForGuardian.getRecipients().get(0).getEmail());
        assertSameButForTheOption(keptForGuardian, droppedForGuardian);
    }

    private static void assertSameButForTheOption(UnifiedSendRequest kept, UnifiedSendRequest dropped) {
        ObjectNode droppedJson = json(dropped);
        JsonNode option = ((ObjectNode) droppedJson.get("options")).remove("confidential");
        assertTrue(option.isBoolean() && option.booleanValue());
        assertEquals(json(kept), droppedJson);
    }

    @Test
    @DisplayName("drop: a template named for one send is marked the same way")
    void dropMarksASendWithATemplateNamedForIt() {
        assertTrue(sender("drop").sendLearnerCredentialsNotification(INSTITUTE, NotificationTemplateType.EMAIL,
                learner(), "name-learner-1", "stored-pw", TEMPLATE));
        assertEquals(Boolean.TRUE, posted().getOptions().getConfidential());

        assertTrue(sender("keep").sendLearnerCredentialsNotification(INSTITUTE, NotificationTemplateType.EMAIL,
                learner(), "name-learner-1", "stored-pw", TEMPLATE));
        assertNull(posted().getOptions().getConfidential());
    }

    @Test
    @DisplayName("drop: a WhatsApp message of these events and an e-mail of another event are sent as with keep")
    void dropLeavesOtherMessagesAlone() {
        UnifiedSendRequest whatsApp = learnerCredentials("drop", NotificationTemplateType.WHATSAPP);
        assertEquals("WHATSAPP", whatsApp.getChannel());
        assertNull(whatsApp.getOptions().getConfidential());
        // The WhatsApp message is handed the password as a parameter with either value.
        assertEquals("stored-pw", whatsApp.getRecipients().get(0).getVariables().get("password"));
        assertEquals(json(learnerCredentials("keep", NotificationTemplateType.WHATSAPP)), json(whatsApp));

        UnifiedSendRequest reset = passwordReset("drop");
        assertEquals("event:LEARNER_PASSWORD_RESET", reset.getOptions().getSource());
        assertNull(reset.getOptions().getConfidential());
        assertEquals(json(passwordReset("keep")), json(reset));
    }

    @Test
    @DisplayName("when the send fails: keep tries the other path, drop does not, so no copy with its text is kept")
    void aFailedSendIsNotRetriedOnThePathThatKeepsTheText() {
        when(client.sendUnified(any())).thenThrow(new IllegalStateException("no answer"));

        sender("keep").sendLearnerCredentialsNotification(INSTITUTE, NotificationTemplateType.EMAIL, learner(),
                "name-learner-1", "stored-pw", null);
        verify(otherPath).sendUniqueLinkByEmailByEnrollInvite(eq(INSTITUTE), eq(learner()), eq(TEMPLATE), any(),
                any(), eq("event:LEARNER_CREDENTIALS_SHARED"));

        clearInvocations(otherPath);
        sender("drop").sendLearnerCredentialsNotification(INSTITUTE, NotificationTemplateType.EMAIL, learner(),
                "name-learner-1", "stored-pw", null);
        verify(otherPath, never()).sendUniqueLinkByEmailByEnrollInvite(any(), any(), any(), any(), any(), any());

        // An e-mail of another event keeps its second try with drop.
        sender("drop").sendLearnerPasswordResetNotification(INSTITUTE, NotificationTemplateType.EMAIL, learner(),
                "name-learner-1", "https://portal.example.com/reset", "https://portal.example.com/{username}", null);
        verify(otherPath).sendUniqueLinkByEmailByEnrollInvite(eq(INSTITUTE), eq(learner()), eq(TEMPLATE), any(),
                any(), eq("event:LEARNER_PASSWORD_RESET"));
    }

    @Test
    @DisplayName("only the word drop drops; any other value keeps")
    void onlyTheWordDropDrops() {
        NotificationEventConfig credentialsMail = new NotificationEventConfig(
                NotificationEventType.LEARNER_CREDENTIALS_SHARED, NotificationSourceType.INSTITUTE, INSTITUTE,
                NotificationTemplateType.EMAIL, TEMPLATE);
        for (String value : List.of("drop", " DROP ", "Drop")) {
            assertTrue(new CredentialMailText(value).dropsTextOf(credentialsMail), value);
        }
        for (String value : Arrays.asList("keep", null, "", " ", "true", "dropped", "off", "enforce")) {
            assertFalse(new CredentialMailText(value).dropsTextOf(credentialsMail), "value: " + value);
        }

        CredentialMailText drop = new CredentialMailText("drop");
        assertTrue(drop.dropsTextOf(new NotificationEventConfig(NotificationEventType.GUARDIAN_ACCOUNT_CREATED,
                NotificationSourceType.INSTITUTE, INSTITUTE, NotificationTemplateType.EMAIL, TEMPLATE)));
        assertFalse(drop.dropsTextOf(new NotificationEventConfig(NotificationEventType.LEARNER_CREDENTIALS_SHARED,
                NotificationSourceType.INSTITUTE, INSTITUTE, NotificationTemplateType.WHATSAPP, TEMPLATE)));
        assertFalse(drop.dropsTextOf(new NotificationEventConfig(NotificationEventType.LEARNER_PASSWORD_RESET,
                NotificationSourceType.INSTITUTE, INSTITUTE, NotificationTemplateType.EMAIL, TEMPLATE)));
        assertFalse(drop.dropsTextOf(null));
    }

    @Test
    @DisplayName("the value in use is written once when the switch is built")
    void theValueInUseIsWrittenAtStart() {
        Logger logger = (Logger) LoggerFactory.getLogger(CredentialMailText.class);
        Level before = logger.getLevel();
        ListAppender<ILoggingEvent> lines = new ListAppender<>();
        lines.start();
        logger.setLevel(Level.INFO);
        logger.addAppender(lines);
        try {
            new CredentialMailText("drop");
            new CredentialMailText("keep");
            new CredentialMailText("anything else");
        } finally {
            logger.detachAppender(lines);
            logger.setLevel(before);
        }
        assertEquals(List.of("INFO credential-mails.text=drop", "INFO credential-mails.text=keep",
                "INFO credential-mails.text=keep"),
                lines.list.stream().map(e -> e.getLevel() + " " + e.getFormattedMessage()).toList());
    }

    @Test
    @DisplayName("the value is keep unless the deployment sets CREDENTIAL_MAILS_TEXT")
    void keepUnlessTheDeploymentSaysOtherwise() throws Exception {
        Properties declared = new Properties();
        try (InputStream in = getClass().getResourceAsStream("/application.properties")) {
            declared.load(in);
        }
        assertEquals("${CREDENTIAL_MAILS_TEXT:keep}", declared.getProperty("credential-mails.text"));
        Value read = CredentialMailText.class.getConstructors()[0].getParameters()[0].getAnnotation(Value.class);
        assertEquals("${credential-mails.text:keep}", read.value());

        MockEnvironment deployment = new MockEnvironment();
        deployment.getPropertySources().addLast(new PropertiesPropertySource("application", declared));
        assertEquals("keep", deployment.resolveRequiredPlaceholders(read.value()));
        deployment.setProperty("CREDENTIAL_MAILS_TEXT", "drop");
        assertEquals("drop", deployment.resolveRequiredPlaceholders(read.value()));
    }

    @Test
    @DisplayName("the template of a send: the one named for it, else the institute's binding, else the platform's")
    void theTemplateOfASend() {
        DynamicNotificationService sender = sender("keep");
        NotificationEventType event = NotificationEventType.LEARNER_CREDENTIALS_SHARED;
        NotificationTemplateType email = NotificationTemplateType.EMAIL;

        assertEquals("template-named", sender.templateIdForSend(event, INSTITUTE, email, "template-named"));
        assertEquals(TEMPLATE, sender.templateIdForSend(event, INSTITUTE, email, null));
        assertEquals(TEMPLATE, sender.templateIdForSend(event, INSTITUTE, email, " "));

        // An institute with no binding of its own uses the platform's; with neither there is none.
        when(bindings.findFirstByEventNameAndSourceTypeAndSourceIdAndTemplateTypeAndIsActiveTrueOrderByUpdatedAtDesc(
                event, NotificationSourceType.INSTITUTE, "DEFAULT", email))
                .thenReturn(Optional.of(new NotificationEventConfig(event, NotificationSourceType.INSTITUTE,
                        "DEFAULT", email, "template-platform")));
        assertEquals("template-platform", sender.templateIdForSend(event, "inst-9", email, null));
        assertNull(sender.templateIdForSend(NotificationEventType.GUARDIAN_ACCOUNT_CREATED, "inst-9", email, null));
    }
}
