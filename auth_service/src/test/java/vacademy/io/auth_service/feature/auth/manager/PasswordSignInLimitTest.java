package vacademy.io.auth_service.feature.auth.manager;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.test.util.ReflectionTestUtils;
import vacademy.io.auth_service.feature.auth.dto.AuthRequestDto;
import vacademy.io.auth_service.feature.auth.dto.VimotionLoginRequest;
import vacademy.io.auth_service.feature.auth.service.LoginAttemptLimiter;
import vacademy.io.auth_service.feature.auth.service.LoginAttemptLimiter.Mode;
import vacademy.io.common.auth.entity.User;
import vacademy.io.common.auth.repository.UserRepository;
import vacademy.io.common.exceptions.VacademyException;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Repeated wrong passwords on the staff, learner and Vimotion sign-in paths. */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class PasswordSignInLimitTest {

    @Mock AuthenticationManager authenticationManager;
    @Mock UserRepository userRepository;

    @InjectMocks AuthManager authManager;
    @InjectMocks LearnerAuthManager learnerAuthManager;
    @InjectMocks VimotionAuthManager vimotionAuthManager;

    private void useLimiter(Mode mode) {
        LoginAttemptLimiter limiter = new LoginAttemptLimiter(mode.name(), 10, 15, 15);
        ReflectionTestUtils.setField(authManager, "loginAttemptLimiter", limiter);
        ReflectionTestUtils.setField(learnerAuthManager, "loginAttemptLimiter", limiter);
        ReflectionTestUtils.setField(vimotionAuthManager, "loginAttemptLimiter", limiter);
    }

    private static AuthRequestDto request(String user) {
        AuthRequestDto dto = new AuthRequestDto();
        dto.setUserName(user);
        dto.setPassword("wrong");
        dto.setInstituteId("inst");
        return dto;
    }

    private void wrongPasswordEverywhere() {
        when(authenticationManager.authenticate(any())).thenThrow(new BadCredentialsException("Bad credentials"));
    }

    @Test
    void staffSignInIsRefusedAfterTenWrongPasswordsWhenEnforced() {
        useLimiter(Mode.ENFORCE);
        wrongPasswordEverywhere();
        for (int i = 0; i < 10; i++) {
            assertThrows(BadCredentialsException.class, () -> authManager.loginUser(request("Teacher1")));
        }
        VacademyException refused = assertThrows(VacademyException.class,
                () -> authManager.loginUser(request("teacher1")));
        assertEquals(HttpStatus.TOO_MANY_REQUESTS, refused.getStatus());
        verify(authenticationManager, times(10)).authenticate(any());
    }

    @Test
    void staffSignInKeepsCheckingPasswordsInLogMode() {
        useLimiter(Mode.LOG);
        wrongPasswordEverywhere();
        for (int i = 0; i < 12; i++) {
            assertThrows(BadCredentialsException.class, () -> authManager.loginUser(request("teacher1")));
        }
        verify(authenticationManager, times(12)).authenticate(any());
    }

    @Test
    void learnerSignInIsRefusedAfterTenWrongPasswordsWhenEnforced() {
        useLimiter(Mode.ENFORCE);
        wrongPasswordEverywhere();
        when(userRepository.findByUsername(anyString())).thenReturn(Optional.empty());
        for (int i = 0; i < 10; i++) {
            assertThrows(BadCredentialsException.class, () -> learnerAuthManager.loginUser(request("kid01")));
        }
        VacademyException refused = assertThrows(VacademyException.class,
                () -> learnerAuthManager.loginUser(request("kid01")));
        assertEquals(HttpStatus.TOO_MANY_REQUESTS, refused.getStatus());
        verify(authenticationManager, times(10)).authenticate(any());
    }

    @Test
    void learnerSignInKeepsCheckingPasswordsInLogMode() {
        useLimiter(Mode.LOG);
        wrongPasswordEverywhere();
        for (int i = 0; i < 12; i++) {
            assertThrows(BadCredentialsException.class, () -> learnerAuthManager.loginUser(request("kid01")));
        }
        verify(authenticationManager, times(12)).authenticate(any());
    }

    @Test
    void vimotionSignInIsRefusedAfterTenWrongPasswordsWhenEnforced() {
        useLimiter(Mode.ENFORCE);
        User user = new User();
        user.setUsername("maker");
        user.setPassword("right");
        when(userRepository.findFirstByEmailOrderByCreatedAtDesc("maker@example.com")).thenReturn(Optional.of(user));
        VimotionLoginRequest login = new VimotionLoginRequest();
        login.setEmail("Maker@example.com");
        login.setPassword("wrong");
        for (int i = 0; i < 10; i++) {
            VacademyException wrong = assertThrows(VacademyException.class, () -> vimotionAuthManager.login(login));
            assertEquals(HttpStatus.UNAUTHORIZED, wrong.getStatus());
        }
        login.setPassword("right");
        VacademyException refused = assertThrows(VacademyException.class, () -> vimotionAuthManager.login(login));
        assertEquals(HttpStatus.TOO_MANY_REQUESTS, refused.getStatus());
    }
}
