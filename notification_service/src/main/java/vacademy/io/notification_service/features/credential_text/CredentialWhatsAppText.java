package vacademy.io.notification_service.features.credential_text;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import vacademy.io.notification_service.features.chatbot_flow.entity.NotificationTemplate;
import vacademy.io.notification_service.features.chatbot_flow.repository.NotificationTemplateRepository;
import vacademy.io.notification_service.features.notification_log.MessageOriginPayload;
import vacademy.io.notification_service.features.webhook.dto.UnifiedWebhookEvent;

import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * {@code credential-messages.whatsapp-text} (env CREDENTIAL_WHATSAPP_TEXT): what the message history
 * keeps of a WhatsApp message that tells a person their password.
 * <ul>
 *   <li>{@code keep} (default, and any other value): the message as it was sent.</li>
 *   <li>{@code drop}: the message with {@link #MARK} in place of the password; and {@link #NOTE} for
 *       a message of ours that the provider reports back with its text filled in.</li>
 * </ul>
 * The message that goes out is the same with either value. With {@code drop} a send, and an event with
 * the text of a message of ours, cost one lookup of the template by institute and name.
 *
 * <p>A message written by hand (a reply from the inbox, a caption, a chatbot's own text) has no template
 * to say where its password is: {@link #typedWithoutPasswords} goes by the word for a password and the
 * sign after it.
 */
@Slf4j
@Component
public class CredentialWhatsAppText {

    /** Stands in place of a password. A message that holds it is not sent again. */
    public static final String MARK = "[password not kept]";

    /** Stands in place of the text of a message the provider reports back. */
    public static final String NOTE = "This message contained login details. Its text is not kept.";

    private static final Pattern SLOT = Pattern.compile("\\{\\{\\s*([^{}]+?)\\s*}}");

    /**
     * The slots a template text calls the password: "Password: {{2}}", "password for {{1}} is *{{2}}*".
     * One label can stand before several slots, as in "Username / Password: {{1}} / {{2}}": the label
     * counts for the whole run of slots that have only signs and spaces between them.
     */
    private static final Pattern LABELLED_SLOTS = Pattern.compile(
            "\\bpass\\s?words?\\b(?:[^\\n.?!]{0,60}?\\b(?:is|to)\\b)??[^\\w.?!]{0,12}"
                    + "((?:\\{\\{[^{}]+?}}[^\\w{}.?!]{0,12})+)",
            Pattern.CASE_INSENSITIVE);

    private static final Pattern PASSWORD_WORD = Pattern.compile("\\bpass\\s?word\\b", Pattern.CASE_INSENSITIVE);

    /** The words for a password that a value can be, when a template takes its labels as values. */
    private static final List<String> LABEL_WORDS =
            Stream.concat(PasswordLabel.WORDS.stream(), Stream.of("pass word")).toList();

    /** Stands for a label in the text of a template, in the place of the slot the label was sent in. */
    private static final String THE_WORD = " password ";

    /** A longer value is a text, not a label. */
    private static final int LONGEST_LABEL = 40;

    /** "Your new password": the words a label can have before the one for the password. */
    private static final int MOST_WORDS_BEFORE_A_LABEL = 2;

    private static final Pattern SPACES = Pattern.compile("[\\s\\u00a0\\u202f]+");

    private static final Pattern NUMBER = Pattern.compile("[0-9]{1,3}");

    /** Whom a message is for, among the values of its template. */
    private static final Set<String> USER_ID = Set.of("userId", "user_id");

    /** A shorter password is only recognised as a whole value, not inside a longer one. */
    private static final int SHORTEST_INSIDE_A_TEXT = 4;

    private static final ObjectMapper JSON = new ObjectMapper();

    /** The word for a password in a message written by hand. */
    private static final String TYPED_LABEL = "(?:pass ?word|passwd|pwd)";

    /** What is not a password after its label: the mark itself, and a web address. */
    private static final String NOT_A_VALUE = "(?!\\[password not kept\\]|https?://|www\\.)";

    /** "Password: Abc@123", "pwd = x1", "*Password:* *Abc@123*": label, sign and value on one line. */
    private static final Pattern TYPED_ON_ONE_LINE = Pattern.compile(
            "(" + TYPED_LABEL + "[ \\t*_~]{0,4}(?::|=| - )[*_~]{0,3}[ \\t\\u00a0]*[*_~]{0,3})"
                    + NOT_A_VALUE + "[^\\s\\u00a0:=/*_~]\\S*",
            Pattern.CASE_INSENSITIVE);

    /** The label alone on its line, and the value as the only word of the next line. */
    private static final Pattern TYPED_ON_THE_NEXT_LINE = Pattern.compile(
            "(" + TYPED_LABEL + "[ \\t*_~]{0,4}(?::|=| - )[ \\t\\u00a0*_~]*\\r?\\n[ \\t]*[*_~]{0,3})"
                    + NOT_A_VALUE + "[^\\s\\u00a0:=/*_~]\\S*(?=[ \\t\\r]*(?:\\n|$))",
            Pattern.CASE_INSENSITIVE);

    /** After "is" a value counts only with a digit or a sign in it, and four characters or longer. */
    private static final String LOOKS_LIKE_ONE = "(?=\\S*[0-9@#$%^&+!])[^\\s\\u00a0:=/*_~]\\S{3,}";

    /**
     * "your password is Abc@123", "password for ravi is: Abc@123". "Your password is wrong" stays as
     * written: the value has to look like one.
     */
    private static final Pattern TYPED_AFTER_IS = Pattern.compile(
            "(\\b" + TYPED_LABEL + "(?: for \\S{1,60})? is\\b[ \\t\\u00a0]*[:=-]?[ \\t\\u00a0]*[*_~]{0,3})"
                    + NOT_A_VALUE + LOOKS_LIKE_ONE,
            Pattern.CASE_INSENSITIVE);

    private final boolean drop;
    private final NotificationTemplateRepository templates;

    @Autowired
    public CredentialWhatsAppText(@Value("${credential-messages.whatsapp-text:keep}") String value,
            NotificationTemplateRepository templates) {
        this("drop".equals(value == null ? "" : value.trim().toLowerCase(Locale.ROOT)), templates);
        log.info("credential-messages.whatsapp-text={}", drop ? "drop" : "keep");
    }

    private CredentialWhatsAppText(boolean drop, NotificationTemplateRepository templates) {
        this.drop = drop;
        this.templates = templates;
    }

    /** For a service built without the switch. */
    public static CredentialWhatsAppText keeping() {
        return new CredentialWhatsAppText(false, null);
    }

    /**
     * A message written by hand, as the history keeps it: with {@link #MARK} in place of a password
     * that follows its label. The text itself with {@code keep}, and when it names no password. The
     * message that goes out is never this one.
     */
    public String typedWithoutPasswords(String text) {
        if (!drop || text == null || text.isEmpty()) return text;
        try {
            return markTyped(text);
        } catch (RuntimeException e) {
            // Keeping the row matters more than this: the text stays as written.
            log.warn("typed text left as written: {}", e.getClass().getSimpleName());
            return text;
        }
    }

    /**
     * {@code text} with {@link #MARK} in place of each password that follows its label. A text that
     * went through here gives itself back.
     */
    static String markTyped(String text) {
        String mark = "$1" + Matcher.quoteReplacement(MARK);
        String kept = TYPED_ON_ONE_LINE.matcher(text).replaceAll(mark);
        kept = TYPED_ON_THE_NEXT_LINE.matcher(kept).replaceAll(mark);
        return TYPED_AFTER_IS.matcher(kept).replaceAll(mark);
    }

    /** Whether a message is a stored one whose password was not kept, sent again. */
    public static boolean isMarked(Map<String, String> variables) {
        return variables != null
                && variables.values().stream().anyMatch(value -> value != null && value.contains(MARK));
    }

    /**
     * The passwords among the values of a template send, by phone: values under a name that means a
     * password, those the template itself puts in a password slot, and those that follow a value which
     * is itself the word for a password. Empty with {@code keep}.
     */
    public Map<String, Set<String>> passwordsIn(String instituteId, String templateName,
            List<Map<String, Map<String, String>>> bodyParams) {
        if (!drop) return Collections.emptyMap();
        List<NotificationTemplate> versions = templatesNamed(instituteId, templateName);
        Set<String> slots = passwordSlots(versions);
        Map<String, Set<String>> found = new HashMap<>();
        for (Map<String, Map<String, String>> recipient : bodyParams) {
            recipient.forEach((phone, params) -> {
                if (params == null) return;
                Set<String> afterALabel = slotsAfterALabel(versions, params);
                params.forEach((name, value) -> {
                    if ((slots.contains(name) || afterALabel.contains(name) || PasswordTags.isPassword(name))
                            && isAPassword(value)) {
                        found.computeIfAbsent(phone, p -> new HashSet<>()).add(value);
                    }
                });
            });
        }
        return found;
    }

    /**
     * A template message in the provider's own form, as an automation hands it over, with {@link #MARK}
     * in place of each password; {@code message} itself when it has none.
     */
    public Map<String, Object> withoutPasswords(String instituteId, Map<String, Object> message) {
        if (!drop || message == null) return message;
        ObjectNode kept = JSON.valueToTree(message);
        JsonNode template = kept.path("template");
        Map<String, String> params = new LinkedHashMap<>();
        for (JsonNode component : template.path("components")) {
            if (!"body".equalsIgnoreCase(component.path("type").asText())) continue;
            for (JsonNode param : component.path("parameters")) {
                params.put(String.valueOf(params.size() + 1), param.path("text").asText());
            }
        }
        Set<String> passwords = passwordsIn(instituteId, template.path("name").asText(null),
                List.of(Map.of("", params))).get("");
        if (passwords == null) return message;
        for (JsonNode param : template.findParents("text")) {
            ((ObjectNode) param).put("text", without(passwords, param.path("text").asText()));
        }
        return JSON.convertValue(kept, new TypeReference<LinkedHashMap<String, Object>>() { });
    }

    /**
     * {@code params} with {@link #MARK} in place of each password; {@code params} itself when there is
     * none. The ids of the person and of the sender stay whole.
     */
    public static Map<String, String> without(Set<String> passwords, Map<String, String> params) {
        if (params == null || passwords == null || passwords.isEmpty()) return params;
        Map<String, String> kept = new LinkedHashMap<>();
        params.forEach((name, value) -> kept.put(name,
                USER_ID.contains(name) || MessageOriginPayload.isOrigin(name) ? value : without(passwords, value)));
        return kept;
    }

    public static String without(Set<String> passwords, String text) {
        if (text == null || passwords == null || passwords.isEmpty()) return text;
        if (passwords.contains(text)) return MARK;
        String inside = passwords.stream().filter(p -> p.length() >= SHORTEST_INSIDE_A_TEXT)
                .sorted(Comparator.comparingInt(String::length).reversed())
                .map(Pattern::quote).collect(Collectors.joining("|"));
        return inside.isEmpty() ? text : text.replaceAll(inside, Matcher.quoteReplacement(MARK));
    }

    /**
     * Puts {@link #NOTE} in place of the text of an event that is a message of ours about a login. The
     * provider sends that text filled in; the template on file says whether it holds a password, and
     * without one the word itself does. What a learner writes is never touched.
     */
    public void leaveOutOwnLogin(UnifiedWebhookEvent event, String instituteId) {
        String text = event.getMessageText();
        if (!drop || text == null || text.isBlank() || !isOurs(event)) return;
        List<NotificationTemplate> onFile = templatesNamed(instituteId, field(event, "templateName"));
        boolean login = onFile.isEmpty() ? PASSWORD_WORD.matcher(text).find() : !passwordSlots(onFile).isEmpty();
        if (!login) return;
        event.setMessageText(NOTE);
        event.setRawPayload(withoutText(event.getRawPayload(), text));
    }

    private static boolean isOurs(UnifiedWebhookEvent event) {
        return switch (event.getEventType()) {
            case SENT, DELIVERED, READ -> true;
            default -> {
                String kind = field(event, "eventType");
                yield kind != null && kind.startsWith("templateMessage");
            }
        };
    }

    /** The event without its text, and without anything nested in it, where the text can stand again. */
    private static Map<String, Object> withoutText(Map<String, Object> payload, String text) {
        if (payload == null) return null;
        Map<String, Object> kept = new LinkedHashMap<>();
        payload.forEach((name, value) -> {
            if (value instanceof Map || value instanceof Collection) return;
            kept.put(name, value instanceof String s && s.contains(text) ? NOTE : value);
        });
        return kept;
    }

    private static String field(UnifiedWebhookEvent event, String name) {
        Object value = event.getRawPayload() == null ? null : event.getRawPayload().get(name);
        return value instanceof String s && !s.isBlank() ? s.trim() : null;
    }

    private static boolean isAPassword(String value) {
        return value != null && !value.isBlank() && !value.startsWith("http://") && !value.startsWith("https://");
    }

    /** Every language version of a template; none when it is not on file or cannot be read. */
    private List<NotificationTemplate> templatesNamed(String instituteId, String name) {
        if (instituteId == null || name == null) return List.of();
        try {
            return templates.findByInstituteIdAndName(instituteId, name);
        } catch (Exception e) {
            return List.of();
        }
    }

    /** The slots that hold a password, by number and by name. */
    private static Set<String> passwordSlots(List<NotificationTemplate> versions) {
        Set<String> found = new HashSet<>();
        for (NotificationTemplate template : versions) {
            String text = template.getBodyText() == null ? "" : template.getBodyText();
            SLOT.matcher(text).results().map(slot -> slot.group(1)).filter(PasswordTags::isPassword)
                    .forEach(found::add);
            LABELLED_SLOTS.matcher(text).results().flatMap(run -> SLOT.matcher(run.group(1)).results())
                    .map(slot -> slot.group(1)).forEach(found::add);
            List<String> names = namesOf(template);
            for (int i = 0; i < names.size(); i++) {
                if (PasswordTags.isPassword(names.get(i)) || found.contains(names.get(i).trim())) {
                    found.add(String.valueOf(i + 1));
                }
            }
        }
        return found;
    }

    /**
     * The slots whose value follows one that is itself the word for a password. A template can take its
     * labels as values, "{{1}}: {{2}}" sent with "Password" and the password: the text on file is then
     * read with the word in the place of that slot, one such slot at a time. Without the text on file
     * the next numbered value is the one. A value that follows a label counts even when it reads like a
     * label itself: a password can be "Password@123".
     */
    private static Set<String> slotsAfterALabel(List<NotificationTemplate> versions, Map<String, String> params) {
        Set<String> labels = new HashSet<>();
        params.forEach((name, value) -> {
            if (name != null && isALabel(value)) labels.add(name.trim());
        });
        if (labels.isEmpty()) return Set.of();
        Set<String> found = new HashSet<>();
        boolean onFile = false;
        for (NotificationTemplate template : versions) {
            String text = template.getBodyText();
            if (text == null || !text.contains("{{")) continue;
            onFile = true;
            for (String label : labels) {
                String withTheWord = SLOT.matcher(text).replaceAll(slot ->
                        label.equals(slot.group(1)) ? THE_WORD : Matcher.quoteReplacement(slot.group()));
                LABELLED_SLOTS.matcher(withTheWord).results().flatMap(run -> SLOT.matcher(run.group(1)).results())
                        .map(slot -> slot.group(1)).forEach(found::add);
            }
        }
        if (!onFile) {
            for (String label : labels) {
                if (NUMBER.matcher(label).matches()) found.add(String.valueOf(Integer.parseInt(label) + 1));
            }
        }
        return found;
    }

    /**
     * Whether a value is only the word for a password: "Password", "*Password:*", "Your new password -".
     * What is not a letter does not count at its ends. The label of a meeting's password is not one,
     * and neither is a longer text about a password.
     */
    static boolean isALabel(String value) {
        if (value == null || value.length() > LONGEST_LABEL) return false;
        int from = 0;
        int to = value.length();
        while (from < to && !isPartOfAWord(value.charAt(from))) from++;
        while (to > from && !isPartOfAWord(value.charAt(to - 1))) to--;
        String words = SPACES.matcher(value.substring(from, to).toLowerCase(Locale.ROOT)).replaceAll(" ");
        for (String word : LABEL_WORDS) {
            if (!words.endsWith(word)) continue;
            String before = words.substring(0, words.length() - word.length());
            if (before.isEmpty()) return true;
            if (!before.endsWith(" ")) continue;
            String[] said = before.trim().split(" ");
            if (said.length <= MOST_WORDS_BEFORE_A_LABEL
                    && Arrays.stream(said).allMatch(PasswordLabel.BEFORE_THE_WORD::contains)) {
                return true;
            }
        }
        return false;
    }

    private static boolean isPartOfAWord(char c) {
        int type = Character.getType(c);
        return Character.isLetter(c) || type == Character.NON_SPACING_MARK
                || type == Character.COMBINING_SPACING_MARK;
    }

    /** What the numbered slots stand for, in order. A template stored without names has its samples. */
    private static List<String> namesOf(NotificationTemplate template) {
        String stored = template.getBodyVariableNames();
        if (stored == null || stored.isBlank()) stored = template.getBodySampleValues();
        if (stored == null || stored.isBlank()) return List.of();
        try {
            return List.of(JSON.readValue(stored, String[].class));
        } catch (Exception e) {
            return List.of();
        }
    }
}
