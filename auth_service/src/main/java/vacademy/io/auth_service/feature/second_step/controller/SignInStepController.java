package vacademy.io.auth_service.feature.second_step.controller;

import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import vacademy.io.auth_service.feature.auth.dto.JwtResponseDto;
import vacademy.io.auth_service.feature.second_step.dto.SignInStepRequests;
import vacademy.io.auth_service.feature.second_step.service.SignInStepService;

import java.util.Map;

/**
 * The second step of a sign-in. Open routes (no token yet): the challenge a password-like sign-in
 * returned is what authenticates the caller.
 */
@RestController
@RequestMapping("/auth-service/v1/sign-in-step")
public class SignInStepController {

    private final SignInStepService signInStepService;

    public SignInStepController(SignInStepService signInStepService) {
        this.signInStepService = signInStepService;
    }

    @PostMapping("/send")
    public Map<String, Object> send(@RequestBody SignInStepRequests.Send request) {
        return signInStepService.send(request.challenge(), request.channel());
    }

    @PostMapping("/verify")
    public JwtResponseDto verify(@RequestBody SignInStepRequests.Verify request) {
        return signInStepService.verify(request.challenge(), request.method(), request.code(),
                Boolean.TRUE.equals(request.rememberDevice()), request.deviceLabel());
    }
}
