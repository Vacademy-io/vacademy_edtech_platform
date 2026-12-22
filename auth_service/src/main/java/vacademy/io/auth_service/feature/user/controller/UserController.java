package vacademy.io.auth_service.feature.user.controller;

import vacademy.io.common.auth.util.SuperAdminAuthUtil;
import vacademy.io.auth_service.feature.auth.service.PasswordOnlyAccounts;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;
import vacademy.io.auth_service.feature.auth.service.AuthService;
import vacademy.io.auth_service.feature.user.dto.UsernameAvailabilityRequest;
import vacademy.io.auth_service.feature.user.service.UserAccountAccessGuard;
import vacademy.io.auth_service.feature.user.service.UserCredentialUpdateService;
import vacademy.io.common.auth.dto.*;
import vacademy.io.common.auth.entity.User;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.auth.service.UserService;
import vacademy.io.common.exceptions.VacademyException;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

@Slf4j
@RestController
@RequestMapping("/auth-service/v1/user")
@Validated
public class UserController {

    @Autowired
    UserService userService;

    @Autowired
    private AuthService authService;

    @Autowired
    private UserCredentialUpdateService userCredentialUpdateService;

    @Autowired
    private UserAccountAccessGuard userAccountAccessGuard;

    // API to create user
    @PostMapping("/internal/create-user")
    @Transactional
    public ResponseEntity<UserDTO> createUser(@RequestBody UserDTO userDTO,
            @RequestParam("instituteId") String instituteId) {
        try {
            User user = authService.createUser(userDTO, instituteId, true);
            return ResponseEntity.ok(new UserDTO(user));
        } catch (Exception e) {
            throw new VacademyException(e.getMessage());
        }
    }

    @PostMapping("/internal/create-user-or-get-existing")
    @Transactional
    public ResponseEntity<UserDTO> createUserOrGetExisting(@RequestBody UserDTO userDTO,
            @RequestParam(name = "instituteId", required = false) String instituteId,
            @RequestParam(name = "isNotify", required = false, defaultValue = "true") boolean isNotify) {
        try {
            return ResponseEntity.ok(toResponse(authService.createOrGetUser(userDTO, instituteId, isNotify), userDTO));
        } catch (Exception e) {
            throw new VacademyException(e.getMessage());
        }
    }

    /**
     * The create-or-get answer. The password is included only when the account was created in
     * this call, so a caller can show or send first-time credentials; an account that already
     * existed keeps its password to itself.
     */
    static UserDTO toResponse(AuthService.AccountResult result, UserDTO request) {
        User user = result.user();
        UserDTO res = new UserDTO(user, request);
        if (result.created()) {
            res.setPassword(user.getPassword());
        }
        return res;
    }

    @PostMapping("/internal/create-or-get-existing-learner")
    @Transactional
    public ResponseEntity<UserDTO> createOrGetExistingLearner(@RequestBody UserDTO userDTO,
            @RequestParam(name = "instituteId", required = false) String instituteId,
            @RequestParam(name = "isNotify", required = false, defaultValue = "true") boolean isNotify,
            @RequestParam(name = "loginUrl", required = false) String loginUrl) {
        try {
            return ResponseEntity.ok(toResponse(
                    authService.createOrGetLearnerForEnrollment(userDTO, instituteId, isNotify, loginUrl), userDTO));
        } catch (Exception e) {
            throw new VacademyException(e.getMessage());
        }
    }

    /**
     * Internal profile update used by admin_core (learner profile edit, lead
     * merge). Those callers send a whole UserDTO, so a username can ride along —
     * and if it differs from the stored one this is a rename. Route it through
     * {@link UserCredentialUpdateService} first so it fans out to the
     * denormalized copies instead of silently drifting; unchanged usernames are
     * a no-op there, which is the common case for these callers.
     */
    @PutMapping("/internal/update-user")
    public ResponseEntity<UserDTO> updateUser(@RequestBody UserDTO userDTO, @RequestParam("userId") String userId) {
        try {
            if (SuperAdminAuthUtil.isSuperAdminUserId(userId)) {
                // A platform account's login is changed by its owner, never as part of a profile edit.
                userDTO.setUsername(null);
                userDTO.setPassword(null);
                userDTO.setEmail(null);
                userDTO.setMobileNumber(null);
            }
            if (StringUtils.hasText(userDTO.getUsername()) || StringUtils.hasText(userDTO.getPassword())) {
                userCredentialUpdateService.updateCredentials(userId, userDTO.getUsername(), userDTO.getPassword());
                userDTO.setUsername(null);
                userDTO.setPassword(null);
            }
            return ResponseEntity.ok(userService.updateUserDetails(userDTO, userId));
        } catch (VacademyException e) {
            throw e;
        } catch (Exception e) {
            throw new VacademyException(e.getMessage());
        }
    }

    // API to fetch user details correspond to user id
    @GetMapping("/internal/v1/details/{userId}")
    public ResponseEntity<UserDTO> getUserDetailsById(@PathVariable String userId) {
        UserDTO user = userService.getUserDetailsById(userId);
        return ResponseEntity.ok(user);
    }

    // API to fetch user details corresspond to List of user Id
    @GetMapping("/internal/user-details-list")
    public ResponseEntity<List<UserDTO>> getUserDetailsByIds(@RequestBody List<String> userIds) {
        List<UserDTO> users = userService.getUserDetailsByIds(userIds);
        return ResponseEntity.ok(users);
    }

    @GetMapping("/user-credentials/{userId}")
    public ResponseEntity<UserCredentials> getUserCredentials(@PathVariable String userId,
            @RequestAttribute("user") CustomUserDetails customUserDetails) {
        // Returns the stored password: only the user, staff of their institute, or a super-admin.
        userAccountAccessGuard.requireCanViewCredentials(customUserDetails, userId);
        noteCredentialView(customUserDetails, List.of(userId));
        return ResponseEntity.ok(userService.getUserCredentials(userId, customUserDetails));
    }

    @PostMapping("/internal/users-credential")
    public ResponseEntity<List<UserCredentials>> getUsersCredentials(@RequestBody List<String> userIds) {
        // Our services show and mail these logins to staff, so a platform account's is left out.
        List<String> readable = userIds.stream()
                .filter(id -> id != null && !SuperAdminAuthUtil.isSuperAdminUserId(id)).toList();
        return ResponseEntity.ok(userService.getUsersCredentials(readable));
    }

    @PostMapping("/users-credential")
    public ResponseEntity<List<UserCredentials>> getUsersCredentials(@RequestBody List<String> userIds,
            @RequestAttribute("user") CustomUserDetails customUserDetails) {
        // Plaintext passwords: only for the ids the caller may see one by one through
        // user-credentials/{userId}; the rest are left out of the list (the UI shows its
        // "not found" placeholder for them).
        List<String> allowed = new ArrayList<>(userAccountAccessGuard.loginsCallerMayView(customUserDetails, userIds));
        if (allowed.isEmpty()) {
            return ResponseEntity.ok(List.of());
        }
        noteCredentialView(customUserDetails, allowed);
        return ResponseEntity.ok(userService.getUsersCredentials(allowed));
    }

    /** Who read whose login details: ids only, and not a person reading their own. */
    private static void noteCredentialView(CustomUserDetails viewer, List<String> userIds) {
        String viewerId = viewer == null ? null : viewer.getUserId();
        List<String> others = userIds.stream().filter(id -> !java.util.Objects.equals(id, viewerId)).toList();
        if (!others.isEmpty()) {
            log.info("CREDENTIAL_VIEW by={} count={} users={}", viewerId, others.size(), others);
        }
    }

    @PostMapping("/internal/update/details")
    public ResponseEntity<String> updateUserDetails(@RequestBody UserTopLevelDto request,
            @RequestParam("userId") String userId,
            @RequestParam("instituteId") String instituteId) {
        if (SuperAdminAuthUtil.isSuperAdminUserId(userId)) {
            request.setEmail(null);
            request.setMobileNumber(null);
        }
        return ResponseEntity.ok(userService.updateUserDetails(null, request, userId, instituteId));
    }

    @GetMapping("/internal/get/details")
    public ResponseEntity<UserTopLevelDto> getUserDetails(@RequestParam("userId") String userId,
            @RequestParam("instituteId") String instituteId) {
        return ResponseEntity.ok(userService.getUserTopLevelDetails(null, userId, instituteId));
    }

    @PostMapping("/internal/create-multiple-users")
    @Transactional
    public ResponseEntity<List<UserDTO>> createMultipleUsers(@RequestBody List<UserDTO> userDTOs,
            @RequestParam("instituteId") String instituteId,
            @RequestParam(name = "isNotify", required = false, defaultValue = "true") boolean isNotify) {
        try {
            List<UserDTO> users = authService.createMultipleUsers(userDTOs, instituteId, isNotify);
            return ResponseEntity.ok(users);
        } catch (Exception e) {
            throw new VacademyException(e.getMessage());
        }
    }

    /**
     * Add-learner form: may this username be typed for a new learner of {@code instituteId}?
     * Staff of the institute only. Says yes/no and nothing about who holds the name.
     */
    @PostMapping("/username-availability")
    public ResponseEntity<Map<String, Boolean>> usernameAvailability(
            @RequestParam("instituteId") String instituteId,
            @RequestBody UsernameAvailabilityRequest request,
            @RequestAttribute("user") CustomUserDetails customUserDetails) {
        userAccountAccessGuard.requireStaffOf(customUserDetails, instituteId);
        AuthService.UsernameCheck check = authService.checkUsernameForNewLearner(
                request.username(), request.email(), request.mobileNumber(), instituteId);
        return ResponseEntity.ok(Map.of("available", check.available(),
                "existing_learner", check.existingLearner()));
    }

    /**
     * Same answer for many rows, for admin-core's bulk-enrol preview (HMAC only). The answers
     * come back in the order of the rows.
     */
    @PostMapping("/internal/usernames-availability")
    public ResponseEntity<List<Map<String, Boolean>>> usernamesAvailability(
            @RequestParam("instituteId") String instituteId,
            @RequestBody List<UsernameAvailabilityRequest> requests) {
        List<UserDTO> rows = new ArrayList<>();
        for (UsernameAvailabilityRequest r : requests == null ? List.<UsernameAvailabilityRequest>of() : requests) {
            UserDTO row = new UserDTO();
            if (r != null) {
                row.setUsername(r.username());
                row.setEmail(r.email());
                row.setMobileNumber(r.mobileNumber());
            }
            rows.add(row);
        }
        List<Map<String, Boolean>> answers = new ArrayList<>();
        for (AuthService.UsernameCheck check : authService.checkUsernamesForNewLearners(rows, instituteId)) {
            answers.add(Map.of("available", check.available(), "existing_learner", check.existingLearner()));
        }
        return ResponseEntity.ok(answers);
    }

    @GetMapping("/autosuggest-users")
    public ResponseEntity<List<UserDTO>> autoSuggestUsers(@RequestParam("instituteId") String instituteId,
            @RequestParam(value = "roles", required = false) List<String> roles,
            @RequestParam("query") String query,
            @RequestAttribute("user") CustomUserDetails customUserDetails) {
        userAccountAccessGuard.requireCanSearchUsers(customUserDetails, instituteId);
        List<UserDTO> users = userService.autoSuggestUsers(instituteId, roles, query);
        users.forEach(user -> {
            user.setPassword(null); // see /user/user-credentials/{userId}
            if (PasswordOnlyAccounts.hidesLoginFrom(customUserDetails, user.getId())) {
                user.setUsername(null);
                user.setEmail(null);
                user.setMobileNumber(null);
            }
        });
        return ResponseEntity.ok(users);
    }

    @PostMapping("/internal/users-with-children")
    public ResponseEntity<List<ParentWithChildDTO>> getUsersWithChildren(
            @RequestBody List<String> userIds) {
        return ResponseEntity.ok(userService.getUsersWithChildren(userIds));
    }

    @GetMapping("/internal/user-by-mobile")
    public ResponseEntity<UserDTO> getUserByMobileNumber(@RequestParam String mobileNumber) {
        Optional<UserDTO> userOpt = authService.getUserByMobileNumber(mobileNumber);
        return userOpt.map(ResponseEntity::ok)
                .orElse(ResponseEntity.notFound().build());
    }

    // Links two EXISTING users as parent/child (guardian-linking feature).
    @PostMapping("/internal/link-parent-child")
    @Transactional
    public ResponseEntity<String> linkParentChild(@RequestBody ParentChildLinkRequestDTO request) {
        try {
            authService.linkParentChild(request.getParentUserId(), request.getStudentUserId());
            return ResponseEntity.ok("Linked");
        } catch (Exception e) {
            throw new VacademyException(e.getMessage());
        }
    }

    // All children linked to a single parent (multi-child aware).
    @GetMapping("/internal/children-of-parent")
    public ResponseEntity<List<UserDTO>> getChildrenOfParent(@RequestParam("parentUserId") String parentUserId) {
        return ResponseEntity.ok(authService.getChildrenOfParent(parentUserId));
    }

    // Institute-wide guardian backfill: creates a synthetic parent for each
    // child that does not already have one linked.
    @PostMapping("/internal/backfill-parents")
    @Transactional
    public ResponseEntity<BackfillParentsResultDTO> backfillParents(
            @RequestBody List<BackfillParentItemDTO> items,
            @RequestParam("instituteId") String instituteId) {
        try {
            return ResponseEntity.ok(authService.backfillParents(items, instituteId));
        } catch (Exception e) {
            throw new VacademyException(e.getMessage());
        }
    }

}
