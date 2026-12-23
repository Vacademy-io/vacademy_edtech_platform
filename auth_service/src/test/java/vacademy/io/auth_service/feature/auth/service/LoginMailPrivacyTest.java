package vacademy.io.auth_service.feature.auth.service;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.ArgumentCaptor;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.core.env.PropertiesPropertySource;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.test.util.ReflectionTestUtils;
import vacademy.io.auth_service.feature.auth.service.LoginMailSenders.Mail;
import vacademy.io.auth_service.feature.notification.dto.unified.UnifiedSendRequest;
import vacademy.io.auth_service.feature.notification.service.NotificationService;
import vacademy.io.common.auth.entity.User;
import vacademy.io.common.core.internal_api_wrapper.InternalClientUtils;
import vacademy.io.common.notification.dto.GenericEmailRequest;
import vacademy.io.common.product.ProductConfigDTO;

import java.io.InputStream;
import java.util.List;
import java.util.Properties;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static vacademy.io.auth_service.feature.auth.service.LoginMailSenders.INSTITUTE;
import static vacademy.io.auth_service.feature.auth.service.LoginMailSenders.person;

/**
 * {@code credential-mails.text}: with {@code drop} notification-service is asked to keep a note of a
 * learner's login mail as well, and nothing else about any request differs.
 */
class LoginMailPrivacyTest {

    private static final String ONLY_THE_TEXT = "true,\"confidentialTextOnly\":true";

    private static LoginMailSenders senders(String value) {
        LoginMailSenders senders = new LoginMailSenders();
        ReflectionTestUtils.setField(senders.notifications, "loginMailPrivacy", new LoginMailPrivacy(value));
        return senders;
    }

    private static GenericEmailRequest mail() {
        GenericEmailRequest mail = new GenericEmailRequest();
        mail.setTo("person-1@example.com");
        mail.setSubject("A subject");
        mail.setBody("<p>A text</p>");
        return mail;
    }

    @ParameterizedTest
    @EnumSource
    void aLearnersLogin(Mail mail) throws Exception {
        User learner = person("person-1", "STUDENT");
        LoginMailSenders keep = senders("keep");
        LoginMailSenders drop = senders("drop");

        assertEquals(List.of(mail.request("person-1", "null")), keep.send(mail, learner));
        assertEquals(List.of(mail.request("person-1", ONLY_THE_TEXT)), drop.send(mail, learner));
        assertEquals(keep.texts, drop.texts);
    }

    @ParameterizedTest
    @EnumSource
    void aStaffMembersLogin(Mail mail) throws Exception {
        for (String value : List.of("keep", "drop")) {
            assertEquals(List.of(mail.request("person-1", "true")),
                    senders(value).send(mail, person("person-1", "TEACHER")), value);
        }
    }

    @Test
    void staffAndLearnersInOneList() {
        List<JsonNode> requests = senders("drop").send(Mail.SHARED, person("person-1", "STUDENT"),
                person("person-2", "TEACHER"), person("person-3", "STUDENT"));

        assertEquals(2, requests.size());
        assertEquals(List.of("person-2"), requests.get(0).get("recipients").findValuesAsText("userId"));
        assertEquals("true", requests.get(0).at("/options/confidential").asText());
        assertTrue(requests.get(0).at("/options/confidentialTextOnly").isMissingNode());
        assertEquals(List.of("person-1", "person-3"), requests.get(1).get("recipients").findValuesAsText("userId"));
        assertEquals("true", requests.get(1).at("/options/confidential").asText());
        assertEquals("true", requests.get(1).at("/options/confidentialTextOnly").asText());
    }

    @Test
    void mailsWithoutALearnersLogin() {
        LoginMailSenders keep = senders("keep");
        LoginMailSenders drop = senders("drop");
        User person = person("person-1", "ADMIN");
        ProductConfigDTO product = ProductConfigDTO.builder().productKey("example").displayName("Example Product")
                .fromEmail("hello@example.com").fromName("Example Product").loginUrl("https://app.example.com").build();

        List<JsonNode> welcome = keep.requestsOf(() ->
                keep.accounts.sendWelcomeMailToUser(person, INSTITUTE, person.getRoles(), product));
        assertEquals("true", welcome.get(0).at("/options/confidential").asText());
        assertEquals(welcome, drop.requestsOf(() ->
                drop.accounts.sendWelcomeMailToUser(person, INSTITUTE, person.getRoles(), product)));

        List<JsonNode> other = keep.requestsOf(() -> keep.notifications.sendGenericHtmlMailViaUnified(mail(), INSTITUTE));
        assertTrue(other.get(0).at("/options/confidential").isNull());
        assertEquals(other, drop.requestsOf(() ->
                drop.notifications.sendGenericHtmlMailViaUnified(mail(), INSTITUTE)));
        assertEquals(other, drop.requestsOf(() ->
                drop.notifications.sendGenericHtmlMailViaUnifiedAsBoolean(mail(), INSTITUTE)));
    }

    // ==================== The switch ====================

    @ParameterizedTest
    @CsvSource(nullValues = "none", value = {"drop,true", "' DROP ',true", "Drop,true", "keep,false", "none,false",
            "'',false", "' ',false", "true,false", "dropped,false", "enforce,false"})
    void onlyTheWordDropDrops(String value, boolean drops) {
        UnifiedSendRequest.SendOptions mail = new UnifiedSendRequest.SendOptions();
        new LoginMailPrivacy(value).mark(mail, false);
        assertEquals(drops ? true : null, mail.getConfidential());
        assertEquals(drops ? true : null, mail.getConfidentialTextOnly());
    }

    @Test
    void theValueInUseIsWrittenOnceAtStart() {
        ListAppender<ILoggingEvent> written = new ListAppender<>();
        written.start();
        Logger log = (Logger) LoggerFactory.getLogger(LoginMailPrivacy.class);
        Level before = log.getLevel();
        log.setLevel(Level.TRACE);
        log.addAppender(written);
        try {
            assertEquals(1, senders("drop").send(Mail.WELCOME, person("person-1", "STUDENT")).size());
            assertEquals(1, senders("anything else").send(Mail.WELCOME, person("person-1", "STUDENT")).size());
        } finally {
            log.detachAppender(written);
            log.setLevel(before);
        }
        assertEquals(List.of("INFO credential-mails.text=drop", "INFO credential-mails.text=keep"),
                written.list.stream().map(line -> line.getLevel() + " " + line.getFormattedMessage()).toList());
    }

    @Test
    void theDeploymentSetsItWithOneVariable() throws Exception {
        assertNull(markedInADeployment(null).getConfidentialTextOnly());
        assertEquals(true, markedInADeployment("drop").getConfidentialTextOnly());
    }

    /** What a learner's login mail says when the service starts with this value of the variable. */
    private static UnifiedSendRequest.SendOptions markedInADeployment(String value) throws Exception {
        Properties declared = new Properties();
        try (InputStream in = LoginMailPrivacyTest.class.getResourceAsStream("/application.properties")) {
            declared.load(in);
        }
        assertEquals("${CREDENTIAL_MAILS_TEXT:keep}", declared.getProperty("credential-mails.text"));
        MockEnvironment deployment = new MockEnvironment();
        deployment.getPropertySources().addLast(new PropertiesPropertySource("application", declared));
        if (value != null) {
            deployment.setProperty("CREDENTIAL_MAILS_TEXT", value);
        }
        InternalClientUtils client = mock(InternalClientUtils.class);
        when(client.makeHmacRequest(any(), any(), any(), any(), any())).thenReturn(ResponseEntity.ok("{\"accepted\":1}"));
        try (AnnotationConfigApplicationContext service = new AnnotationConfigApplicationContext()) {
            service.setEnvironment(deployment);
            service.getBeanFactory().registerSingleton("internalClientUtils", client);
            service.register(LoginMailPrivacy.class, NotificationService.class);
            service.refresh();
            service.getBean(NotificationService.class).sendGenericHtmlMailViaUnified(mail(), INSTITUTE, false);
        }
        ArgumentCaptor<Object> request = ArgumentCaptor.forClass(Object.class);
        verify(client).makeHmacRequest(any(), any(), any(), any(), request.capture());
        return ((UnifiedSendRequest) request.getValue()).getOptions();
    }
}
