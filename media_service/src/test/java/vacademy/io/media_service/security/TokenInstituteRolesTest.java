package vacademy.io.media_service.security;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TokenInstituteRolesTest {

    @Test
    void readsInstitutesAndRolesFromClaim() {
        Map<String, Object> claim = Map.of(
                "AAAA-inst", Map.of("roles", List.of("Admin", " teacher "), "permissions", List.of()),
                "bbbb-inst", Map.of("permissions", List.of("X")),
                "", Map.of("roles", List.of("ADMIN")));
        Map<String, Set<String>> roles = TokenInstituteRoles.fromClaim(claim);
        assertEquals(Set.of("ADMIN", "TEACHER"), roles.get("aaaa-inst"));
        assertEquals(Set.of(), roles.get("bbbb-inst"));
        assertEquals(2, roles.size());
    }

    @Test
    void nothingFromMissingOrOddClaims() {
        assertTrue(TokenInstituteRoles.fromClaim(null).isEmpty());
        assertTrue(TokenInstituteRoles.fromClaim(List.of("ADMIN")).isEmpty());
        assertTrue(TokenInstituteRoles.fromAuthorizationHeader(null, "u").isEmpty());
        assertTrue(TokenInstituteRoles.fromAuthorizationHeader("Bearer not-a-token", "u").isEmpty());
        assertTrue(TokenInstituteRoles.fromAuthorizationHeader("Basic abc", "u").isEmpty());
    }
}
