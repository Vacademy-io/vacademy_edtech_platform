package vacademy.io.common.auth.filter;

import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.SignatureAlgorithm;
import io.jsonwebtoken.io.Decoders;
import io.jsonwebtoken.security.Keys;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.context.SecurityContextHolder;
import vacademy.io.common.auth.dto.UserServiceDTO;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.auth.service.JwtService;
import vacademy.io.common.auth.util.SuperAdminAuthUtil;
import vacademy.io.common.testsupport.ServletFakes.FakeRequest;
import vacademy.io.common.testsupport.ServletFakes.FakeResponse;
import vacademy.io.common.testsupport.ServletFakes.RecordingChain;

import java.lang.reflect.Field;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** A request carries a user only when the account found for the token is the one it was issued to. */
class JwtAuthFilterIssuedToTest {

    private static final String SUBJECT = "amy";

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    private static String token(String userId) {
        Map<String, Object> claims = new HashMap<>();
        if (userId != null) {
            claims.put("user", userId);
        }
        long now = System.currentTimeMillis();
        return Jwts.builder().setClaims(claims).setSubject(SUBJECT).setIssuedAt(new Date(now))
                .setExpiration(new Date(now + 60_000))
                .signWith(Keys.hmacShaKeyFor(Decoders.BASE64.decode(JwtService.secretKey)), SignatureAlgorithm.HS256)
                .compact();
    }

    private static CustomUserDetails account(String username, String id) {
        UserServiceDTO dto = new UserServiceDTO();
        dto.setUsername(username);
        dto.setUserId(id);
        dto.setAuthorities(List.of("TEACHER"));
        return new CustomUserDetails(dto);
    }

    private static FakeRequest call(String token, CustomUserDetails found) throws Exception {
        JwtAuthFilter filter = new JwtAuthFilter();
        filter.userDetailsService = username -> found;
        Field jwt = JwtAuthFilter.class.getDeclaredField("jwtService");
        jwt.setAccessible(true);
        jwt.set(filter, new JwtService());
        FakeRequest request = new FakeRequest("GET", "/some-service/v1/something")
                .header("Authorization", "Bearer " + token).header("clientId", "inst-1");
        RecordingChain chain = new RecordingChain();
        filter.doFilterInternal(request.proxy(), new FakeResponse().proxy(), chain);
        assertTrue(chain.called, "open routes are still served");
        return request;
    }

    private static void assertNotSignedIn(FakeRequest request) {
        assertNull(SecurityContextHolder.getContext().getAuthentication());
        assertNull(request.attributes.get("user"));
        assertNull(request.attributes.get(SuperAdminAuthUtil.JWT_USER_ID_ATTRIBUTE));
        assertEquals(JwtAuthFilter.TOKEN_INVALID, request.attributes.get(JwtAuthFilter.AUTH_FAILURE_REASON));
    }

    @Test
    void theAccountTheTokenWasIssuedToIsSignedIn() throws Exception {
        FakeRequest request = call(token("u-1"), account(SUBJECT, "u-1"));
        assertNotNull(SecurityContextHolder.getContext().getAuthentication());
        assertEquals("u-1", ((CustomUserDetails) request.attributes.get("user")).getUserId());
        assertEquals("u-1", request.attributes.get(SuperAdminAuthUtil.JWT_USER_ID_ATTRIBUTE));
        assertNull(request.attributes.get(JwtAuthFilter.AUTH_FAILURE_REASON));
    }

    @Test
    void aUsernameThatNowBelongsToAnotherAccountDoesNotSignIn() throws Exception {
        assertNotSignedIn(call(token("u-1"), account(SUBJECT, "u-2")));
    }

    @Test
    void anAccountWithAnotherNameDoesNotSignIn() throws Exception {
        assertNotSignedIn(call(token(null), account("x@" + SUBJECT, "u-2")));
    }

    @Test
    void aTokenWithoutAnIdIsMatchedByNameAsBefore() throws Exception {
        FakeRequest request = call(token(null), account(SUBJECT, "u-1"));
        assertNotNull(SecurityContextHolder.getContext().getAuthentication());
        assertNotNull(request.attributes.get("user"));
    }

    @Test
    void hiddenCharactersInTheTokensNameDoNotMatter() {
        assertTrue(JwtAuthFilter.issuedTo(SUBJECT, "u-1", account("a\u200Bmy", "u-1")));
        assertFalse(JwtAuthFilter.issuedTo(null, "u-1", account(SUBJECT, "u-1")));
    }
}
