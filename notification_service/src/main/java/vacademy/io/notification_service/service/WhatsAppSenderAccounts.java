package vacademy.io.notification_service.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.MissingNode;
import vacademy.io.notification_service.constants.NotificationConstants;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * The WhatsApp numbers an institute can send from. Each provider keeps its first number in its
 * own slot ({@code UTILITY_WHATSAPP.meta / .combot / .wati}), as before; further numbers sit in
 * {@code UTILITY_WHATSAPP.numbers}, each with its provider and the same keys a slot has. A number
 * is known by its channel id: the phone number id for Meta and Com.bot, the number for WATI, the
 * id inbound webhooks and {@code channel_to_institute_mapping} use too.
 */
public final class WhatsAppSenderAccounts {

    public static final String NUMBERS = "numbers";

    private WhatsAppSenderAccounts() {
    }

    /**
     * One number.
     *
     * @param id        the slot name (meta, combot, wati) for a first number, the stored id for others
     * @param provider  META, COMBOT or WATI
     * @param node      the node holding its keys
     * @param primary   held in the provider's own slot
     * @param isDefault the number that sends when none is chosen: the active provider's slot
     */
    public record Account(String id, String provider, String channelId, String label, JsonNode node,
            boolean primary, boolean isDefault) {
    }

    /** {@code WHATSAPP_SETTING.data.UTILITY_WHATSAPP}, with or without the {@code setting} wrapper. */
    public static JsonNode utilityNode(JsonNode root) {
        if (root == null) return MissingNode.getInstance();
        JsonNode utility = root.path(NotificationConstants.SETTING).path(NotificationConstants.WHATSAPP_SETTING)
                .path(NotificationConstants.DATA).path(NotificationConstants.UTILITY_WHATSAPP);
        if (utility.isMissingNode()) {
            utility = root.path(NotificationConstants.WHATSAPP_SETTING)
                    .path(NotificationConstants.DATA).path(NotificationConstants.UTILITY_WHATSAPP);
        }
        return utility;
    }

    /** Every number that has its keys, first numbers in the order META, COMBOT, WATI, then the rest. */
    public static List<Account> all(JsonNode utility) {
        List<Account> out = new ArrayList<>();
        if (utility == null || utility.isMissingNode() || !utility.isObject()) return out;
        String active = utility.path(NotificationConstants.PROVIDER).asText("META").toUpperCase();

        for (String provider : List.of("META", "COMBOT", "WATI")) {
            JsonNode node = utility.path(provider.toLowerCase());
            if (!hasKey(provider, node)) continue;
            out.add(new Account(provider.toLowerCase(), provider, channelIdOf(provider, node),
                    text(node, "label"), node, true, provider.equals(active)));
        }
        JsonNode numbers = utility.path(NUMBERS);
        if (numbers.isArray()) {
            for (JsonNode node : numbers) {
                String provider = text(node, "provider");
                if (provider == null) continue;
                provider = provider.toUpperCase();
                if (!List.of("META", "COMBOT", "WATI").contains(provider) || !hasKey(provider, node)) continue;
                out.add(new Account(text(node, "id"), provider, channelIdOf(provider, node),
                        text(node, "label"), node, false, false));
            }
        }
        return out;
    }

    /** The number with this channel id; empty for a blank or unknown id. */
    public static Optional<Account> byChannelId(JsonNode utility, String channelId) {
        if (channelId == null || channelId.isBlank()) return Optional.empty();
        String wanted = channelId.trim();
        return all(utility).stream().filter(a -> wanted.equals(a.channelId())).findFirst();
    }

    /** The channel id a number is known by. */
    public static String channelIdOf(String provider, JsonNode node) {
        if (node == null) return null;
        return switch (provider == null ? "" : provider.toUpperCase()) {
            case "META" -> text(node, "appId", "phoneNumberId", "phone_number_id");
            case "COMBOT" -> text(node, "phone_number_id", "phoneNumberId");
            case "WATI" -> text(node, "whatsappNumber", "whatsapp_number", "phone_number_id", "phoneNumberId");
            default -> null;
        };
    }

    /** Whether the number holds the key it sends with. */
    public static boolean hasKey(String provider, JsonNode node) {
        if (node == null || !node.isObject()) return false;
        return switch (provider) {
            case "META" -> text(node, "access_token", "accessToken") != null;
            case "COMBOT", "WATI" -> text(node, "apiKey", "api_key") != null;
            default -> false;
        };
    }

    /** The first non-blank text among the names, or null. */
    public static String text(JsonNode node, String... names) {
        if (node == null) return null;
        for (String name : names) {
            String value = node.path(name).asText("");
            if (!value.isBlank()) return value.trim();
        }
        return null;
    }
}
