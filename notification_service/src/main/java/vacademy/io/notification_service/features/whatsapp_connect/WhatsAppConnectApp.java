package vacademy.io.notification_service.features.whatsapp_connect;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import vacademy.io.notification_service.features.webhook.security.WebhookSignatureVerifier;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;

/**
 * Vacademy's own Meta app, the one numbers connected with "Connect WhatsApp" belong to.
 *
 * <p>Its secret is kept apart from {@code whatsapp.meta.app-secret} on purpose: that list vouches for
 * the webhook addresses institutes with their own Meta app use, and must not change because of this.
 * With no secret set, nothing is accepted.
 */
@Component
public class WhatsAppConnectApp {

    /** What the verify token is derived for; admin_core derives the same one from the same secret. */
    static final String VERIFY_TOKEN_PURPOSE = "vacademy-whatsapp-connect-webhook";

    private final String appSecret;

    public WhatsAppConnectApp(@Value("${whatsapp.connect.app-secret:}") String appSecret) {
        this.appSecret = appSecret == null ? "" : appSecret.trim();
    }

    public boolean isSignedByApp(byte[] rawBody, String signatureHeader) {
        return WebhookSignatureVerifier.metaResult(rawBody, signatureHeader, List.of(appSecret))
                == WebhookSignatureVerifier.Result.OK;
    }

    public boolean isVerifyToken(String provided) {
        if (appSecret.isEmpty() || provided == null) return false;
        return MessageDigest.isEqual(verifyToken(appSecret).getBytes(StandardCharsets.UTF_8),
                provided.trim().getBytes(StandardCharsets.UTF_8));
    }

    static String verifyToken(String appSecret) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(appSecret.trim().getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return HexFormat.of().formatHex(mac.doFinal(VERIFY_TOKEN_PURPOSE.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException("HmacSHA256 unavailable", e);
        }
    }
}
