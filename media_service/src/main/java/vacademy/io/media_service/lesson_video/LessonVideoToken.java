package vacademy.io.media_service.lesson_video;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Base64;

/**
 * A short pass to one video's piece list and key. It rides in the address because the iPhone's own
 * player cannot send a sign-in header. Form: {@code fileId.expirySeconds.signature}.
 */
final class LessonVideoToken {

    private final byte[] secret;

    LessonVideoToken(String secretSource) {
        this.secret = ("lesson-video|" + secretSource).getBytes(StandardCharsets.UTF_8);
    }

    String issue(String fileId, long nowSeconds, long lifeSeconds) {
        String body = fileId + "." + (nowSeconds + lifeSeconds);
        return body + "." + sign(body);
    }

    /** The file id, or null when the pass is wrong or has run out. */
    String fileIdOf(String token, long nowSeconds) {
        if (token == null || token.length() > 200) {
            return null;
        }
        int last = token.lastIndexOf('.');
        int mid = last < 1 ? -1 : token.lastIndexOf('.', last - 1);
        if (mid < 1) {
            return null;
        }
        String body = token.substring(0, last);
        if (!MessageDigest.isEqual(sign(body).getBytes(StandardCharsets.UTF_8),
                token.substring(last + 1).getBytes(StandardCharsets.UTF_8))) {
            return null;
        }
        try {
            return Long.parseLong(token.substring(mid + 1, last)) >= nowSeconds ? token.substring(0, mid) : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private String sign(String body) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret, "HmacSHA256"));
            return Base64.getUrlEncoder().withoutPadding()
                    .encodeToString(mac.doFinal(body.getBytes(StandardCharsets.UTF_8)));
        } catch (java.security.GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }
}
