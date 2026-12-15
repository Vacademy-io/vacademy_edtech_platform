package vacademy.io.auth_service.feature.user.controller;

import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import vacademy.io.auth_service.feature.auth.service.UniformAuthResponses;
import vacademy.io.auth_service.feature.user.service.UserOperationService;
import vacademy.io.common.auth.dto.UserDTO;
import vacademy.io.common.auth.service.ClientAuthenticationService;

import java.util.Map;
import java.util.Objects;
import java.util.Optional;

@Slf4j
@RestController
@RequestMapping("/auth-service/open/user-details")
@RequiredArgsConstructor
public class OpenUserController {
    @Autowired
    private UserOperationService userOperationService;

    @Autowired
    private ClientAuthenticationService clientAuthenticationService;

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

    /** enforce: only our own services get the account's details. log (default): everyone does, and it is logged. */
    @Value("${security.open-user-lookup.mode:log}")
    private String detailsMode = "log";

    /**
     * Look up a learner by username for the public join-link flow.
     *
     * <p>{@code instituteId} is optional: usernames are globally unique, and institutes
     * served from a shared domain have no institute_domain_routing row to resolve an id
     * from — demanding one 400'd/404'd their learners out of their own join link. Supply
     * it to scope the lookup, omit it to match on username + portal role alone.</p>
     *
     * <p>The join-link pages, old and new, use only the username from the answer. With
     * security.open-user-lookup.mode=enforce that is all a caller without a service signature
     * gets; otherwise such a call is logged as OPEN_USER_DETAILS_UNSIGNED.</p>
     */
    @GetMapping("/by-username")
    public ResponseEntity<?> findUserByUsername(
            @RequestParam String username,
            @RequestParam String portal,
            @RequestParam(required = false) String instituteId,
            HttpServletRequest request) {

        Optional<UserDTO> optionalUser = userOperationService.findByUserName(username, instituteId, portal);

        // Not covered by security.auth.uniform-responses: the join-link sign-in needs the account.
        if (optionalUser.isEmpty()) {
            UniformAuthResponses.logUnknownAccount("open_lookup_by_username");
            return ResponseEntity.notFound().build();
        }
        if (!clientAuthenticationService.validateClient(request.getHeader("clientName"), request.getHeader("Signature"))) {
            boolean enforce = "enforce".equalsIgnoreCase(detailsMode == null ? "" : detailsMode.trim());
            log.info("OPEN_USER_DETAILS_UNSIGNED enforced={} from={} agent={}", enforce,
                    request.getHeader("Origin"), request.getHeader("User-Agent"));
            if (enforce) {
                return ResponseEntity.ok(Map.of("username", optionalUser.get().getUsername()));
            }
        }
        return ResponseEntity.ok(optionalUser.get());
    }
}
