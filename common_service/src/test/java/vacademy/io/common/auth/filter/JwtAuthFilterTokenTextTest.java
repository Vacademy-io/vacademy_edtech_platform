package vacademy.io.common.auth.filter;

import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.SignatureAlgorithm;
import io.jsonwebtoken.io.Decoders;
import io.jsonwebtoken.security.Keys;
import jakarta.servlet.http.HttpServletResponse;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.userdetails.UserDetailsService;
import vacademy.io.common.auth.config.JsonAuthEntryPoint;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.auth.service.JwtService;
import vacademy.io.common.auth.service.TokenTextModes;
import vacademy.io.common.exceptions.VacademyException;
import vacademy.io.common.testsupport.ServletFakes.FakeRequest;
import vacademy.io.common.testsupport.ServletFakes.FakeResponse;
import vacademy.io.common.testsupport.ServletFakes.RecordingChain;
import vacademy.io.common.testsupport.TokenSpellings;
import vacademy.io.common.testsupport.TokenSpellings.Spelling;

import java.lang.reflect.Field;
import java.util.Date;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * What a request gets when its bearer is another spelling of a signed token: signed in as before
 * while {@code security.jwt.token-text.mode} is log, and not signed in, like any bearer that is
 * not a token, when it is enforce.
 */
class JwtAuthFilterTokenTextTest {

    private static final String SUBJECT = "someone@example.com";
    private static final String PATH = "/admin-core-service/v1/something";

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
        TokenTextModes.reset();
    }

    private static String token(long expiresInMs) {
        long now = System.currentTimeMillis();
        return Jwts.builder()
                .setClaims(Map.of("user", "u-1"))
                .setSubject(SUBJECT)
                .setIssuedAt(new Date(now))
                .setExpiration(new Date(now + expiresInMs))
                .signWith(Keys.hmacShaKeyFor(Decoders.BASE64.decode(JwtService.secretKey)), SignatureAlgorithm.HS256)
                .compact();
    }

    /** The spellings of {@code token} that the JWT parser verifies when asked on its own. */
    private static List<Spelling> spellingsTheParserAccepts(String token) {
        List<Spelling> accepted = TokenSpellings.of(token).stream()
                .filter(spelling -> TokenSpellings.parserAccepts(spelling.text(), JwtService.secretKey))
                .toList();
        assertFalse(accepted.isEmpty(), "the parser accepted no other spelling, so nothing would be checked");
        return accepted;
    }

    private static JwtAuthFilter filter() throws Exception {
        JwtAuthFilter filter = new JwtAuthFilter();
        UserDetailsService users = username -> {
            CustomUserDetails details = new CustomUserDetails();
            details.setUsername(SUBJECT);
            return details;
        };
        filter.userDetailsService = users;
        Field jwt = JwtAuthFilter.class.getDeclaredField("jwtService");
        jwt.setAccessible(true);
        jwt.set(filter, new JwtService());
        return filter;
    }

    private static FakeRequest bearer(String token) {
        return new FakeRequest("GET", PATH).header("Authorization", "Bearer " + token).header("clientId", "inst-1");
    }

    /** What a refused request gets back, written by the shared entry point. */
    private static FakeResponse refuse(FakeRequest request) throws Exception {
        FakeResponse response = new FakeResponse();
        HttpServletResponse out = response.proxy();
        new JsonAuthEntryPoint().commence(request.proxy(), out, null);
        out.getWriter().flush();
        return response;
    }

    @Test
    void inLogModeAnotherSpellingSignsInAsBefore() throws Exception {
        String token = token(60_000);
        for (String mode : new String[] { null, "log" }) {
            TokenTextModes.use(mode);
            for (Spelling spelling : spellingsTheParserAccepts(token)) {
                SecurityContextHolder.clearContext();
                FakeRequest request = bearer(spelling.text());
                FakeResponse response = new FakeResponse();
                RecordingChain chain = new RecordingChain();

                filter().doFilterInternal(request.proxy(), response.proxy(), chain);

                assertTrue(chain.called, spelling.name());
                assertNotNull(SecurityContextHolder.getContext().getAuthentication(), spelling.name());
                assertNull(request.attributes.get(JwtAuthFilter.AUTH_FAILURE_REASON), spelling.name());
                assertEquals(200, response.status, spelling.name());
            }
        }
    }

    @Test
    void inEnforceModeAnotherSpellingIsNotSignedIn() throws Exception {
        TokenTextModes.use("enforce");

        // What a bearer that is not a token gets: the answer every other spelling must get too.
        FakeRequest notAToken = bearer("undefined");
        filter().doFilterInternal(notAToken.proxy(), new FakeResponse().proxy(), new RecordingChain());
        String refusal = refuse(notAToken).bodyText();
        assertTrue(refusal.contains("\"error\":\"TOKEN_INVALID\""), refusal);

        for (Spelling spelling : spellingsTheParserAccepts(token(60_000))) {
            SecurityContextHolder.clearContext();
            FakeRequest request = bearer(spelling.text());
            FakeResponse passed = new FakeResponse();
            RecordingChain chain = new RecordingChain();

            filter().doFilterInternal(request.proxy(), passed.proxy(), chain);

            assertTrue(chain.called, spelling.name() + ": routes open to everyone must still be served");
            assertNull(SecurityContextHolder.getContext().getAuthentication(), spelling.name());
            assertNull(request.attributes.get("user"), spelling.name());
            assertEquals(JwtAuthFilter.TOKEN_INVALID, request.attributes.get(JwtAuthFilter.AUTH_FAILURE_REASON),
                    spelling.name());
            // The filter itself answered nothing.
            assertEquals(200, passed.status, spelling.name());
            assertEquals("", passed.bodyText(), spelling.name());

            FakeResponse response = refuse(request);
            assertEquals(403, response.status, spelling.name());
            assertEquals(refusal, response.bodyText(), spelling.name());
        }
    }

    @Test
    void inEnforceModeTheIssuedSpellingSignsIn() throws Exception {
        TokenTextModes.use("enforce");
        FakeRequest request = bearer(token(60_000));
        RecordingChain chain = new RecordingChain();

        filter().doFilterInternal(request.proxy(), new FakeResponse().proxy(), chain);

        assertTrue(chain.called);
        assertNotNull(SecurityContextHolder.getContext().getAuthentication());
        assertNull(request.attributes.get(JwtAuthFilter.AUTH_FAILURE_REASON));
    }

    @Test
    void aTokenThatHasRunOutIsStillAnExpiredTokenErrorInEitherMode() throws Exception {
        String expired = token(-60_000);
        for (String mode : new String[] { "log", "enforce" }) {
            TokenTextModes.use(mode);
            for (String bearer : List.of(expired, " " + expired, expired + "=")) {
                FakeRequest request = bearer(bearer);
                VacademyException thrown = assertThrows(VacademyException.class, () -> filter()
                        .doFilterInternal(request.proxy(), new FakeResponse().proxy(), new RecordingChain()), mode);
                assertEquals("Expired Token", thrown.getMessage(), mode);
                assertNull(request.attributes.get(JwtAuthFilter.AUTH_FAILURE_REASON), mode);
            }
        }
    }
}
