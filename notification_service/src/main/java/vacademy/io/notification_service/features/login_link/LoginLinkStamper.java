package vacademy.io.notification_service.features.login_link;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import vacademy.io.common.core.internal_api_wrapper.InternalClientUtils;
import vacademy.io.notification_service.features.chatbot_flow.entity.NotificationTemplate;
import vacademy.io.notification_service.features.chatbot_flow.repository.NotificationTemplateRepository;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Puts a login code ({@code ?lc=}) on every passwordless learner link that leaves through this
 * service: {@code <portal>/study-library/live-class/<username>}, {@code /go/<username>},
 * {@code /subscriptions/<username>}, {@code /sub-org-learners/<username>} and
 * {@code /user-profile/edit/<username>}, whoever built the message (templates, workflows,
 * announcements, reminders).
 *
 * <ul>
 *   <li>Email and plain text: each such link in the body gets the code of its username.</li>
 *   <li>WhatsApp templates: the approved text is fixed, so the parameter that fills the
 *       username slot of such a link (body {@code .../live-class/{{2}}} or a URL button
 *       {@code .../go/{{1}}}) is sent as {@code <username>?lc=<code>}.</li>
 * </ul>
 *
 * Codes come from auth-service (one call per batch) and are made only for learners of the
 * sending institute; anyone else's link, and any link when a code cannot be had, goes out as it
 * came and is counted as LOGIN_LINK_SENT_WITHOUT_CODE. A link that already carries {@code lc=}
 * is left alone. On for the institutes in {@code login-links.codes.institutes} (env
 * LOGIN_LINKS_CODES_INSTITUTES: comma-separated ids or {@code *}; empty = off). Never log a
 * stamped link or a code.
 */
@Slf4j
@Service
public class LoginLinkStamper {

    static final int DAYS = 30;
    static final Duration REUSE = Duration.ofDays(2);
    static final int BATCH = 500;
    static final String ROUTE = "/auth-service/internal/v1/login-codes/bulk";
    static final String BUTTON_VAR = "_buttonUrl";

    private static final String ROUTES = "(?:study-library/live-class|go|subscriptions|sub-org-learners|user-profile/edit)";

    /** A template slot that fills the username of a passwordless link, e.g. {@code /go/{{1}}}. */
    static final Pattern ROUTE_SLOT = Pattern.compile("/" + ROUTES + "/\\{\\{\\s*([\\w.\\-]+)\\s*\\}\\}");

    /** A passwordless link in a finished message: prefix, username, optional query. */
    static final Pattern ROUTE_LINK = Pattern.compile(
            "(https?://[^\\s\"'<>()]+?/" + ROUTES + "/)([A-Za-z0-9._@+%\\-]*[A-Za-z0-9_@+%])"
                    + "(\\?(?:[^\\s\"'<>#]*[^\\s\"'<>#.,;:!)])?)?(?![A-Za-z0-9/_%@+\\-])");

    /** Path segments under these routes that are pages, not usernames. */
    private static final Set<String> NOT_USERNAMES = Set.of("feedback", "classroom", "embed", "waiting-room",
            "payment-return");

    private final InternalClientUtils internalClientUtils;
    private final NotificationTemplateRepository templateRepository;
    private final String clientName;
    private final String authServerBaseUrl;
    private final Set<String> institutes;
    private final ObjectMapper objectMapper = new ObjectMapper();
    private final Cache<String, String> codes = Caffeine.newBuilder().expireAfterWrite(REUSE).maximumSize(100_000).build();

    @Autowired
    public LoginLinkStamper(InternalClientUtils internalClientUtils,
                            NotificationTemplateRepository templateRepository,
                            @Value("${spring.application.name}") String clientName,
                            @Value("${auth.server.baseurl}") String authServerBaseUrl,
                            @Value("${login-links.codes.institutes:*}") String institutes) {
        this.internalClientUtils = internalClientUtils;
        this.templateRepository = templateRepository;
        this.clientName = clientName;
        this.authServerBaseUrl = authServerBaseUrl;
        this.institutes = Arrays.stream(institutes == null ? new String[0] : institutes.split(","))
                .map(String::trim).filter(StringUtils::hasText).collect(Collectors.toUnmodifiableSet());
    }

    public boolean onFor(String instituteId) {
        return StringUtils.hasText(instituteId) && (institutes.contains("*") || institutes.contains(instituteId));
    }

    // ── Email / text ─────────────────────────────────────────────────────────

    /** {@code body} with a code on each passwordless learner link, or {@code body} itself. */
    public String stampText(String instituteId, String body, String channel) {
        if (!StringUtils.hasText(body) || !body.contains("/")) {
            return body;
        }
        try {
            Matcher m = ROUTE_LINK.matcher(body);
            List<String> usernames = new ArrayList<>();
            while (m.find()) {
                if (needsCode(m.group(2), m.group(3))) {
                    usernames.add(decode(m.group(2)));
                }
            }
            if (usernames.isEmpty()) {
                return body;
            }
            if (!onFor(instituteId)) {
                countWithoutCode(instituteId, channel, usernames.size(), "off");
                return body;
            }
            Map<String, String> found = codesFor(instituteId, usernames);
            StringBuilder out = new StringBuilder(body.length() + 32 * usernames.size());
            m = ROUTE_LINK.matcher(body);
            int missing = 0;
            while (m.find()) {
                String replacement = m.group();
                if (needsCode(m.group(2), m.group(3))) {
                    String code = found.get(key(instituteId, decode(m.group(2))));
                    if (code == null) {
                        missing++;
                    } else {
                        String query = m.group(3);
                        replacement = m.group(1) + m.group(2)
                                + (query == null ? "?lc=" + code : query + (query.length() > 1 ? "&" : "") + "lc=" + code);
                    }
                }
                m.appendReplacement(out, Matcher.quoteReplacement(replacement));
            }
            m.appendTail(out);
            if (missing > 0) {
                countWithoutCode(instituteId, channel, missing, "no_code");
            }
            return out.toString();
        } catch (RuntimeException e) {
            log.warn("login-links: {} body left as it was for institute {}: {}", channel, instituteId,
                    e.getClass().getSimpleName());
            return body;
        }
    }

    // ── WhatsApp templates ───────────────────────────────────────────────────

    /** Parameters to send, with codes on the username slots of passwordless links. */
    public record WhatsAppParams(List<Map<String, Map<String, String>>> bodyParams,
                                 Map<String, String> buttonUrlParams) {
    }

    public WhatsAppParams stampWhatsApp(String instituteId, String templateName, String languageCode,
                                        List<Map<String, Map<String, String>>> bodyParams,
                                        Map<String, String> buttonUrlParams) {
        WhatsAppParams unchanged = new WhatsAppParams(bodyParams, buttonUrlParams);
        if (bodyParams == null || bodyParams.isEmpty() || !StringUtils.hasText(templateName)) {
            return unchanged;
        }
        try {
            Optional<NotificationTemplate> template = findTemplate(instituteId, templateName, languageCode);
            if (template.isEmpty()) {
                return unchanged;
            }
            Set<String> bodySlots = slots(template.get().getBodyText());
            boolean buttonSlot = !slots(buttonUrls(template.get().getButtonsConfig())).isEmpty();
            if (bodySlots.isEmpty() && !buttonSlot) {
                return unchanged;
            }

            List<String> usernames = new ArrayList<>();
            for (Map<String, Map<String, String>> perPhone : bodyParams) {
                for (Map<String, String> vars : perPhone.values()) {
                    if (vars == null) continue;
                    for (String slot : bodySlots) {
                        String value = vars.get(slot);
                        if (needsCode(value, null)) usernames.add(decode(value.trim()));
                    }
                    if (buttonSlot && needsCode(vars.get(BUTTON_VAR), null)) usernames.add(decode(vars.get(BUTTON_VAR).trim()));
                }
            }
            if (buttonSlot && buttonUrlParams != null) {
                for (String value : buttonUrlParams.values()) {
                    if (needsCode(value, null)) usernames.add(decode(value.trim()));
                }
            }
            if (usernames.isEmpty()) {
                return unchanged;
            }
            if (!onFor(instituteId)) {
                countWithoutCode(instituteId, "whatsapp", usernames.size(), "off");
                return unchanged;
            }
            Map<String, String> found = codesFor(instituteId, usernames);
            int[] missing = {0};

            List<Map<String, Map<String, String>>> newBody = new ArrayList<>(bodyParams.size());
            for (Map<String, Map<String, String>> perPhone : bodyParams) {
                Map<String, Map<String, String>> copy = new LinkedHashMap<>();
                for (Map.Entry<String, Map<String, String>> e : perPhone.entrySet()) {
                    if (e.getValue() == null) {
                        copy.put(e.getKey(), null);
                        continue;
                    }
                    Map<String, String> vars = new HashMap<>(e.getValue());
                    for (String slot : bodySlots) {
                        String value = vars.get(slot);
                        if (needsCode(value, null)) {
                            vars.put(slot, withCode(instituteId, value.trim(), found, missing));
                        }
                    }
                    // The WATI path reads the button suffix from here.
                    String button = vars.get(BUTTON_VAR);
                    if (buttonSlot && needsCode(button, null)) {
                        vars.put(BUTTON_VAR, withCode(instituteId, button.trim(), found, missing));
                    }
                    copy.put(e.getKey(), vars);
                }
                newBody.add(copy);
            }
            Map<String, String> newButtons = buttonUrlParams;
            if (buttonSlot && buttonUrlParams != null) {
                newButtons = new HashMap<>();
                for (Map.Entry<String, String> e : buttonUrlParams.entrySet()) {
                    String value = e.getValue();
                    newButtons.put(e.getKey(), needsCode(value, null)
                            ? withCode(instituteId, value.trim(), found, missing) : value);
                }
            }
            if (missing[0] > 0) {
                countWithoutCode(instituteId, "whatsapp", missing[0], "no_code");
            }
            return new WhatsAppParams(newBody, newButtons);
        } catch (RuntimeException e) {
            log.warn("login-links: WhatsApp parameters left as they were for institute {}: {}", instituteId,
                    e.getClass().getSimpleName());
            return unchanged;
        }
    }

    private String withCode(String instituteId, String username, Map<String, String> found, int[] missing) {
        String code = found.get(key(instituteId, decode(username)));
        if (code == null) {
            missing[0]++;
            return username;
        }
        return username + (username.contains("?") ? "&" : "?") + "lc=" + code;
    }

    private Optional<NotificationTemplate> findTemplate(String instituteId, String name, String languageCode) {
        if (!StringUtils.hasText(instituteId)) {
            return Optional.empty();
        }
        String language = StringUtils.hasText(languageCode) ? languageCode : "en";
        Optional<NotificationTemplate> found = templateRepository.findByInstituteIdAndNameAndLanguage(instituteId, name, language);
        if (found.isEmpty() && !"en".equals(language)) {
            found = templateRepository.findByInstituteIdAndNameAndLanguage(instituteId, name, "en");
        }
        return found;
    }

    /**
     * Names/positions of the placeholders that fill the username of a passwordless link and are
     * used nowhere else in the text (a slot also shown as plain text, e.g. "Hi {{2}}", is left
     * alone so the code never shows in the message).
     */
    static Set<String> slots(String text) {
        Set<String> out = new LinkedHashSet<>();
        if (text == null) return out;
        Map<String, Integer> inLinks = new HashMap<>();
        Matcher m = ROUTE_SLOT.matcher(text);
        while (m.find()) inLinks.merge(m.group(1), 1, Integer::sum);
        for (Map.Entry<String, Integer> slot : inLinks.entrySet()) {
            Matcher all = Pattern.compile("\\{\\{\\s*" + Pattern.quote(slot.getKey()) + "\\s*\\}\\}").matcher(text);
            int uses = 0;
            while (all.find()) uses++;
            if (uses == slot.getValue()) out.add(slot.getKey());
        }
        return out;
    }

    /** The URLs of the template's buttons, joined, or "" when it has none. */
    private String buttonUrls(String buttonsConfig) {
        if (!StringUtils.hasText(buttonsConfig)) return "";
        try {
            JsonNode root = objectMapper.readTree(buttonsConfig);
            StringBuilder urls = new StringBuilder();
            for (JsonNode button : root.isArray() ? root : objectMapper.createArrayNode().add(root)) {
                String url = button.path("url").asText("");
                if (!url.isEmpty()) urls.append(url).append('\n');
            }
            return urls.toString();
        } catch (Exception e) {
            return buttonsConfig;
        }
    }

    // ── Codes ────────────────────────────────────────────────────────────────

    /** Cached and newly fetched codes, keyed by {@link #key}. */
    private Map<String, String> codesFor(String instituteId, Collection<String> usernames) {
        Map<String, String> found = new HashMap<>();
        List<String> missing = new ArrayList<>();
        for (String username : new LinkedHashSet<>(usernames)) {
            String k = key(instituteId, username);
            String cached = codes.getIfPresent(k);
            if (cached != null) found.put(k, cached);
            else missing.add(username);
        }
        for (int from = 0; from < missing.size(); from += BATCH) {
            fetch(instituteId, missing.subList(from, Math.min(from + BATCH, missing.size())), found);
        }
        return found;
    }

    void fetch(String instituteId, List<String> usernames, Map<String, String> into) {
        try {
            ResponseEntity<String> response = internalClientUtils.makeHmacRequest(clientName, HttpMethod.POST.name(),
                    authServerBaseUrl, ROUTE,
                    Map.of("institute_id", instituteId, "usernames", usernames, "expires_in_days", DAYS));
            JsonNode answer = objectMapper.readTree(response.getBody()).path("codes");
            answer.fields().forEachRemaining(e -> {
                String k = key(instituteId, e.getKey());
                codes.put(k, e.getValue().asText());
                into.put(k, e.getValue().asText());
            });
        } catch (Exception e) {
            log.warn("login-links: no codes for {} learner(s) of institute {}; their links go out without one: {}",
                    usernames.size(), instituteId, e.getClass().getSimpleName());
        }
    }

    private static boolean needsCode(String username, String query) {
        if (!StringUtils.hasText(username)) return false;
        String value = username.trim();
        if (value.contains("lc=") || (query != null && query.contains("lc="))) return false;
        if (value.contains("{{") || value.contains("/") || value.contains(" ")) return false;
        return !NOT_USERNAMES.contains(value.toLowerCase(Locale.ROOT));
    }

    private static String decode(String value) {
        try {
            return URLDecoder.decode(value, StandardCharsets.UTF_8);
        } catch (IllegalArgumentException e) {
            return value;
        }
    }

    private static String key(String instituteId, String username) {
        return instituteId + "|" + username.toLowerCase(Locale.ROOT);
    }

    private static void countWithoutCode(String instituteId, String channel, int links, String reason) {
        log.info("LOGIN_LINK_SENT_WITHOUT_CODE institute={} channel={} links={} reason={}", instituteId, channel,
                links, reason);
    }
}
