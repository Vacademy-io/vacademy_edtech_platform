package vacademy.io.auth_service.feature.user.controller;

import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import vacademy.io.auth_service.feature.user.service.AdminRoleGrantGuard;
import vacademy.io.auth_service.feature.user.service.InviteUserService;
import vacademy.io.auth_service.feature.user.service.MembershipRuleModes.GrantRoute;
import vacademy.io.common.auth.dto.UserDTO;
import vacademy.io.common.auth.model.CustomUserDetails;


@RestController
@RequestMapping("auth-service/internal/v1/user-invitation")
@RequiredArgsConstructor
public class InviteUserInternalController {

    private final InviteUserService inviteUserService;
    private final AdminRoleGrantGuard adminRoleGrantGuard;

    @PostMapping("/invite")
    public ResponseEntity<UserDTO> inviteUser(@RequestBody UserDTO userDTO,
                                             @RequestParam String instituteId,
                                             @RequestHeader(value = "clientName", required = false) String clientName) {
        AdminRoleGrantGuard.refuseCommerceRolesWithoutCaller(userDTO == null ? null : userDTO.getRoles());
        adminRoleGrantGuard.refusePlatformRoleWithoutCaller(GrantRoute.SIGNED_INVITE, clientName, instituteId, null,
                userDTO == null ? null : userDTO.getRoles());
        UserDTO response = inviteUserService.inviteUser(userDTO, instituteId, GrantRoute.SIGNED_INVITE, clientName);
        return ResponseEntity.ok(response);
    }
}
