package vacademy.io.auth_service.feature.second_step.service;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Locale;

/** Hashing, random values, base32 and RFC 6238 codes for the second sign-in step. */
public final class SecondStepCrypto {

    private static final SecureRandom RANDOM = new SecureRandom();
    private static final char[] BASE32 = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567".toCharArray();

    /** Authenticator codes: 30-second steps, 6 digits, one step either side accepted. */
    public static final int TOTP_PERIOD_SECONDS = 30;
    public static final int TOTP_DIGITS = 6;
    public static final int TOTP_WINDOW = 1;

    private SecondStepCrypto() {
    }

    public static byte[] randomBytes(int length) {
        byte[] bytes = new byte[length];
        RANDOM.nextBytes(bytes);
        return bytes;
    }

    /** 32 random bytes, URL-safe base64: the value a client holds for a challenge or a device. */
    public static String newOpaqueValue() {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(randomBytes(32));
    }

    /** That many random digits (up to 9), zeros in front included. */
    public static String newDigits(int length) {
        return String.format("%0" + length + "d", RANDOM.nextInt((int) Math.pow(10, length)));
    }

    public static String sha256Hex(String value) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    public static boolean constantTimeEquals(String a, String b) {
        if (a == null || b == null) {
            return false;
        }
        return MessageDigest.isEqual(a.getBytes(StandardCharsets.UTF_8), b.getBytes(StandardCharsets.UTF_8));
    }

    // ── Recovery codes: 10 base32 characters, stored as salted SHA-256 ──

    public static String newRecoveryCode() {
        StringBuilder code = new StringBuilder(10);
        for (int i = 0; i < 10; i++) {
            code.append(BASE32[RANDOM.nextInt(BASE32.length)]);
        }
        return code.toString();
    }

    public static String newSalt() {
        return HexFormat.of().formatHex(randomBytes(16));
    }

    /** Spaces, dashes and case do not matter when a code is typed back. */
    public static String normaliseRecoveryCode(String typed) {
        return typed == null ? "" : typed.replaceAll("[\\s-]", "").toUpperCase(Locale.ROOT);
    }

    public static String recoveryHash(String salt, String code) {
        return sha256Hex(salt + ":" + normaliseRecoveryCode(code));
    }

    // ── Base32 (RFC 4648, no padding), as authenticator apps expect ──

    public static String base32Encode(byte[] data) {
        StringBuilder out = new StringBuilder((data.length * 8 + 4) / 5);
        int buffer = 0;
        int bits = 0;
        for (byte b : data) {
            buffer = (buffer << 8) | (b & 0xff);
            bits += 8;
            while (bits >= 5) {
                out.append(BASE32[(buffer >> (bits - 5)) & 31]);
                bits -= 5;
            }
        }
        if (bits > 0) {
            out.append(BASE32[(buffer << (5 - bits)) & 31]);
        }
        return out.toString();
    }

    public static byte[] base32Decode(String text) {
        String clean = text.replace("=", "").replace(" ", "").toUpperCase(Locale.ROOT);
        ByteBuffer out = ByteBuffer.allocate(clean.length() * 5 / 8);
        int buffer = 0;
        int bits = 0;
        for (char c : clean.toCharArray()) {
            int value = c >= 'A' && c <= 'Z' ? c - 'A' : c >= '2' && c <= '7' ? c - '2' + 26 : -1;
            if (value < 0) {
                throw new IllegalArgumentException("Not base32");
            }
            buffer = (buffer << 5) | value;
            bits += 5;
            if (bits >= 8) {
                out.put((byte) (buffer >> (bits - 8)));
                bits -= 8;
            }
        }
        return out.array();
    }

    // ── RFC 6238 ──

    public static long totpStep(long epochSeconds) {
        return Math.floorDiv(epochSeconds, TOTP_PERIOD_SECONDS);
    }

    public static String totpCode(byte[] secret, long step) {
        try {
            Mac mac = Mac.getInstance("HmacSHA1");
            mac.init(new SecretKeySpec(secret, "HmacSHA1"));
            byte[] hash = mac.doFinal(ByteBuffer.allocate(8).putLong(step).array());
            int offset = hash[hash.length - 1] & 0x0f;
            int binary = ((hash[offset] & 0x7f) << 24) | ((hash[offset + 1] & 0xff) << 16)
                    | ((hash[offset + 2] & 0xff) << 8) | (hash[offset + 3] & 0xff);
            int otp = binary % (int) Math.pow(10, TOTP_DIGITS);
            return String.format("%0" + TOTP_DIGITS + "d", otp);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    /** The time step the code belongs to within the allowed window, or -1. */
    public static long matchTotp(byte[] secret, String code, long epochSeconds) {
        if (code == null) {
            return -1;
        }
        String typed = code.replaceAll("\\s", "");
        if (!typed.matches("\\d{" + TOTP_DIGITS + "}")) {
            return -1;
        }
        long now = totpStep(epochSeconds);
        for (long step = now - TOTP_WINDOW; step <= now + TOTP_WINDOW; step++) {
            if (constantTimeEquals(totpCode(secret, step), typed)) {
                return step;
            }
        }
        return -1;
    }
}
