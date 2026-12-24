package vacademy.io.auth_service.feature.second_step.controller;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import vacademy.io.auth_service.feature.second_step.dto.SignInStepRequests;
import vacademy.io.auth_service.feature.second_step.service.SecondStepSelfService;
import vacademy.io.common.auth.entity.User;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.auth.repository.UserRepository;
import vacademy.io.common.exceptions.VacademyException;

import java.util.List;
import java.util.Map;

/** The signed-in user's own second-step settings. Changes that add or remove a factor need a fresh code. */
@RestController
@RequestMapping("/auth-service/v1/second-step")
public class SecondStepController {

    private final SecondStepSelfService selfService;
    private final UserRepository userRepository;

    public SecondStepController(SecondStepSelfService selfService, UserRepository userRepository) {
        this.selfService = selfService;
        this.userRepository = userRepository;
    }

    private User me(CustomUserDetails user) {
        if (user == null || user.getUserId() == null) {
            throw new VacademyException(HttpStatus.UNAUTHORIZED, "Please sign in.");
        }
        return userRepository.findById(user.getUserId())
                .orElseThrow(() -> new VacademyException(HttpStatus.UNAUTHORIZED, "Please sign in."));
    }

    @GetMapping("/status")
    public Map<String, Object> status(@RequestAttribute("user") CustomUserDetails user) {
        return selfService.status(me(user));
    }

    @PostMapping("/code")
    public Map<String, Object> sendCode(@RequestAttribute("user") CustomUserDetails user,
                                        @RequestBody(required = false) SignInStepRequests.OwnCode request) {
        return selfService.sendOwnCode(me(user), request == null ? null : request.channel(),
                request == null ? null : request.instituteId());
    }

    @PostMapping("/confirm")
    public Map<String, Object> confirmAddress(@RequestAttribute("user") CustomUserDetails user,
                                              @RequestBody SignInStepRequests.Proof proof) {
        return selfService.confirmAddress(me(user), proof.method(), proof.code());
    }

    @PostMapping("/totp/setup")
    public Map<String, Object> startTotp(@RequestAttribute("user") CustomUserDetails user,
                                         @RequestBody SignInStepRequests.Proof proof) {
        return selfService.startTotp(me(user), proof.method(), proof.code());
    }

    @PostMapping("/totp/confirm")
    public Map<String, Object> confirmTotp(@RequestAttribute("user") CustomUserDetails user,
                                           @RequestBody SignInStepRequests.Code request) {
        return selfService.confirmTotp(me(user), request.code());
    }

    @DeleteMapping("/totp")
    public Map<String, Object> removeTotp(@RequestAttribute("user") CustomUserDetails user,
                                          @RequestBody SignInStepRequests.Proof proof) {
        selfService.removeTotp(me(user), proof.method(), proof.code());
        return Map.of("totp_enabled", false);
    }

    @PostMapping("/recovery-codes")
    public Map<String, Object> regenerateRecoveryCodes(@RequestAttribute("user") CustomUserDetails user,
                                                       @RequestBody SignInStepRequests.Proof proof) {
        return Map.of("recovery_codes", selfService.regenerateRecoveryCodes(me(user), proof.method(), proof.code()));
    }

    @GetMapping("/devices")
    public List<Map<String, Object>> devices(@RequestAttribute("user") CustomUserDetails user) {
        return selfService.devices(me(user));
    }

    @DeleteMapping("/devices/{deviceId}")
    public Map<String, Object> forgetDevice(@RequestAttribute("user") CustomUserDetails user,
                                            @PathVariable String deviceId) {
        return Map.of("forgotten", selfService.forgetDevices(me(user), deviceId));
    }

    @DeleteMapping("/devices")
    public Map<String, Object> forgetAllDevices(@RequestAttribute("user") CustomUserDetails user) {
        return Map.of("forgotten", selfService.forgetDevices(me(user), null));
    }
}
