package vacademy.io.common.auth.util;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.Base64;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;

/**
 * A token written as issued is keyed from the text as it stands: no second text is built for it.
 * Another spelling of it is rewritten to the issued text.
 */
class LoginCutoffIssuedTextTest {

    private static final int[] SIGNATURE_BYTES = {32, 48, 64};
    private static final int SIGNATURES_PER_LENGTH = 64;

    private static String part(String json) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(json.getBytes(StandardCharsets.UTF_8));
    }

    private static String token(int signatureBytes, int seed) {
        byte[] signature = new byte[signatureBytes];
        for (int i = 0; i < signature.length; i++) {
            signature[i] = (byte) (i * 31 + seed * 7 + 3);
        }
        return part("{\"alg\":\"HS256\"}") + "." + part("{\"sub\":\"a\",\"n\":" + seed + "}") + "."
                + Base64.getUrlEncoder().withoutPadding().encodeToString(signature);
    }

    @Test
    void aTextWrittenAsIssuedComesBackAsTheSameObject() {
        int checked = 0;
        for (int bytes : SIGNATURE_BYTES) {
            for (int seed = 0; seed < SIGNATURES_PER_LENGTH; seed++) {
                String issued = token(bytes, seed);
                assertSame(issued, LoginCutoff.asIssued(issued), bytes + " signature bytes, seed " + seed);
                checked++;
            }
        }
        assertEquals(SIGNATURE_BYTES.length * SIGNATURES_PER_LENGTH, checked);
    }

    @Test
    void anotherSpellingComesBackAsTheIssuedText() {
        int checked = 0;
        for (int bytes : SIGNATURE_BYTES) {
            for (int seed = 0; seed < SIGNATURES_PER_LENGTH; seed++) {
                String issued = token(bytes, seed);
                int second = issued.lastIndexOf('.');
                String spaced = issued.substring(0, second) + " " + issued.substring(second);
                String rewritten = LoginCutoff.asIssued(spaced);
                assertNotSame(spaced, rewritten);
                assertEquals(issued, rewritten, bytes + " signature bytes, seed " + seed);
                checked++;
            }
        }
        assertEquals(SIGNATURE_BYTES.length * SIGNATURES_PER_LENGTH, checked);
    }
}
