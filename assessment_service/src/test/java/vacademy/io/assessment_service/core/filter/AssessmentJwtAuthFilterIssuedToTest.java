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
import org.springframework.web.util.UriUtils;
import vacademy.io.assessment_service.core.config.AssessmentInternalUserDetailsService;
import vacademy.io.common.auth.dto.UserServiceDTO;
import vacademy.io.common.auth.filter.JwtAuthFilter;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.auth.service.JwtService;

import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.util.Date;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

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
        return call(uri, found, found);
    }

    /** {@code account} is what the user lookup finds, {@code registration} what this service's own registrations hold. */
    private static MockHttpServletRequest call(String uri, CustomUserDetails account, CustomUserDetails registration)
            throws Exception {
        long now = System.currentTimeMillis();
        String token = Jwts.builder().setClaims(Map.of("user", "u-1")).setSubject("amy").setIssuedAt(new Date(now))
                .setExpiration(new Date(now + 60_000))
                .signWith(Keys.hmacShaKeyFor(Decoders.BASE64.decode(JwtService.secretKey)), SignatureAlgorithm.HS256)
                .compact();
        AssessmentJwtAuthFilter filter = new AssessmentJwtAuthFilter();
        filter.userDetailsService = username -> account;
        filter.assessmentInternalUserDetailsService = new AssessmentInternalUserDetailsService() {
            @Override
            public UserDetails loadUserByUsername(String username) {
                return registration;
            }
        };
        Field jwt = AssessmentJwtAuthFilter.class.getDeclaredField("jwtService");
        jwt.setAccessible(true);
        jwt.set(filter, new JwtService());
        // As the container hands it over: the path as it was sent, and decoded as the servlet path.
        MockHttpServletRequest request = new MockHttpServletRequest("GET", uri);
        request.setServletPath(UriUtils.decode(uri, StandardCharsets.UTF_8));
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

    @Test
    void savingAnAttemptIsTheSameHoweverThePathIsWritten() throws Exception {
        String[] forms = {
                SAVE_ATTEMPT,
                "/assessment-service/assessment/learner/status/%75pdate", // one character of the last part
                "/%61ssessment-service/assessment/learner/status/update", // one character of the service prefix
                "/assessment-service/assessment/lear%6eer/status/update", // lower-case hex
                "/assessment-service/assessment/lear%6Eer/status/update", // upper-case hex
                "/assessment-service/assessment/learner/status/sub%6dit", // handing in
                "/assessment-service/assessment/learner/status/re%73tart", // starting again
        };
        CustomUserDetails registration = account("amy", "an-earlier-id");
        for (String sent : forms) {
            // The user comes from this service's own registrations and only the name is compared.
            assertSame(registration, call(sent, account("amy", "u-1"), registration).getAttribute("user"), sent);
            assertNotNull(SecurityContextHolder.getContext().getAuthentication(), sent);
            SecurityContextHolder.clearContext();
        }
        // Any other path keeps the usual rule: the account from the user lookup, compared by its id too.
        for (String other : new String[] { "/assessment-service/assessment/learner/status",
                "/assessment-service/x/assessment/learner/status/update" }) {
            CustomUserDetails account = account("amy", "u-1");
            assertSame(account, call(other, account, registration).getAttribute("user"), other);
            SecurityContextHolder.clearContext();
            assertNull(call(other, registration, registration).getAttribute("user"), other);
            assertNull(SecurityContextHolder.getContext().getAuthentication(), other);
        }
    }
}
