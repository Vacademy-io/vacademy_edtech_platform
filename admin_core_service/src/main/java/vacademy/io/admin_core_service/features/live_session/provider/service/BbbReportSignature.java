package vacademy.io.admin_core_service.features.live_session.provider.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.Base64;
import java.util.Collection;

/**
 * Checks the token BigBlueButton sends with its end-of-class report: an HS512 JWT, signed with the
 * server's shared secret, whose only claim is {@code exp}.
 *
 * <p>Done by hand because jjwt refuses an HS512 key under 64 bytes and BBB's secrets are shorter.
 */
public final class BbbReportSignature {

    private static final ObjectMapper JSON = new ObjectMapper();

    private BbbReportSignature() {
    }

    public static boolean isValid(String authorization, Collection<String> secrets, Instant now) {
        if (authorization == null || !authorization.startsWith("Bearer ")) {
            return false;
        }
        String[] parts = authorization.substring(7).trim().split("\\.", -1);
        if (parts.length != 3) {
            return false;
        }
        try {
            Base64.Decoder decoder = Base64.getUrlDecoder();
            JsonNode header = JSON.readTree(decoder.decode(parts[0]));
            JsonNode claims = JSON.readTree(decoder.decode(parts[1]));
            if (!"HS512".equals(header.path("alg").asText()) || claims.path("exp").asLong(0) <= now.getEpochSecond()) {
                return false;
            }
            byte[] sent = decoder.decode(parts[2]);
            byte[] signed = (parts[0] + "." + parts[1]).getBytes(StandardCharsets.US_ASCII);
            for (String secret : secrets) {
                if (secret == null || secret.isBlank()) {
                    continue;
                }
                Mac mac = Mac.getInstance("HmacSHA512");
                mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA512"));
                if (MessageDigest.isEqual(mac.doFinal(signed), sent)) {
                    return true;
                }
            }
            return false;
        } catch (Exception e) {
            return false; // not a token
        }
    }
}
