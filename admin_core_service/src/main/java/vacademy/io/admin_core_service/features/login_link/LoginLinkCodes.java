package vacademy.io.admin_core_service.features.login_link;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import vacademy.io.common.core.internal_api_wrapper.InternalClientUtils;

import java.time.Duration;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Puts a login code ({@code ?lc=}) on the passwordless learner links we send, e.g.
 * {@code <portal>/study-library/live-class/<username>}. auth-service makes the codes; see its
 * LoginCodeService.
 *
 * <p>Only for institutes in {@code login-links.codes.institutes} (env
 * LOGIN_LINKS_CODES_INSTITUTES: comma-separated ids, or {@code *}, the default). For any other
 * institute, and whenever a code cannot be had, the link is returned as it came. auth-service
 * signs the learner in with the code for every institute; links without one keep working until
 * the last day in its security.trusted-login.codeless-until. notification-service adds codes the
 * same way to links in emails and WhatsApp templates it sends.
 *
 * <p>A learner's code is kept for {@link #REUSE} and put on every link sent to them in that
 * time; {@link #DAYS} minus that is the shortest a link can last. Never log a link that went
 * through here.
 */
@Slf4j
@Service
public class LoginLinkCodes {

    static final int DAYS = 30;
    static final Duration REUSE = Duration.ofDays(2);
    static final int BATCH = 500;
    static final String ROUTE = "/auth-service/internal/v1/login-codes/bulk";

    private final InternalClientUtils internalClientUtils;
    private final String clientName;
    private final String authServerBaseUrl;
    private final Set<String> institutes;
    private final ObjectMapper objectMapper = new ObjectMapper();
    private final Cache<String, String> codes = Caffeine.newBuilder().expireAfterWrite(REUSE).maximumSize(50_000).build();

    public LoginLinkCodes(InternalClientUtils internalClientUtils,
                          @Value("${spring.application.name}") String clientName,
                          @Value("${auth.server.baseurl}") String authServerBaseUrl,
                          @Value("${login-links.codes.institutes:*}") String institutes) {
        this.internalClientUtils = internalClientUtils;
        this.clientName = clientName;
        this.authServerBaseUrl = authServerBaseUrl;
        this.institutes = Arrays.stream(institutes.split(",")).map(String::trim)
                .filter(StringUtils::hasText).collect(Collectors.toUnmodifiableSet());
    }

    public boolean onFor(String instituteId) {
        return StringUtils.hasText(instituteId) && (institutes.contains("*") || institutes.contains(instituteId));
    }

    /** Fetches the codes of a message's recipients together, ahead of {@link #onLink} for each of them. */
    public void prepare(String instituteId, Collection<String> userIds) {
        if (!onFor(instituteId) || userIds == null) {
            return;
        }
        List<String> missing = userIds.stream().filter(StringUtils::hasText).distinct()
                .filter(id -> codes.getIfPresent(key(instituteId, id)) == null).toList();
        for (int from = 0; from < missing.size(); from += BATCH) {
            fetch(instituteId, missing.subList(from, Math.min(from + BATCH, missing.size())));
        }
    }

    /** {@code link} with this learner's code, or {@code link} itself. */
    public String onLink(String link, String instituteId, String userId) {
        if (!onFor(instituteId) || !StringUtils.hasText(link) || !StringUtils.hasText(userId)) {
            return link;
        }
        String code = codes.getIfPresent(key(instituteId, userId));
        if (code == null) {
            fetch(instituteId, List.of(userId));
            code = codes.getIfPresent(key(instituteId, userId));
        }
        return code == null ? link : link + (link.contains("?") ? "&" : "?") + "lc=" + code;
    }

    private void fetch(String instituteId, List<String> userIds) {
        try {
            ResponseEntity<String> response = internalClientUtils.makeHmacRequest(clientName, HttpMethod.POST.name(),
                    authServerBaseUrl, ROUTE,
                    Map.of("institute_id", instituteId, "user_ids", userIds, "expires_in_days", DAYS));
            JsonNode answer = objectMapper.readTree(response.getBody()).path("codes");
            answer.fields().forEachRemaining(e -> codes.put(key(instituteId, e.getKey()), e.getValue().asText()));
        } catch (Exception e) {
            log.warn("No login codes for {} learner(s) of institute {}; their links go out without one: {}",
                    userIds.size(), instituteId, e.getMessage());
        }
    }

    private static String key(String instituteId, String userId) {
        return instituteId + "|" + userId;
    }
}
