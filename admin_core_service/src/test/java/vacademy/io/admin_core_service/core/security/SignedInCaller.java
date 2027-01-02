package vacademy.io.admin_core_service.core.security;

import io.jsonwebtoken.Jwts;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import vacademy.io.common.auth.dto.UserServiceDTO;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.auth.service.JwtService;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Test support: a signed-in person as a controller meets one. The token lists the roles held in
 * every institute; the roles loaded for the request are those of the selected institute only (the
 * {@code clientId} header), and none when the app sent no header. The root flag is set on
 * everyone, learners and staff alike.
 */
public record SignedInCaller(String userId, String selected, Map<String, List<String>> roles) {

    public static SignedInCaller of(String userId) {
        return new SignedInCaller(userId, null, Map.of());
    }

    /** The same person, also holding these roles in {@code institute}. */
    public SignedInCaller with(String institute, String... names) {
        Map<String, List<String>> more = new LinkedHashMap<>(roles);
        more.put(institute, List.of(names));
        return new SignedInCaller(userId, selected, more);
    }

    /** The same person with {@code institute} selected; null for an app that sends no header. */
    public SignedInCaller selecting(String institute) {
        return new SignedInCaller(userId, institute, roles);
    }

    /** What the token filter puts on the request. */
    public CustomUserDetails principal() {
        UserServiceDTO dto = new UserServiceDTO();
        dto.setUserId(userId);
        dto.setUsername(userId + "@example.com");
        dto.setFullName("Test User");
        dto.setRootUser(true);
        dto.setAuthorities(roles.getOrDefault(selected == null ? "" : selected, List.of()));
        return new CustomUserDetails(dto);
    }

    public String token() {
        Map<String, Object> authorities = new HashMap<>();
        roles.forEach((institute, names) ->
                authorities.put(institute, Map.of("roles", names, "permissions", List.of())));
        return Jwts.builder().claim("user", userId).claim("authorities", authorities)
                .setSubject(userId + "@example.com").signWith(JwtService.signingKey()).compact();
    }

    /** {@code request} as this person's app sends it, past the token filter. */
    public MockHttpServletRequestBuilder send(MockHttpServletRequestBuilder request) {
        request.header("Authorization", "Bearer " + token()).requestAttr("user", principal());
        return selected == null ? request : request.header("clientId", selected);
    }

    /** A request of this person for code that reads the current request itself. */
    public MockHttpServletRequest request() {
        return send(MockMvcRequestBuilders.get("/")).buildRequest(null);
    }
}
