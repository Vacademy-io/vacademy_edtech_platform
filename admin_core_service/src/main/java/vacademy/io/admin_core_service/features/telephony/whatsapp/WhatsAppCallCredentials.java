package vacademy.io.admin_core_service.features.telephony.whatsapp;

import com.fasterxml.jackson.databind.JsonNode;

/** The institute's direct Meta connection, from WHATSAPP_SETTING. */
public record WhatsAppCallCredentials(String phoneNumberId, String accessToken, String appId, boolean hasAppSecret) {

    /** Null when the institute has no direct Meta number (WATI and others cannot take calls here). */
    static WhatsAppCallCredentials from(JsonNode whatsappSettingData) {
        JsonNode meta = whatsappSettingData == null ? null
                : whatsappSettingData.path("UTILITY_WHATSAPP").path("meta");
        if (meta == null || !meta.isObject()) return null;
        String phoneNumberId = first(meta, "phoneNumberId", "phone_number_id");
        String token = first(meta, "access_token", "accessToken");
        if (phoneNumberId.isEmpty() || token.isEmpty()) return null;
        return new WhatsAppCallCredentials(phoneNumberId, token, first(meta, "app_id"),
                !first(meta, "app_secret", "appSecret").isEmpty());
    }

    private static String first(JsonNode node, String... keys) {
        for (String key : keys) {
            String v = node.path(key).asText("").trim();
            if (!v.isEmpty()) return v;
        }
        return "";
    }

    @Override
    public String toString() {
        return "WhatsAppCallCredentials[" + phoneNumberId + "]";
    }
}
