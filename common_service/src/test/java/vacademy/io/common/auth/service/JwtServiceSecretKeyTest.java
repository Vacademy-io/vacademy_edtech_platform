package vacademy.io.common.auth.service;

import io.jsonwebtoken.io.Decoders;
import io.jsonwebtoken.security.Keys;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class JwtServiceSecretKeyTest {

    private static final String ROTATED = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";

    // Unset never falls back to a built-in value: each process gets its own random key.
    @Test
    void unsetUsesARandomKeyNotABuiltInOne() {
        String first = JwtService.resolveSecretKey(null);
        String second = JwtService.resolveSecretKey("   ");
        assertNotEquals(first, second);
        assertEquals(64, first.length());
        assertDoesNotThrow(() -> Keys.hmacShaKeyFor(Decoders.BASE64.decode(first)));
        assertFalse(JwtService.isLegacyKey(first));
    }

    @Test
    void validEnvKeyIsUsed() {
        assertEquals(ROTATED, JwtService.resolveSecretKey(" " + ROTATED + " "));
    }

    // Set but unusable must fail startup.
    @Test
    void unusableEnvKeyFailsStartup() {
        assertThrows(IllegalStateException.class, () -> JwtService.resolveSecretKey("auto-generated-64-hex"));
        assertThrows(IllegalStateException.class, () -> JwtService.resolveSecretKey("c2hvcnQ="));
        // `openssl rand -hex 16`: valid BASE64 but only 24 bytes.
        assertThrows(IllegalStateException.class, () -> JwtService.resolveSecretKey("0123456789abcdef0123456789abcdef"));
    }

    @Test
    void serviceWithoutKeyRefusesToStartUnlessTheDevelopmentFlagIsOn() {
        IllegalStateException e = assertThrows(IllegalStateException.class,
                () -> JwtService.checkSigningKeyAtStartup(false, false, JwtService.randomKey(), false, true, "svc"));
        assertTrue(e.getMessage().contains(JwtService.SECRET_KEY_ENV));
        assertDoesNotThrow(() -> JwtService.checkSigningKeyAtStartup(false, true, JwtService.randomKey(), false, true, "svc"));
    }

    @Test
    void serviceWithAKeyStarts() {
        assertDoesNotThrow(() -> JwtService.checkSigningKeyAtStartup(true, false, ROTATED, false, true, "svc"));
        assertDoesNotThrow(() -> JwtService.checkSigningKeyAtStartup(true, false, ROTATED, true, false, "svc"));
    }

    @Test
    void legacyKeyIsRecognisedByDigestOnly() {
        assertFalse(JwtService.isLegacyKey(null));
        assertFalse(JwtService.isLegacyKey(ROTATED));
        assertEquals(64, JwtService.LEGACY_KEY_SHA256.length());
        // Known SHA-256 test vector, so the digest helper matches the stored digest's format.
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", JwtService.sha256Hex("abc"));
    }
}
