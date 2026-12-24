package vacademy.io.notification_service.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import vacademy.io.common.exceptions.VacademyException;
import vacademy.io.notification_service.dto.PlatformEmailRequest;
import vacademy.io.notification_service.service.EmailService;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** The platform mail route sends for no institute, says what happened, and prints none of the mail. */
class PlatformEmailInternalControllerTest {

    private final EmailService emails = mock(EmailService.class);
    private final PlatformEmailInternalController controller = new PlatformEmailInternalController(emails);
    private final MockMvc mvc = MockMvcBuilders.standaloneSetup(controller).build();

    private void outcome(EmailService.SendOutcome outcome) {
        when(emails.sendPlatformEmail(any())).thenReturn(outcome);
    }

    @Test
    void sendsWithNoInstitute() throws Exception {
        outcome(EmailService.SendOutcome.SENT);
        mvc.perform(post("/notification-service/internal/v1/send-platform-email")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"to\":\"dev@example.com\",\"subject\":\"Hello\",\"body\":\"<p>x</p>\","
                                + "\"source\":\"auth-service\"}"))
                .andExpect(status().isOk())
                .andExpect(content().json("{\"outcome\":\"SENT\"}", true));
        verify(emails).sendPlatformEmail(argThat(r -> "dev@example.com".equals(r.to()) && "Hello".equals(r.subject())
                && "<p>x</p>".equals(r.body()) && "auth-service".equals(r.source()) && r.keepText() == null));
    }

    @Test
    void passesOnThatTheTextIsNotToBeKept() throws Exception {
        outcome(EmailService.SendOutcome.SENT);
        mvc.perform(post("/notification-service/internal/v1/send-platform-email")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"to\":\"dev@example.com\",\"subject\":\"Hello\",\"body\":\"<p>x</p>\","
                                + "\"source\":\"auth-service\",\"keep_text\":false}"))
                .andExpect(status().isOk());
        verify(emails).sendPlatformEmail(argThat(r -> Boolean.FALSE.equals(r.keepText())));
    }

    /** The mail service itself: which send a platform mail takes. Only the choice is real here. */
    @Test
    void aMailWhoseTextIsNotKeptTakesTheSendThatKeepsANote() {
        EmailService real = mock(EmailService.class);
        when(real.sendPlatformEmail(any())).thenCallRealMethod();
        when(real.sendConfidentialHtmlEmail(eq("dev@example.com"), eq("Hello"), eq("auth-service"), eq("<p>x</p>"),
                isNull(), isNull(), isNull(), isNull(), isNull(), isNull(), isNull()))
                .thenReturn(EmailService.SendOutcome.SENT);
        when(real.sendHtmlEmail(eq("dev@example.com"), eq("Hello"), eq("auth-service"), eq("<p>x</p>"),
                isNull(), isNull(), isNull(), isNull(), isNull(), isNull(), isNull(), isNull()))
                .thenReturn(EmailService.SendOutcome.DEFERRED);

        assertEquals(EmailService.SendOutcome.SENT, real.sendPlatformEmail(
                new PlatformEmailRequest(" dev@example.com ", "Hello", "<p>x</p>", "auth-service", false)));
        for (Boolean keep : new Boolean[] { null, true }) {
            assertEquals(EmailService.SendOutcome.DEFERRED, real.sendPlatformEmail(
                    new PlatformEmailRequest("dev@example.com", "Hello", "<p>x</p>", "auth-service", keep)));
        }
    }

    @Test
    void saysWhenTheMailWasNotSent() {
        outcome(EmailService.SendOutcome.SKIPPED_BLOCKED);
        assertEquals("SKIPPED_BLOCKED", controller.send(
                new PlatformEmailRequest("dev@example.com", "Hello", "<p>x</p>", "s", null)).get("outcome"));
    }

    @Test
    void needsAnAddressASubjectAndABody() {
        assertThrows(VacademyException.class, () -> controller.send(new PlatformEmailRequest(" ", "s", "b", "x", null)));
        assertThrows(VacademyException.class,
                () -> controller.send(new PlatformEmailRequest("a@example.com", null, "b", "x", null)));
        assertThrows(VacademyException.class,
                () -> controller.send(new PlatformEmailRequest("a@example.com", "s", "", "x", false)));
        verifyNoInteractions(emails);
    }

    @Test
    void printsItsSourceOnly() throws Exception {
        PlatformEmailRequest request = new ObjectMapper().readValue(
                "{\"to\":\"dev@example.com\",\"subject\":\"S\",\"body\":\"1234\",\"source\":\"auth-service\",\"x\":1}",
                PlatformEmailRequest.class);
        assertEquals("PlatformEmailRequest(source=auth-service)", request.toString());
    }
}
