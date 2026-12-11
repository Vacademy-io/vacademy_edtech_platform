package vacademy.io.notification_service.features.chatbot_flow.enums;

public enum TriggerType {
    KEYWORD_MATCH,
    FIRST_CONTACT,
    BUTTON_REPLY,
    /** Started only by an outside system (Zoho CRM); no incoming message ever sets it off. */
    EXTERNAL,
    EVENT_ENROLLMENT,
    EVENT_FORM_SUBMISSION,
    EVENT_ENGAGEMENT_THRESHOLD
}
