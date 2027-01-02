package vacademy.io.admin_core_service.features.workflow.engine;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestTemplate;
import vacademy.io.admin_core_service.features.institute.entity.Template;
import vacademy.io.admin_core_service.features.institute.repository.InstituteRepository;
import vacademy.io.admin_core_service.features.institute.repository.TemplateRepository;
import vacademy.io.admin_core_service.features.notification_service.service.NotificationService;
import vacademy.io.admin_core_service.features.workflow.service.NotificationRateLimitService;
import vacademy.io.common.core.internal_api_wrapper.HmacUtils;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

/** SEND_EMAIL, SEND_WHATSAPP and COMBOT send with the templates and the senders of the workflow's institute. */
class OwnInstituteSendStepsTest extends OwnInstituteTestBase {

    private static final String EMAIL = "{\"on\":\"#ctx['users']\",\"templateName\":\"welcome\","
            + "\"forEach\":{\"operation\":\"SEND_EMAIL\",\"eval\":\"#ctx['item']\"}}";
    /** The operations of SEND_EMAIL, each with an expression for the mail of an item that names a template. */
    private static final Map<String, String> MAILS = Map.of(
            "SEND_EMAIL", "#ctx['item']",
            "ATTACHMENT_EMAIL", "{{'templateName':'welcome','attachmentName':'a.pdf','attachmentBase64':'AA=='}}");
    private static final String WHATSAPP = "{\"on\":\"#ctx['users']\",\"templateName\":\"welcome\","
            + "\"forEach\":{\"operation\":\"SEND_WHATSAPP\",\"eval\":\"#ctx['item']\"}}";
    private static final String COMBOT = "{\"on\":\"#ctx['users']\",\"forEach\":{\"eval\":\"{'userId':#ctx['item']['userId'],"
            + "'to':#ctx['item']['mobileNumber'],'templateName':'welcome'}\"}}";

    private final NotificationService notifications = mock(NotificationService.class);
    private final TemplateRepository templates = mock(TemplateRepository.class);
    private final NotificationRateLimitService rateLimits = mock(NotificationRateLimitService.class);

    @BeforeEach
    void everyInstituteHasATemplateOfThisName() {
        when(rateLimits.checkAndIncrement(anyString(), anyString(), anyInt())).thenReturn(true);
        when(templates.findByInstituteIdAndNameAndType(anyString(), eq("welcome"), anyString()))
                .thenAnswer(call -> Optional.of(Template.builder().instituteId(call.getArgument(0)).name("welcome")
                        .subject("Welcome").content("Written by " + call.getArgument(0)).build()));
    }

    private Map<String, Object> sendEmail(String mode, String config, Map<String, Object> context) {
        return new SendEmailNodeHandler(json, spel, notifications, templates, runLog, rateLimits, guard(mode))
                .handle(context, config, Map.of(), 0);
    }

    private Map<String, Object> sendWhatsApp(String mode, Map<String, Object> context) {
        return new SendWhatsAppNodeHandler(json, spel, notifications, templates, runLog, rateLimits,
                mock(InstituteRepository.class), guard(mode)).handle(context, WHATSAPP, Map.of(), 0);
    }

    private static Map<String, Object> toOnePerson(String instituteId) {
        Map<String, Object> context = context(instituteId);
        context.put("users", List.of(new HashMap<>(Map.of("userId", "user-1", "email", "learner@example.com",
                "mobileNumber", "910000000001"))));
        return context;
    }

    private void nextMode() {
        startAgain();
        clearInvocations(notifications, templates);
    }

    /** One mail went out, with the sender and the template of this institute. */
    private void assertMailed(String instituteId) {
        assertMailed("SEND_EMAIL", instituteId);
    }

    private void assertMailed(String operation, String instituteId) {
        if ("ATTACHMENT_EMAIL".equals(operation)) {
            verify(notifications).sendAttachmentEmailViaUnified(anyList(), eq(instituteId));
        } else {
            verify(notifications).sendEmailToUsersMultipleViaUnified(anyList(), eq(instituteId));
        }
        verifyNoMoreInteractions(notifications);
        verify(templates).findByInstituteIdAndNameAndType(eq(instituteId), eq("welcome"), anyString());
        verifyNoMoreInteractions(templates);
    }

    /** One WhatsApp message went out, with the sender and the template of this institute. */
    private void assertMessaged(String instituteId) {
        verify(notifications).sendWhatsappViaUnified(anyList(), eq(instituteId), any());
        verifyNoMoreInteractions(notifications);
        verify(templates).findByInstituteIdAndNameAndType(eq(instituteId), eq("welcome"), anyString());
        verifyNoMoreInteractions(templates);
    }

    private void assertRefused(Map<String, Object> result) {
        assertEquals(Map.of("status", "error", "error", OTHER_INSTITUTE), result);
        verifyNoInteractions(notifications);
        assertFailedInTheRunLog(OTHER_INSTITUTE);
    }

    // ── SEND_EMAIL ────────────────────────────────────────────────────────────

    @Test
    void anEmailForAnotherInstituteIsSentInLogModeAndNotWhenEnforced() {
        for (String mode : MODES) {
            Map<String, Object> result = sendEmail(mode, EMAIL, toOnePerson(OTHER));
            if ("enforce".equals(mode)) {
                assertRefused(result);
                verifyNoInteractions(templates);
            } else {
                assertEquals("emails_sent", result.get("status"), mode);
                assertMailed(OTHER);
            }
            assertLine(mode, "SEND_EMAIL", "instituteId", "instituteId");
            nextMode();
        }
    }

    @Test
    void anEmailForTheWorkflowsOwnInstituteIsSentInEveryMode() {
        for (String mode : MODES) {
            assertEquals("emails_sent", sendEmail(mode, EMAIL, toOnePerson(OWN)).get("status"), mode);
            assertMailed(OWN);
            assertEquals(List.of(), lines(), mode);
            nextMode();
        }
        verifyNoInteractions(records);
    }

    @Test
    void withoutAnInstituteTheSecondKeyCountsAndWithoutBothTheWorkflowsOwnWhenEnforced() {
        for (String mode : MODES) {
            Map<String, Object> context = toOnePerson(" ");
            context.put("instituteIdForWhatsapp", OTHER);
            Map<String, Object> result = sendEmail(mode, EMAIL, context);
            if ("enforce".equals(mode)) {
                assertRefused(result);
                verifyNoInteractions(templates);
            } else {
                assertEquals("emails_sent", result.get("status"), mode);
                assertMailed(OTHER);
            }
            assertLine(mode, "SEND_EMAIL", "instituteIdForWhatsapp", "instituteId");
            nextMode();

            context.put("instituteIdForWhatsapp", OWN);
            assertEquals("emails_sent", sendEmail(mode, EMAIL, context).get("status"), mode);
            assertMailed(OWN);
            assertEquals(List.of(), lines(), mode);
            nextMode();

            result = sendEmail(mode, EMAIL, toOnePerson(null));
            if ("enforce".equals(mode)) {
                assertMailed(OWN);
            } else {
                assertEquals("Missing 'instituteId' from context", result.get("error"), mode);
                verifyNoInteractions(notifications);
            }
            assertEquals(List.of(), lines(), mode);
            nextMode();
        }
    }

    /** With a value in both keys it is {@code instituteId} that names the institute; the other one is not read. */
    @Test
    void ofTwoInstitutesAnEmailIsSentForTheOneInInstituteId() {
        MAILS.forEach((operation, item) -> {
            String config = EMAIL.replace("SEND_EMAIL", operation).replace("#ctx['item']", item);
            for (String mode : MODES) {
                Map<String, Object> context = toOnePerson(OWN);
                context.put("instituteIdForWhatsapp", OTHER);
                assertEquals("emails_sent", sendEmail(mode, config, context).get("status"), operation + " " + mode);
                assertMailed(operation, OWN);
                assertEquals(List.of(), lines(), operation + " " + mode);
                nextMode();

                context = toOnePerson(OTHER);
                context.put("instituteIdForWhatsapp", OWN);
                Map<String, Object> result = sendEmail(mode, config, context);
                if ("enforce".equals(mode)) {
                    assertRefused(result);
                    verifyNoInteractions(templates);
                } else {
                    assertEquals("emails_sent", result.get("status"), operation + " " + mode);
                    assertMailed(operation, OTHER);
                }
                assertLine(mode, "SEND_EMAIL", "instituteId", "instituteId");
                nextMode();
            }
        });
    }

    @Test
    void theInstituteIsReadOnTheThreadOfTheRunAndHandedToTheThreadThatSends() {
        AtomicReference<Thread> sender = new AtomicReference<>();
        AtomicReference<WorkflowRun> itsRun = new AtomicReference<>(new WorkflowRun("none", "none"));
        doAnswer(call -> {
            sender.set(Thread.currentThread());
            itsRun.set(WorkflowRun.current());
            return null;
        }).when(notifications).sendEmailToUsersMultipleViaUnified(anyList(), anyString());

        sendEmail("enforce", EMAIL, toOnePerson(""));

        assertEquals("send-email-chunk", sender.get().getName());
        assertNull(itsRun.get());
        assertMailed(OWN);
    }

    /** An expression can put a key on the copy of the context an item is worked on with. */
    @Test
    void aTemplateOfAnotherInstituteIsReadInLogModeAndNotWhenEnforced() {
        Map<String, String> named = Map.of(
                "instituteId", "#ctx['instituteId'] = 'inst-2'",
                "instituteIdForWhatsapp", "{#ctx['instituteId'] = '', #ctx['instituteIdForWhatsapp'] = 'inst-2'}");
        MAILS.forEach((operation, item) -> named.forEach((key, assignment) -> {
            for (String mode : MODES) {
                String config = EMAIL.replace("SEND_EMAIL", operation)
                        .replace("#ctx['item']", "{" + assignment + ", " + item + "}[1]");
                Map<String, Object> result = sendEmail(mode, config, toOnePerson(OWN));
                if ("enforce".equals(mode)) {
                    assertRefused(result);
                } else {
                    assertEquals("emails_sent", result.get("status"), operation + " " + key + " " + mode);
                    verify(templates).findByInstituteIdAndNameAndType(eq(OTHER), eq("welcome"), anyString());
                }
                assertLine(mode, "SEND_EMAIL", key, "instituteId");
                nextMode();
            }
        }));
    }

    // ── SEND_WHATSAPP ─────────────────────────────────────────────────────────

    @Test
    void aWhatsAppMessageForAnotherInstituteIsSentInLogModeAndNotWhenEnforced() {
        for (String key : List.of("instituteIdForWhatsapp", "instituteId")) {
            for (String mode : MODES) {
                Map<String, Object> context = toOnePerson(null);
                context.put(key, OTHER);
                Map<String, Object> result = sendWhatsApp(mode, context);
                if ("enforce".equals(mode)) {
                    assertRefused(result);
                    verifyNoInteractions(templates);
                } else {
                    assertNull(result.get("error"), mode);
                    verify(notifications).sendWhatsappViaUnified(anyList(), eq(OTHER), any());
                    verifyNoMoreInteractions(notifications);
                }
                assertLine(mode, "SEND_WHATSAPP", key, "instituteId");
                nextMode();
            }
        }
    }

    @Test
    void aWhatsAppMessageForTheWorkflowsOwnInstituteIsSentInEveryMode() {
        for (String mode : MODES) {
            Map<String, Object> context = toOnePerson(OWN);
            context.put("instituteIdForWhatsapp", OWN);
            assertNull(sendWhatsApp(mode, context).get("error"), mode);
            assertMessaged(OWN);
            assertEquals(List.of(), lines(), mode);
            nextMode();

            // Without an institute it is the workflow's own when enforced, and an error otherwise.
            Map<String, Object> result = sendWhatsApp(mode, toOnePerson(null));
            if ("enforce".equals(mode)) {
                verify(notifications).sendWhatsappViaUnified(anyList(), eq(OWN), any());
            } else {
                assertEquals("Missing institute ID in context", result.get("error"), mode);
                verifyNoInteractions(notifications);
            }
            nextMode();
        }
    }

    /** With a value in both keys it is {@code instituteIdForWhatsapp} that names the institute. */
    @Test
    void ofTwoInstitutesAWhatsAppMessageIsSentForTheOneInInstituteIdForWhatsapp() {
        for (String mode : MODES) {
            Map<String, Object> context = toOnePerson(OTHER);
            context.put("instituteIdForWhatsapp", OWN);
            assertNull(sendWhatsApp(mode, context).get("error"), mode);
            assertMessaged(OWN);
            assertEquals(List.of(), lines(), mode);
            nextMode();

            context = toOnePerson(OWN);
            context.put("instituteIdForWhatsapp", OTHER);
            Map<String, Object> result = sendWhatsApp(mode, context);
            if ("enforce".equals(mode)) {
                assertRefused(result);
                verifyNoInteractions(templates);
            } else {
                assertNull(result.get("error"), mode);
                assertMessaged(OTHER);
            }
            assertLine(mode, "SEND_WHATSAPP", "instituteIdForWhatsapp", "instituteId");
            nextMode();
        }
    }

    // ── COMBOT ────────────────────────────────────────────────────────────────

    /** The answer of the step; the message goes to notification_service for {@code expected}, or not at all. */
    private Map<String, Object> combot(String mode, Map<String, Object> context, String expected) {
        CombotNodeHandler handler = new CombotNodeHandler(json, spel, mock(HmacUtils.class), guard(mode));
        ReflectionTestUtils.setField(handler, "notificationServiceUrl", "http://notifications.example");
        MockRestServiceServer server = MockRestServiceServer
                .bindTo((RestTemplate) ReflectionTestUtils.getField(handler, "restTemplate")).build();
        if (expected != null) {
            server.expect(requestTo("http://notifications.example/notification-service/v1/combot/send-template"))
                    .andExpect(method(HttpMethod.POST))
                    .andExpect(jsonPath("$.instituteId").value(expected))
                    .andExpect(jsonPath("$.messages[0].payload.to").value("910000000001"))
                    .andRespond(withSuccess("{}", MediaType.APPLICATION_JSON));
        }
        Map<String, Object> result = handler.handle(context, COMBOT, Map.of(), 0);
        server.verify();
        return result;
    }

    @Test
    void aCombotMessageForAnotherInstituteIsSentInLogModeAndNotWhenEnforced() {
        for (String mode : MODES) {
            boolean enforced = "enforce".equals(mode);
            Map<String, Object> result = combot(mode, toOnePerson(OTHER), enforced ? null : OTHER);
            if (enforced) {
                assertRefused(result);
            } else {
                assertEquals("completed", result.get("status"), mode);
                assertEquals(1, result.get("sent_count"), mode);
            }
            assertLine(mode, "COMBOT", "instituteId", "instituteId");
            nextMode();
        }
    }

    @Test
    void aCombotMessageForTheWorkflowsOwnInstituteIsSentInEveryMode() {
        for (String mode : MODES) {
            assertEquals(1, combot(mode, toOnePerson(OWN), OWN).get("sent_count"), mode);
            boolean enforced = "enforce".equals(mode);
            Map<String, Object> result = combot(mode, toOnePerson(null), enforced ? OWN : null);
            assertEquals(enforced ? null : "Missing 'instituteId' in context", result.get("error"), mode);
        }
        assertEquals(List.of(), lines());
        verifyNoInteractions(records);
    }
}
