package vacademy.io.admin_core_service.core.security;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.util.ReflectionTestUtils;
import vacademy.io.admin_core_service.features.coding_submission.service.CodingSubmissionService;
import vacademy.io.admin_core_service.features.live_session.provider.controller.google.GoogleMeetAccountController;
import vacademy.io.admin_core_service.features.live_session.provider.controller.google.GoogleOAuthController;
import vacademy.io.admin_core_service.features.live_session.provider.controller.zoom.ZoomAccountController;
import vacademy.io.admin_core_service.features.live_session.provider.controller.zoom.ZoomOAuthController;
import vacademy.io.admin_core_service.features.utm_attribution.controller.UtmAttributionController;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.exceptions.VacademyException;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;

/** Nearly every account carries the root flag, so it stands for no role. */
class RootFlagIsNoRoleTest {

    private static CustomUserDetails withRootFlag(String role) {
        CustomUserDetails user = mock(CustomUserDetails.class);
        List<GrantedAuthority> authorities = List.of(new SimpleGrantedAuthority(role));
        lenient().when(user.getUserId()).thenReturn("u1");
        lenient().when(user.isRootUser()).thenReturn(true);
        lenient().doReturn(authorities).when(user).getAuthorities();
        return user;
    }

    private static void requireAdmin(Class<?> controller, CustomUserDetails user) {
        Object target = mock(controller, CALLS_REAL_METHODS);
        if (controller == ZoomAccountController.class) {
            ReflectionTestUtils.invokeMethod(target, "requireAdminRole", user, "i1");
        } else {
            ReflectionTestUtils.invokeMethod(target, "requireAdminRole", user);
        }
    }

    @ParameterizedTest
    @ValueSource(classes = {ZoomAccountController.class, ZoomOAuthController.class,
            GoogleMeetAccountController.class, GoogleOAuthController.class})
    void meetingAccountsNeedAnAdmin(Class<?> controller) {
        assertThatThrownBy(() -> requireAdmin(controller, withRootFlag("STUDENT")))
                .isInstanceOf(VacademyException.class);
        assertThatCode(() -> requireAdmin(controller, withRootFlag("ADMIN"))).doesNotThrowAnyException();
    }

    @Test
    void aLearnerSeesOnlyWhatALearnerMaySeeOfASubmission() {
        assertThat((Boolean) ReflectionTestUtils.invokeMethod(CodingSubmissionService.class, "isPrivileged",
                withRootFlag("STUDENT"))).isFalse();
        assertThat((Boolean) ReflectionTestUtils.invokeMethod(CodingSubmissionService.class, "isPrivileged",
                withRootFlag("TEACHER"))).isTrue();
    }

    @Test
    void campaignFiguresAreForStaff() {
        Object controller = mock(UtmAttributionController.class, CALLS_REAL_METHODS);
        assertThat((Boolean) ReflectionTestUtils.invokeMethod(controller, "isLearnerOnly", withRootFlag("STUDENT")))
                .isTrue();
        assertThat((Boolean) ReflectionTestUtils.invokeMethod(controller, "isLearnerOnly", withRootFlag("COUNSELLOR")))
                .isFalse();
    }
}
