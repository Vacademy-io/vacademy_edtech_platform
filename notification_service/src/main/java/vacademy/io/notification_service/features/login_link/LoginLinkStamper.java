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
import java.util.function.Predicate;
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
 *       {@code .../go/{{1}}}) is sent as {@code <username>?lc=<code>}. A parameter that holds
 *       the whole link (workflows do this) gets the code at its end.</li>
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

    private static final String USERNAME_AND_QUERY = "([A-Za-z0-9._@+%\\-]*[A-Za-z0-9_@+%])"
            + "(\\?(?:[^\\s\"'<>#]*[^\\s\"'<>#.,;:!)])?)?(?![A-Za-z0-9/_%@+\\-])";

    /**
     * A passwordless link in a finished message: prefix, username, optional query. Class reminders
     * write the portal without a scheme ({@code learn.example.org/study-library/live-class/asha}),
     * so a bare host counts too.
     */
    static final Pattern ROUTE_LINK = Pattern.compile(
            "((?:https?://[^\\s\"'<>()]+?"
                    + "|(?<![A-Za-z0-9._%+\\-@/:*])(?:\\*\\.)?(?:[A-Za-z0-9\\-]{1,63}\\.){1,6}[A-Za-z]{2,24}(?::[0-9]{1,5})?)"
                    + "/" + ROUTES + "/)" + USERNAME_AND_QUERY);

    /** A button suffix that brings the route itself: {@code study-library/live-class/asha}. */
    static final Pattern ROUTE_SUFFIX = Pattern.compile("^(/?" + ROUTES + "/)" + USERNAME_AND_QUERY + "$");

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
            List<String> usernames = new ArrayList<>();
            collect(ROUTE_LINK, body, usernames);
            if (usernames.isEmpty()) {
                return body;
            }
            if (!onFor(instituteId)) {
                countWithoutCode(instituteId, channel, usernames.size(), "off");
                return body;
            }
            Map<String, String> found = codesFor(instituteId, usernames);
            int[] missing = {0};
            String out = fill(ROUTE_LINK, instituteId, body, found, missing);
            if (missing[0] > 0) {
                countWithoutCode(instituteId, channel, missing[0], "no_code");
            }
            return out;
        } catch (RuntimeException e) {
            log.warn("login-links: {} body left as it was for institute {}: {}", channel, instituteId,
                    e.getClass().getSimpleName());
            return body;
        }
    }

    private static void collect(Pattern link, String text, List<String> usernames) {
        if (text == null || text.indexOf('/') < 0) {
            return;
        }
        Matcher m = link.matcher(text);
        while (m.find()) {
            if (needsCode(m.group(2), m.group(3))) {
                usernames.add(decode(m.group(2)));
            }
        }
    }

    private static String fill(Pattern link, String instituteId, String text, Map<String, String> found, int[] missing) {
        if (text == null || text.indexOf('/') < 0) {
            return text;
        }
        Matcher m = link.matcher(text);
        StringBuilder out = new StringBuilder(text.length() + 64);
        while (m.find()) {
            String replacement = m.group();
            if (needsCode(m.group(2), m.group(3))) {
                String code = found.get(key(instituteId, decode(m.group(2))));
                if (code == null) {
                    missing[0]++;
                } else {
                    String query = m.group(3);
                    replacement = m.group(1) + m.group(2)
                            + (query == null ? "?lc=" + code : query + (query.length() < 2 ? "" : query.contains("&amp;") ? "&amp;" : "&") + "lc=" + code);
                }
            }
            m.appendReplacement(out, Matcher.quoteReplacement(replacement));
        }
        m.appendTail(out);
        return out.toString();
    }

    // ── WhatsApp templates ───────────────────────────────────────────────────

    /** Parameters to send, with codes on the username slots of passwordless links. */
    public record WhatsAppParams(List<Map<String, Map<String, String>>> bodyParams,
                                 Map<String, String> buttonUrlParams) {
    }

    public WhatsAppParams stampWhatsApp(String instituteId, String templateName, String languageCode,
                                        List<Map<String, Map<String, String>>> bodyParams,
                                        Map<String, String> buttonUrlParams) {
        return stampWhatsApp(instituteId, templateName, languageCode, bodyParams, buttonUrlParams, username -> true);
    }

    /**
     * One message a chatbot sends to a contact, body parameters by position. Only the contact's own
     * link gets a code: the values may come from what the contact typed, so another learner's link
     * must never get one.
     *
     * @param userDetails what admin_core knows about the contact; without a username nothing is added
     */
    public List<String> stampOwnLinks(String instituteId, String templateName, String languageCode,
                                      List<String> bodyParams, Map<String, Object> userDetails) {
        if (bodyParams == null || bodyParams.isEmpty()) {
            return bodyParams;
        }
        String own = ownUsername(userDetails);
        Map<String, String> vars = new HashMap<>();
        for (int i = 0; i < bodyParams.size(); i++) {
            vars.put(String.valueOf(i + 1), bodyParams.get(i));
        }
        Map<String, String> sent = stampWhatsApp(instituteId, templateName, languageCode,
                List.of(Map.of("contact", vars)), null, own::equalsIgnoreCase).bodyParams().get(0).get("contact");
        List<String> out = new ArrayList<>(bodyParams.size());
        for (int i = 0; i < bodyParams.size(); i++) {
            out.add(sent.get(String.valueOf(i + 1)));
        }
        return out;
    }

    /** As {@link #stampOwnLinks}, for the value after a URL button's fixed part. */
    public String stampOwnButton(String instituteId, String templateName, String languageCode, String suffix,
                                 Map<String, Object> userDetails) {
        if (!StringUtils.hasText(suffix)) {
            return suffix;
        }
        return stampWhatsApp(instituteId, templateName, languageCode, List.of(Map.of("contact", new HashMap<>())),
                Map.of("contact", suffix), ownUsername(userDetails)::equalsIgnoreCase).buttonUrlParams().get("contact");
    }

    private static String ownUsername(Map<String, Object> userDetails) {
        if (userDetails == null) {
            return "";
        }
        Object username = userDetails.get("user") instanceof Map<?, ?> user ? user.get("username")
                : userDetails.get("username");
        return username == null ? "" : username.toString().trim();
    }

    private WhatsAppParams stampWhatsApp(String instituteId, String templateName, String languageCode,
                                         List<Map<String, Map<String, String>>> bodyParams,
                                         Map<String, String> buttonUrlParams, Predicate<String> mayHaveCode) {
        WhatsAppParams unchanged = new WhatsAppParams(bodyParams, buttonUrlParams);
        if (bodyParams == null || bodyParams.isEmpty() || !StringUtils.hasText(templateName)) {
            return unchanged;
        }
        try {
            // Which parameters are a bare username is known only from the template; a parameter that
            // holds the whole link is recognised by itself.
            Optional<NotificationTemplate> template = findTemplate(instituteId, templateName, languageCode);
            Set<String> bodySlots = template.map(t -> slots(t.getBodyText())).orElse(Set.of());
            boolean buttonSlot = template.map(t -> !slots(buttonUrls(t.getButtonsConfig())).isEmpty()).orElse(false);

            List<String> usernames = new ArrayList<>();
            for (Map<String, Map<String, String>> perPhone : bodyParams) {
                for (Map<String, String> vars : perPhone.values()) {
                    if (vars == null) continue;
                    vars.forEach((name, value) -> collectValue(value,
                            BUTTON_VAR.equals(name) ? buttonSlot : bodySlots.contains(name), BUTTON_VAR.equals(name), usernames));
                }
            }
            if (buttonUrlParams != null) {
                buttonUrlParams.values().forEach(value -> collectValue(value, buttonSlot, true, usernames));
            }
            if (usernames.isEmpty()) {
                return unchanged;
            }
            if (!onFor(instituteId)) {
                countWithoutCode(instituteId, "whatsapp", usernames.size(), "off");
                return unchanged;
            }
            usernames.removeIf(mayHaveCode.negate());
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
                    // The WATI path reads the button suffix from BUTTON_VAR.
                    vars.replaceAll((name, value) -> fillValue(instituteId, value,
                            BUTTON_VAR.equals(name) ? buttonSlot : bodySlots.contains(name), BUTTON_VAR.equals(name),
                            found, missing));
                    copy.put(e.getKey(), vars);
                }
                newBody.add(copy);
            }
            Map<String, String> newButtons = buttonUrlParams;
            if (buttonUrlParams != null) {
                newButtons = new HashMap<>(buttonUrlParams);
                newButtons.replaceAll((phone, value) -> fillValue(instituteId, value, buttonSlot, true, found, missing));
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

    /** @param usernameSlot the template puts this value where the username of a link goes */
    private static void collectValue(String value, boolean usernameSlot, boolean button, List<String> usernames) {
        if (usernameSlot && needsCode(value, null)) {
            usernames.add(decode(value.trim()));
            return;
        }
        collect(ROUTE_LINK, value, usernames);
        if (button) collect(ROUTE_SUFFIX, value, usernames);
    }

    private static String fillValue(String instituteId, String value, boolean usernameSlot, boolean button,
                                    Map<String, String> found, int[] missing) {
        if (usernameSlot && needsCode(value, null)) {
            return withCode(instituteId, value.trim(), found, missing);
        }
        String out = fill(ROUTE_LINK, instituteId, value, found, missing);
        return button ? fill(ROUTE_SUFFIX, instituteId, out, found, missing) : out;
    }

    private static String withCode(String instituteId, String username, Map<String, String> found, int[] missing) {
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
        if (found.isEmpty()) {
            // Templates synced from WATI have no language; the link is the same in every language.
            found = templateRepository.findByInstituteIdAndName(instituteId, name).stream().findFirst();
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
