package vacademy.io.admin_core_service.features.zoho_crm;

import java.time.Instant;
import java.util.Map;

/** One institute's connected Zoho CRM account (a row of zoho_crm_connection). */
record ZohoCrmConnection(String instituteId, String status, String orgId, String orgName, String accountsServer,
                         String apiDomain, String refreshTokenEnc, String accessTokenEnc, Instant accessExpiresAt,
                         String module, String agentId, String countryCode, boolean autoCall, Instant autoCallSince,
                         boolean testMode, int dailyLimit, boolean createTasks, Map<String, String> variableMap,
                         Map<String, String> statusMap, Instant cursorAt, Instant lastPolledAt, String lastError,
                         String connectedBy, String newLeadFlow, Instant newLeadFlowSince,
                         Map<String, String> resultFlows, Map<String, String> answerMap) {

    static final String CONNECTED = "CONNECTED";
    /** Zoho refused the saved sign-in (access removed in Zoho): an admin must connect again. */
    static final String RECONNECT = "RECONNECT";

    boolean calls() {
        return autoCall && agentId != null;
    }

    boolean messagesNewLeads() {
        return newLeadFlow != null;
    }

    boolean isConnected() {
        return CONNECTED.equals(status);
    }
}
