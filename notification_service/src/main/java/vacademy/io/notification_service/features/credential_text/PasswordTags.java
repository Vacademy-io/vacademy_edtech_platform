package vacademy.io.notification_service.features.credential_text;

import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Which merge tags and variables hold the password of an account: {{password}}, {{user_password}},
 * {{your_password}}, {{guardian_password}}, {{userPassword}} and other names that end that way. The
 * password of a live class or a meeting is not one of them.
 */
final class PasswordTags {

    private static final Pattern TAG = Pattern.compile("\\{\\{([^{}]+)}}");
    private static final Pattern NOT_A_LETTER = Pattern.compile("[^a-z]");
    private static final Pattern OF_A_MEETING = Pattern.compile("live|class|meeting|webinar|zoom|session|room");

    private PasswordTags() {
    }

    static boolean isPassword(String name) {
        if (name == null) return false;
        String letters = NOT_A_LETTER.matcher(name.toLowerCase(Locale.ROOT)).replaceAll("");
        return (letters.endsWith("password") || letters.endsWith("pwd")) && !OF_A_MEETING.matcher(letters).find();
    }

    /** Whether {@code template}, with its tags not filled in yet, asks for a password. */
    static boolean usedIn(String template) {
        if (template == null || !template.contains("{{")) return false;
        Matcher tag = TAG.matcher(template);
        while (tag.find()) {
            if (isPassword(tag.group(1))) return true;
        }
        return false;
    }

    /** Whether one of the {@code variables} is a password that {@code text} shows, as a word of its own. */
    static boolean shownIn(String text, Map<String, String> variables) {
        if (text == null || variables == null) return false;
        return variables.entrySet().stream().anyMatch(v -> v.getValue() != null && !v.getValue().isBlank()
                && isPassword(v.getKey()) && showsWord(text, v.getValue()));
    }

    private static boolean showsWord(String text, String word) {
        for (int at = text.indexOf(word); at >= 0; at = text.indexOf(word, at + 1)) {
            int end = at + word.length();
            boolean starts = at == 0 || !Character.isLetterOrDigit(text.charAt(at - 1));
            if (starts && (end == text.length() || !Character.isLetterOrDigit(text.charAt(end)))) return true;
        }
        return false;
    }
}
