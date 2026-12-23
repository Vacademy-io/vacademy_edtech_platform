package vacademy.io.notification_service.features.credential_text;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Which merge tags and variables hold the password of an account: {{password}}, {{user_password}},
 * {{your_password}}, {{guardian_password}}, {{userPassword}} and other names that end that way, and names
 * whose last word is passwd, passcode or pass. The password of a live class or a meeting is not one of
 * them: its name starts with a word for it, as {{live_class_password}} and {{zoom_password}} do.
 */
final class PasswordTags {

    /** The first word of the name of a meeting's password. */
    static final Set<String> OF_A_MEETING =
            Set.of("live", "class", "meeting", "webinar", "zoom", "session", "room");

    private static final Set<String> AS_LAST_WORD = Set.of("passwd", "passcode", "pass");

    /** {{zoompassword}}, {{liveclasspassword}}: the same without anything between the words. */
    private static final Pattern RUN_TOGETHER =
            Pattern.compile("(?:live|zoom)?(?:live|class|meeting|webinar|zoom|session|room)");

    private static final Pattern TAG = Pattern.compile("\\{\\{([^{}]+)}}");
    private static final Pattern PASS_OR_PWD = Pattern.compile("pass|pwd", Pattern.CASE_INSENSITIVE);
    private static final Pattern BETWEEN_WORDS = Pattern.compile("[^A-Za-z]+|(?<=[a-z])(?=[A-Z])");

    private PasswordTags() {
    }

    static boolean isPassword(String name) {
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
