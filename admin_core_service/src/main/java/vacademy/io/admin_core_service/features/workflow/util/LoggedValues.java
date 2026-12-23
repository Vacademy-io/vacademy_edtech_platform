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
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * What the log of an automation shows of the values its steps work with: all of them except passwords.
 * {@link #MASK} stands in place of a password at every level of maps, lists and objects.
 *
 * <p>A value is a password when its name says so, see {@link #isPassword}. The values of a WhatsApp
 * template have no such name: they are numbered, stand in a list, or stand under "text" as a provider
 * writes them. Such a value is a password too when it equals one that the same entry holds under its name.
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
            to.copyCurrentEvent(from);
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
                to.copyCurrentEvent(from);
            }
        }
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
