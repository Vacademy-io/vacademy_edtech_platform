package vacademy.io.assessment_service.core.security;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;
import vacademy.io.common.core.internal_api_wrapper.InternalClientUtils;

import java.time.Duration;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** What auth-service and admin-core know that the caller's authorities do not say. Both answers are cached briefly. */
@Component
public class InstituteRoleLookup {

    /** Asks one internal GET route of a service, with this service's HMAC headers, for the body of its answer. */
    public interface Reader {
        String get(String baseUrl, String route);
    }

    private final Reader reader;
    private final ObjectMapper objectMapper = new ObjectMapper();
    private final Cache<String, Set<String>> roles =
            Caffeine.newBuilder().expireAfterWrite(Duration.ofSeconds(60)).maximumSize(5_000).build();
    private final Cache<String, Map<String, Set<String>>> memberships =
            Caffeine.newBuilder().expireAfterWrite(Duration.ofSeconds(60)).maximumSize(5_000).build();
    private final Cache<String, Boolean> learnersCreateCourses =
            Caffeine.newBuilder().expireAfterWrite(Duration.ofMinutes(5)).maximumSize(2_000).build();

    @Value("${spring.application.name:assessment_service}")
    private String clientName;
    @Value("${auth.server.baseurl}")
    private String authServerBaseUrl;
    @Value("${admin.core.service.baseurl:http://localhost:8072}")
    private String adminCoreServiceBaseUrl;

    @Autowired
    public InstituteRoleLookup(InternalClientUtils internalClientUtils) {
        this.reader = (baseUrl, route) -> {
            ResponseEntity<String> response = internalClientUtils.makeHmacRequest(clientName, "GET", baseUrl, route, null);
            return response == null ? null : response.getBody();
        };
    }

    private InstituteRoleLookup(InstituteRoleLookup same, Reader reader) {
        this.reader = reader;
        this.authServerBaseUrl = same.authServerBaseUrl;
        this.adminCoreServiceBaseUrl = same.adminCoreServiceBaseUrl;
    }

    /**
     * This lookup asking through {@code reader}, with a memory of its own: what is read this way is
     * not what the staff routes are answered from.
     */
    public InstituteRoleLookup through(Reader reader) {
        return new InstituteRoleLookup(this, reader);
    }

    /** The user's ACTIVE role names at the institute (roles only, unlike the authorities). Throws when unreadable. */
    public Set<String> activeRoles(String instituteId, String userId) {
        String key = instituteId + "|" + userId;
        Set<String> known = roles.getIfPresent(key);
        if (known != null) {
            return known;
        }
        Map<String, List<String>> byUser = read(authServerBaseUrl,
                "/auth-service/internal/user/v1/institute-roles?instituteId=" + instituteId + "&userIds=" + userId,
                new TypeReference<>() { });
        Set<String> found = new HashSet<>(byUser == null ? List.of() : byUser.getOrDefault(userId, List.of()));
        roles.put(key, found);
        return found;
    }

    /** The user's ACTIVE role names by institute, from the role rows of every institute. Throws when unreadable. */
    public Map<String, Set<String>> activeRolesByInstitute(String userId) {
        Map<String, Set<String>> known = memberships.getIfPresent(userId);
        if (known != null) {
            return known;
        }
        List<Map<String, String>> rows = read(authServerBaseUrl,
                "/auth-service/internal/v1/user-roles/memberships?userId=" + userId, new TypeReference<>() { });
        if (rows == null) {
            throw new IllegalStateException("No answer about the institutes of a user");
        }
        Map<String, Set<String>> found = new HashMap<>();
        for (Map<String, String> row : rows) {
            String institute = row.get("institute_id");
            String role = row.get("role_name");
            if ("ACTIVE".equals(row.get("status")) && institute != null && !institute.isBlank() && role != null) {
                found.computeIfAbsent(institute, k -> new HashSet<>()).add(role);
            }
        }
        memberships.put(userId, found);
        return found;
    }

    /** COURSE_SETTING.permissions.allowLearnersToCreateCourses; unset = false. Throws when unreadable. */
    public boolean learnersMayCreateCourses(String instituteId) {
        Boolean known = learnersCreateCourses.getIfPresent(instituteId);
        if (known != null) {
            return known;
        }
        JsonNode setting = read(adminCoreServiceBaseUrl,
                "/admin-core-service/internal/institute/v1/" + instituteId + "/setting?settingKey=COURSE_SETTING",
                new TypeReference<>() { });
        boolean allowed = setting != null && setting.path("permissions").path("allowLearnersToCreateCourses").asBoolean(false);
        learnersCreateCourses.put(instituteId, allowed);
        return allowed;
    }

    private <T> T read(String baseUrl, String route, TypeReference<T> type) {
        String body = reader.get(baseUrl, route);
        if (body == null || body.isBlank()) {
            return null;
        }
        try {
            return objectMapper.readValue(body, type);
        } catch (Exception e) {
            throw new IllegalStateException("Unreadable answer from " + baseUrl, e);
        }
    }
}
