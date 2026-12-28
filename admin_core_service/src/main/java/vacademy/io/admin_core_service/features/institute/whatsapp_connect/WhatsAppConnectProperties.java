package vacademy.io.admin_core_service.features.institute.whatsapp_connect;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;

/**
 * Switches of "Connect WhatsApp" (Meta Embedded Signup on Vacademy's own Meta app). Off until the
 * login configuration id is set and the institute is named in {@code whatsapp.connect.institutes}
 * ({@code *} = every institute).
 */
@Component
public class WhatsAppConnectProperties {

    /** What the verify token is derived for; notification_service derives the same one. */
    static final String VERIFY_TOKEN_PURPOSE = "vacademy-whatsapp-connect-webhook";

    private static final String PIN_PURPOSE = "vacademy-whatsapp-connect-pin:";

    private final String appId;
    private final String appSecret;
    private final String configId;
    private final String callbackUrl;
    private final List<String> institutes;
    private final List<String> origins;

    public WhatsAppConnectProperties(
            @Value("${meta.app.id:}") String appId,
            @Value("${meta.app.secret:}") String appSecret,
            @Value("${whatsapp.connect.config-id:}") String configId,
            @Value("${whatsapp.connect.callback-url:}") String callbackUrl,
            @Value("${whatsapp.connect.institutes:}") String institutes,
            @Value("${whatsapp.connect.origins:}") String origins) {
        this.appId = trim(appId);
        this.appSecret = trim(appSecret);
        this.configId = trim(configId);
        this.callbackUrl = trim(callbackUrl);
        this.institutes = split(institutes);
        this.origins = split(origins);
    }

    public boolean isOnFor(String instituteId) {
        return !appId.isEmpty() && !appSecret.isEmpty() && !configId.isEmpty() && !callbackUrl.isEmpty()
                && instituteId != null && (institutes.contains("*") || institutes.contains(instituteId));
    }

    public String appId() {
        return appId;
    }

    public String appSecret() {
        return appSecret;
    }

    public String configId() {
        return configId;
    }

    public String callbackUrl() {
        return callbackUrl;
    }

    /** The dashboard addresses Meta lets the login window open from. */
    public List<String> origins() {
        return origins;
    }

    public String verifyToken() {
        return HexFormat.of().formatHex(derive(VERIFY_TOKEN_PURPOSE));
    }

    /**
     * The two-step verification PIN we set for a number. The same number always gets the same one, so
     * it can be connected again after a disconnect or a half-finished try without anyone knowing it.
     */
    public String pinFor(String phoneNumberId) {
        long value = ByteBuffer.wrap(derive(PIN_PURPOSE + phoneNumberId)).getLong();
        return String.format("%06d", Long.remainderUnsigned(value, 1_000_000L));
    }

    private byte[] derive(String purpose) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(appSecret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return mac.doFinal(purpose.getBytes(StandardCharsets.UTF_8));
        } catch (Exception e) {
            throw new IllegalStateException("HmacSHA256 unavailable", e);
        }
    }

    private static String trim(String value) {
        return value == null ? "" : value.trim();
    }

    private static List<String> split(String value) {
        return Arrays.stream(trim(value).split(",")).map(String::trim).filter(s -> !s.isEmpty()).toList();
    }
}
