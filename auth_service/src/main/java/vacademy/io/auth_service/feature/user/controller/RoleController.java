package vacademy.io.auth_service.feature.user.controller;

import vacademy.io.auth_service.feature.auth.service.PasswordOnlyAccounts;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import vacademy.io.auth_service.feature.user.dto.ModifyUserRolesDTO;
import vacademy.io.auth_service.feature.user.dto.UserRoleFilterDTO;
import vacademy.io.auth_service.feature.user.service.AdminRoleGrantGuard;
import vacademy.io.auth_service.feature.user.service.MembershipRuleModes.GrantRoute;
import vacademy.io.auth_service.feature.user.service.MembershipRuleModes.TeamRoute;
import vacademy.io.auth_service.feature.user.service.RoleService;
import vacademy.io.auth_service.feature.user.service.UserAccountAccessGuard;
import vacademy.io.common.auth.dto.PagedUserWithRolesResponse;
import vacademy.io.common.auth.dto.RoleCountProjection;
import vacademy.io.common.auth.dto.UserWithRolesDTO;
import vacademy.io.common.auth.enums.UserRoleStatus;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.auth.service.ClientAuthenticationService;

import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

@RestController
@RequestMapping("auth-service/v1/user-roles")
public class RoleController {

    private final RoleService roleService;
    private final AdminRoleGrantGuard adminRoleGrantGuard;
    private final UserAccountAccessGuard userAccountAccessGuard;
    private final ClientAuthenticationService clientAuthenticationService;

    public RoleController(RoleService roleService, AdminRoleGrantGuard adminRoleGrantGuard,
                          UserAccountAccessGuard userAccountAccessGuard,
                          ClientAuthenticationService clientAuthenticationService) {
        this.roleService = roleService;
        this.adminRoleGrantGuard = adminRoleGrantGuard;
        this.userAccountAccessGuard = userAccountAccessGuard;
        this.clientAuthenticationService = clientAuthenticationService;
    }

    @PostMapping("/add-user-roles")
    public ResponseEntity<String> addRolesToUser(
            @RequestBody ModifyUserRolesDTO addRolesToUserDTO,
            @RequestAttribute("user") CustomUserDetails customUserDetails) {

        // Without this anyone could make themselves staff (e.g. TEACHER) of any institute,
        // which is what the account guards treat as "may see this institute's learner logins".
        userAccountAccessGuard.requireStaffOf(customUserDetails, addRolesToUserDTO.getInstituteId());
        userAccountAccessGuard.requireNotPlatformAccount(customUserDetails, addRolesToUserDTO.getUserId());
        adminRoleGrantGuard.requireAdminToGrantAdmin(customUserDetails, addRolesToUserDTO.getInstituteId(),
                addRolesToUserDTO.getRoles());
        // Staged (security.role-grants.mode): the person is a member of the institute already, and
        // the role is one this caller may give.
        userAccountAccessGuard.requireCanAddRoles(customUserDetails, addRolesToUserDTO.getInstituteId(),
                addRolesToUserDTO.getUserId(), addRolesToUserDTO.getRoles());
        adminRoleGrantGuard.requireMayGive(GrantRoute.ADD_USER_ROLES, customUserDetails,
                addRolesToUserDTO.getInstituteId(), addRolesToUserDTO.getUserId(), addRolesToUserDTO.getRoles());
        String response = roleService.addRolesToUser(addRolesToUserDTO, Optional.of(UserRoleStatus.ACTIVE.name()), customUserDetails);
        return ResponseEntity.ok(response);
    }

    @DeleteMapping("/remove-user-roles")
    public ResponseEntity<String> removeUserRoles(
            @RequestBody ModifyUserRolesDTO removeUserRolesDTO,
            @RequestAttribute("user") CustomUserDetails customUserDetails) {

        // Same bar as adding roles: staff of the institute, and an admin there to take ADMIN
        // away. Without it any signed-in user could strip anyone's roles.
        userAccountAccessGuard.requireStaffOf(customUserDetails, removeUserRolesDTO.getInstituteId());
        userAccountAccessGuard.requireNotPlatformAccount(customUserDetails, removeUserRolesDTO.getUserId());
        adminRoleGrantGuard.requireAdminToRemoveAdmin(customUserDetails, removeUserRolesDTO.getInstituteId(),
                removeUserRolesDTO.getRoles());
        // Staged (security.team-writes.mode): an admin of the institute, and the rows are kept.
        userAccountAccessGuard.requireTeamAdmin(TeamRoute.REMOVE_USER_ROLES, customUserDetails,
                removeUserRolesDTO.getInstituteId());
        userAccountAccessGuard.noteRoleChangeOfColleague(GrantRoute.REMOVE_USER_ROLES, customUserDetails,
                removeUserRolesDTO.getInstituteId(), removeUserRolesDTO.getUserId(), removeUserRolesDTO.getRoles());
        String response = userAccountAccessGuard.teamWritesEnforced()
                ? roleService.markRolesDeleted(removeUserRolesDTO, customUserDetails)
                : roleService.removeRolesFromUser(removeUserRolesDTO, customUserDetails);
        return ResponseEntity.ok(response);
    }

    @GetMapping("/user-roles-count")
    public ResponseEntity<List<RoleCountProjection>> getRolesCountByInstituteId(
            @RequestParam String instituteId,
            @RequestAttribute("user") CustomUserDetails userDetails) {

        userAccountAccessGuard.requireWorksIn(userDetails, instituteId);
        List<RoleCountProjection> roleCounts = roleService.geRolesCountByInstituteId(instituteId, userDetails);
        return ResponseEntity.ok(roleCounts);
    }

    @PostMapping("/users-of-status")
    public ResponseEntity<PagedUserWithRolesResponse> getUsersOfStatus(@RequestBody UserRoleFilterDTO filterDTO,
            @RequestParam String instituteId,
            @RequestParam(required = false) Integer pageNumber,
            @RequestParam(required = false) Integer pageSize,
            @RequestAttribute("user") CustomUserDetails customUserDetails,
            @RequestHeader(value = "clientName", required = false) String clientName,
            @RequestHeader(value = "Signature", required = false) String signature) {

        // Names, emails and phone numbers of an institute's members: for its staff, or for one of our
        // own services that has applied its own rules (chat people search, also used by learners).
        if (!signedByOurService(clientName, signature)) {
            userAccountAccessGuard.requireWorksIn(customUserDetails, instituteId);
        }

        // Override DTO values if query params are provided
        if (pageNumber != null) {
            filterDTO.setPageNumber(pageNumber);
        }
        if (pageSize != null) {
            filterDTO.setPageSize(pageSize);
        }

        PagedUserWithRolesResponse response = roleService.getUsersByInstituteIdAndStatusPaged(instituteId, filterDTO,
                customUserDetails);
        hidePasswordsCallerMayNotSee(response, customUserDetails);
        return ResponseEntity.ok(response);
    }

    private boolean signedByOurService(String clientName, String signature) {
        return clientName != null && signature != null
                && clientAuthenticationService.validateClient(clientName, signature);
    }

    /**
     * The listing carries each member's plaintext password for the Teams login column. Keep
     * it only where the caller could read it through user-credentials/{userId} (so never a
     * colleague's unless the caller is ADMIN wherever that colleague is staff); the rows
     * themselves are unchanged, and the UI hides the column for a row without a password.
     */
    private void hidePasswordsCallerMayNotSee(PagedUserWithRolesResponse response, CustomUserDetails caller) {
        if (response == null || response.getContent() == null || response.getContent().isEmpty()) {
            return;
        }
        // The read-only demo user is ADMIN of the demo institute but never gets a password.
        if (vacademy.io.common.auth.demo.DemoReadOnlyGate.isDemoCaller(caller)) {
            response.getContent().forEach(row -> row.setPassword(null));
            return;
        }
        List<String> ids = response.getContent().stream().map(UserWithRolesDTO::getId).filter(Objects::nonNull).toList();
        Set<String> visible = userAccountAccessGuard.loginsCallerMayView(caller, ids);
        for (UserWithRolesDTO row : response.getContent()) {
            if (row.getId() == null || !visible.contains(row.getId())) {
                row.setPassword(null);
            }
            if (PasswordOnlyAccounts.hidesLoginFrom(caller, row.getId())) {
                row.setUsername(null);
                row.setEmail(null);
                row.setMobileNumber(null);
            }
        }
    }

    @PutMapping("/update-role-status")
    public ResponseEntity<String> updateUserRoleStatus(@RequestParam String instituteId,
                                                       @RequestBody List<String> userIds,
                                                       @RequestParam String status,
                                                       @RequestAttribute("user") CustomUserDetails customUserDetails) {
        // A member may delete their own rows (the learner app's "delete my account");
        // anyone else's need staff of the institute, and an admin there for an admin.
        userAccountAccessGuard.requireCanChangeRoleStatus(customUserDetails, instituteId, userIds, status);
        userAccountAccessGuard.requireRoleStatusInUse(customUserDetails, instituteId, userIds, status);
        String response = roleService.updateUserRoleStatusByInstituteIdAndUserId(status, instituteId, userIds, customUserDetails);
        return ResponseEntity.ok(response);
    }
}
