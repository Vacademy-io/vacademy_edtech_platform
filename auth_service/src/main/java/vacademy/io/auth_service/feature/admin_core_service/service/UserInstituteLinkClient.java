package vacademy.io.auth_service.feature.admin_core_service.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;
import vacademy.io.common.core.internal_api_wrapper.InternalClientUtils;

import java.util.Collection;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Asks admin-core whether an institute holds a person as a lead, form respondent or learner.
 * Such a person need not have a user_role row there, so this service alone cannot tell.
 */
@Service
public class UserInstituteLinkClient {

    private static final Logger log = LoggerFactory.getLogger(UserInstituteLinkClient.class);
    private static final Pattern ID = Pattern.compile("[A-Za-z0-9_-]{1,64}");

    private final InternalClientUtils internalClientUtils;
    private final ObjectMapper objectMapper = new ObjectMapper();

    @Value("${spring.application.name}")
    private String applicationName;

    @Value("${admin.core.service.base_url}")
    private String adminCoreServiceBaseUrl;

    public UserInstituteLinkClient(InternalClientUtils internalClientUtils) {
        this.internalClientUtils = internalClientUtils;
    }

    /** True when any of {@code instituteIds} holds {@code userId}; false when none does or admin-core cannot say. */
    public boolean isHeldByAny(String userId, Collection<String> instituteIds) {
        List<String> ids = instituteIds == null ? List.of()
                : instituteIds.stream().filter(i -> i != null && ID.matcher(i).matches()).limit(100).toList();
        if (ids.isEmpty() || userId == null || !ID.matcher(userId).matches()) {
            return false;
        }
        try {
            ResponseEntity<String> response = internalClientUtils.makeHmacRequest(applicationName,
                    HttpMethod.GET.name(), adminCoreServiceBaseUrl,
                    "/admin-core-service/internal/user/" + userId + "/institutes?instituteIds="
                            + ids.stream().collect(Collectors.joining(",")),
                    null);
            List<String> held = response.getBody() == null ? List.of()
                    : objectMapper.readValue(response.getBody(), new TypeReference<List<String>>() { });
            return held != null && held.stream().anyMatch(ids::contains);
        } catch (Exception e) {
            log.warn("Could not ask which institutes hold user {}: {}", userId, e.getClass().getSimpleName());
            return false;
        }
    }
}
