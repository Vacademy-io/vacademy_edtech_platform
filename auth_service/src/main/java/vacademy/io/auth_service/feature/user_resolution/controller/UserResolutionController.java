package vacademy.io.auth_service.feature.user_resolution.controller;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import vacademy.io.auth_service.feature.user_resolution.dto.UsersByIdsRequest;
import vacademy.io.auth_service.feature.user_resolution.service.UserResolutionService;
import vacademy.io.common.auth.entity.User;
import vacademy.io.common.auth.service.ClientAuthenticationService;
import vacademy.io.common.exceptions.VacademyException;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.util.List;

@RestController
@RequestMapping("/auth-service/v1/users")
@RequiredArgsConstructor
@Slf4j
public class UserResolutionController {

    private final UserResolutionService userResolutionService;
    private final ClientAuthenticationService clientAuthenticationService;

    /** On (default): only our own services (clientName + Signature) are answered. Off: an unsigned call is logged. */
    @Value("${security.user-lookup.require-client:true}")
    private boolean requireClient = true;

    /**
     * Get users by role for a specific institute
     * Used by notification service to resolve role-based recipients
     */
    @GetMapping("/by-role")
    public ResponseEntity<List<User>> getUsersByRole(
            @RequestParam String instituteId,
            @RequestParam String roleName,
            HttpServletRequest httpRequest) {
        requireOwnService("by-role", httpRequest);
        try {
            log.info("Getting users by role: {} for institute: {}", roleName, instituteId);
            List<User> users = userResolutionService.getUsersByInstituteAndRole(instituteId, roleName);
            // Return a shallow copy to avoid cyclic serialization issues
            List<User> sanitized = users.stream().map(this::shallowUser).toList();
            log.info("Found {} users with role: {} in institute: {}", sanitized.size(), roleName, instituteId);
            return ResponseEntity.ok(sanitized);

        } catch (Exception e) {
            log.error("Error getting users by role: {} for institute: {}", roleName, instituteId, e);
            return ResponseEntity.badRequest().build();
        }
    }

    /**
     * Only the IDs behind {@link #getUsersByRole}. An institute can have over 100,000 learners;
     * counting or targeting them needs no contact details.
     */
    @GetMapping("/ids-by-role")
    public ResponseEntity<List<String>> getUserIdsByRole(
            @RequestParam String instituteId,
            @RequestParam String roleName,
            HttpServletRequest httpRequest) {
        requireOwnService("ids-by-role", httpRequest);
        return ResponseEntity.ok(userResolutionService.getUserIdsByInstituteAndRole(instituteId, roleName));
    }

    /**
     * Get users by list of user IDs (for getting contact information)
     * Used by notification service to get email/phone details for delivery
     */
    @PostMapping("/by-ids")
    public ResponseEntity<List<User>> getUsersByIds(@Valid @RequestBody UsersByIdsRequest request,
                                                    HttpServletRequest httpRequest) {
        requireOwnService("by-ids", httpRequest);
        try {
            log.info("Getting {} users by IDs", request.getUserIds().size());
            // Service already sanitizes users (removes circular references) before caching
            List<User> users = userResolutionService.getUsersByIds(request.getUserIds());
            log.info("Found {} users out of {} requested IDs", users.size(), request.getUserIds().size());
            return ResponseEntity.ok(users);

        } catch (Exception e) {
            log.error("Error getting users by IDs", e);
            return ResponseEntity.badRequest().build();
        }
    }

    private void requireOwnService(String route, HttpServletRequest request) {
        if (clientAuthenticationService.validateClient(request.getHeader("clientName"), request.getHeader("Signature"))) {
            return;
        }
        if (requireClient) {
            throw new VacademyException(HttpStatus.UNAUTHORIZED, "Invalid client authentication");
        }
        log.info("USER_LOOKUP_UNSIGNED route={} client={} agent={}", route,
                request.getHeader("clientName"), request.getHeader("User-Agent"));
    }

    private User shallowUser(User u) {
        if (u == null)
            return null;
        User v = new User();
        try {
            v.setId(u.getId());
            v.setEmail(u.getEmail());
            v.setMobileNumber(u.getMobileNumber());
            v.setFullName(u.getFullName());
            v.setUsername(u.getUsername());
        } catch (Exception ignore) {
        }
        return v;
    }
}