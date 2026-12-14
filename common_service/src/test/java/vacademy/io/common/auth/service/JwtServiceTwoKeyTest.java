package vacademy.io.common.auth.service;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.ExpiredJwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.SignatureAlgorithm;
import io.jsonwebtoken.io.Decoders;
import io.jsonwebtoken.security.Keys;
import io.jsonwebtoken.security.SignatureException;
import org.junit.jupiter.api.Test;
import vacademy.io.common.auth.entity.User;

import java.util.Date;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class JwtServiceTwoKeyTest {

    private static final String CURRENT = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";
    private static final String PREVIOUS = "fedcba9876543210fedcba9876543210fedcba9876543210fedcba9876543210";
    private static final String OTHER = "00112233445566778899aabbccddeeff00112233445566778899aabbccddeeff";

    private static String tokenSignedWith(String key, String userId, long expiresInMs) {
        long now = System.currentTimeMillis();
        return Jwts.builder()
                .setClaims(Map.of("user", userId))
                .setSubject("someone@example.com")
                .setIssuedAt(new Date(now))
                .setExpiration(new Date(now + expiresInMs))
                .signWith(Keys.hmacShaKeyFor(Decoders.BASE64.decode(key)), SignatureAlgorithm.HS256)
                .compact();
    }

    @Test
    void tokenSignedWithCurrentKeyVerifies() {
        Claims claims = JwtService.parseSignedClaims(tokenSignedWith(CURRENT, "u-1", 60_000), CURRENT, null);
        assertEquals("u-1", claims.get("user"));
        assertEquals("someone@example.com", claims.getSubject());
    }

    @Test
    void tokenSignedWithPreviousKeyVerifiesOnlyWhenPreviousKeyIsSet() {
        String token = tokenSignedWith(PREVIOUS, "u-2", 60_000);
        assertThrows(SignatureException.class, () -> JwtService.parseSignedClaims(token, CURRENT, null));
        assertEquals("u-2", JwtService.parseSignedClaims(token, CURRENT, PREVIOUS).get("user"));
    }

    @Test
    void tokenSignedWithAnyOtherKeyIsRejected() {
        String token = tokenSignedWith(OTHER, "u-3", 60_000);
        assertThrows(SignatureException.class, () -> JwtService.parseSignedClaims(token, CURRENT, PREVIOUS));
        assertThrows(SignatureException.class, () -> JwtService.parseSignedClaims(token, CURRENT, null));
    }

    @Test
    void expiredTokenSignedWithPreviousKeyStillReportsExpiry() {
        String token = tokenSignedWith(PREVIOUS, "u-4", -60_000);
        assertThrows(ExpiredJwtException.class, () -> JwtService.parseSignedClaims(token, CURRENT, PREVIOUS));
    }

    @Test
    void issuedTokensAreSignedWithTheCurrentKeyOnly() {
        User user = User.builder().id("u-5").username("someone@example.com").build();
        String token = new JwtService().generateToken(user, List.of(), List.of());

        // Without JWT_SECRET_KEY in the test environment the current key is JwtService.secretKey.
        assertEquals("u-5", JwtService.parseSignedClaims(token, JwtService.secretKey, null).get("user"));
        assertEquals("someone@example.com", new JwtService().extractUsername(token));
        // A verifier that only holds some other key (even with this one as "previous" elsewhere) rejects it.
        assertThrows(SignatureException.class, () -> JwtService.parseSignedClaims(token, OTHER, null));
        assertEquals(JwtService.signingKey(), Keys.hmacShaKeyFor(Decoders.BASE64.decode(JwtService.secretKey)));
    }

    @Test
    void previousKeyIsOptionalAndValidatedLikeTheMainKey() {
        assertNull(JwtService.resolvePreviousSecretKey(null, CURRENT));
        assertNull(JwtService.resolvePreviousSecretKey("  ", CURRENT));
        assertNull(JwtService.resolvePreviousSecretKey(CURRENT, CURRENT));
        assertEquals(PREVIOUS, JwtService.resolvePreviousSecretKey(" " + PREVIOUS + "\n", CURRENT));
        assertThrows(IllegalStateException.class, () -> JwtService.resolvePreviousSecretKey("not-a-key", CURRENT));
        assertThrows(IllegalStateException.class,
                () -> JwtService.resolvePreviousSecretKey("0123456789abcdef0123456789abcdef", CURRENT));
    }

    @Test
    void previousKeyIsUnsetByDefault() {
        // The build/test environment does not set JWT_SECRET_KEY_PREVIOUS: one key, as before.
        if (System.getenv(JwtService.PREVIOUS_SECRET_KEY_ENV) == null) {
            assertNull(JwtService.previousSecretKey);
        }
    }

    // The previous key being the old public key: staged by security.jwt.accept-legacy-key.
    @Test
    void legacyPreviousKeyIsAcceptedWhileTheSettingIsOn() {
        String token = tokenSignedWith(PREVIOUS, "u-6", 60_000);
        assertEquals("u-6", JwtService.parseSignedClaims(token, CURRENT, PREVIOUS, true, true).get("user"));
    }

    @Test
    void legacyPreviousKeyIsRefusedWhenTheSettingIsOff() {
        String token = tokenSignedWith(PREVIOUS, "u-7", 60_000);
        assertThrows(SignatureException.class, () -> JwtService.parseSignedClaims(token, CURRENT, PREVIOUS, true, false));
        // An expired legacy token is refused the same way, not reported as expired.
        String expired = tokenSignedWith(PREVIOUS, "u-7", -60_000);
        assertThrows(SignatureException.class, () -> JwtService.parseSignedClaims(expired, CURRENT, PREVIOUS, true, false));
    }

    @Test
    void turningLegacyOffDoesNotAffectCurrentKeyOrANonLegacyPreviousKey() {
        assertEquals("u-8", JwtService.parseSignedClaims(tokenSignedWith(CURRENT, "u-8", 60_000), CURRENT, PREVIOUS, true, false)
                .get("user"));
        assertEquals("u-9", JwtService.parseSignedClaims(tokenSignedWith(PREVIOUS, "u-9", 60_000), CURRENT, PREVIOUS, false, false)
                .get("user"));
    }

    @Test
    void acceptingLegacyIsTheDefault() {
        assertTrue(JwtService.acceptLegacyKey);
        // Test keys are not the old key, so the three-argument form treats PREVIOUS as an ordinary previous key.
        assertEquals("u-10", JwtService.parseSignedClaims(tokenSignedWith(PREVIOUS, "u-10", 60_000), CURRENT, PREVIOUS)
                .get("user"));
    }

    @Test
    void legacyKeyModeDefaultsToLog() {
        assertEquals(JwtService.LegacyKeyMode.LOG, JwtService.legacyKeyMode);
    }

    @Test
    void legacyKeyModeParsesEachValueAndFallsBackToTheBooleanSetting() {
        assertEquals(JwtService.LegacyKeyMode.ACCEPT, JwtService.LegacyKeyMode.resolve("accept", false));
        assertEquals(JwtService.LegacyKeyMode.LOG, JwtService.LegacyKeyMode.resolve(" LOG ", false));
        assertEquals(JwtService.LegacyKeyMode.REFUSE, JwtService.LegacyKeyMode.resolve("refuse", true));
        assertEquals(JwtService.LegacyKeyMode.REFUSE, JwtService.LegacyKeyMode.resolve("enforce", true));
        assertEquals(JwtService.LegacyKeyMode.LOG, JwtService.LegacyKeyMode.resolve("", true));
        assertEquals(JwtService.LegacyKeyMode.REFUSE, JwtService.LegacyKeyMode.resolve(null, false));
        assertEquals(JwtService.LegacyKeyMode.LOG, JwtService.LegacyKeyMode.resolve("bogus", true));
    }

    @Test
    void legacyKeyModeAcceptAndLogAcceptRefuseRejects() {
        String token = tokenSignedWith(PREVIOUS, "u-11", 60_000);
        assertEquals("u-11", JwtService.parseSignedClaims(token, CURRENT, PREVIOUS, true, JwtService.LegacyKeyMode.ACCEPT)
                .get("user"));
        assertEquals("u-11", JwtService.parseSignedClaims(token, CURRENT, PREVIOUS, true, JwtService.LegacyKeyMode.LOG)
                .get("user"));
        assertThrows(SignatureException.class,
                () -> JwtService.parseSignedClaims(token, CURRENT, PREVIOUS, true, JwtService.LegacyKeyMode.REFUSE));
        // Refuse never touches tokens signed with the current key.
        assertEquals("u-12", JwtService.parseSignedClaims(tokenSignedWith(CURRENT, "u-12", 60_000), CURRENT, PREVIOUS,
                true, JwtService.LegacyKeyMode.REFUSE).get("user"));
    }

    @Test
    void tokenKindTellsRefreshTokensFromAccessTokens() {
        Claims refreshShaped = JwtService.parseSignedClaims(tokenSignedWith(CURRENT, "u-13", 60_000), CURRENT, null);
        assertEquals("refresh", JwtService.tokenKind(refreshShaped));
        String access = Jwts.builder()
                .setClaims(Map.of("user", "u-14", "authorities", Map.of(), "permissions", List.of()))
                .setExpiration(new Date(System.currentTimeMillis() + 60_000))
                .signWith(Keys.hmacShaKeyFor(Decoders.BASE64.decode(CURRENT)), SignatureAlgorithm.HS256)
                .compact();
        assertEquals("access", JwtService.tokenKind(JwtService.parseSignedClaims(access, CURRENT, null)));
        assertEquals(10, JwtService.expiryDay(refreshShaped).length());
    }
}
