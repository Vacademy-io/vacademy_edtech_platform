package vacademy.io.auth_service.feature.login_link.controller;

import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import vacademy.io.auth_service.feature.auth.dto.JwtResponseDto;
import vacademy.io.auth_service.feature.login_link.dto.LinkOtpRequest;
import vacademy.io.auth_service.feature.login_link.service.LinkOtpLoginService;
import vacademy.io.auth_service.feature.panel.service.PanelRateLimiter;

import java.util.Map;

/** Open like the other learner sign-in routes; see {@link LinkOtpLoginService}. */
@RestController
@RequestMapping("/auth-service/learner/v1/link-otp")
@RequiredArgsConstructor
public class LinkOtpLoginController {

    private final LinkOtpLoginService service;
    private final PanelRateLimiter clientIps;

    /**
     * Emails a code to the learner the link names. Always the same answer, for any username. Pages
     * loaded before this one show {@code sent_to} after "We sent a 6-digit code to".
     */
    @PostMapping("/request")
    public Map<String, String> request(@RequestBody LinkOtpRequest body, HttpServletRequest http) {
        service.sendCode(body.username(), body.instituteId(), clientIps.clientIp(http));
        return Map.of("sent_to", "the address on your account");
    }

    @PostMapping("/login")
    public JwtResponseDto login(@RequestBody LinkOtpRequest body) {
        return service.login(body);
    }
}
