package vacademy.io.auth_service.feature.selfsignup.controller;

import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import vacademy.io.auth_service.core.util.TrustedClientIp;
import vacademy.io.auth_service.feature.auth.dto.JwtResponseDto;
import vacademy.io.auth_service.feature.selfsignup.dto.SelfSignupConfigResponse;
import vacademy.io.auth_service.feature.selfsignup.dto.SelfSignupDemoRequest;
import vacademy.io.auth_service.feature.selfsignup.dto.SelfSignupOtpRequest;
import vacademy.io.auth_service.feature.selfsignup.dto.SelfSignupRequest;
import vacademy.io.auth_service.feature.selfsignup.dto.SelfSignupVerifyResponse;
import vacademy.io.auth_service.feature.selfsignup.service.SelfSignupManager;

/** Public on purpose: these are the first screens a new customer sees. */
@RestController
@RequestMapping("/auth-service/v1/self-signup")
@RequiredArgsConstructor
public class SelfSignupController {

    private final SelfSignupManager manager;

    @GetMapping("/config")
    public SelfSignupConfigResponse config(@RequestParam String product) {
        return manager.config(product);
    }

    @PostMapping("/request-otp")
    public String requestOtp(@RequestBody SelfSignupOtpRequest request, HttpServletRequest http) {
        return manager.requestOtp(request, clientIp(http));
    }

    @PostMapping("/verify-otp")
    public SelfSignupVerifyResponse verifyOtp(@RequestBody SelfSignupOtpRequest request) {
        return manager.verifyOtp(request);
    }

    /** Products that verify a phone (Telleo): {product, signup_token, phone}. */
    @PostMapping("/request-phone-otp")
    public String requestPhoneOtp(@RequestBody SelfSignupOtpRequest request, HttpServletRequest http) {
        return manager.requestPhoneOtp(request, clientIp(http));
    }

    /** {product, signup_token, phone, otp}: returns a new signup_token that also carries the phone. */
    @PostMapping("/verify-phone-otp")
    public SelfSignupVerifyResponse verifyPhoneOtp(@RequestBody SelfSignupOtpRequest request) {
        return manager.verifyPhoneOtp(request);
    }

    @PostMapping("/signup")
    public JwtResponseDto signup(@RequestBody SelfSignupRequest request, HttpServletRequest http) {
        return manager.signup(request, clientIp(http));
    }

    /** The one-screen demo: name, phone and the signup_token from verify-otp. Tokens come back at once. */
    @PostMapping("/demo")
    public JwtResponseDto demo(@RequestBody SelfSignupDemoRequest request, HttpServletRequest http) {
        return manager.demoSignup(request, clientIp(http));
    }

    /**
     * The visitor's network, for the sign-up limits. A header the client writes itself never
     * decides it: see {@link TrustedClientIp}.
     */
    static String clientIp(HttpServletRequest http) {
        return TrustedClientIp.of(http);
    }
}
