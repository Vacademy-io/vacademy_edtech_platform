package vacademy.io.notification_service.features.chatbot_flow.engine.provider;

/**
 * What it takes to place and manage WhatsApp calls through Meta's Cloud API: the Graph base URL, the
 * institute's bearer token and its WhatsApp phone number id. Server-side only, never sent to the browser.
 */
public record ProviderCallingCredentials(String apiUrl, String token, String phoneNumberId) {}
