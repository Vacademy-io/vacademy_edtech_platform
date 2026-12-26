package vacademy.io.auth_service.feature.second_step.controller;

import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import vacademy.io.auth_service.feature.second_step.dto.SignInStepRequests;
import vacademy.io.auth_service.feature.second_step.service.SecondStepAdminService;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.auth.util.SuperAdminAuthUtil;

import java.util.Map;

/** Platform super-admin only: reset one user's second step, pause it for one institute. */
@RestController
@RequestMapping("/auth-service/super-admin/v1")
public class SecondStepSuperAdminController {

    private final SecondStepAdminService adminService;

    public SecondStepSuperAdminController(SecondStepAdminService adminService) {
        this.adminService = adminService;
    }

    @PostMapping("/users/{userId}/second-step/reset")
    public Map<String, Object> reset(@RequestAttribute("user") CustomUserDetails user, @PathVariable String userId,
                                     @RequestBody(required = false) SignInStepRequests.Reason request) {
        SuperAdminAuthUtil.requireSuperAdmin(user);
        return adminService.resetUser(user.getUserId(), userId, request == null ? null : request.reason());
    }

    @GetMapping("/institutes/{instituteId}/second-step-pause")
    public Map<String, Object> pauseState(@RequestAttribute("user") CustomUserDetails user,
                                          @PathVariable String instituteId) {
        SuperAdminAuthUtil.requireSuperAdmin(user);
        return adminService.pauseState(instituteId);
    }

    @PutMapping("/institutes/{instituteId}/second-step-pause")
    public Map<String, Object> pause(@RequestAttribute("user") CustomUserDetails user,
                                     @PathVariable String instituteId,
                                     @RequestBody(required = false) SignInStepRequests.Pause request) {
        SuperAdminAuthUtil.requireSuperAdmin(user);
        return adminService.pauseInstitute(user.getUserId(), instituteId, request == null ? null : request.until(),
                request == null ? null : request.reason());
    }

    @DeleteMapping("/institutes/{instituteId}/second-step-pause")
    public Map<String, Object> resume(@RequestAttribute("user") CustomUserDetails user,
                                      @PathVariable String instituteId,
                                      @RequestBody(required = false) SignInStepRequests.Reason request) {
        SuperAdminAuthUtil.requireSuperAdmin(user);
        return adminService.resumeInstitute(user.getUserId(), instituteId, request == null ? null : request.reason());
    }
}
