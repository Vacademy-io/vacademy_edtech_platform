package vacademy.io.auth_service.feature.institute.controller;

import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.auth_service.feature.user.service.MembershipRuleModes.TeamRoute;
import vacademy.io.auth_service.feature.user.service.UserAccountAccessGuard;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import vacademy.io.auth_service.feature.institute.service.InstituteSettingsService;

import java.util.Map;

/**
 * JWT-protected endpoint for admin dashboard to update session limit.
 * Path is NOT under /internal/ so it uses standard JWT auth.
 */
@RestController
@RequestMapping("/auth-service/v1/institute-settings")
public class InstituteSettingsController {

    @Autowired
    private InstituteSettingsService instituteSettingsService;

    @Autowired
    private UserAccountAccessGuard accessGuard;

    @PostMapping("/update-max-sessions")
    public ResponseEntity<String> updateMaxSessions(@RequestBody Map<String, Object> body,
                                                    @RequestAttribute("user") CustomUserDetails user) {
        String instituteId = (String) body.get("institute_id");
        accessGuard.requireWorksIn(user, instituteId);
        // Staged (security.team-writes.mode): an admin of the institute, and a number from 0 up.
        accessGuard.requireTeamAdmin(TeamRoute.UPDATE_MAX_SESSIONS, user, instituteId);
        accessGuard.requireDeviceLimitInRange(TeamRoute.UPDATE_MAX_SESSIONS, user, instituteId,
                body.get("max_active_sessions"));
        int maxSessions = Integer.parseInt(body.get("max_active_sessions").toString());
        instituteSettingsService.updateMaxActiveSessions(instituteId, maxSessions, user.getUserId());
        return ResponseEntity.ok("max_active_sessions updated for institute: " + instituteId);
    }
}
