package vacademy.io.notification_service.features.chatbot_flow.dto;

import java.util.Map;

/**
 * Start a chatbot flow for someone who has not messaged.
 *
 * @param phone       with country code, with or without "+"
 * @param variables   available in the flow as {@code {{key}}}
 * @param source      who is asking, e.g. ZOHO_CRM
 * @param externalRef the caller's key for this start; the same key never messages twice
 */
public record FlowStartRequest(String instituteId, String flowId, String phone, String name,
                               Map<String, String> variables, String source, String externalRef) {
}
