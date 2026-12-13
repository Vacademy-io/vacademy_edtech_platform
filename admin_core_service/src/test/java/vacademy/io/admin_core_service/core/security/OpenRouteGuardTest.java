package vacademy.io.admin_core_service.core.security;

import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.servlet.HandlerMapping;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.auth.service.ClientAuthenticationService;
import vacademy.io.common.exceptions.VacademyException;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class OpenRouteGuardTest {

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void logModeNeverRefuses() {
        OpenRouteGuard g = new OpenRouteGuard("log");
        assertFalse(g.isEnforcing());
        assertFalse(g.wouldRefuse("/r", "x", "inst-1"));
        assertDoesNotThrow(() -> g.refuseOrLog("/r", "x", "inst-1"));
    }

    @Test
    void enforceModeRefuses() {
        OpenRouteGuard g = new OpenRouteGuard(" ENFORCE ");
        assertTrue(g.wouldRefuse("/r", "x", null));
        assertThrows(VacademyException.class, () -> g.refuseOrLog("/r", "x", "inst-1"));
    }

    @Test
    void internalClientNeedsValidCredentials() {
        OpenRouteGuard g = new OpenRouteGuard("enforce");
        ClientAuthenticationService auth = mock(ClientAuthenticationService.class);
        when(auth.validateClient("auth_service", "good")).thenReturn(true);
        ReflectionTestUtils.setField(g, "clientAuthenticationService", auth);
        MockHttpServletRequest ok = new MockHttpServletRequest();
        ok.addHeader("clientName", "auth_service");
        ok.addHeader("Signature", "good");
        assertTrue(g.isInternalClient(ok));
        assertFalse(g.isInternalClient(new MockHttpServletRequest()));
    }

    private static CustomUserDetails user(String id) {
        CustomUserDetails u = mock(CustomUserDetails.class);
        when(u.getUserId()).thenReturn(id);
        return u;
    }

    private static MockHttpServletRequest detailsRequest(String userId) {
        MockHttpServletRequest r = new MockHttpServletRequest("GET", "/admin-core-service/learner/v1/details/inst-1");
        r.setParameter("userId", userId);
        r.setAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE, "/admin-core-service/learner/v1/details/{instituteId}");
        r.setAttribute(HandlerMapping.URI_TEMPLATE_VARIABLES_ATTRIBUTE, Map.of("instituteId", "inst-1"));
        return r;
    }

    @Test
    void learnerDetailsOwnUserPassesWhenEnforcing() {
        LearnerDetailsRouteGuard guard = new LearnerDetailsRouteGuard(new OpenRouteGuard("enforce"));
        MockHttpServletRequest r = detailsRequest("u1");
        r.setAttribute("user", user("u1"));
        assertTrue(guard.preHandle(r, new MockHttpServletResponse(), null));
    }

    @Test
    void learnerDetailsAnonymousOrOtherUserRefusedOnlyWhenEnforcing() {
        LearnerDetailsRouteGuard enforcing = new LearnerDetailsRouteGuard(new OpenRouteGuard("enforce"));
        LearnerDetailsRouteGuard logging = new LearnerDetailsRouteGuard(new OpenRouteGuard("log"));

        assertThrows(VacademyException.class,
                () -> enforcing.preHandle(detailsRequest("u1"), new MockHttpServletResponse(), null));
        assertTrue(logging.preHandle(detailsRequest("u1"), new MockHttpServletResponse(), null));

        MockHttpServletRequest other = detailsRequest("u2");
        other.setAttribute("user", user("u1"));
        assertThrows(VacademyException.class, () -> enforcing.preHandle(other, new MockHttpServletResponse(), null));
        assertTrue(logging.preHandle(other, new MockHttpServletResponse(), null));
    }

    @Test
    void learnerDetailsReadsSignedInUserFromSecurityContext() {
        CustomUserDetails u = user("u1");
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(u, null, List.of()));
        LearnerDetailsRouteGuard enforcing = new LearnerDetailsRouteGuard(new OpenRouteGuard("enforce"));
        HttpServletRequest r = detailsRequest("u1");
        assertTrue(enforcing.preHandle(r, new MockHttpServletResponse(), null));
    }
}
