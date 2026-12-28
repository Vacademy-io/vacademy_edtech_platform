package vacademy.io.admin_core_service.features.institute.service.setting;

/**
 * A WhatsApp number connected through Meta's sign-up window, on Vacademy's own Meta app. Stored in the
 * same place as keys typed in by hand ({@code UTILITY_WHATSAPP.meta}), so everything that sends works
 * as it is; {@code connected_via} tells the two apart.
 */
public record ConnectedWhatsAppNumber(String accessToken, String appId, String accountId, String phoneNumberId,
                                      String displayNumber, String verifiedName, String pin, String connectedAt) {

    /** Never the token or the PIN, wherever this ends up being printed. */
    @Override
    public String toString() {
        return "ConnectedWhatsAppNumber[" + phoneNumberId + "]";
    }
}
