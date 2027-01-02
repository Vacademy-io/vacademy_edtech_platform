package vacademy.io.auth_service.feature.second_step.controller;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import vacademy.io.auth_service.feature.auth.dto.JwtResponseDto;
import vacademy.io.auth_service.feature.panel.service.PanelRateLimiter;
import vacademy.io.auth_service.feature.second_step.dto.SignInStepRequests;
import vacademy.io.auth_service.feature.second_step.service.SupportSignInService;

import java.util.Map;

/**
 * The second step of a staff sign-in, met by a member of the platform's support team. Open routes
 * (no token yet), like the other sign-in-step routes: the challenge authenticates the caller.
 */
@RestController
@RequestMapping("/auth-service/v1/sign-in-step/support")
public class SupportSignInController {

    private final SupportSignInService supportSignInService;
    private final PanelRateLimiter clientAddress;

    public SupportSignInController(SupportSignInService supportSignInService, PanelRateLimiter clientAddress) {
        this.supportSignInService = supportSignInService;
        this.clientAddress = clientAddress;
    }

    @PostMapping("/send")
    public Map<String, Object> send(@RequestBody SignInStepRequests.SupportSend body) {
        return supportSignInService.send(body);
    }

    @PostMapping("/verify")
    public JwtResponseDto verify(@RequestBody SignInStepRequests.SupportVerify body, HttpServletRequest request) {
        return supportSignInService.verify(body, from(request));
    }

    @PostMapping("/continue")
    public JwtResponseDto continueWithPass(@RequestBody SignInStepRequests.SupportContinue body,
                                           HttpServletRequest request) {
        return supportSignInService.continueWithPass(body, from(request));
    }

    private SupportSignInService.RequestInfo from(HttpServletRequest request) {
        return new SupportSignInService.RequestInfo(clientAddress.clientIp(request), request.getHeader("User-Agent"));
    }
}
