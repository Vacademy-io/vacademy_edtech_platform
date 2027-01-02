package vacademy.io.common.auth.service;

import io.jsonwebtoken.JwtBuilder;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.SignatureAlgorithm;
import io.jsonwebtoken.io.Decoders;
import io.jsonwebtoken.security.Keys;
import io.jsonwebtoken.security.SignatureException;
import org.junit.jupiter.api.Test;
import vacademy.io.common.auth.entity.User;
import vacademy.io.common.testsupport.TokenSpellings;
import vacademy.io.common.testsupport.TokenSpellings.Spelling;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** {@link TokenText#isExact}: a token is exact in the spelling it was issued in, and in no other. */
class TokenTextTest {

    private static final String KEY = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";
    private static final String ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_";

    private static JwtBuilder builder(String subject) {
        long now = System.currentTimeMillis();
        return Jwts.builder()
                .setClaims(Map.of("user", "u-1"))
                .setSubject(subject)
                .setIssuedAt(new Date(now))
                .setExpiration(new Date(now + 60_000))
                .signWith(Keys.hmacShaKeyFor(Decoders.BASE64.decode(KEY)), SignatureAlgorithm.HS256);
    }

    private static String token(String subject) {
        return builder(subject).compact();
    }

    private static String token() {
        return token("someone@example.com");
    }

    /** The token with one part replaced. */
    private static String with(String token, int part, String replacement) {
        String[] parts = token.split("\\.");
        parts[part] = replacement;
        return String.join(".", parts);
    }

    private static String part(String token, int part) {
        return token.split("\\.")[part];
    }

    /** {@code extra} before, inside and after each of the three parts. */
    private static List<String> around(String token, String extra) {
        String[] parts = token.split("\\.");
        List<String> out = new ArrayList<>(9);
        for (int i = 0; i < 3; i++) {
            String before = i == 0 ? "" : parts[0] + "." + (i == 1 ? "" : parts[1] + ".");
            String after = i == 2 ? "" : "." + (i == 1 ? "" : parts[1] + ".") + parts[2];
            out.add(before + extra + parts[i] + after);
            out.add(before + parts[i].substring(0, 5) + extra + parts[i].substring(5) + after);
            out.add(before + parts[i] + extra + after);
        }
        return out;
    }

    @Test
    void anIssuedTokenIsExact() {
        // Subjects of every length, so that the middle part ends with no, two and four unused bits.
        Set<Integer> lengthsOfTheMiddlePart = new HashSet<>();
        for (int length = 1; length <= 48; length++) {
            String token = token("s".repeat(length) + "@example.com");
            assertTrue(TokenText.isExact(token), "subject of " + length + " characters");
            lengthsOfTheMiddlePart.add(part(token, 1).length() % 4);
        }
        assertEquals(Set.of(0, 2, 3), lengthsOfTheMiddlePart);
    }

    @Test
    void theTokensThisServiceIssuesAreExact() {
        User user = User.builder().id("u-5").username("someone@example.com").email("someone@example.com")
                .fullName("Some One").build();
        JwtService service = new JwtService();
        assertTrue(TokenText.isExact(service.generateToken(user, List.of(), List.of())));
        assertTrue(TokenText.isExact(service.generateToken(user, List.of(), List.of(), "s0123456789abcde")));
        assertTrue(TokenText.isExact(service.generateToken(user, List.of(), List.of("READ"), 7)));
        assertTrue(TokenText.isExact(service.generateLearnerPortalToken(user, List.of(), List.of())));
        Map<String, Object> claims = new HashMap<>(Map.of("user", "u-5"));
        assertTrue(TokenText.isExact(service.generateRefreshToken(claims, user, Duration.ofDays(1))));
    }

    @Test
    void whitespaceBeforeInsideOrAfterAPartIsNotExact() {
        String token = token();
        for (String white : List.of(" ", "  ", "\t", "\n", "\r", "\r\n", "\f", "\u000b", "\u00a0", "\u2003",
                "\u2028", "\u3000")) {
            for (String respelled : around(token, white)) {
                assertFalse(TokenText.isExact(respelled), "U+" + Integer.toHexString(white.charAt(0)));
            }
        }
    }

    @Test
    void aLineBreakAtTheEndIsNotExact() {
        String token = token();
        for (String lineBreak : List.of("\n", "\r", "\r\n", "\u0085", "\u2028", "\u2029")) {
            assertFalse(TokenText.isExact(token + lineBreak), "U+" + Integer.toHexString(lineBreak.charAt(0)));
        }
    }

    @Test
    void aCharacterOutsideTheAlphabetIsNotExact() {
        String token = token();
        // Among them the two characters of plain base64, a full width letter and an Arabic-Indic digit.
        for (String other : List.of("!", "+", "/", "=", "%", "%20", "~", "$", "\"", "\u0000", "\u00e9", "\u0100",
                "\uff21", "\u0663")) {
            for (String respelled : around(token, other)) {
                assertFalse(TokenText.isExact(respelled), "U+" + Integer.toHexString(other.charAt(0)));
            }
        }
    }

    @Test
    void paddingIsNotExact() {
        String token = token();
        for (String padding : List.of("=", "==", "===", "====")) {
            for (int part = 0; part < 3; part++) {
                assertFalse(TokenText.isExact(with(token, part, part(token, part) + padding)), padding);
            }
        }
    }

    @Test
    void noSingleAddedCharacterOutsideTheAlphabetIsExact() {
        String token = token();
        for (int c = 0; c <= Character.MAX_VALUE; c++) {
            if (ALPHABET.indexOf(c) >= 0) {
                continue;
            }
            for (String respelled : around(token, String.valueOf((char) c))) {
                if (TokenText.isExact(respelled)) {
                    throw new AssertionError("exact with U+" + Integer.toHexString(c) + " added");
                }
            }
        }
    }

    @Test
    void anotherLastCharacterForTheSameBytesIsNotExact() {
        String token = token();
        String signature = part(token, 2);
        // HS256: 32 bytes are 43 characters, and the last one carries two bits that belong to no byte.
        assertEquals(43, signature.length());
        List<String> others = TokenSpellings.otherEndings(signature);
        assertEquals(3, others.size());
        for (String other : others) {
            String ending = "ending in " + other.charAt(other.length() - 1);
            assertNotEquals(signature, other);
            assertArrayEquals(Base64.getUrlDecoder().decode(signature), Base64.getUrlDecoder().decode(other));
            String respelled = with(token, 2, other);
            assertFalse(TokenText.isExact(respelled), ending);
            // Why the test is needed: the parser of this build reads it as the same signed token.
            assertTrue(TokenSpellings.parserAccepts(respelled, KEY), ending);
        }
    }

    @Test
    void theFirstTwoPartsVerifyInOneSpellingOnly() {
        // One more header field and this subject: both parts then end with bits that belong to no byte.
        String token = builder("ab@example.com").setHeaderParam("kid", "k").compact();
        assertTrue(TokenText.isExact(token));
        assertTrue(TokenSpellings.parserAccepts(token, KEY));
        int tried = 0;
        for (int part = 0; part < 2; part++) {
            String issued = part(token, part);
            List<String> others = TokenSpellings.otherEndings(issued);
            assertFalse(others.isEmpty(), "part " + part + " has no other ending");
            for (String other : others) {
                assertArrayEquals(Base64.getUrlDecoder().decode(issued), Base64.getUrlDecoder().decode(other));
                // The same bytes, but the signature was made over the text: the parser refuses it.
                assertInstanceOf(SignatureException.class, TokenSpellings.parserFailure(with(token, part, other), KEY),
                        "part " + part + " ending in " + other.charAt(other.length() - 1));
                tried++;
            }
        }
        assertTrue(tried > 0);
    }

    @Test
    void aLastPartThatIsNotBase64UrlIsNotExact() {
        String token = token();
        String signature = part(token, 2);
        // Two characters short: a length that no number of bytes encodes to.
        assertFalse(TokenText.isExact(with(token, 2, signature.substring(0, 41))));
        assertFalse(TokenText.isExact(with(token, 2, "A")));
    }

    @Test
    void twoPartsFourPartsAndEmptyPartsAreNotExact() {
        String token = token();
        String first = part(token, 0);
        String middle = part(token, 1);
        String last = part(token, 2);
        for (String text : List.of(
                first + "." + middle,
                first + "." + middle + ".",
                token + "." + last,
                token + ".",
                "." + token,
                "." + middle + "." + last,
                first + ".." + last,
                first + "." + middle + "..",
                "..", ".", first, "")) {
            assertFalse(TokenText.isExact(text), text.isEmpty() ? "empty" : "dots: " + text.replaceAll("[^.]", ""));
        }
    }

    @Test
    void noTextIsNotExact() {
        assertFalse(TokenText.isExact(null));
        assertFalse(TokenText.isExact(""));
        assertFalse(TokenText.isExact(" "));
    }

    @Test
    void noOtherSpellingThatTheParserAcceptsIsExact() {
        int accepted = 0;
        // Subjects of three lengths: the middle part ends with no, two or four bits that belong to no byte.
        for (String subject : List.of("a@example.com", "ab@example.com", "abc@example.com")) {
            String token = token(subject);
            assertTrue(TokenText.isExact(token));
            for (Spelling spelling : TokenSpellings.of(token)) {
                assertNotEquals(token, spelling.text(), spelling.name());
                // A text the parser refuses may be well formed all the same: it is then another token.
                if (TokenSpellings.parserAccepts(spelling.text(), KEY)) {
                    accepted++;
                    assertFalse(TokenText.isExact(spelling.text()), spelling.name());
                }
            }
        }
        assertTrue(accepted > 0, "the parser accepted no other spelling, so nothing was checked");
    }
}
