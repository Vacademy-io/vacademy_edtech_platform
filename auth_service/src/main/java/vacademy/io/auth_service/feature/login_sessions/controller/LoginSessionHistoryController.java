package vacademy.io.auth_service.feature.login_sessions.controller;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import vacademy.io.auth_service.feature.login_sessions.dto.LoginSessionsResponse;
import vacademy.io.auth_service.feature.login_sessions.service.LoginSessionHistoryService;
import vacademy.io.auth_service.feature.user.service.UserAccountAccessGuard;
import vacademy.io.common.auth.model.CustomUserDetails;

/**
 * Login Sessions tab of the admin dashboard's learner side view: IP, device and place of each
 * login, and when the member was last active. Whether the tab shows at all is a Display Settings
 * choice in the dashboard; who may read it is {@link UserAccountAccessGuard#requireCanViewLoginSessions}.
 */
@RestController
@RequestMapping("/auth-service/v1/login-sessions")
public class LoginSessionHistoryController {

    private final LoginSessionHistoryService service;
    private final UserAccountAccessGuard accessGuard;

    public LoginSessionHistoryController(LoginSessionHistoryService service, UserAccountAccessGuard accessGuard) {
        this.service = service;
        this.accessGuard = accessGuard;
    }

    /**
     * GET /auth-service/v1/login-sessions?userId=&instituteId=&from=&to=&page=0&size=20
     * {@code from} / {@code to} are epoch milliseconds (default: the last 30 days).
     */
    @GetMapping
    public ResponseEntity<LoginSessionsResponse> getLoginSessions(
            @RequestParam("userId") String userId,
            @RequestParam("instituteId") String instituteId,
            @RequestParam(value = "from", required = false) Long from,
            @RequestParam(value = "to", required = false) Long to,
            @RequestParam(value = "page", defaultValue = "0") int page,
            @RequestParam(value = "size", defaultValue = "20") int size,
            @RequestAttribute(value = "user", required = false) CustomUserDetails user) {
        accessGuard.requireCanViewLoginSessions(user, instituteId, userId);
        return ResponseEntity.ok(service.sessionsOf(userId, instituteId, from, to, page, size));
    }
}
