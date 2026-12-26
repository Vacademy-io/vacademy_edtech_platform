package vacademy.io.common.auth.service;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtBuilder;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.SignatureAlgorithm;
import io.jsonwebtoken.io.Decoders;
import io.jsonwebtoken.security.Keys;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import vacademy.io.common.auth.entity.User;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.auth.service.JwtService.LegacyKeyMode;
import vacademy.io.common.auth.service.JwtService.TokenTextMode;
import vacademy.io.common.auth.util.LoginCutoff;
import vacademy.io.common.testsupport.TokenSpellings;
import vacademy.io.common.testsupport.TokenSpellings.Spelling;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@link LoginCutoff#key} for the spellings of one signed token. Every text that the JWT parser
 * verifies as a token has the key of the text that token was issued as; a text written as
 * issued, and a text that is no token of three parts, is keyed as it stands.
 *
 * <p>The parser is asked through {@link JwtService#parseSignedClaims} in log mode, where it
 * accepts every spelling it verifies. That form and {@link TokenText} are visible in this
 * package only, which is why the test is here.
 */
class LoginCutoffSpellingsTest {

    private static final String KEY = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";
    /** Twice as long: HS512 takes a key of 64 bytes or more. */
    private static final String LONG_KEY = KEY + KEY;
    private static final String ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_";
    private static final String LOGIN = "s0123456789abcde";
    private static final String OTHER_LOGIN = "sfedcba987654321";
    /** A token without the login claim, and one with it. */
    private static final String[] LOGINS = { null, LOGIN };
    /** Three lengths: the middle part then ends with no, two or four bits that belong to no byte. */
    private static final List<String> SUBJECTS = List.of("a@example.com", "ab@example.com", "abc@example.com");
    /** Whitespace as {@link Character#isWhitespace} defines it, below and above U+0100. */
    private static final String WHITE = " \t\n\r\u000b\f\u001c\u2003\u3000";
    /** Below U+0100 and outside the alphabet. */
    private static final String OUTSIDE = " \t\r\n!+/?\u0000\u007f\u00a0\u00e9\u00ff";

    @AfterEach
    void release() {
        JwtService.tokenTextLoggedAt.clear();
    }

    private static JwtBuilder builder(String subject, String login) {
        long now = System.currentTimeMillis();
        Map<String, Object> claims = new HashMap<>(Map.of("user", "u-1"));
        if (login != null) {
            claims.put(LoginCutoff.LOGIN_CLAIM, login);
        }
        return Jwts.builder()
                .setClaims(claims)
                .setSubject(subject)
                .setIssuedAt(new Date(now))
                .setExpiration(new Date(now + 3_600_000));
    }

    private static String token(String subject, String login) {
        return token(subject, login, KEY, SignatureAlgorithm.HS256);
    }

    private static String token(String subject, String login, String key, SignatureAlgorithm algorithm) {
        return builder(subject, login).signWith(Keys.hmacShaKeyFor(Decoders.BASE64.decode(key)), algorithm).compact();
    }

    /** A signed token as it was issued, and the login claim it carries, if any. */
    private record Issued(String token, String login, String name) {
    }

    /**
     * HS256 tokens without and with the login claim, for subjects of three lengths and header
     * fields of three: each of the first two parts ends with no, two and four bits that belong
     * to no byte.
     */
    private static List<Issued> issuedTokens() {
        List<Issued> out = new ArrayList<>();
        for (String login : LOGINS) {
            for (int field = 0; field < 3; field++) {
                for (String subject : SUBJECTS) {
                    out.add(issued(subject, login, field));
                }
            }
        }
        return out;
    }

    /** Six of them, in which every one of those endings and both kinds of token still occur. */
    private static List<Issued> someIssuedTokens() {
        List<Issued> out = new ArrayList<>();
        for (String login : LOGINS) {
            for (int i = 0; i < 3; i++) {
                out.add(issued(SUBJECTS.get(i), login, (i + 1) % 3));
            }
        }
        return out;
    }

    private static Issued issued(String subject, String login, int lengthOfTheHeaderField) {
        JwtBuilder builder = builder(subject, login);
        if (lengthOfTheHeaderField > 0) {
            builder.setHeaderParam("kid", "k".repeat(lengthOfTheHeaderField));
        }
        String token = builder.signWith(Keys.hmacShaKeyFor(Decoders.BASE64.decode(KEY)), SignatureAlgorithm.HS256)
                .compact();
        return new Issued(token, login, (login == null ? "" : "with the login claim, ") + subject
                + (lengthOfTheHeaderField == 0 ? "" : ", a header field of " + lengthOfTheHeaderField));
    }

    /**
     * The first two parts of {@code tokens} have every length over a multiple of four that a
     * number of bytes encodes to, and there are tokens without and with the login claim.
     */
    private static void assertEveryEndingOfTheFirstTwoParts(List<Issued> tokens) {
        Set<String> endings = new HashSet<>();
        for (Issued issued : tokens) {
            String[] parts = issued.token().split("\\.");
            endings.add("first " + parts[0].length() % 4);
            endings.add("middle " + parts[1].length() % 4);
            endings.add(issued.login() == null ? "no claim" : "claim");
        }
        assertEquals(Set.of("first 0", "first 2", "first 3", "middle 0", "middle 2", "middle 3", "no claim", "claim"),
                endings);
    }

    /** What {@link JwtService#parseSignedClaims} reads from {@code text} in log mode; null when it refuses it. */
    private static Claims read(String text, String key) {
        try {
            return JwtService.parseSignedClaims(text, key, null, false, LegacyKeyMode.LOG, TokenTextMode.LOG);
        } catch (RuntimeException refused) {
            return null;
        }
    }

    /**
     * The key of {@code text} taken as it stands: the login claim when the text between its first
     * two dots decodes to a payload that has one, else the hash of the whole text.
     */
    private static String keyOfTheTextAsItStands(String text) {
        int first = text.indexOf('.');
        int second = text.indexOf('.', first + 1);
        if (first >= 0 && second >= 0) {
            try {
                String payload = new String(Base64.getUrlDecoder().decode(text.substring(first + 1, second)),
                        StandardCharsets.UTF_8);
                Matcher claim = Pattern.compile("[{,]\"sid\":\"(s[0-9a-f]{15})\"").matcher(payload);
                if (claim.find()) {
                    return claim.group(1);
                }
            } catch (IllegalArgumentException notBase64Url) {
                // no payload to read a claim from
            }
        }
        return Integer.toHexString(text.hashCode());
    }

    private static CustomUserDetails userWithEndedLogins(List<String> keys) {
        CustomUserDetails user = new CustomUserDetails();
        user.setEndedLogins(keys);
        return user;
    }

    /** The token with one part replaced. */
    private static String with(String[] parts, int part, String replacement) {
        String[] copy = parts.clone();
        copy[part] = replacement;
        return String.join(".", copy);
    }

    private static String lastPart(String token) {
        return token.substring(token.lastIndexOf('.') + 1);
    }

    /** For messages: the text with every character outside printable ASCII as its code point. */
    private static String shown(String text) {
        StringBuilder out = new StringBuilder();
        for (char c : text.toCharArray()) {
            if (c > ' ' && c < 0x7f) {
                out.append(c);
            } else {
                out.append(String.format("<U+%04X>", (int) c));
            }
        }
        return out.toString();
    }

    private static String some(String from, int most, Random random) {
        StringBuilder out = new StringBuilder();
        for (int i = random.nextInt(most + 1); i > 0; i--) {
            out.append(from.charAt(random.nextInt(from.length())));
        }
        return out.toString();
    }

    // ------------------------------------------------------------ the spellings of the table

    @Test
    void everySpellingTheParserVerifiesHasTheKeyOfTheIssuedText() {
        List<Issued> tokens = issuedTokens();
        assertEveryEndingOfTheFirstTwoParts(tokens);
        for (Issued issued : tokens) {
            String token = issued.token();
            Claims claims = read(token, KEY);
            assertNotNull(claims, "the issued text verifies");
            assertTrue(TokenText.isExact(token));
            String key = LoginCutoff.key(token);
            assertEquals(issued.login() != null ? issued.login() : Integer.toHexString(token.hashCode()), key);
            assertEquals(issued.login() != null, LoginCutoff.isLoginKey(key));

            int verified = 0;
            for (Spelling spelling : TokenSpellings.of(token)) {
                String name = spelling.name() + ", " + issued.name();
                Claims read = read(spelling.text(), KEY);
                assertEquals(spelling.parserAccepts(), read != null, name);
                if (read == null) {
                    continue;
                }
                verified++;
                assertEquals(claims, read, name);
                assertFalse(TokenText.isExact(spelling.text()), name);
                assertEquals(key, LoginCutoff.key(spelling.text()), name);
            }
            // The spellings the table records as verified for an HS256 signature.
            assertTrue(verified >= 49, verified + " spellings verified");
        }
        assertEquals(18, tokens.size());
    }

    @Test
    void aSpellingOfALoggedOutLoginIsLoggedOutAndOneOfAnotherLoginIsNot() {
        int checked = 0;
        for (Issued issued : issuedTokens()) {
            String token = issued.token();
            String other = token("someone.else@example.com", issued.login() == null ? null : OTHER_LOGIN);
            assertNotEquals(LoginCutoff.key(other), LoginCutoff.key(token));
            CustomUserDetails thisLoginEnded = userWithEndedLogins(List.of(LoginCutoff.key(other), LoginCutoff.key(token)));
            CustomUserDetails anotherLoginEnded = userWithEndedLogins(List.of(LoginCutoff.key(other)));
            CustomUserDetails noLoginEnded = userWithEndedLogins(List.of());
            CustomUserDetails nothingKnown = userWithEndedLogins(null);

            assertTrue(LoginCutoff.loggedOut(token, thisLoginEnded), issued.name());
            assertFalse(LoginCutoff.loggedOut(token, anotherLoginEnded), issued.name());
            for (Spelling spelling : TokenSpellings.of(token)) {
                if (read(spelling.text(), KEY) == null) {
                    continue;
                }
                checked++;
                String name = spelling.name() + ", " + issued.name();
                assertTrue(LoginCutoff.loggedOut(spelling.text(), thisLoginEnded), name);
                assertFalse(LoginCutoff.loggedOut(spelling.text(), anotherLoginEnded), name);
                assertFalse(LoginCutoff.loggedOut(spelling.text(), noLoginEnded), name);
                assertFalse(LoginCutoff.loggedOut(spelling.text(), nothingKnown), name);
                assertFalse(LoginCutoff.loggedOut(spelling.text(), null), name);
            }
        }
        assertTrue(checked >= 18 * 49, checked + " spellings checked");
    }

    @Test
    void theSpellingsOfDifferentTokensDoNotShareAKey() {
        Map<String, String> tokenOfKey = new HashMap<>();
        int spellings = 0;
        for (int i = 0; i < 12; i++) {
            String token = token("someone" + i + "@example.com", null);
            tokenOfKey.put(LoginCutoff.key(token), token);
            for (Spelling spelling : TokenSpellings.of(token)) {
                if (read(spelling.text(), KEY) == null) {
                    continue;
                }
                spellings++;
                assertEquals(token, tokenOfKey.get(LoginCutoff.key(spelling.text())), spelling.name());
            }
        }
        assertEquals(12, tokenOfKey.size());
        assertTrue(spellings >= 12 * 49, spellings + " spellings checked");
    }

    // ------------------------------------------------------------------ beyond the table

    @Test
    void spellingsCombinedKeepTheKey() {
        // Before and after the first part, then before and after the middle part.
        String[] aroundTheFirstTwo = { " \t", "\n", "\r\n", "\u2003 " };
        List<String> beforeTheLast = List.of("", "!", " \u00a0+/\u0000\u00e9");
        List<String> afterTheLast = List.of("", "=", "===", "\n", "=\r\n", "===!", "\u00e9/+ ");
        int checked = 0;
        List<Issued> tokens = someIssuedTokens();
        assertEveryEndingOfTheFirstTwoParts(tokens);
        for (Issued issued : tokens) {
            String token = issued.token();
            String[] parts = token.split("\\.");
            Claims claims = read(token, KEY);
            assertNotNull(claims);
            String key = LoginCutoff.key(token);
            List<String> lastParts = new ArrayList<>(List.of(parts[2]));
            lastParts.addAll(TokenSpellings.otherEndings(parts[2]));
            assertEquals(4, lastParts.size());

            for (int white = 0; white < 16; white++) {
                String firstTwo = ((white & 1) == 0 ? "" : aroundTheFirstTwo[0]) + parts[0]
                        + ((white & 2) == 0 ? "" : aroundTheFirstTwo[1]) + "."
                        + ((white & 4) == 0 ? "" : aroundTheFirstTwo[2]) + parts[1]
                        + ((white & 8) == 0 ? "" : aroundTheFirstTwo[3]) + ".";
                for (String before : beforeTheLast) {
                    for (String last : lastParts) {
                        for (String after : afterTheLast) {
                            String text = firstTwo + before + last + after;
                            if (text.equals(token)) {
                                continue;
                            }
                            String name = issued.name() + ": whitespace " + Integer.toBinaryString(white) + ", "
                                    + shown(before) + " before a last part ending in " + last.charAt(last.length() - 1)
                                    + ", " + shown(after) + " after it";
                            assertEquals(claims, read(text, KEY), name);
                            assertFalse(TokenText.isExact(text), name);
                            assertEquals(key, LoginCutoff.key(text), name);
                            checked++;
                        }
                    }
                }
            }
        }
        assertEquals(6 * (16 * 3 * 4 * 7 - 1), checked);
    }

    @Test
    void oneCharacterTheParserPassesOverLeavesTheKeyAsItIs() {
        List<Character> characters = new ArrayList<>();
        // Every character below U+0100, all whitespace, and some of the others.
        for (int c = 0; c <= Character.MAX_VALUE; c++) {
            if (c < 0x100 || Character.isWhitespace((char) c) || c % 499 == 0
                    || "\u0100\u200b\ufeff\uff21\ud800\udfff\uffff".indexOf(c) >= 0) {
                characters.add((char) c);
            }
        }
        int verified = 0;
        int refused = 0;
        List<Issued> tokens = someIssuedTokens();
        assertEveryEndingOfTheFirstTwoParts(tokens);
        for (Issued issued : tokens) {
            String token = issued.token();
            String[] parts = token.split("\\.");
            Claims claims = read(token, KEY);
            assertNotNull(claims);
            String key = LoginCutoff.key(token);
            for (char c : characters) {
                // The first two parts: whitespace is removed around them. The last part: the decoder
                // passes over what is below U+0100 and outside the alphabet at its start and its end,
                // and reads '=' at its end as padding.
                boolean white = Character.isWhitespace(c);
                boolean outside = c < 0x100 && c != '.' && ALPHABET.indexOf(c) < 0;
                for (int part = 0; part < 3; part++) {
                    for (boolean before : new boolean[] { true, false }) {
                        String text = with(parts, part, before ? c + parts[part] : parts[part] + c);
                        boolean expected = part < 2 ? white : outside && !(before && c == '=');
                        String name = String.format("U+%04X %s part %d, %s", (int) c, before ? "before" : "after",
                                part, issued.name());
                        Claims read = read(text, KEY);
                        assertEquals(expected, read != null, name);
                        if (read == null) {
                            refused++;
                            assertDoesNotThrow(() -> LoginCutoff.key(text), name);
                            continue;
                        }
                        verified++;
                        assertEquals(claims, read, name);
                        assertEquals(key, LoginCutoff.key(text), name);
                    }
                }
            }
        }
        assertTrue(verified > 0 && refused > 0, verified + " verified, " + refused + " refused");
    }

    @Test
    void otherTextsOfTheSameSignatureBytesKeepTheKey() {
        int checked = 0;
        for (String login : LOGINS) {
            // A signature with an 'A' before its last character: the decoder reads '=' as the same six bits.
            String token = null;
            for (int i = 0; i < 500 && token == null; i++) {
                String candidate = token("someone" + i + "@example.com", login);
                int a = lastPart(candidate).indexOf('A');
                if (a >= 0 && a < lastPart(candidate).length() - 1) {
                    token = candidate;
                }
            }
            assertNotNull(token, "no signature with an 'A' in it");
            Claims issued = read(token, KEY);
            assertNotNull(issued);
            String key = LoginCutoff.key(token);
            String[] parts = token.split("\\.");
            String signature = parts[2];
            int a = signature.indexOf('A');
            // One more character and padding: the decoder takes the length from both and reads 32 bytes.
            for (String last : List.of(
                    signature.substring(0, a) + "=" + signature.substring(a + 1),
                    signature + "A=", signature + "z=", signature + "A==", signature + "-==",
                    "!" + signature + "_=\n")) {
                String text = with(parts, 2, last);
                String name = "a last part of " + last.length() + " characters ending in "
                        + shown(last.substring(signature.length()));
                assertEquals(issued, read(text, KEY), name);
                assertFalse(TokenText.isExact(text), name);
                assertEquals(key, LoginCutoff.key(text), name);
                checked++;
            }
        }
        assertEquals(12, checked);
    }

    @Test
    void aLongerSignatureIsReadTheSameWay() {
        int checked = 0;
        for (String login : LOGINS) {
            // HS384: 48 bytes are 64 characters, whole groups of four. HS512: 64 bytes are 86
            // characters, and the last one carries four bits that belong to no byte.
            for (SignatureAlgorithm algorithm : List.of(SignatureAlgorithm.HS384, SignatureAlgorithm.HS512)) {
                String token = token("ab@example.com", login, LONG_KEY, algorithm);
                Claims issued = read(token, LONG_KEY);
                assertNotNull(issued, algorithm + ": the issued text verifies");
                assertTrue(TokenText.isExact(token));
                String key = LoginCutoff.key(token);
                assertEquals(keyOfTheTextAsItStands(token), key);
                String[] parts = token.split("\\.");
                String signature = parts[2];

                List<String> lastParts = new ArrayList<>(TokenSpellings.otherEndings(signature));
                if (algorithm == SignatureAlgorithm.HS384) {
                    assertEquals(64, signature.length());
                    // The decoder reads 48 bytes from the first 64 characters and nothing after them.
                    lastParts.addAll(List.of(signature + "A", signature + "!", " " + signature + "\u0100=",
                            signature + "+=="));
                } else {
                    assertEquals(86, signature.length());
                    assertEquals(15, lastParts.size());
                    // Padding of any length up to three, and a line break after 76 characters.
                    lastParts.addAll(List.of(signature + "=", signature + "==", signature + "===",
                            "?" + signature + "==\n",
                            signature.substring(0, 76) + "\r\n" + signature.substring(76)));
                }
                for (String last : lastParts) {
                    String text = with(parts, 2, last);
                    String name = algorithm + ", a last part of " + last.length() + " characters";
                    assertEquals(issued, read(text, LONG_KEY), name);
                    assertFalse(TokenText.isExact(text), name);
                    assertEquals(key, LoginCutoff.key(text), name);
                    checked++;
                }
                // The table was written for HS256, so here the parser alone says which rows verify.
                int verified = 0;
                for (Spelling spelling : TokenSpellings.of(token)) {
                    Claims read = read(spelling.text(), LONG_KEY);
                    if (read == null) {
                        assertDoesNotThrow(() -> LoginCutoff.key(spelling.text()), spelling.name());
                        continue;
                    }
                    verified++;
                    assertEquals(issued, read, algorithm + ", " + spelling.name());
                    assertEquals(key, LoginCutoff.key(spelling.text()), algorithm + ", " + spelling.name());
                }
                assertTrue(verified >= 40, algorithm + ": " + verified + " spellings verified");
                checked += verified;
            }
        }
        assertTrue(checked >= 2 * (4 + 20 + 2 * 40), checked + " texts checked");
    }

    @Test
    void aRespelledTextHasTheKeyOfTheIssuedOneWheneverTheParserVerifiesIt() {
        Random random = new Random(7);
        List<Issued> tokens = issuedTokens();
        int verified = 0;
        int refused = 0;
        for (int i = 0; i < 3600; i++) {
            String token = tokens.get(i % tokens.size()).token();
            String text = respelled(token, random);
            if (text.equals(token)) {
                continue;
            }
            Claims read = read(text, KEY);
            if (read == null) {
                refused++;
                assertDoesNotThrow(() -> LoginCutoff.key(text), shown(text));
                continue;
            }
            verified++;
            assertEquals(read(token, KEY), read, shown(text));
            assertEquals(LoginCutoff.key(token), LoginCutoff.key(text), shown(text));
        }
        assertTrue(verified >= 500 && refused >= 500, verified + " verified, " + refused + " refused");
    }

    /**
     * The token written another way: mostly in ways the parser passes over, now and then in one
     * it does not. The parser says which it was.
     */
    private static String respelled(String token, Random random) {
        String[] parts = token.split("\\.");
        StringBuilder text = new StringBuilder();
        for (int part = 0; part < 2; part++) {
            text.append(random.nextInt(3) == 0 ? some(WHITE, 3, random) : "");
            text.append(random.nextInt(25) == 0 ? "\u200b" : "");
            text.append(random.nextInt(25) == 0 ? parts[part].substring(1) : parts[part]);
            text.append(random.nextInt(3) == 0 ? some(WHITE, 3, random) : "");
            text.append('.');
        }
        String last = parts[2];
        if (random.nextBoolean()) {
            List<String> others = TokenSpellings.otherEndings(last);
            last = others.get(random.nextInt(others.size()));
        }
        int a = last.indexOf('A');
        if (a >= 0 && a < last.length() - 1 && random.nextInt(3) == 0) {
            last = last.substring(0, a) + "=" + last.substring(a + 1);
        }
        text.append(random.nextInt(3) == 0 ? some(OUTSIDE, 3, random) : "");
        text.append(random.nextInt(25) == 0 ? "=" : "");
        text.append(last);
        text.append(List.of("", "", "", "=", "===", "A=", "_==", "==", "A", "\u2003").get(random.nextInt(10)));
        text.append(random.nextInt(3) == 0 ? some(OUTSIDE, 3, random) : "");
        return text.toString();
    }

    // ------------------------------------------------------------- texts keyed as they stand

    @Test
    void aTextWrittenAsIssuedIsKeyedAsItStands() {
        List<String> issued = new ArrayList<>();
        for (String login : LOGINS) {
            // Subjects of every length and header fields of three: each part ends in every way it can.
            for (int length = 1; length <= 48; length++) {
                String subject = "s".repeat(length) + "@example.com";
                issued.add(token(subject, login));
                issued.add(builder(subject, login).setHeaderParam("kid", "k".repeat(length / 3 % 3 + 1))
                        .signWith(Keys.hmacShaKeyFor(Decoders.BASE64.decode(KEY)), SignatureAlgorithm.HS256).compact());
            }
            issued.add(token("someone@example.com", login, LONG_KEY, SignatureAlgorithm.HS384));
            issued.add(token("someone@example.com", login, LONG_KEY, SignatureAlgorithm.HS512));
        }
        // The tokens this service issues.
        User user = User.builder().id("u-5").username("someone@example.com").email("someone@example.com")
                .fullName("Some One").build();
        JwtService service = new JwtService();
        issued.add(service.generateToken(user, List.of(), List.of()));
        issued.add(service.generateToken(user, List.of(), List.of(), LOGIN));
        issued.add(service.generateToken(user, List.of(), List.of("READ"), 7));
        issued.add(service.generateLearnerPortalToken(user, List.of(), List.of()));
        issued.add(service.generateRefreshToken(new HashMap<>(Map.of("user", "u-5")), user, Duration.ofDays(1)));

        Set<String> endings = new HashSet<>();
        int withTheClaim = 0;
        int withoutIt = 0;
        for (String token : issued) {
            assertTrue(TokenText.isExact(token));
            String key = LoginCutoff.key(token);
            assertEquals(keyOfTheTextAsItStands(token), key);
            if (LoginCutoff.isLoginKey(key)) {
                assertEquals(LOGIN, key);
                withTheClaim++;
            } else {
                assertEquals(Integer.toHexString(token.hashCode()), key);
                withoutIt++;
            }
            String[] parts = token.split("\\.");
            endings.add(parts[0].length() % 4 + "/" + parts[1].length() % 4 + "/" + parts[2].length() % 4);
        }
        assertTrue(withTheClaim >= 99 && withoutIt >= 102, withTheClaim + " with the claim, " + withoutIt + " without");
        // First and middle parts of every length a number of bytes encodes to, under an HS256 signature.
        for (String ending : List.of("0/0/3", "0/2/3", "0/3/3", "2/0/3", "2/2/3", "2/3/3", "3/0/3", "3/2/3", "3/3/3")) {
            assertTrue(endings.contains(ending), ending + " is missing from " + endings);
        }
    }

    @Test
    void anyTextOfThreeUnpaddedPartsIsKeyedAsItStands() {
        Random random = new Random(11);
        String payloadWithTheClaim = Base64.getUrlEncoder().withoutPadding()
                .encodeToString(("{\"sub\":\"u\",\"sid\":\"" + LOGIN + "\"}").getBytes(StandardCharsets.UTF_8));
        int withTheClaim = 0;
        int withoutIt = 0;
        // Among the last parts are those as long as a signature: 32, 48 and 64 bytes.
        int[] lengthsOfTheLastPart = { 1, 2, 3, 31, 32, 33, 47, 48, 49, 63, 64, 65 };
        for (int i = 0; i < 2400; i++) {
            byte[] last = new byte[lengthsOfTheLastPart[i % lengthsOfTheLastPart.length]];
            random.nextBytes(last);
            String middle = i % 5 == 0 ? payloadWithTheClaim : ALPHABET.charAt(random.nextInt(64)) + some(ALPHABET, 60, random);
            String text = ALPHABET.charAt(random.nextInt(64)) + some(ALPHABET, 40, random) + "." + middle + "."
                    + Base64.getUrlEncoder().withoutPadding().encodeToString(last);
            assertTrue(TokenText.isExact(text), text);
            String key = LoginCutoff.key(text);
            assertEquals(keyOfTheTextAsItStands(text), key, text);
            if (i % 5 == 0) {
                assertEquals(LOGIN, key, text);
                withTheClaim++;
            } else {
                assertEquals(Integer.toHexString(text.hashCode()), key, text);
                withoutIt++;
            }
        }
        assertEquals(480, withTheClaim);
        assertEquals(1920, withoutIt);
    }

    @Test
    void aTextThatIsNoTokenOfThreePartsIsKeyedAsItStands() {
        String token = token("someone@example.com", null);
        String[] parts = token.split("\\.");
        String first = parts[0];
        String middle = parts[1];
        String last = parts[2];
        List<String> texts = new ArrayList<>(List.of(
                "not-a-jwt", "a.%%%.c", "", " ", ".", "..", "...", "a.b", "a.b.", ".b.c", "a..c", " . . ", "a.b.c.d",
                "header.payload.signature", "h.x.s", " a . b . c ",
                // Two parts, four parts and empty parts of a signed token.
                first + "." + middle,
                first + "." + middle + ".",
                " " + first + "." + middle + ". ",
                token + "." + last,
                " " + token + "=." + last,
                token + ".",
                "." + middle + "." + last,
                first + ".." + last,
                // Only whitespace where one of the first two parts would be.
                " ." + middle + "." + last,
                first + ". \t." + last + "=",
                // A character outside the alphabet inside one of the first two parts, or next to one.
                first.substring(0, 5) + "%" + first.substring(5) + "." + middle + "." + last + "=",
                first + "." + middle.substring(0, 5) + " " + middle.substring(5) + "." + last + "=",
                "\u200b" + token,
                first + "=." + middle + "." + last + "\n",
                // A last part that does not decode to as many bytes as a signature has.
                " " + first + "." + middle + "." + last.substring(0, 42),
                " " + first + "." + middle + "." + last + "A",
                token + "==",
                token + "====",
                first + "." + middle + ".=" + last,
                token + "\u2003",
                " " + first + "." + middle + ".=",
                " " + first + "." + middle + ".!"));
        for (String text : texts) {
            assertNull(read(text, KEY), shown(text));
            assertFalse(TokenText.isExact(text), shown(text));
            assertEquals(Integer.toHexString(text.hashCode()), LoginCutoff.key(text), shown(text));
            assertEquals(keyOfTheTextAsItStands(text), LoginCutoff.key(text), shown(text));
        }
        // The same with a payload that has the login claim: it is read from the text as it stands.
        String withTheClaim = "a." + Base64.getUrlEncoder().withoutPadding()
                .encodeToString(("{\"sid\":\"" + LOGIN + "\"}").getBytes(StandardCharsets.UTF_8)) + ".c";
        assertNull(read(withTheClaim, KEY));
        assertEquals(LOGIN, LoginCutoff.key(withTheClaim));
        assertEquals(LOGIN, LoginCutoff.key(withTheClaim + ".d"));
        assertEquals(keyOfTheTextAsItStands(" " + withTheClaim), LoginCutoff.key(" " + withTheClaim));
    }

    // ------------------------------------------------------------------------- any text

    @Test
    void noTextMakesTheKeyThrow() {
        String token = token("someone@example.com", LOGIN);
        List<String> texts = new ArrayList<>();
        // Near a token: cut short at every length, and with one character taken out, added or replaced.
        for (int i = 0; i <= token.length(); i++) {
            texts.add(token.substring(0, i));
        }
        for (int i = 0; i < token.length(); i += 5) {
            texts.add(token.substring(i));
            texts.add(token.substring(0, i) + token.substring(i + 1));
            for (String other : List.of(".", "=", " ", "\n", "%", "\u00e9", "\u2003", "\ud800", "\udc00\ud800")) {
                texts.add(token.substring(0, i) + other + token.substring(i));
                texts.add(token.substring(0, i) + other + token.substring(i + 1));
            }
        }
        for (Spelling spelling : TokenSpellings.of(token)) {
            texts.add(spelling.text());
        }
        // Any characters at all, most of them the ones a token is read by.
        Random random = new Random(5);
        String pool = "...   \t\n\r===ab-_AZ09%!+/\u0000\u00a0\u00e9\u0100\u2003\u200b\ud83d\ude00\ud800\udc00\uffff";
        for (int i = 0; i < 600; i++) {
            texts.add(some(pool, 120, random));
        }
        // Long ones.
        texts.add(".".repeat(200_000));
        texts.add("a.b." + "A".repeat(200_000));
        texts.add(" ".repeat(200_000) + token);
        texts.add(token + "=".repeat(200_000));
        texts.add(token + "\n".repeat(200_000));
        texts.add(token.replace(".", " ".repeat(50_000) + "." + "\t".repeat(50_000)));

        CustomUserDetails user = userWithEndedLogins(List.of(LOGIN));
        Set<String> keys = new HashSet<>();
        for (String text : texts) {
            String name = text.length() > 300 ? text.length() + " characters" : shown(text);
            String key = assertDoesNotThrow(() -> LoginCutoff.key(text), name);
            assertNotNull(key, name);
            assertFalse(key.isEmpty(), name);
            assertEquals(key.equals(LOGIN), assertDoesNotThrow(() -> LoginCutoff.loggedOut(text, user), name), name);
            keys.add(key);
        }
        assertTrue(texts.size() >= 1000, texts.size() + " texts");
        assertTrue(keys.size() >= 500, keys.size() + " keys");
    }

    @Test
    void aMissingTextIsNotKeyed() {
        assertThrows(NullPointerException.class, () -> LoginCutoff.key(null));
        assertThrows(NullPointerException.class, () -> LoginCutoff.loggedOut(null, userWithEndedLogins(List.of(LOGIN))));
        assertFalse(LoginCutoff.loggedOut(null, userWithEndedLogins(null)));
        assertFalse(LoginCutoff.loggedOut(null, null));
    }
}
