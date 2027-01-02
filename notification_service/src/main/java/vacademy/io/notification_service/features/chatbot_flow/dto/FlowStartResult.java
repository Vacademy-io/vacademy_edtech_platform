package vacademy.io.notification_service.features.chatbot_flow.dto;

/** @param reason plain words for an admin, null when the flow started */
public record FlowStartResult(Status status, String sessionId, String reason) {

    public enum Status {
        STARTED,
        /** This externalRef already started a flow; nothing was sent now. */
        ALREADY_STARTED,
        /** The person is in the middle of another flow. Worth trying again later. */
        BUSY,
        OPTED_OUT,
        /** WhatsApp refused the opening template. */
        SEND_FAILED
    }
}
