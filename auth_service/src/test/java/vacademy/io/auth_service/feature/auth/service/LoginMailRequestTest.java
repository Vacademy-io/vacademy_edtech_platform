package vacademy.io.auth_service.feature.auth.service;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import vacademy.io.auth_service.feature.auth.service.LoginMailSenders.Mail;
import vacademy.io.common.auth.entity.User;
import vacademy.io.common.notification.dto.GenericEmailRequest;
import vacademy.io.common.product.ProductConfigDTO;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static vacademy.io.auth_service.feature.auth.service.LoginMailSenders.INSTITUTE;
import static vacademy.io.auth_service.feature.auth.service.LoginMailSenders.PASSWORD;
import static vacademy.io.auth_service.feature.auth.service.LoginMailSenders.person;

/**
 * What notification-service is asked for each mail that carries a person's login, as long as the
 * deployment says nothing about the text of these mails: a staff member's is confidential, and a
 * learner's differs from it in nothing else.
 */
class LoginMailRequestTest {

    private final LoginMailSenders senders = new LoginMailSenders();

    @ParameterizedTest
    @EnumSource
    void aLearnersLogin(Mail mail) throws Exception {
        assertEquals(List.of(mail.request("person-1", "null")), senders.send(mail, person("person-1", "STUDENT")));
    }

    @ParameterizedTest
    @EnumSource
    void aStaffMembersLogin(Mail mail) throws Exception {
        assertEquals(List.of(mail.request("person-1", "true")), senders.send(mail, person("person-1", "TEACHER")));
    }

    @Test
    void theWelcomeOfASelfSignUp() throws Exception {
        User person = person("person-1", "ADMIN");
        ProductConfigDTO product = ProductConfigDTO.builder().productKey("example").displayName("Example Product")
                .fromEmail("hello@example.com").fromName("Example Product").loginUrl("https://app.example.com").build();

        List<JsonNode> requests = senders.requestsOf(() ->
                senders.accounts.sendWelcomeMailToUser(person, INSTITUTE, person.getRoles(), product));

        assertEquals("[{\"instituteId\":\"inst-1\",\"channel\":\"EMAIL\",\"templateName\":null,\"languageCode\":null,"
                + "\"recipients\":[{\"phone\":null,\"email\":\"person-1@example.com\",\"userId\":null,\"name\":null,"
                + "\"variables\":null}],\"options\":{\"emailSubject\":\"Welcome to Example Product\","
                + "\"emailBody\":\"(the text)\",\"emailType\":\"UTILITY_EMAIL\",\"billingClass\":\"FREE\","
                + "\"confidential\":true,\"source\":\"auth-service\",\"sourceId\":null,"
                + "\"fromEmail\":\"hello@example.com\",\"fromName\":\"Example Product\"}}]", requests.toString());
        assertTrue(senders.texts.get(0).contains(PASSWORD));
    }

    @Test
    void aMailWithoutALogin() {
        GenericEmailRequest mail = new GenericEmailRequest();
        mail.setTo("person-1@example.com");
        mail.setSubject("A subject");
        mail.setBody("<p>A text</p>");
        for (Runnable send : List.<Runnable>of(
                () -> senders.notifications.sendGenericHtmlMailViaUnified(mail, INSTITUTE),
                () -> assertTrue(senders.notifications.sendGenericHtmlMailViaUnifiedAsBoolean(mail, INSTITUTE)))) {
            assertEquals("[{\"instituteId\":\"inst-1\",\"channel\":\"EMAIL\",\"templateName\":null,\"languageCode\":null,"
                    + "\"recipients\":[{\"phone\":null,\"email\":\"person-1@example.com\",\"userId\":null,\"name\":null,"
                    + "\"variables\":null}],\"options\":{\"emailSubject\":\"A subject\","
                    + "\"emailBody\":\"(the text)\",\"emailType\":\"UTILITY_EMAIL\",\"billingClass\":\"FREE\","
                    + "\"confidential\":null,\"source\":\"auth-service\",\"sourceId\":null,"
                    + "\"fromEmail\":null,\"fromName\":null}}]", senders.requestsOf(send).toString());
            assertEquals(List.of("<p>A text</p>"), senders.texts);
        }
    }
}
