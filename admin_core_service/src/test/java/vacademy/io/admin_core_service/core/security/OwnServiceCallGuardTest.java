package vacademy.io.admin_core_service.core.security;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockHttpServletRequest;
import vacademy.io.common.exceptions.VacademyException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class OwnServiceCallGuardTest {

    private final OpenRouteGuard openRouteGuard = mock(OpenRouteGuard.class);
    private final MockHttpServletRequest request = new MockHttpServletRequest();

    @Test
    void aSignedCallIsAnswered() {
        when(openRouteGuard.isInternalClient(any())).thenReturn(true);

        assertThatCode(() -> new OwnServiceCallGuard(openRouteGuard, true).require("names", request))
                .doesNotThrowAnyException();
    }

    @Test
    void anUnsignedCallIsRefused() {
        VacademyException refused = catchThrowableOfType(
                () -> new OwnServiceCallGuard(openRouteGuard, true).require("names", request),
                VacademyException.class);

        assertThat(refused.getStatus()).isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    @Test
    void anUnsignedCallIsAnsweredWhileTheSettingIsOff() {
        assertThatCode(() -> new OwnServiceCallGuard(openRouteGuard, false).require("names", request))
                .doesNotThrowAnyException();
    }
}
