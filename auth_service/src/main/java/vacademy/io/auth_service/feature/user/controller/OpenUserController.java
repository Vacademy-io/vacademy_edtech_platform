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
        // Open route: the answer only repeats the address that was asked for. Account details
        // come from the signed /auth-service/internal/user/by-email, which is unchanged.
        UserDTO answer = new UserDTO();
        answer.setEmail(emailId);
        return ResponseEntity.ok(answer);
    }

    /** The longest username an account can have. */
    private static final int MAX_USERNAME_LENGTH = 255;

    /** enforce (default): only our own services get the account's details. log: everyone does, and it is logged. */
    @Value("${security.open-user-lookup.mode:enforce}")
    private String detailsMode = "enforce";

    /**
     * Look up a learner by username for the public join-link flow.
     *
     * <p>{@code instituteId} is optional: usernames are globally unique, and institutes
     * served from a shared domain have no institute_domain_routing row to resolve an id
     * from — demanding one 400'd/404'd their learners out of their own join link. Supply
     * it to scope the lookup, omit it to match on username + portal role alone.</p>
     *
     * <p>The join-link pages, old and new, use only the username from the answer. With
     * security.open-user-lookup.mode=enforce a caller without a service signature gets back the
     * username it sent, whether or not the account exists. Either way the call is logged as
     * OPEN_USER_DETAILS_UNSIGNED.</p>
     */
    @GetMapping("/by-username")
    public ResponseEntity<?> findUserByUsername(
            @RequestParam String username,
            @RequestParam String portal,
            @RequestParam(required = false) String instituteId,
            HttpServletRequest request) {

        if (!clientAuthenticationService.validateClient(request.getHeader("clientName"), request.getHeader("Signature"))) {
            boolean enforce = "enforce".equalsIgnoreCase(detailsMode == null ? "" : detailsMode.trim());
            log.info("OPEN_USER_DETAILS_UNSIGNED enforced={} from={} agent={}", enforce,
                    request.getHeader("Origin"), request.getHeader("User-Agent"));
            if (enforce) {
                // Answered without a lookup, so neither the answer nor its timing depends on the account.
                return ResponseEntity.ok(Map.of("username", username.length() <= MAX_USERNAME_LENGTH
                        ? username : username.substring(0, MAX_USERNAME_LENGTH)));
            }
        }

        // Not covered by security.auth.uniform-responses: the join-link sign-in needs the account.
        Optional<UserDTO> optionalUser = userOperationService.findByUserName(username, instituteId, portal);
        if (optionalUser.isEmpty()) {
            UniformAuthResponses.logUnknownAccount("open_lookup_by_username");
            return ResponseEntity.notFound().build();
        }
        return ResponseEntity.ok(optionalUser.get());
    }
}
