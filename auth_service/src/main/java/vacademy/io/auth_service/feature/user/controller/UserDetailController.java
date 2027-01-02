package vacademy.io.auth_service.feature.user.controller;


import vacademy.io.auth_service.feature.auth.service.PasswordOnlyAccounts;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseEntity;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.*;
import vacademy.io.auth_service.feature.admin_core_service.service.InstitutePolicyService;
import vacademy.io.auth_service.feature.user.dto.UserBasicDetailsDto;
import vacademy.io.auth_service.feature.user.service.AdminRoleGrantGuard;
import vacademy.io.auth_service.feature.user.service.MembershipRuleModes.GrantRoute;
import vacademy.io.auth_service.feature.user.service.UserAccountAccessGuard;
import vacademy.io.common.auth.dto.UserJwtUpdateDetail;
import vacademy.io.auth_service.feature.user.service.UserCredentialUpdateService;
import vacademy.io.auth_service.feature.user.service.UserDetailService;
import vacademy.io.auth_service.feature.user.service.UserOperationService;
import vacademy.io.common.auth.dto.UserDTO;
import vacademy.io.common.auth.dto.UserTopLevelDto;
import vacademy.io.common.auth.entity.User;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.auth.service.UserService;
import vacademy.io.common.exceptions.VacademyException;

import java.util.List;
import java.util.Set;

@RestController
@RequestMapping("/auth-service/v1/user-details")
public class UserDetailController {

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(UserDetailController.class);

    @Autowired
    private UserService userService;

    @Autowired
    private UserDetailService userDetailService;

    @Autowired
    private UserCredentialUpdateService userCredentialUpdateService;

    @Autowired
    private UserOperationService userOperationService;

    @Autowired
    private InstitutePolicyService institutePolicyService;

    @Autowired
    private UserAccountAccessGuard userAccountAccessGuard;

    @Autowired
    private AdminRoleGrantGuard adminRoleGrantGuard;

    @GetMapping("/by-user-id")
    public ResponseEntity<UserDTO> getUserDetailByUserId(String userId, @RequestAttribute("user") CustomUserDetails customUserDetails) {
        userAccountAccessGuard.requireCanReadUser(customUserDetails, userId);
        UserDTO user = userService.getUserDetailsById(userId);
        user.setPassword(null); // read through /user/user-credentials/{userId}, which has its own check
        if (PasswordOnlyAccounts.hidesLoginFrom(customUserDetails, userId)) {
            user.setUsername(null);
            user.setEmail(null);
            user.setMobileNumber(null);
        }
        return ResponseEntity.ok(user);
    }

    @PostMapping("/update")
    public ResponseEntity<String> updateUserDetails(@RequestAttribute("user") CustomUserDetails userDetails,
                                                    @RequestBody UserTopLevelDto request,
                                                    @RequestParam("userId") String userId,
                                                    @RequestParam("instituteId") String instituteId) {
        // Target, institute and role rows all come from the request, and the shared
        // UserService method checks none of them: without this anyone could set anyone's
        // email or mobile number (both log in by OTP) or make themselves ADMIN of any institute.
        userAccountAccessGuard.requireCanUpdateDetails(userDetails, instituteId, userId,
                () -> loginIdentityChanges(request, userId),
                request.getAddUserRoleRequest(), request.getDeleteUserRoleRequest());
        adminRoleGrantGuard.requireAdminToGrantAdmin(userDetails, instituteId, request.getAddUserRoleRequest());
        // Staged (security.role-grants.mode): one's own roles are an admin's to change, and the
        // role is one this caller may give here.
        userAccountAccessGuard.requireNoOwnRoleChange(GrantRoute.USER_DETAILS_UPDATE, userDetails, instituteId, userId,
                request.getAddUserRoleRequest(), request.getDeleteUserRoleRequest());
        adminRoleGrantGuard.requireMayGive(GrantRoute.USER_DETAILS_UPDATE, userDetails, instituteId, userId,
                request.getAddUserRoleRequest());
        return ResponseEntity.ok(userService.updateUserDetails(userDetails,request,userId, instituteId));
    }

    /** Mirrors UserService.updateUserDetails, which writes any non-null email and mobile number. */
    private boolean loginIdentityChanges(UserTopLevelDto request, String userId) {
        if (request.getEmail() == null && request.getMobileNumber() == null) {
            return false;
        }
        User current = userService.getOptionalUserById(userId).orElse(null);
        if (current == null) {
            return false;
        }
        return differs(request.getEmail(), current.getEmail())
                || differs(request.getMobileNumber(), current.getMobileNumber());
    }

    /**
     * Mirrors {@link #updateUser}, which writes a username, email and mobile number that has text; the
     * username is compared as {@link UserCredentialUpdateService#updateCredentials} compares it.
     */
    private boolean loginIdentityChanges(UserDTO request, String userId) {
        String username = textOrNull(request.getUsername());
        String email = textOrNull(request.getEmail());
        String mobileNumber = textOrNull(request.getMobileNumber());
        if (username == null && email == null && mobileNumber == null) {
            return false;
        }
        User current = userService.getOptionalUserById(userId).orElse(null);
        if (current == null) {
            return false;
        }
        return (username != null && !username.trim().equals(current.getUsername()))
                || differs(email, current.getEmail())
                || differs(mobileNumber, current.getMobileNumber());
    }

    private static String textOrNull(String value) {
        return StringUtils.hasText(value) ? value : null;
    }

    private static boolean differs(String requested, String current) {
        if (requested == null) {
            return false;
        }
        String now = current == null ? "" : current.trim();
        return !requested.trim().equalsIgnoreCase(now);
    }

    @GetMapping("/get")
    public ResponseEntity<UserTopLevelDto> getUserDetails(@RequestAttribute("user") CustomUserDetails userDetails,
                                                          @RequestParam("userId") String userId,
                                                          @RequestParam("instituteId") String instituteId) {
        userAccountAccessGuard.requireCanReadUser(userDetails, userId);
        UserTopLevelDto details = userService.getUserTopLevelDetails(userDetails, userId, instituteId);
        if (PasswordOnlyAccounts.hidesLoginFrom(userDetails, userId)) {
            details.setEmail(null);
            details.setMobileNumber(null);
        }
        return ResponseEntity.ok(details);
    }
    /**
     * {@code security.basic-details.mode}: names and photos of users who share no institute with
     * the caller. {@code log} answers as before and writes {@code BASIC_DETAILS_WOULD_DROP};
     * {@code enforce} (default) leaves those users out of the answer.
     */
    @Value("${security.basic-details.mode:enforce}")
    String basicDetailsMode = "enforce";

    @PostMapping("/get-basic-details")
    public ResponseEntity<List<UserBasicDetailsDto>> getUserBasicDetails(@RequestAttribute("user") CustomUserDetails userDetails,
                                                                         @RequestBody List<String> userIds) {
        if (userIds == null || userIds.isEmpty()) {
            return ResponseEntity.ok(List.of());
        }
        Set<String> allowed = userAccountAccessGuard.namesCallerMayView(userDetails, userIds);
        long outside = userIds.stream().filter(id -> id != null && !allowed.contains(id)).distinct().count();
        if (outside > 0) {
            boolean enforce = "enforce".equalsIgnoreCase(basicDetailsMode == null ? "" : basicDetailsMode.trim());
            log.warn("{} route=get-basic-details user={} asked={} outside={}",
                    enforce ? "BASIC_DETAILS_DROPPED" : "BASIC_DETAILS_WOULD_DROP",
                    userDetails.getUserId(), userIds.size(), outside);
            if (enforce) {
                return ResponseEntity.ok(userDetailService.getUserBasicDetails(userDetails, List.copyOf(allowed)));
            }
        }
        return ResponseEntity.ok(userDetailService.getUserBasicDetails(userDetails,userIds));
    }

    @GetMapping("/jwt-update-time")
    public ResponseEntity<UserJwtUpdateDetail> getUserJwtUpdateTime(@RequestAttribute("user") CustomUserDetails userDetails,@RequestParam("userId") String userId) {
        userAccountAccessGuard.requireCanReadUser(userDetails, userId);
        return ResponseEntity.ok(userService.getUserJwtUpdateDetail(userDetails,userId));
    }

    @PutMapping("/update-user")
    public ResponseEntity<UserDTO> updateUser(@RequestBody UserDTO userDTO, @RequestParam("userId") String userId,
                                              @RequestAttribute("user") CustomUserDetails customUserDetails) {
        // userId comes from the query: without this anyone could set anyone's username and
        // password. Both UIs only ever send the caller's own id.
        userAccountAccessGuard.requireCanEditAccount(customUserDetails, userId);
        // Staged (security.account-edit.mode): the username, email and mobile number of another person.
        userAccountAccessGuard.requireCanChangeLoginIdentity(customUserDetails, userId,
                () -> loginIdentityChanges(userDTO, userId));
        try {
            userDTO.setId(userId);

            // Credentials go through the one credential path, ahead of every other
            // field: it validates uniqueness (so a taken username aborts before any
            // profile write lands), evicts the old username's auth-cache entries, and
            // fans the rename out to student.username and the four assessment-database
            // copies. They are then cleared from the DTO so the generic profile update
            // below cannot write them a second time down a path that does none of that.
            // A no-op change costs one primary-key read and nothing else.
            String newUsername = userDTO.getUsername();
            String newPassword = userDTO.getPassword();
            if (StringUtils.hasText(newUsername) || StringUtils.hasText(newPassword)) {
                userCredentialUpdateService.updateCredentials(userId, newUsername, newPassword);
                userDTO.setUsername(null);
                userDTO.setPassword(null);
            }

            institutePolicyService.updateLearnerDetails(userDTO);
            UserDTO updated = userService.updateUserDetails(userDTO, userId);
            // This is the endpoint the learner "Change Password" screen calls (PUT with
            // {username, password}). If the password was changed, mirror it to any
            // WordPress LMS the learner's courses are connected to (async, best-effort).
            if (StringUtils.hasText(newPassword)) {
                institutePolicyService.syncLmsPassword(userId, updated.getEmail(), newPassword);
            }
            return ResponseEntity.ok(updated);
        } catch (VacademyException e) {
            // Preserve the status the credential path chose (510 for "username already
            // taken", which is what both UIs match on) instead of flattening it.
            throw e;
        } catch (Exception e) {
            throw new VacademyException(e.getMessage());
        }
    }

}
