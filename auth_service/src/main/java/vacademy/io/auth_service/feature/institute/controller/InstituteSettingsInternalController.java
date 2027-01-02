package vacademy.io.auth_service.feature.institute.controller;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import vacademy.io.auth_service.feature.institute.dto.UpdateInstituteSettingsDTO;
import vacademy.io.auth_service.feature.institute.service.InstituteSettingsService;
import vacademy.io.auth_service.feature.user.service.MembershipRuleModes.TeamRoute;
import vacademy.io.auth_service.feature.user.service.UserAccountAccessGuard;

import java.util.Map;

@RestController
@RequestMapping("/auth-service/internal/institute-settings")
public class InstituteSettingsInternalController {

    @Autowired
    private InstituteSettingsService instituteSettingsService;

    @Autowired
    private UserAccountAccessGuard accessGuard;

    @PutMapping("")
    public ResponseEntity<String> updateSettings(@RequestBody UpdateInstituteSettingsDTO request) {
        instituteSettingsService.updateInstituteSettings(request);
        return ResponseEntity.ok("Settings updated successfully");
    }

    /**
     * Sets max_active_sessions for an institute, for a signed call between services.
     * POST /auth-service/internal/institute-settings/sync-max-sessions
     * Body: { "institute_id": "...", "max_active_sessions": 3 }
     */
    @PostMapping("/sync-max-sessions")
    public ResponseEntity<String> syncMaxSessions(@RequestBody Map<String, Object> body) {
        String instituteId = (String) body.get("institute_id");
        accessGuard.requireDeviceLimitInRange(TeamRoute.SYNC_MAX_SESSIONS, null, instituteId,
                body.get("max_active_sessions"));
        int maxSessions = Integer.parseInt(body.get("max_active_sessions").toString());
        instituteSettingsService.updateMaxActiveSessions(instituteId, maxSessions, null);
        return ResponseEntity.ok("max_active_sessions synced for institute: " + instituteId);
    }
}
