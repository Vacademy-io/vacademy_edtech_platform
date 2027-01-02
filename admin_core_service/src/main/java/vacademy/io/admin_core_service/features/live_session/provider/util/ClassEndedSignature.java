package vacademy.io.admin_core_service.features.live_session.provider.util;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Collection;
import java.util.HexFormat;

/**
 * The class server calls the "class ended" address exactly as we gave it, so the address carries
 * a signature over the schedule id, made with that server's shared secret.
 */
public final class ClassEndedSignature {

    private ClassEndedSignature() {
    }

    public static String of(String scheduleId, String secret) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return HexFormat.of().formatHex(mac.doFinal(("class-ended:" + scheduleId).getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException("HMAC is not available", e);
        }
    }

    public static boolean isValid(String scheduleId, String signature, Collection<String> secrets) {
        if (scheduleId == null || signature == null || signature.isBlank()) {
            return false;
        }
        byte[] sent = signature.trim().getBytes(StandardCharsets.UTF_8);
        for (String secret : secrets) {
            if (secret != null && !secret.isBlank()
                    && MessageDigest.isEqual(of(scheduleId, secret).getBytes(StandardCharsets.UTF_8), sent)) {
                return true;
            }
        }
        return false;
    }
}
