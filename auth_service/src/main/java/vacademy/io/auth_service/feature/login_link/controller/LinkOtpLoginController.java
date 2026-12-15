package vacademy.io.auth_service.feature.login_link.controller;

import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import vacademy.io.auth_service.feature.auth.dto.JwtResponseDto;
import vacademy.io.auth_service.feature.login_link.dto.LinkOtpRequest;
import vacademy.io.auth_service.feature.login_link.service.LinkOtpLoginService;

import java.util.Map;

/** Open like the other learner sign-in routes; see {@link LinkOtpLoginService}. */
@RestController
@RequestMapping("/auth-service/learner/v1/link-otp")
@RequiredArgsConstructor
public class LinkOtpLoginController {

    private final LinkOtpLoginService service;

    /** Emails a code to the learner and answers {@code {"sent_to": "r***@e***.com"}}. */
    @PostMapping("/request")
    public Map<String, String> request(@RequestBody LinkOtpRequest body) {
        return Map.of("sent_to", service.sendCode(body.username(), body.instituteId()));
    }

    @PostMapping("/login")
    public JwtResponseDto login(@RequestBody LinkOtpRequest body) {
        return service.login(body);
    }
}
