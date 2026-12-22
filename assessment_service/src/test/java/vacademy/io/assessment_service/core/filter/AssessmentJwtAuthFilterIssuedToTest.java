package vacademy.io.assessment_service.core.filter;

import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.SignatureAlgorithm;
import io.jsonwebtoken.io.Decoders;
import io.jsonwebtoken.security.Keys;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.userdetails.UserDetails;
import vacademy.io.assessment_service.core.config.AssessmentInternalUserDetailsService;
import vacademy.io.common.auth.dto.UserServiceDTO;
import vacademy.io.common.auth.filter.JwtAuthFilter;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.auth.service.JwtService;

import java.lang.reflect.Field;
import java.util.Date;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

/** Same rule as common_service's filter: the account found must be the one the token was issued to. */
class AssessmentJwtAuthFilterIssuedToTest {

    private static final String SAVE_ATTEMPT = "/assessment-service/assessment/learner/status/update";

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    private static CustomUserDetails account(String username, String id) {
        UserServiceDTO dto = new UserServiceDTO();
        dto.setUsername(username);
        dto.setUserId(id);
        dto.setAuthorities(List.of("STUDENT"));
        return new CustomUserDetails(dto);
    }

    private static MockHttpServletRequest call(String uri, CustomUserDetails found) throws Exception {
        long now = System.currentTimeMillis();
        String token = Jwts.builder().setClaims(Map.of("user", "u-1")).setSubject("amy").setIssuedAt(new Date(now))
                .setExpiration(new Date(now + 60_000))
                .signWith(Keys.hmacShaKeyFor(Decoders.BASE64.decode(JwtService.secretKey)), SignatureAlgorithm.HS256)
                .compact();
        AssessmentJwtAuthFilter filter = new AssessmentJwtAuthFilter();
        filter.userDetailsService = username -> found;
        filter.assessmentInternalUserDetailsService = new AssessmentInternalUserDetailsService() {
            @Override
            public UserDetails loadUserByUsername(String username) {
                return found;
            }
        };
        Field jwt = AssessmentJwtAuthFilter.class.getDeclaredField("jwtService");
        jwt.setAccessible(true);
        jwt.set(filter, new JwtService());
        MockHttpServletRequest request = new MockHttpServletRequest("GET", uri);
        request.addHeader("Authorization", "Bearer " + token);
        request.addHeader("clientId", "inst-1");
        MockFilterChain chain = new MockFilterChain();
        filter.doFilterInternal(request, new MockHttpServletResponse(), chain);
        assertNotNull(chain.getRequest(), "open routes are still served");
        return request;
    }

    @Test
    void theAccountTheTokenWasIssuedToIsSignedIn() throws Exception {
        assertNotNull(call("/assessment-service/x", account("amy", "u-1")).getAttribute("user"));
        assertNotNull(SecurityContextHolder.getContext().getAuthentication());
    }

    @Test
    void anotherAccountIsNot() throws Exception {
        for (CustomUserDetails other : List.of(account("amy", "u-2"), account("x@amy", "u-1"))) {
            MockHttpServletRequest request = call("/assessment-service/x", other);
            assertNull(SecurityContextHolder.getContext().getAuthentication());
            assertNull(request.getAttribute("user"));
            assertEquals(JwtAuthFilter.TOKEN_INVALID, request.getAttribute(JwtAuthFilter.AUTH_FAILURE_REASON));
        }
    }

    @Test
    void savingAnAttemptComparesTheNameOnly() throws Exception {
        assertNotNull(call(SAVE_ATTEMPT, account("amy", "an-earlier-id")).getAttribute("user"));
        assertNotNull(SecurityContextHolder.getContext().getAuthentication());
        SecurityContextHolder.clearContext();
        assertNull(call(SAVE_ATTEMPT, account("x@amy", "u-1")).getAttribute("user"));
        assertNull(SecurityContextHolder.getContext().getAuthentication());
    }
}
