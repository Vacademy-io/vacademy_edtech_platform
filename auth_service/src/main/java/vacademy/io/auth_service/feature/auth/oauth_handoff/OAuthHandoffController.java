package vacademy.io.auth_service.feature.auth.oauth_handoff;

import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Exchanges the one-time code a social login put on the portal's return URL ({@code oauthCode})
 * for the tokens. Open (the code is the credential), single use, short-lived.
 *
 * <pre>
 * POST /auth-service/public/v1/oauth/redeem   {"code": "..."}
 * 200 {"accessToken": "...", "refreshToken": "..."}   |   400 {"error": "invalid_code"}
 * </pre>
 */
@RestController
@RequestMapping("/auth-service/public/v1/oauth")
public class OAuthHandoffController {

    private final OAuthHandoffCodeStore store;

    public OAuthHandoffController(OAuthHandoffCodeStore store) {
        this.store = store;
    }

    @PostMapping("/redeem")
    public ResponseEntity<Map<String, String>> redeem(@RequestBody(required = false) Map<String, String> body) {
        String code = body == null ? null : body.get("code");
        return store.redeem(code)
                .map(tokens -> {
                    Map<String, String> out = new LinkedHashMap<>();
                    out.put("accessToken", tokens.accessToken());
                    out.put("refreshToken", tokens.refreshToken());
                    return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(out);
                })
                .orElseGet(() -> ResponseEntity.status(HttpStatus.BAD_REQUEST).cacheControl(CacheControl.noStore())
                        .body(Map.of("error", "invalid_code")));
    }
}
