package vacademy.io.common.auth.service;

import java.util.Base64;
import java.util.regex.Pattern;

/**
 * The text of a compact JWT as it is issued: three base64url parts joined by two dots, with no
 * padding and no other character anywhere.
 *
 * <p>The JWT parser verifies more spellings of one signed token than that one. It removes
 * whitespace around the first two parts, and it decodes the last part (the signature) before
 * comparing it, skipping characters outside the alphabet at its start and end, accepting padding,
 * and ignoring the unused low bits of its last character. {@link JwtService#parseSignedClaims}
 * tells the issued spelling from the others with {@link #isExact}; what it then does is set by
 * {@link JwtService#TOKEN_TEXT_MODE_PROPERTY}.
 */
final class TokenText {

    private static final Pattern THREE_PARTS =
            Pattern.compile("[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]+");

    private TokenText() {
    }

    /**
     * True when {@code token} is written the way a token is issued: the whole text is three
     * non-empty parts of {@code A-Z a-z 0-9 - _} joined by dots, and the last part is the
     * unpadded base64url spelling of the bytes it decodes to.
     *
     * <p>Only the last part needs the second test. The parser computes the signature over the
     * text of the first two parts as they stand once the whitespace around them is removed, so
     * within the alphabet no other spelling of them verifies; the last part is compared as
     * bytes, and its final character can carry bits that are not part of them (TokenTextTest
     * checks both against the parser of this build). Says nothing about whether the token
     * verifies: call it for a token that did.
     */
    static boolean isExact(String token) {
        // matches() takes the whole text: unlike "$", it does not pass over a line break at the end.
        if (token == null || !THREE_PARTS.matcher(token).matches()) {
            return false;
        }
        String last = token.substring(token.lastIndexOf('.') + 1);
        try {
            return Base64.getUrlEncoder().withoutPadding()
                    .encodeToString(Base64.getUrlDecoder().decode(last)).equals(last);
        } catch (IllegalArgumentException notBase64Url) {
            return false;
        }
    }
}
