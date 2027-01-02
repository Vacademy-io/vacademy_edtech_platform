package vacademy.io.common.testsupport;

import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.io.Decoders;
import io.jsonwebtoken.security.Keys;

import java.util.ArrayList;
import java.util.List;

/**
 * Other ways to write one signed compact JWT, for tests of the token text check. Each entry
 * also records what the JWT parser of this build (jjwt 0.11.5) does with it when asked on its
 * own, as observed; JwtServiceTokenTextTest checks every one of them against the parser, so a
 * parser that reads them differently fails there and this list is brought up to date.
 *
 * <p>What the parser does: it removes whitespace (as {@link Character#isWhitespace} defines it)
 * around the first two parts and computes the signature over what is left of them; it decodes the
 * last part before comparing it, skipping characters below U+0100 that are outside the alphabet
 * at its start and end, taking {@code =} at its end as padding (one or three of them after the 43
 * characters of an HS256 signature), and ignoring the unused low bits of its last character.
 */
public final class TokenSpellings {

    private static final String ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_";

    private TokenSpellings() {
    }

    /**
     * @param name          what was done to the token
     * @param text          the result; never the token itself
     * @param parserAccepts whether the JWT parser alone verifies it in this build
     */
    public record Spelling(String name, String text, boolean parserAccepts) {
    }

    /** Other spellings of {@code token}, which must be a compact JWT of three parts. */
    public static List<Spelling> of(String token) {
        String[] parts = token.split("\\.");
        if (parts.length != 3) {
            throw new IllegalArgumentException("not a compact JWT of three parts");
        }
        List<Spelling> out = new ArrayList<>();

        //                                    around the first two | before the last | after the last
        around(out, parts, "a space", " ", true, true, true);
        around(out, parts, "a tab", "\t", true, true, true);
        around(out, parts, "a newline", "\n", true, true, true);
        around(out, parts, "a carriage return", "\r", true, true, true);
        around(out, parts, "an em space (U+2003)", "\u2003", true, false, false);
        around(out, parts, "a no-break space (U+00A0)", "\u00a0", false, true, true);
        around(out, parts, "a zero width space (U+200B)", "\u200b", false, false, false);
        around(out, parts, "'='", "=", false, false, true);
        around(out, parts, "'=='", "==", false, false, false);
        around(out, parts, "'==='", "===", false, false, true);
        around(out, parts, "'!'", "!", false, true, true);
        around(out, parts, "'+'", "+", false, true, true);
        around(out, parts, "'/'", "/", false, true, true);
        around(out, parts, "a NUL character", "\u0000", false, true, true);
        around(out, parts, "an e with acute accent (U+00E9)", "\u00e9", false, true, true);
        around(out, parts, "an A with macron (U+0100)", "\u0100", false, false, false);
        around(out, parts, "'%20'", "%20", false, false, false);

        out.add(new Spelling("whitespace around every part",
                " " + parts[0] + " . " + parts[1] + " . " + parts[2] + " ", true));
        out.add(new Spelling("padding and a newline after the last part", token + "=\n", true));
        out.add(new Spelling("characters outside the alphabet on both sides of the last part",
                parts[0] + "." + parts[1] + ".!?" + parts[2] + "+/", true));
        out.add(new Spelling("many spaces before the first part", " ".repeat(200) + token, true));

        for (String other : otherEndings(parts[2])) {
            out.add(new Spelling("the last part ending in '" + other.charAt(other.length() - 1)
                    + "', the same bytes", parts[0] + "." + parts[1] + "." + other, true));
        }
        // The signature is computed over the text of the first two parts, so there it is another token.
        for (String other : otherEndings(parts[1])) {
            out.add(new Spelling("the middle part ending in '" + other.charAt(other.length() - 1)
                    + "', the same bytes", parts[0] + "." + other + "." + parts[2], false));
        }
        for (String other : otherEndings(parts[0])) {
            out.add(new Spelling("the first part ending in '" + other.charAt(other.length() - 1)
                    + "', the same bytes", other + "." + parts[1] + "." + parts[2], false));
        }

        // One more character of the alphabet is other bytes, not another spelling of the same ones.
        out.add(new Spelling("a letter before the first part", "A" + token, false));
        out.add(new Spelling("a letter after the last part", token + "A", false));

        out.add(new Spelling("two parts", parts[0] + "." + parts[1], false));
        out.add(new Spelling("two parts and a dot", parts[0] + "." + parts[1] + ".", false));
        out.add(new Spelling("four parts", token + "." + parts[2], false));
        out.add(new Spelling("a dot at the end", token + ".", false));
        out.add(new Spelling("an empty first part", "." + parts[1] + "." + parts[2], false));
        out.add(new Spelling("an empty middle part", parts[0] + ".." + parts[2], false));
        return out;
    }

    /** {@code extra} before, inside and after each of the three parts: nine spellings. */
    private static void around(List<Spelling> out, String[] parts, String name, String extra,
            boolean aroundFirstTwo, boolean beforeLast, boolean afterLast) {
        String[] place = { "first", "middle", "last" };
        for (int i = 0; i < 3; i++) {
            boolean before = i < 2 ? aroundFirstTwo : beforeLast;
            boolean after = i < 2 ? aroundFirstTwo : afterLast;
            out.add(new Spelling(name + " before the " + place[i] + " part", join(parts, i, extra + parts[i]), before));
            out.add(new Spelling(name + " inside the " + place[i] + " part",
                    join(parts, i, parts[i].substring(0, 5) + extra + parts[i].substring(5)), false));
            out.add(new Spelling(name + " after the " + place[i] + " part", join(parts, i, parts[i] + extra), after));
        }
    }

    private static String join(String[] parts, int replaced, String with) {
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < 3; i++) {
            out.append(i == 0 ? "" : ".").append(i == replaced ? with : parts[i]);
        }
        return out.toString();
    }

    /**
     * The spellings of {@code part} that differ from it only in the low bits of the last
     * character that are not part of the bytes: three for a length of 4n+3, fifteen for 4n+2,
     * none for 4n.
     */
    public static List<String> otherEndings(String part) {
        int unusedBits = part.length() % 4 == 3 ? 2 : part.length() % 4 == 2 ? 4 : 0;
        int index = ALPHABET.indexOf(part.charAt(part.length() - 1));
        List<String> out = new ArrayList<>();
        for (int bits = 1; bits < (1 << unusedBits); bits++) {
            out.add(part.substring(0, part.length() - 1) + ALPHABET.charAt(index ^ bits));
        }
        return out;
    }

    /**
     * What the JWT parser throws for {@code text} when asked on its own with {@code key} (BASE64,
     * as JWT_SECRET_KEY is given); null when it verifies.
     */
    public static RuntimeException parserFailure(String text, String key) {
        try {
            Jwts.parserBuilder().setSigningKey(Keys.hmacShaKeyFor(Decoders.BASE64.decode(key))).build()
                    .parseClaimsJws(text);
            return null;
        } catch (RuntimeException e) {
            return e;
        }
    }

    /** Whether the JWT parser on its own verifies {@code text} with {@code key}. */
    public static boolean parserAccepts(String text, String key) {
        return parserFailure(text, key) == null;
    }
}
