package vacademy.io.auth_service.feature.user.controller;

import vacademy.io.common.exceptions.VacademyException;
import vacademy.io.auth_service.feature.auth.service.LoginCutoffService;
import org.springframework.http.HttpStatus;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import vacademy.io.auth_service.feature.user.dto.CredentialShareResult;
import vacademy.io.auth_service.feature.user.service.UserAccountAccessGuard;
import vacademy.io.auth_service.feature.user.service.UserOperationService;
import vacademy.io.common.auth.dto.UserCredentials;
import vacademy.io.common.auth.model.CustomUserDetails;

import java.util.List;
import java.util.Objects;
import java.util.Map;

@RestController
@RequestMapping("/auth-service/v1/user-operation")
public class UserOperationController {

    @Autowired
    private LoginCutoffService loginCutoffService;

    @Autowired
    private UserOperationService userOperationService;

    @Autowired
    private UserAccountAccessGuard userAccountAccessGuard;

    /**
     * Shares login credentials with the given learners.
     *
     * <p>Answers with counts, not a sentence. Every failure mode here still returns 200 — no
     * such user, no email/username/password on file, the mail rejected downstream — so a caller
     * that reads the status code alone cannot tell a full send from one that mailed nobody, and
     * the dashboard reported success either way. The internal route keeps its plain-string reply
     * for callers that only fire-and-forget.
     */
    @PostMapping("/send-passwords")
    public ResponseEntity<CredentialShareResult> sendUserPasswords(
            @RequestBody List<String> userIds,
            @RequestAttribute("user") CustomUserDetails userDetails) {
        // Each person gets their own login by email. Staff may ask for the people they can look up
        // (staged: whose login their institute manages, security.login-membership.*); anyone else only
        // for themselves. The rest are counted as not sent.
        List<String> allowed = userAccountAccessGuard.loginsCallerMaySend(userDetails, userIds);
        int refused = userIds == null ? 0 : (int) userIds.stream().distinct().count() - allowed.size();
        if (refused > 0 && allowed.isEmpty()) {
            throw new VacademyException(HttpStatus.FORBIDDEN, "You can't share these users' login details");
        }
        CredentialShareResult result = userOperationService.shareUserPasswords(allowed, userDetails);
        result.setFailed(result.getFailed() + refused);
        return ResponseEntity.ok(result);
    }

    @PostMapping("/update-password")
    public ResponseEntity<String> updatePassword(
            @RequestBody UserCredentials userCredentials,
            @RequestParam(name = "notify", required = false, defaultValue = "true") boolean notify,
            @RequestAttribute("user") CustomUserDetails userDetails) {
        // The target is from the body: the user, a super-admin, or staff of their institute
        // (ADMIN when the target is staff anywhere) — not any signed-in user.
        userAccountAccessGuard.requireCanChangeCredentials(userDetails, userCredentials.getUserId());
        return ResponseEntity.ok(userOperationService.updateUserPassword(userCredentials, userDetails, notify));
    }

    /**
     * Log out everywhere: ends every login of these users. Same rule as changing their password;
     * for the caller's own account the device they are on stays signed in. All or nothing.
     */
    @PostMapping("/end-logins")
    public ResponseEntity<Map<String, Object>> endLogins(@RequestBody List<String> userIds,
                                                         @RequestAttribute("user") CustomUserDetails userDetails) {
        List<String> ids = userIds == null ? List.of() : userIds.stream().filter(Objects::nonNull).distinct().toList();
        if (ids.isEmpty() || ids.size() > 100) {
            throw new VacademyException(HttpStatus.BAD_REQUEST, "Send 1 to 100 user ids");
        }
        userAccountAccessGuard.requireCanEndLogins(userDetails, ids);
        ids.forEach(id -> loginCutoffService.endLogins(id, LoginCutoffService.LOGGED_OUT_EVERYWHERE, userDetails.getUserId()));
        return ResponseEntity.ok(Map.of("ended", ids.size()));
    }

    /**
     * Which of these usernames already belong to an account. Creating a user with a taken username
     * attaches the request to that account, so a caller that lets an admin type a username checks
     * here first. Staff only: this reveals that an account exists.
     */
    @PostMapping("/usernames-taken")
    public ResponseEntity<List<String>> usernamesTaken(
            @RequestBody List<String> usernames,
            @RequestParam("instituteId") String instituteId,
            @RequestAttribute("user") CustomUserDetails userDetails) {
        userAccountAccessGuard.requireStaffOf(userDetails, instituteId);
        return ResponseEntity.ok(userOperationService.findTakenUsernames(usernames));
    }
}
