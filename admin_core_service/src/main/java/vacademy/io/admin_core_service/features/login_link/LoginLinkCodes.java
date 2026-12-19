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

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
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

    /** A passwordless link whose last path part is a username; group 1 is the username. */
    private static final Pattern USERNAME_LINK = Pattern.compile(
            "/(?:study-library/live-class|go|subscriptions|sub-org-learners|user-profile/edit)/([^/?#\\s]+)(?:\\?[^#\\s]*)?$");
    private static final Set<String> NOT_USERNAMES = Set.of("feedback", "classroom", "embed", "waiting-room",
            "payment-return");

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
        return code == null ? link : withCode(link, code);
    }

    /**
     * The code of the learner whose username ends {@code link}, or null when it is not such a
     * link, already has a code, or no code can be had. For callers that know only the link.
     */
    public String codeForLink(String link, String instituteId) {
        if (!onFor(instituteId) || !StringUtils.hasText(link) || link.contains("lc=")) {
            return null;
        }
        Matcher m = USERNAME_LINK.matcher(link.trim());
        if (!m.find()) {
            return null;
        }
        String username;
        try {
            username = URLDecoder.decode(m.group(1).replace("+", "%2B"), StandardCharsets.UTF_8);
        } catch (IllegalArgumentException e) {
            username = m.group(1);
        }
        if (NOT_USERNAMES.contains(username.toLowerCase(Locale.ROOT))) {
            return null;
        }
        String key = key(instituteId, "username:" + username.toLowerCase(Locale.ROOT));
        String code = codes.getIfPresent(key);
        if (code != null) {
            return code;
        }
        try {
            ResponseEntity<String> response = internalClientUtils.makeHmacRequest(clientName, HttpMethod.POST.name(),
                    authServerBaseUrl, ROUTE,
                    Map.of("institute_id", instituteId, "usernames", List.of(username), "expires_in_days", DAYS));
            code = objectMapper.readTree(response.getBody()).path("codes").path(username).asText("");
        } catch (Exception e) {
            log.warn("No login code for a link of institute {}; it goes out without one: {}", instituteId,
                    e.getClass().getSimpleName());
            return null;
        }
        if (code.isEmpty()) {
            return null;
        }
        codes.put(key, code);
        return code;
    }

    /** {@code link} with {@code code} added to its query. */
    public static String withCode(String link, String code) {
        return link + (link.contains("?") ? "&" : "?") + "lc=" + code;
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
