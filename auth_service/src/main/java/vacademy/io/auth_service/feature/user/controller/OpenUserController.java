package vacademy.io.auth_service.feature.user.controller;

import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import vacademy.io.auth_service.feature.auth.service.UniformAuthResponses;
import vacademy.io.auth_service.feature.user.service.UserOperationService;
import vacademy.io.common.auth.dto.UserDTO;

import java.util.Objects;
import java.util.Optional;

@RestController
@RequestMapping("/auth-service/open/user-details")
@RequiredArgsConstructor
public class OpenUserController {
    @Autowired
    private UserOperationService userOperationService;

    @Autowired(required = false)
    private UniformAuthResponses uniformAuthResponses;

    /**
     * With security.auth.uniform-responses on, every address gets the same 404: the portals'
     * sign-up only uses this to decide "not enrolled here", which is what they conclude for an
     * existing account as well (the answer never carries the password they would need), and
     * services look users up through the signed /auth-service/internal/user/by-email instead.
     */
    @PostMapping("/by-email")
    public ResponseEntity<UserDTO> findUserByEmail(@RequestParam String emailId){
        UserDTO user = userOperationService.findUserByEmail(emailId);
        if (Objects.isNull(user)){
            UniformAuthResponses.logUnknownAccount("open_lookup_by_email");
            return ResponseEntity.notFound().build();
        }
        if (UniformAuthResponses.isOn(uniformAuthResponses)) {
            return ResponseEntity.notFound().build();
        }
        // Open route: the stored password is never part of this answer. The internal
        // (HMAC) by-email lookup shares findUserByEmail and is unchanged.
        user.setPassword(null);
        return ResponseEntity.ok(user);
    }

    /**
     * Look up a learner by username for the public join-link flow.
     *
     * <p>{@code instituteId} is optional: usernames are globally unique, and institutes
     * served from a shared domain have no institute_domain_routing row to resolve an id
     * from — demanding one 400'd/404'd their learners out of their own join link. Supply
     * it to scope the lookup, omit it to match on username + portal role alone.</p>
     */
    @GetMapping("/by-username")
    public ResponseEntity<UserDTO> findUserByUsername(
            @RequestParam String username,
            @RequestParam String portal,
            @RequestParam(required = false) String instituteId) {

        Optional<UserDTO> optionalUser = userOperationService.findByUserName(username, instituteId, portal);

        // Not covered by security.auth.uniform-responses: the join-link sign-in needs the account.
        return optionalUser
                .map(ResponseEntity::ok)        // Return 200 OK with the user
                .orElseGet(() -> {
                    UniformAuthResponses.logUnknownAccount("open_lookup_by_username");
                    return ResponseEntity.notFound().build(); // Return 404 if user not found
                });
    }
}
