package vacademy.io.auth_service.feature.second_step.service;

import vacademy.io.auth_service.feature.auth.dto.JwtResponseDto;

/**
 * The gate's answer: go on and issue the session with {@link #level()}, or answer with
 * {@link #challenge()} (no tokens). A refusal is thrown as {@link SignInStepRefusedException}.
 */
public record SignInStepDecision(String level, JwtResponseDto challenge) {

    public static SignInStepDecision proceed(String level) {
        return new SignInStepDecision(level, null);
    }

    public static SignInStepDecision ask(JwtResponseDto challenge) {
        return new SignInStepDecision(null, challenge);
    }

    public boolean proceeds() {
        return challenge == null;
    }
}
