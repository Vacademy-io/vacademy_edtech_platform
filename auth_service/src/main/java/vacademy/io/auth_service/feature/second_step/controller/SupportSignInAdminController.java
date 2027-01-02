package vacademy.io.auth_service.feature.second_step.controller;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import vacademy.io.auth_service.feature.second_step.dto.SignInStepRequests;
import vacademy.io.auth_service.feature.second_step.service.SupportSignInAdminService;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.auth.util.SuperAdminAuthUtil;

import java.util.Map;

/** Platform super-admin only: what support sign-in was used for, its open passes, and ending one. */
@RestController
@RequestMapping("/auth-service/super-admin/v1")
public class SupportSignInAdminController {

    private final SupportSignInAdminService adminService;

    public SupportSignInAdminController(SupportSignInAdminService adminService) {
        this.adminService = adminService;
    }

    @GetMapping("/support-sign-ins")
    public Map<String, Object> uses(@RequestAttribute("user") CustomUserDetails user,
                                    @RequestParam(name = "institute_id", required = false) String instituteId,
                                    @RequestParam(name = "user_id", required = false) String userId,
                                    @RequestParam(name = "dev", required = false) String dev,
                                    @RequestParam(name = "before", required = false) String before,
                                    @RequestParam(name = "limit", required = false) Integer limit) {
        SuperAdminAuthUtil.requireSuperAdmin(user);
        return adminService.uses(instituteId, userId, dev, before, limit);
    }

    @GetMapping("/support-passes")
    public Map<String, Object> passes(@RequestAttribute("user") CustomUserDetails user) {
        SuperAdminAuthUtil.requireSuperAdmin(user);
        return adminService.passes();
    }

    @PostMapping("/support-passes/{passId}/revoke")
    public Map<String, Object> revoke(@RequestAttribute("user") CustomUserDetails user, @PathVariable String passId,
                                      @RequestBody(required = false) SignInStepRequests.EndPass request) {
        SuperAdminAuthUtil.requireSuperAdmin(user);
        return adminService.revoke(user.getUserId(), passId, request);
    }
}
