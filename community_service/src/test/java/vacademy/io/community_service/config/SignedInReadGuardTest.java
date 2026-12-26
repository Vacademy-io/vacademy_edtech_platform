package vacademy.io.community_service.config;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.util.AntPathMatcher;
import org.springframework.web.server.ResponseStatusException;

import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Staff-screen routes that are open in the security config: signed-in callers only, in enforce mode. */
class SignedInReadGuardTest {

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    private static boolean call(String mode) {
        return new SignedInReadGuard(mode).preHandle(
                new MockHttpServletRequest("GET", "/community-service/subject/all-chapters"),
                new MockHttpServletResponse(), new Object());
    }

    @Test
    void onlyEnforceRefusesASignedOutCaller() {
        assertThat(call("log")).isTrue();
        assertThat(call("off")).isTrue();
        assertThatThrownBy(() -> call("enforce")).isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("401");
    }

    @Test
    void signedInCallerPasses() {
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken("u-1", null, List.of()));
        assertThat(call("enforce")).isTrue();
    }

    @Test
    void theAudienceIsNotCovered() {
        AntPathMatcher matcher = new AntPathMatcher();
        assertThat(Arrays.stream(SignedInReadGuard.PATHS)
                .noneMatch(p -> matcher.match(p, "/community-service/engage/learner/join"))).isTrue();
        assertThat(Arrays.stream(SignedInReadGuard.PATHS)
                .anyMatch(p -> matcher.match(p, "/community-service/engage/admin/v2/create"))).isTrue();
    }
}
