package vacademy.io.notification_service.features.chatbot_flow.engine.provider;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.*;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestTemplate;
import vacademy.io.notification_service.constants.NotificationConstants;
import vacademy.io.notification_service.institute.InstituteInfoDTO;
import vacademy.io.notification_service.institute.InstituteInternalService;
import vacademy.io.notification_service.service.WhatsAppSenderAccounts;
import vacademy.io.notification_service.util.LogMask;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * COMBOT provider — uses Meta WhatsApp Cloud API format via Com.bot proxy.
 * Also handles direct META channel type since the payload format is identical.
 */
@Component
@Slf4j
@RequiredArgsConstructor
public class CombotMessageProvider implements ChatbotMessageProvider {

    private final RestTemplate restTemplate;
    private final ObjectMapper objectMapper;
    private final InstituteInternalService instituteInternalService;

    /**
     * Config cache: instituteId, or instituteId|channelId for a chosen number → {config, fetchedAt}.
     * TTL = 5 minutes.
     */
    private Map<String, CachedConfig> configCache = new ConcurrentHashMap<>();
    /** Sent in place of an empty body variable; Meta rejects blank text parameters. */
    private static final String BLANK_PARAM_PLACEHOLDER = "-";
    private static final long CONFIG_TTL_MS = 5 * 60 * 1000; // 5 minutes

    private record CachedConfig(ProviderConfig config, long fetchedAt) {
        boolean isExpired() { return System.currentTimeMillis() - fetchedAt > CONFIG_TTL_MS; }
    }

    /** Business name and number per institute, as Meta shows them. TTL = 30 minutes. */
    private final Map<String, CachedProfile> profileCache = new ConcurrentHashMap<>();
    private static final long PROFILE_TTL_MS = 30 * 60 * 1000;

    private record CachedProfile(SenderProfile profile, long fetchedAt) {
        boolean isExpired() { return System.currentTimeMillis() - fetchedAt > PROFILE_TTL_MS; }
    }

    /** The WhatsApp line messages go from: the business name and number people see. */
    public record SenderProfile(String businessName, String number) {}

    /** Evict cached config for an institute (called when provider settings change). */
    public void evictConfig(String instituteId) {
        if (instituteId == null) return;
        String numberPrefix = instituteId + "|";
        configCache.keySet().removeIf(k -> k.equals(instituteId) || k.startsWith(numberPrefix));
        profileCache.keySet().removeIf(k -> k.equals(instituteId) || k.startsWith(numberPrefix));
        log.info("Evicted COMBOT/META config cache for institute {}", instituteId);
    }

    /** Evict all cached configs. */
    public void evictAllConfigs() {
        configCache.clear();
        profileCache.clear();
        log.info("Evicted all COMBOT/META config caches");
    }

    @Override
    public boolean supports(String channelType) {
        return "WHATSAPP_COMBOT".equalsIgnoreCase(channelType)
                || "WHATSAPP_META".equalsIgnoreCase(channelType)
                || "WHATSAPP".equalsIgnoreCase(channelType);
    }

    @Override
    public String sendTemplate(String phone, Map<String, Object> templatePayload,
                               String instituteId, String businessChannelId) {
        ProviderConfig config = resolveConfig(instituteId, businessChannelId);
        if (config == null) throw new RuntimeException("COMBOT/META config not found for institute: " + instituteId);

        String templateName = (String) templatePayload.get("templateName");
        String languageCode = (String) templatePayload.getOrDefault("languageCode", "en");

        @SuppressWarnings("unchecked")
        List<String> bodyParams = (List<String>) templatePayload.get("bodyParams");
        @SuppressWarnings("unchecked")
        Map<String, Object> headerConfig = (Map<String, Object>) templatePayload.get("headerConfig");
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> buttonConfig = (List<Map<String, Object>>) templatePayload.get("buttonConfig");

        // Build Meta API components
        List<Map<String, Object>> components = new ArrayList<>();

        // Header component
        if (headerConfig != null) {
            String headerType = (String) headerConfig.getOrDefault("type", "none");
            if (!"none".equals(headerType)) {
                Map<String, Object> headerComponent = new LinkedHashMap<>();
                headerComponent.put("type", "header");
                String url = (String) headerConfig.get("url");
                String filename = (String) headerConfig.get("filename");

                Map<String, Object> param = new LinkedHashMap<>();
                param.put("type", headerType);
                Map<String, Object> mediaObj = new LinkedHashMap<>();
                mediaObj.put("link", url);
                if ("document".equals(headerType) && filename != null) {
                    mediaObj.put("filename", filename);
                }
                param.put(headerType, mediaObj);
                headerComponent.put("parameters", List.of(param));
                components.add(headerComponent);
            }
        }

        // Body component
        if (bodyParams != null && !bodyParams.isEmpty()) {
            Map<String, Object> bodyComponent = new LinkedHashMap<>();
            bodyComponent.put("type", "body");
            List<Map<String, String>> parameters = new ArrayList<>();
            for (int i = 0; i < bodyParams.size(); i++) {
                String val = bodyParams.get(i);
                // Meta rejects a blank text parameter (131008 "missing text value") and fails the
                // whole message, so a recipient with one empty field would never get it.
                if (val == null || val.isBlank()) {
                    log.warn("Blank value for WhatsApp body variable {{{}}} in template {}; sending placeholder",
                            i + 1, templateName);
                    val = BLANK_PARAM_PLACEHOLDER;
                }
                parameters.add(Map.of("type", "text", "text", val));
            }
            bodyComponent.put("parameters", parameters);
            components.add(bodyComponent);
        }

        // Button components
        if (buttonConfig != null) {
            for (Map<String, Object> btn : buttonConfig) {
                String btnType = (String) btn.get("type");
                int index = btn.get("index") instanceof Number ? ((Number) btn.get("index")).intValue() : 0;
                Map<String, Object> buttonComponent = new LinkedHashMap<>();
                buttonComponent.put("type", "button");

                if ("url".equals(btnType)) {
                    buttonComponent.put("sub_type", "url");
                    buttonComponent.put("index", String.valueOf(index));
                    buttonComponent.put("parameters", List.of(
                            Map.of("type", "text", "text", btn.getOrDefault("urlSuffix", ""))));
                } else if ("quick_reply".equals(btnType)) {
                    buttonComponent.put("sub_type", "quick_reply");
                    buttonComponent.put("index", String.valueOf(index));
                    buttonComponent.put("parameters", List.of(
                            Map.of("type", "payload", "payload", btn.getOrDefault("payload", ""))));
                }
                components.add(buttonComponent);
            }
        }

        // Build final payload
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("messaging_product", "whatsapp");
        payload.put("to", phone);
        payload.put("type", "template");
        payload.put("template", Map.of(
                "name", templateName,
                "language", Map.of("code", languageCode),
                "components", components
        ));

        return sendPayload(config, payload);
    }

    @Override
    public String sendInteractive(String phone, Map<String, Object> interactivePayload,
                                   String instituteId, String businessChannelId) {
        ProviderConfig config = resolveConfig(instituteId, businessChannelId);
        if (config == null) throw new RuntimeException("COMBOT/META config not found for institute: " + instituteId);

        String interactiveType = (String) interactivePayload.getOrDefault("interactiveType", "button");

        Map<String, Object> interactive = new LinkedHashMap<>();
        interactive.put("type", interactiveType);

        // Header
        @SuppressWarnings("unchecked")
        Map<String, Object> header = (Map<String, Object>) interactivePayload.get("header");
        if (header != null) {
            interactive.put("header", header);
        }

        // Body
        String body = (String) interactivePayload.get("body");
        if (body != null) {
            interactive.put("body", Map.of("text", body));
        }

        // Footer
        String footer = (String) interactivePayload.get("footer");
        if (footer != null) {
            interactive.put("footer", Map.of("text", footer));
        }

        // Action (buttons or sections)
        Map<String, Object> action = new LinkedHashMap<>();
        if ("button".equals(interactiveType)) {
            @SuppressWarnings("unchecked")
            List<Map<String, Object>> buttons = (List<Map<String, Object>>) interactivePayload.get("buttons");
            if (buttons != null) {
                List<Map<String, Object>> apiButtons = new ArrayList<>();
                for (Map<String, Object> btn : buttons) {
                    apiButtons.add(Map.of("type", "reply", "reply",
                            Map.of("id", btn.get("id"), "title", btn.get("title"))));
                }
                action.put("buttons", apiButtons);
            }
        } else if ("list".equals(interactiveType)) {
            action.put("button", interactivePayload.getOrDefault("listButtonText", "Select"));
            action.put("sections", interactivePayload.get("sections"));
        }
        interactive.put("action", action);

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("messaging_product", "whatsapp");
        payload.put("to", phone);
        payload.put("type", "interactive");
        payload.put("interactive", interactive);

        return sendPayload(config, payload);
    }

    @Override
    public String sendText(String phone, String text, String instituteId, String businessChannelId) {
        ProviderConfig config = resolveConfig(instituteId, businessChannelId);
        if (config == null) throw new RuntimeException("COMBOT/META config not found for institute: " + instituteId);

        Map<String, Object> payload = Map.of(
                "messaging_product", "whatsapp",
                "to", phone,
                "type", "text",
                "text", Map.of("body", text)
        );

        return sendPayload(config, payload);
    }

    @Override
    public String sendMedia(String phone, String mediaType, String mediaUrl, String caption,
                           String filename, String instituteId, String businessChannelId) {
        ProviderConfig config = resolveConfig(instituteId, businessChannelId);
        if (config == null) throw new RuntimeException("COMBOT/META config not found for institute: " + instituteId);

        // Meta API: type determines the media object key
        // { "messaging_product": "whatsapp", "to": "...", "type": "image", "image": { "link": "..." } }
        Map<String, Object> mediaObj = new LinkedHashMap<>();
        mediaObj.put("link", mediaUrl);
        if (caption != null && !caption.isBlank() && !"audio".equals(mediaType)) {
            mediaObj.put("caption", caption);
        }
        if (filename != null && !filename.isBlank() && "document".equals(mediaType)) {
            mediaObj.put("filename", filename);
        }

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("messaging_product", "whatsapp");
        payload.put("to", phone);
        payload.put("type", mediaType);
        payload.put(mediaType, mediaObj); // "image": {...}, "video": {...}, etc.

        return sendPayload(config, payload);
    }

    /**
     * Base URL + token for reading this institute's inbound WhatsApp media (Meta Graph API, or the Com.bot proxy when the institute sends through Com.bot).
     * Null when the institute has no usable configuration.
     */
    public ProviderMediaCredentials mediaCredentials(String instituteId) {
        return mediaCredentials(instituteId, null);
    }

    /** The same for the number with this channel id, else the active one. */
    public ProviderMediaCredentials mediaCredentials(String instituteId, String businessChannelId) {
        ProviderConfig config = resolveConfig(instituteId, businessChannelId);
        if (config == null || config.apiUrl == null || config.apiUrl.isBlank()
                || config.apiKey == null || config.apiKey.isBlank()) {
            return null;
        }
        return new ProviderMediaCredentials(config.apiUrl, config.apiKey);
    }

    /**
     * Credentials for WhatsApp calling. Only a direct Meta Cloud API connection can take calls: the
     * Com.bot proxy has no calling endpoints, so it gets null. So does a number connected with "Connect
     * WhatsApp": its webhook does not handle calls yet, and a call nobody can answer is worse than none.
     */
    public ProviderCallingCredentials callingCredentials(String instituteId) {
        ProviderConfig config = resolveConfig(instituteId);
        if (config == null || config.connected || config.apiUrl == null || !config.apiUrl.startsWith("https://graph.facebook.com")
                || config.apiKey == null || config.apiKey.isBlank()
                || config.phoneNumberId == null || config.phoneNumberId.isBlank()) {
            return null;
        }
        return new ProviderCallingCredentials(config.apiUrl, config.apiKey, config.phoneNumberId);
    }

    private String sendPayload(ProviderConfig config, Map<String, Object> payload) {
        String url = config.apiUrl + "/" + config.phoneNumberId + "/messages";

        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.set("Authorization", "Bearer " + config.apiKey);

        // The payload holds the text and the values of the message: only what it is goes to the log.
        log.info("Sending to Meta API: to={}, type={}, template={}", LogMask.phone(String.valueOf(payload.get("to"))),
                payload.get("type"), payload.get("template") instanceof Map<?, ?> template ? template.get("name") : null);

        HttpEntity<Map<String, Object>> request = new HttpEntity<>(payload, headers);
        try {
            ResponseEntity<String> response = restTemplate.postForEntity(url, request, String.class);
            if (!response.getStatusCode().is2xxSuccessful()) {
                log.error("COMBOT/META API error: status={}, body={}", response.getStatusCode(),
                        LogMask.length(response.getBody()));
                throw new RuntimeException("WhatsApp API returned " + response.getStatusCode());
            }
            log.debug("COMBOT/META message sent successfully to {}", LogMask.phone(String.valueOf(payload.get("to"))));
            return extractMessageId(response.getBody());
        } catch (Exception e) {
            log.error("Failed to send message via COMBOT/META: {}", e.getMessage());
            throw e;
        }
    }

    /**
     * Pulls the provider-assigned message id out of a send response so status webhooks
     * (sent/delivered/read/failed) can be joined back to the exact outbound row.
     * Meta Cloud API: {"messages":[{"id":"wamid..."}]}. Com.bot proxy: {"message":{"queue_id":"..."}}.
     * Never throws — a missing id degrades status attribution, it must not fail the send.
     */
    private String extractMessageId(String responseBody) {
        if (responseBody == null || responseBody.isBlank()) return null;
        try {
            JsonNode root = objectMapper.readTree(responseBody);
            String metaId = root.path("messages").path(0).path("id").asText(null);
            if (metaId != null && !metaId.isBlank()) return metaId;
            String queueId = root.path("message").path("queue_id").asText(null);
            if (queueId != null && !queueId.isBlank()) return queueId;
            return null;
        } catch (Exception e) {
            log.warn("Could not parse message id from provider response: {}", e.getMessage());
            return null;
        }
    }

    /**
     * The business name and number of the institute's Meta or Com.bot WhatsApp line, read from
     * the phone number itself. Null when the line is not set up or the provider will not say;
     * a miss is cached too, so a send screen opening never waits on a failing lookup twice.
     */
    public SenderProfile senderProfile(String instituteId) {
        CachedProfile cached = profileCache.get(instituteId);
        if (cached != null && !cached.isExpired()) {
            return cached.profile();
        }
        SenderProfile profile = fetchSenderProfile(resolveConfig(instituteId));
        profileCache.put(instituteId, new CachedProfile(profile, System.currentTimeMillis()));
        return profile;
    }

    /** The same for one Meta or Com.bot number of the institute; the active one for a blank id. */
    public SenderProfile senderProfile(String instituteId, String channelId) {
        if (channelId == null || channelId.isBlank()) {
            return senderProfile(instituteId);
        }
        String key = instituteId + "|" + channelId.trim();
        CachedProfile cached = profileCache.get(key);
        if (cached != null && !cached.isExpired()) {
            return cached.profile();
        }
        ProviderConfig config = resolveConfig(instituteId, channelId);
        // An unknown id resolves to the active number; its profile is not this one's.
        SenderProfile profile = config != null && channelId.trim().equals(config.phoneNumberId())
                ? fetchSenderProfile(config)
                : null;
        profileCache.put(key, new CachedProfile(profile, System.currentTimeMillis()));
        return profile;
    }

    private SenderProfile fetchSenderProfile(ProviderConfig config) {
        if (config == null || isBlank(config.apiUrl) || isBlank(config.apiKey) || isBlank(config.phoneNumberId)) {
            return null;
        }
        String url = config.apiUrl + "/" + config.phoneNumberId + "?fields=display_phone_number,verified_name";
        HttpHeaders headers = new HttpHeaders();
        headers.set("Authorization", "Bearer " + config.apiKey);
        try {
            ResponseEntity<String> response = restTemplate.exchange(url, HttpMethod.GET,
                    new HttpEntity<>(headers), String.class);
            if (!response.getStatusCode().is2xxSuccessful() || response.getBody() == null) {
                return null;
            }
            JsonNode body = objectMapper.readTree(response.getBody());
            String name = body.path("verified_name").asText("").trim();
            String number = body.path("display_phone_number").asText("").trim();
            if (name.isEmpty() && number.isEmpty()) {
                return null;
            }
            return new SenderProfile(name.isEmpty() ? null : name, number.isEmpty() ? null : number);
        } catch (Exception e) {
            log.warn("Could not read the WhatsApp business name and number: {}", e.getMessage());
            return null;
        }
    }

    private static boolean isBlank(String s) {
        return s == null || s.isBlank();
    }

    /**
     * The Meta or Com.bot number with this channel id when the institute has it, else the
     * active one. Inbox and chatbot replies pass the number the chat came in on, and sends
     * the number chosen in the sender picker, so a message goes out from that number.
     */
    private ProviderConfig resolveConfig(String instituteId, String channelId) {
        if (channelId == null || channelId.isBlank()) {
            return resolveConfig(instituteId);
        }
        String key = instituteId + "|" + channelId.trim();
        CachedConfig cached = configCache.get(key);
        if (cached != null && !cached.isExpired()) {
            return cached.config() != null ? cached.config() : resolveConfig(instituteId);
        }
        ProviderConfig config = null;
        try {
            InstituteInfoDTO institute = instituteInternalService.getInstituteByInstituteId(instituteId);
            JsonNode utility = WhatsAppSenderAccounts.utilityNode(objectMapper.readTree(institute.getSetting()));
            config = WhatsAppSenderAccounts.byChannelId(utility, channelId)
                    .filter(a -> !"WATI".equals(a.provider()))
                    .map(a -> configOf(a.provider(), a.node(), a.primary() ? utility : null))
                    .orElse(null);
        } catch (Exception e) {
            log.warn("Could not read WhatsApp number {} of institute {}: {}", channelId, instituteId, e.getMessage());
            return resolveConfig(instituteId);
        }
        // A miss is kept too (as null), so an unknown number does not cost a lookup per message.
        configCache.put(key, new CachedConfig(config, System.currentTimeMillis()));
        return config != null ? config : resolveConfig(instituteId);
    }

    /**
     * Keys of one Meta or Com.bot number. {@code legacyRoot}, for a provider's first number only,
     * is where old institutes keep the Meta token: on UTILITY_WHATSAPP itself.
     */
    private static ProviderConfig configOf(String provider, JsonNode node, JsonNode legacyRoot) {
        if ("COMBOT".equals(provider)) {
            return new ProviderConfig(
                    node.path("apiUrl").asText(node.path("api_url").asText()),
                    node.path("apiKey").asText(node.path("api_key").asText()),
                    node.path("phone_number_id").asText(node.path("phoneNumberId").asText()),
                    false);
        }
        JsonNode root = legacyRoot != null ? legacyRoot : com.fasterxml.jackson.databind.node.MissingNode.getInstance();
        String accessToken = node.path("access_token").asText(node.path("accessToken").asText(
                root.path("accessToken").asText(root.path("access_token").asText())));
        String phoneNumberId = node.path("appId").asText(node.path("phoneNumberId").asText(
                node.path("phone_number_id").asText(root.path("appId").asText())));
        return new ProviderConfig(
                "https://graph.facebook.com/v22.0",
                accessToken,
                phoneNumberId,
                "EMBEDDED_SIGNUP".equals(node.path("connected_via").asText()));
    }

    private ProviderConfig resolveConfig(String instituteId) {
        // Check cache first
        CachedConfig cached = configCache.get(instituteId);
        if (cached != null && !cached.isExpired()) {
            return cached.config();
        }

        try {
            InstituteInfoDTO institute = instituteInternalService.getInstituteByInstituteId(instituteId);
            String jsonString = institute.getSetting();
            JsonNode root = objectMapper.readTree(jsonString);

            // Navigate: setting.WHATSAPP_SETTING.data.UTILITY_WHATSAPP
            JsonNode whatsappSetting = root.path("setting")
                    .path(NotificationConstants.WHATSAPP_SETTING)
                    .path(NotificationConstants.DATA)
                    .path(NotificationConstants.UTILITY_WHATSAPP);

            if (whatsappSetting.isMissingNode()) {
                // Try without "setting" wrapper
                whatsappSetting = root.path(NotificationConstants.WHATSAPP_SETTING)
                        .path(NotificationConstants.DATA)
                        .path(NotificationConstants.UTILITY_WHATSAPP);
            }

            String provider = whatsappSetting.path("provider").asText("META").toUpperCase();
            ProviderConfig config = "COMBOT".equals(provider)
                    ? configOf("COMBOT", whatsappSetting.path("combot"), null)
                    // Direct META
                    : configOf("META", whatsappSetting.path("meta"), whatsappSetting);

            // Cache the resolved config
            configCache.put(instituteId, new CachedConfig(config, System.currentTimeMillis()));
            return config;

        } catch (Exception e) {
            log.error("Failed to resolve provider config for institute {}: {}", instituteId, e.getMessage());
            return null;
        }
    }

    /** {@code connected}: set up with "Connect WhatsApp" (admin_core's WhatsAppSettingService writes the mark). */
    private record ProviderConfig(String apiUrl, String apiKey, String phoneNumberId, boolean connected) {}
}
