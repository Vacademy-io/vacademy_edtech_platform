package vacademy.io.notification_service.features.chatbot_flow.engine.executors;

import org.junit.jupiter.api.Test;
import vacademy.io.notification_service.features.chatbot_flow.engine.FlowExecutionContext;

import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/** What a chatbot HTTP step can put in its URL, headers and body. */
class HttpWebhookVariablesTest {

    private static FlowExecutionContext context(Map<String, Object> session) {
        return FlowExecutionContext.builder()
                .instituteId("inst-1")
                .phoneNumber("919999900000")
                .messageText("Mon 14 Dec, 11:00 am")
                .listReplyId("2026-12-14T11:00:00+05:30")
                .buttonId("next_visit")
                .sessionVariables(session)
                .build();
    }

    @Test
    void whatItAlwaysResolvedStillResolvesTheSame() {
        Map<String, Object> session = new HashMap<>(Map.of("webhookResult", "ok"));
        FlowExecutionContext ctx = context(session);
        assertEquals("919999900000", HttpWebhookNodeExecutor.resolveTemplate("{{phone}}", ctx));
        assertEquals("inst-1", HttpWebhookNodeExecutor.resolveTemplate("{{instituteId}}", ctx));
        assertEquals("ok", HttpWebhookNodeExecutor.resolveTemplate("{{session.webhookResult}}", ctx));
        assertEquals("ok", HttpWebhookNodeExecutor.resolveTemplate("{{webhookResult}}", ctx));
        assertEquals("a  b", HttpWebhookNodeExecutor.resolveTemplate("a {{nothingByThisName}} b", ctx));
        assertNull(HttpWebhookNodeExecutor.resolveTemplate(null, ctx));
    }

    @Test
    void whatThePersonJustTappedCanBeSent() {
        FlowExecutionContext ctx = context(new HashMap<>());
        assertEquals("2026-12-14T11:00:00+05:30", HttpWebhookNodeExecutor.resolveTemplate("{{listReplyId}}", ctx));
        assertEquals("next_visit", HttpWebhookNodeExecutor.resolveTemplate("{{buttonId}}", ctx));
        assertEquals("Mon 14 Dec, 11:00 am", HttpWebhookNodeExecutor.resolveTemplate("{{messageText}}", ctx));
    }

    @Test
    void aFlowsOwnVariableWinsOverTheNewNames() {
        FlowExecutionContext ctx = context(new HashMap<>(Map.of("messageText", "kept by the flow")));
        assertEquals("kept by the flow", HttpWebhookNodeExecutor.resolveTemplate("{{messageText}}", ctx));
    }

    @Test
    void anAnswerKeptInsideAMapIsReachedByPath() {
        Map<String, Object> session = new HashMap<>();
        session.put("__lead_system", new HashMap<>(Map.of("full_name", "Asha Rao")));
        session.put("outer", Map.of("inner", Map.of("leaf", "deep")));
        FlowExecutionContext ctx = context(session);
        assertEquals("Asha Rao", HttpWebhookNodeExecutor.resolveTemplate("{{__lead_system.full_name}}", ctx));
        assertEquals("Asha Rao", HttpWebhookNodeExecutor.resolveTemplate("{{session.__lead_system.full_name}}", ctx));
        assertEquals("deep", HttpWebhookNodeExecutor.resolveTemplate("{{outer.inner.leaf}}", ctx));
        assertEquals("", HttpWebhookNodeExecutor.resolveTemplate("{{__lead_system.email}}", ctx));
        assertEquals("", HttpWebhookNodeExecutor.resolveTemplate("{{outer.inner}}", ctx));
    }

    @Test
    void aFallbackIsUsedOnlyWhenTheValueIsMissingOrBlank() {
        Map<String, Object> session = new HashMap<>();
        session.put("__lead_system", new HashMap<>(Map.of("full_name", "  ")));
        FlowExecutionContext ctx = context(session);
        assertEquals("WhatsApp visitor", HttpWebhookNodeExecutor.resolveTemplate("{{__lead_system.full_name|WhatsApp visitor}}", ctx));
        assertEquals("919999900000", HttpWebhookNodeExecutor.resolveTemplate("{{phone|none}}", ctx));
        assertEquals("", HttpWebhookNodeExecutor.resolveTemplate("{{missing|}}", ctx));
    }

    @Test
    void noSessionAtAllIsNotAnError() {
        FlowExecutionContext ctx = context(null);
        assertEquals("", HttpWebhookNodeExecutor.resolveTemplate("{{session.x}}", ctx));
        assertEquals("2026-12-14T11:00:00+05:30", HttpWebhookNodeExecutor.resolveTemplate("{{listReplyId}}", ctx));
    }
}
