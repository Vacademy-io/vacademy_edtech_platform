package vacademy.io.media_service.security;

import io.jsonwebtoken.Claims;
import lombok.extern.slf4j.Slf4j;
import vacademy.io.common.auth.service.JwtService;

import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * The institutes a caller holds a role in, read from the signed access token's
 * {@code authorities} claim ({@code {instituteId: {roles: [...], permissions: [...]}}}).
 * The request was already authenticated with the same token; this only reads it again.
 */
@Slf4j
public final class TokenInstituteRoles {

    private TokenInstituteRoles() {
    }

    /**
     * Institute id (lower case) to role names (upper case). Empty when the header holds no
     * verifiable token, or the token's own user claim names a different user than {@code callerId}.
     */
    public static Map<String, Set<String>> fromAuthorizationHeader(String authorization, String callerId) {
        if (authorization == null || !authorization.startsWith("Bearer ") || callerId == null) {
            return Map.of();
        }
        try {
            Claims claims = JwtService.parseSignedClaims(authorization.substring(7).trim());
            Object tokenUser = claims.get("user");
            if (tokenUser instanceof String s && !s.equals(callerId)) {
                return Map.of();
            }
            return fromClaim(claims.get("authorities"));
        } catch (Exception e) {
            log.debug("Could not read institute roles from token: {}", e.getMessage());
            return Map.of();
        }
    }

    public static Map<String, Set<String>> fromClaim(Object authorities) {
        if (!(authorities instanceof Map<?, ?> byInstitute)) {
            return Map.of();
        }
        Map<String, Set<String>> out = new HashMap<>();
        for (Map.Entry<?, ?> e : byInstitute.entrySet()) {
            if (!(e.getKey() instanceof String institute) || institute.isBlank()) {
                continue;
            }
            Set<String> roles = new HashSet<>();
            if (e.getValue() instanceof Map<?, ?> entry && entry.get("roles") instanceof Collection<?> list) {
                for (Object r : list) {
                    if (r != null) {
                        roles.add(r.toString().trim().toUpperCase(Locale.ROOT));
                    }
                }
            }
            out.put(institute.trim().toLowerCase(Locale.ROOT), roles);
        }
        return out;
    }
}
