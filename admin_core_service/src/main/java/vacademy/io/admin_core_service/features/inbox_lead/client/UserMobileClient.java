package vacademy.io.admin_core_service.features.inbox_lead.client;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;
import vacademy.io.admin_core_service.features.auth_service.constants.AuthServiceRoutes;
import vacademy.io.common.core.internal_api_wrapper.InternalClientUtils;
import vacademy.io.common.exceptions.VacademyException;

import java.util.ArrayList;
import java.util.List;

/**
 * Account phone numbers from auth_service, many at a time. THROWS when auth_service cannot answer:
 * the caller decides whether a partial answer is acceptable.
 */
@Component
@RequiredArgsConstructor
public class UserMobileClient {

    /** Below the endpoints' own limits (500 numbers, 5000 ids). */
    static final int NUMBERS_PER_CALL = 500;
    static final int IDS_PER_CALL = 5000;

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record UserMobile(String userId, String last10, String fullName) {
    }

    private final InternalClientUtils internalClientUtils;
    private final ObjectMapper objectMapper = new ObjectMapper();

    @Value("${spring.application.name}")
    private String clientName;

    @Value("${auth.server.baseurl}")
    private String authServerBaseUrl;

    public List<UserMobile> byLast10(List<String> last10s) {
        return inCalls(AuthServiceRoutes.MOBILES_BY_LAST10, last10s, NUMBERS_PER_CALL);
    }

    public List<UserMobile> byUserIds(List<String> userIds) {
        return inCalls(AuthServiceRoutes.MOBILES_BY_USER_IDS, userIds, IDS_PER_CALL);
    }

    private List<UserMobile> inCalls(String route, List<String> values, int size) {
        List<UserMobile> all = new ArrayList<>();
        for (int i = 0; i < values.size(); i += size) {
            List<String> part = new ArrayList<>(values.subList(i, Math.min(values.size(), i + size)));
            try {
                ResponseEntity<String> response = internalClientUtils.makeHmacRequest(
                        clientName, HttpMethod.POST.name(), authServerBaseUrl, route, part);
                all.addAll(objectMapper.readValue(response.getBody(), new TypeReference<List<UserMobile>>() {
                }));
            } catch (Exception e) {
                throw new VacademyException("Account phone lookup failed: " + e.getMessage());
            }
        }
        return all;
    }
}
