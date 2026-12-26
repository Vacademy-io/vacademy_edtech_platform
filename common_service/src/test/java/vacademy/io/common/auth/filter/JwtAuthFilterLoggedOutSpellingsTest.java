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
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.auth.service.JwtService;
import vacademy.io.common.auth.service.TokenTextModes;
import vacademy.io.common.auth.util.LoginCutoff;
import vacademy.io.common.testsupport.ServletFakes.FakeRequest;
import vacademy.io.common.testsupport.ServletFakes.FakeResponse;
import vacademy.io.common.testsupport.ServletFakes.RecordingChain;
import vacademy.io.common.testsupport.TokenSpellings;
import vacademy.io.common.testsupport.TokenSpellings.Spelling;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * What a request gets when its bearer is another spelling of the token of a login that was
 * logged out, while {@code security.jwt.token-text.mode} is log: the answer the issued text
 * gets, 460 SESSION_TERMINATED. A spelling of a login that was not logged out signs in.
 */
class JwtAuthFilterLoggedOutSpellingsTest {

    private static final String SUBJECT = "someone@example.com";
    private static final String PATH = "/admin-core-service/v1/something";
    private static final String LOGIN = "s0123456789abcde";
    /** The keys of two other logins: one with the login claim, one without. */
    private static final List<String> OTHER_LOGINS = List.of("sfedcba987654321", "1a2b3c4d");
    /** A token without the login claim, and one with it. */
    private static final String[] LOGINS = { null, LOGIN };

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
        TokenTextModes.reset();
    }

    private static String token(String login) {
        long now = System.currentTimeMillis();
        Map<String, Object> claims = new HashMap<>(Map.of("user", "u-1"));
        if (login != null) {
            claims.put(LoginCutoff.LOGIN_CLAIM, login);
        }
        return Jwts.builder()
                .setClaims(claims)
                .setSubject(SUBJECT)
                .setIssuedAt(new Date(now))
                .setExpiration(new Date(now + 3_600_000))
                .signWith(Keys.hmacShaKeyFor(Decoders.BASE64.decode(JwtService.secretKey)), SignatureAlgorithm.HS256)
                .compact();
    }

    /** A text a request carries as its bearer. */
    private record Bearer(String name, String text) {
    }

    /** The token as issued, then the spellings of it that the JWT parser verifies when asked on its own. */
    private static List<Bearer> issuedAndTheSpellingsTheParserAccepts(String token, String login) {
        String kind = login == null ? "" : ", with the login claim";
        List<Bearer> bearers = new ArrayList<>(List.of(new Bearer("as issued" + kind, token)));
        for (Spelling spelling : TokenSpellings.of(token)) {
            if (TokenSpellings.parserAccepts(spelling.text(), JwtService.secretKey)) {
                bearers.add(new Bearer(spelling.name() + kind, spelling.text()));
            }
        }
        assertTrue(bearers.size() >= 50, bearers.size() + " texts: the parser accepted too few spellings");
        return bearers;
    }

    /** The filter of a service whose user has these ended logins. */
    private static JwtAuthFilter filter(List<String> endedLogins) throws Exception {
        JwtAuthFilter filter = new JwtAuthFilter();
        UserDetailsService users = username -> {
            CustomUserDetails details = new CustomUserDetails();
            details.setUsername(SUBJECT);
            details.setEndedLogins(endedLogins);
            return details;
        };
        filter.userDetailsService = users;
        Field jwt = JwtAuthFilter.class.getDeclaredField("jwtService");
        jwt.setAccessible(true);
        jwt.set(filter, new JwtService());
        return filter;
    }

    private static FakeRequest requestWith(String token) {
        return new FakeRequest("GET", PATH).header("Authorization", "Bearer " + token).header("clientId", "inst-1");
    }

    @Test
    void anySpellingOfALoggedOutLoginIsAnsweredAsLoggedOut() throws Exception {
        int answered = 0;
        for (String mode : new String[] { null, "log" }) {
            TokenTextModes.use(mode);
            for (String login : LOGINS) {
                String token = token(login);
                List<String> endedLogins = new ArrayList<>(OTHER_LOGINS);
                endedLogins.add(LoginCutoff.key(token));
                for (Bearer bearer : issuedAndTheSpellingsTheParserAccepts(token, login)) {
                    SecurityContextHolder.clearContext();
                    FakeRequest request = requestWith(bearer.text());
                    FakeResponse response = new FakeResponse();
                    HttpServletResponse out = response.proxy();
                    RecordingChain chain = new RecordingChain();

                    filter(endedLogins).doFilterInternal(request.proxy(), out, chain);
                    out.getWriter().flush();

                    assertEquals(460, response.status, bearer.name());
                    assertTrue(response.bodyText().contains("\"error\":\"SESSION_TERMINATED\""), bearer.name());
                    assertFalse(chain.called, bearer.name());
                    assertNull(SecurityContextHolder.getContext().getAuthentication(), bearer.name());
                    assertNull(request.attributes.get("user"), bearer.name());
                    answered++;
                }
            }
        }
        assertTrue(answered >= 4 * 50, answered + " requests answered");
    }

    @Test
    void anySpellingOfALoginThatWasNotLoggedOutSignsIn() throws Exception {
        int signedIn = 0;
        for (String login : LOGINS) {
            String token = token(login);
            assertFalse(OTHER_LOGINS.contains(LoginCutoff.key(token)));
            // No login was ended, and then: two other logins were.
            for (List<String> endedLogins : Arrays.<List<String>>asList(null, OTHER_LOGINS)) {
                for (Bearer bearer : issuedAndTheSpellingsTheParserAccepts(token, login)) {
                    SecurityContextHolder.clearContext();
                    FakeRequest request = requestWith(bearer.text());
                    FakeResponse response = new FakeResponse();
                    RecordingChain chain = new RecordingChain();

                    filter(endedLogins).doFilterInternal(request.proxy(), response.proxy(), chain);

                    assertTrue(chain.called, bearer.name());
                    assertNotNull(SecurityContextHolder.getContext().getAuthentication(), bearer.name());
                    assertNull(request.attributes.get(JwtAuthFilter.AUTH_FAILURE_REASON), bearer.name());
                    assertEquals(200, response.status, bearer.name());
                    signedIn++;
                }
            }
        }
        assertTrue(signedIn >= 4 * 50, signedIn + " requests signed in");
    }
}
