package vacademy.io.admin_core_service.features.workflow.util;

import com.fasterxml.jackson.core.JsonGenerator;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.JsonToken;
import com.fasterxml.jackson.databind.JsonMappingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.util.TokenBuffer;
import vacademy.io.common.auth.dto.UserDTO;

import java.io.IOException;
import java.io.StringWriter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * What the log of an automation shows of the values its steps work with: all of them except passwords.
 * {@link #MASK} stands in place of a password at every level of maps, lists and objects.
 *
 * <p>A value is a password when its name says so, see {@link #isPassword}. The values of a WhatsApp
 * template have no such name: they are numbered, stand in a list, or stand under "text" as a provider
 * writes them. Such a value is a password too when it equals one that the same entry holds under its name.
 * A text of an entry can quote fields with their names, see {@link #text}.
 */
public final class LoggedValues {

    public static final String MASK = "[REDACTED]";

    /** The first word of the name of a meeting's password. */
    private static final Set<String> OF_A_MEETING =
            Set.of("live", "class", "meeting", "webinar", "zoom", "session", "room");

    private static final Set<String> AS_LAST_WORD = Set.of("passwd", "passcode", "pass");

    /** zoompassword, liveclasspassword: the same without anything between the words. */
    private static final Pattern RUN_TOGETHER =
            Pattern.compile("(?:live|zoom)?(?:live|class|meeting|webinar|zoom|session|room)");

    private static final Pattern PASS_OR_PWD = Pattern.compile("pass|pwd", Pattern.CASE_INSENSITIVE);
    private static final Pattern BETWEEN_WORDS = Pattern.compile("[^A-Za-z]+|(?<=[a-z])(?=[A-Z])");
    private static final Pattern NUMBER = Pattern.compile("[0-9]{1,3}");

    /** A provider writes a value of a template as {"type": "text", "text": the value}. */
    private static final String IN_A_PROVIDERS_FORM = "text";

    /** The text of a failed web request has &lt;EOL&gt; in place of each end of a line of the answer. */
    private static final String BLANKS = "(?:\\s|<EOL>){0,64}+";

    /**
     * In a text: the name of a field between quotes with ":", "=" or "=>" behind it. The quotes can have
     * backslashes before them, as they do where JSON stands inside a text of JSON: up to seven, which is
     * three texts deep. An address between quotes is not such a name.
     */
    private static final Pattern QUOTED_NAME = Pattern.compile(
            "(\\\\{0,7})([\"'])([A-Za-z0-9_ .\\[\\]-]{1,64}+)\\1\\2" + BLANKS + "(?::|=>?)" + BLANKS);

    /** What a value without quotes ends at, besides a blank. */
    private static final String AFTER_A_WORD = ",;&}])\"'<\\";
    private static final Set<String> NOT_A_PASSWORD = Set.of("", "null", "true", "false");

    /** How many of the errors behind an error are read for a log line. */
    private static final int CAUSES_READ = 8;

    private LoggedValues() {
    }

    /**
     * Whether a field called {@code name} holds the password of an account: password, user_password,
     * userPassword, login_pwd and other names that end that way, and names whose last word is passwd,
     * passcode or pass. The password of a live class or a meeting is not one of them: its name starts with a
     * word for it, as live_class_password and zoom_password do. notification_service goes by the same names
     * (its class PasswordTags).
     */
    public static boolean isPassword(String name) {
        if (name == null || !PASS_OR_PWD.matcher(name).find()) return false;
        List<String> words = BETWEEN_WORDS.splitAsStream(name).filter(word -> !word.isEmpty())
                .map(word -> word.toLowerCase(Locale.ROOT)).toList();
        String letters = String.join("", words);
        String last = words.get(words.size() - 1);
        String ending = letters.endsWith("password") ? "password" : letters.endsWith("pwd") ? "pwd"
                : AS_LAST_WORD.contains(last) ? last : null;
        return ending != null && !OF_A_MEETING.contains(words.get(0))
                && !RUN_TOGETHER.matcher(letters.substring(0, letters.length() - ending.length())).matches();
    }

    /** {@code value} as {@code mapper} writes it, with the mask in place of passwords. */
    public static String json(ObjectMapper mapper, Object value) throws JsonProcessingException {
        try (TokenBuffer values = new TokenBuffer(mapper, false)) {
            mapper.writeValue(values, value);
            StringWriter text = new StringWriter();
            try (JsonGenerator to = mapper.createGenerator(text)) {
                copy(values, to);
            }
            return text.toString();
        } catch (JsonProcessingException e) {
            throw e;
        } catch (IOException e) {
            throw JsonMappingException.fromUnexpectedIOE(e);
        } catch (StackOverflowError e) {
            throw new JsonMappingException(null, "A map or a list holds itself", e);
        }
    }

    /** A stored entry, read for the screen: one stored with a password in it shows the mask as well. */
    public static JsonNode read(ObjectMapper mapper, String stored) throws JsonProcessingException {
        return mapper.readTree(json(mapper, mapper.readTree(stored)));
    }

    /**
     * {@code answer}, made of maps and lists as JSON is read, with the mask in place of passwords. JSON is
     * read up to a thousand levels deep, so a level takes no more of the stack than one call.
     */
    public static Object withoutPasswords(Object answer) {
        if (answer instanceof Map<?, ?> map) {
            Map<Object, Object> shown = new LinkedHashMap<>();
            for (Map.Entry<?, ?> field : map.entrySet()) {
                Object value = field.getValue();
                boolean hidden = isPassword(String.valueOf(field.getKey())) && value != null && !(value instanceof Boolean);
                shown.put(field.getKey(), hidden ? MASK : withoutPasswords(value));
            }
            return shown;
        }
        if (answer instanceof List<?> list) {
            List<Object> shown = new ArrayList<>(list.size());
            for (Object value : list) shown.add(withoutPasswords(value));
            return shown;
        }
        return answer;
    }

    /** For a log line: whom an item is about and what its fields are called, not what they hold. */
    public static String about(Object item) {
        if (item instanceof UserDTO user) return "id=" + user.getId();
        if (!(item instanceof Map<?, ?> fields)) return item == null ? "null" : item.getClass().getSimpleName();
        Object id = Stream.of("userId", "user_id", "id").map(fields::get).filter(Objects::nonNull).findFirst()
                .orElse(null);
        return "id=" + id + ", fields=" + fields.keySet();
    }

    /**
     * A text that quotes an answer, as the text of a web request that failed does, with the mask in place
     * of the value behind each quoted password name: "password":"..." as JSON writes it, the same with
     * backslashes where it stands inside another text, and 'pwd' => '...'. A map or a list under that name
     * is masked whole; null, true and false stay. A text that names no password is returned as it is. The
     * text is read once from front to back, so the time goes with its length.
     */
    public static String text(String quoting) {
        if (quoting == null || !PASS_OR_PWD.matcher(quoting).find()) return quoting;
        StringBuilder shown = new StringBuilder();
        Matcher name = QUOTED_NAME.matcher(quoting);
        int written = 0;
        int at = 0;
        while (name.find(at)) {
            at = name.end();
            if (!isPassword(name.group(3))) continue;
            int end = endOfValue(quoting, at, name.group(1).length());
            if (end == at) continue;
            String quote = name.group(1) + name.group(2);
            shown.append(quoting, written, at).append(quote).append(MASK).append(quote);
            written = at = end;
        }
        return written == 0 ? quoting : shown.append(quoting, written, quoting.length()).toString();
    }

    /**
     * {@code error} for a log line that prints it with its stack. An error whose text names no password is
     * the one printed. For any other the line gets a stand-in: it names the class of the error, says its
     * text with the mask and has its stack, and so for the errors behind it.
     */
    public static Throwable printed(Throwable error) {
        return printed(error, 0);
    }

    private static Throwable printed(Throwable error, int behind) {
        if (error == null || behind == CAUSES_READ) return error;
        Throwable cause = printed(error.getCause(), behind + 1);
        String text = text(error.getMessage());
        if (cause == error.getCause() && Objects.equals(text, error.getMessage())) return error;
        Throwable standIn = new RuntimeException(error.getClass().getName() + ": " + text, cause);
        standIn.setStackTrace(error.getStackTrace());
        return standIn;
    }

    /**
     * Where the value that starts at {@code at} ends: behind the quote that closes it, behind the bracket
     * that closes a map or a list, or at the end of a word or a number. A value that is not closed goes on
     * to the end of the text. {@code at} itself for no value, null, true and false.
     */
    private static int endOfValue(String text, int at, int level) {
        int quote = at;
        while (quote < text.length() && quote - at < 7 && text.charAt(quote) == '\\') quote++;
        if (quote < text.length() && isQuote(text.charAt(quote))) return behindQuoted(text, quote, quote - at);
        if (at < text.length() && (text.charAt(at) == '{' || text.charAt(at) == '[')) {
            int open = 0;
            for (int i = at; i < text.length(); i++) {
                char c = text.charAt(i);
                if (c == '{' || c == '[') {
                    open++;
                } else if (c == '}' || c == ']') {
                    if (--open == 0) return i + 1;
                } else if (isQuote(c)) {
                    i = behindQuoted(text, i, level) - 1;
                }
            }
            return text.length();
        }
        int end = at;
        while (end < text.length() && AFTER_A_WORD.indexOf(text.charAt(end)) < 0
                && !Character.isWhitespace(text.charAt(end))) {
            end++;
        }
        return NOT_A_PASSWORD.contains(text.substring(at, end)) ? at : end;
    }

    /**
     * Behind the quote that closes what the quote at {@code open} opens. That quote has {@code level}
     * backslashes before it; a quote inside has more, and each backslash inside is written as twice as many
     * as that.
     */
    private static int behindQuoted(String text, int open, int level) {
        char quote = text.charAt(open);
        for (int i = text.indexOf(quote, open + 1); i >= 0; i = text.indexOf(quote, i + 1)) {
            int backslashes = 0;
            while (i - backslashes - 1 > open && text.charAt(i - backslashes - 1) == '\\') backslashes++;
            if (backslashes % (2 * (level + 1)) == level) return i + 1;
        }
        return text.length();
    }

    private static boolean isQuote(char c) {
        return c == '"' || c == '\'';
    }

    private static void copy(TokenBuffer values, JsonGenerator to) throws IOException {
        // The people of a list all have the same fields, so each name is looked at once.
        Map<String, Boolean> names = new HashMap<>();
        Predicate<String> isPassword = name -> names.computeIfAbsent(name, LoggedValues::isPassword);
        Set<String> passwords = passwordsIn(values, isPassword);
        JsonParser from = values.asParser();
        while (from.nextToken() != null) {
            if (from.currentToken() == JsonToken.VALUE_STRING && from.getParsingContext().inArray()
                    && passwords.contains(from.getText())) {
                to.writeString(MASK);
                continue;
            }
            write(from, to);
            if (from.currentToken() != JsonToken.FIELD_NAME) continue;
            String name = from.currentName();
            JsonToken value = from.nextToken();
            boolean hidden = isPassword.test(name) ? canBeAPassword(value)
                    : value == JsonToken.VALUE_STRING && passwords.contains(from.getText())
                            && (NUMBER.matcher(name).matches() || IN_A_PROVIDERS_FORM.equals(name));
            if (hidden) {
                from.skipChildren();
                to.writeString(MASK);
            } else {
                write(from, to);
            }
        }
    }

    /** What {@code from} stands at, a text as {@link #text} shows it. */
    private static void write(JsonParser from, JsonGenerator to) throws IOException {
        if (from.currentToken() == JsonToken.VALUE_STRING) {
            String text = from.getText();
            String shown = text(text);
            if (!shown.equals(text)) {
                to.writeString(shown);
                return;
            }
        }
        to.copyCurrentEvent(from);
    }

    /** The passwords that stand under their own name. */
    private static Set<String> passwordsIn(TokenBuffer values, Predicate<String> isPassword) throws IOException {
        Set<String> found = new HashSet<>();
        JsonParser each = values.asParser();
        while (each.nextToken() != null) {
            if (each.currentToken() != JsonToken.FIELD_NAME || !isPassword.test(each.currentName())) continue;
            JsonToken value = each.nextToken();
            // Bytes and a value written as it is have no text.
            String text = value.isScalarValue() && canBeAPassword(value) ? each.getText() : null;
            if (text != null && !text.isBlank()) found.add(text);
        }
        return found;
    }

    /** No value, yes and no are not passwords: "password": null, "autoGeneratePassword": true. */
    private static boolean canBeAPassword(JsonToken value) {
        return value != JsonToken.VALUE_NULL && !value.isBoolean();
    }
}
