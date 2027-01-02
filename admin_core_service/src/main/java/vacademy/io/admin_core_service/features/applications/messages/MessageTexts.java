package vacademy.io.admin_core_service.features.applications.messages;

import org.springframework.util.StringUtils;
import org.springframework.web.util.HtmlUtils;
import vacademy.io.common.exceptions.InvalidRequestException;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** The words staff write, with blanks such as {{name}} that are filled in for each family. */
final class MessageTexts {

    /** What may stand in a blank, with the example WhatsApp reviews the wording with. */
    static final Map<String, String> BLANKS = new TreeMap<>(Map.of(
            "name", "Asha", "course", "B.Com", "intake", "Admissions 2027", "institute", "Example Institute",
            "last_date", "30 June 2027", "step", "Documents", "link", "https://learner.example.com/apply/sample"));

    static final int MAX_BODY = 900;
    static final int MAX_SUBJECT = 150;
    private static final Pattern BLANK = Pattern.compile("\\{\\{\\s*([a-z_]+)\\s*}}");
    private static final Pattern TOGETHER = Pattern.compile("}}\\s*\\{\\{");

    private MessageTexts() {
    }

    static void check(Moment moment, String subject, String body, boolean whatsapp) {
        if (!StringUtils.hasText(subject) || subject.length() > MAX_SUBJECT) {
            throw new InvalidRequestException("Give every message a subject of at most " + MAX_SUBJECT + " letters");
        }
        if (!StringUtils.hasText(body) || body.length() > MAX_BODY) {
            throw new InvalidRequestException("\"" + subject + "\": write a message of at most " + MAX_BODY + " letters");
        }
        Set<String> known = BLANKS.keySet();
        for (String blank : blanks(subject + " " + body)) {
            if (!known.contains(blank)) throw new InvalidRequestException("\"" + subject + "\": {{" + blank + "}} is not something we can fill in");
        }
        if (moment == Moment.INVITE && !blanks(body).contains("link")) {
            throw new InvalidRequestException("\"" + subject + "\": add {{link}}, so that the family can apply");
        }
        String text = body.trim();
        if (whatsapp && (text.startsWith("{{") || text.endsWith("}}") || TOGETHER.matcher(text).find())) {
            throw new InvalidRequestException("\"" + subject + "\": WhatsApp needs some words before, after and between the filled-in parts");
        }
    }

    /** In the order they first appear. */
    static List<String> blanks(String text) {
        List<String> out = new ArrayList<>();
        Matcher m = BLANK.matcher(text);
        while (m.find()) if (!out.contains(m.group(1))) out.add(m.group(1));
        return out;
    }

    /** {{name}} as WhatsApp wants it, {{1}}. */
    static String numbered(String body) {
        List<String> names = blanks(body);
        return BLANK.matcher(body.trim()).replaceAll(m -> "{{" + (names.indexOf(m.group(1)) + 1) + "}}");
    }

    static String fill(String text, Map<String, String> values) {
        return BLANK.matcher(text).replaceAll(m -> Matcher.quoteReplacement(values.getOrDefault(m.group(1), "")));
    }

    static String html(String body, Map<String, String> values) {
        String link = text(values.getOrDefault("link", ""));
        Map<String, String> safe = new TreeMap<>();
        values.forEach((k, v) -> safe.put(k, text(v)));
        safe.put("link", "<a href=\"" + link + "\">" + link + "</a>");
        return "<p>" + fill(text(body), safe).replace("\r", "").replace("\n\n", "</p><p>").replace("\n", "<br>") + "</p>";
    }

    /** The same words always have the same name, and changed words a new one: the approved wording keeps going meanwhile. */
    static String templateName(String language, String category, String body) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256")
                    .digest((language + "|" + category + "|" + body.trim()).getBytes(StandardCharsets.UTF_8));
            return "admission_" + HexFormat.of().formatHex(hash, 0, 8);
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String text(String raw) {
        return HtmlUtils.htmlEscape(raw == null ? "" : raw, "UTF-8");
    }
}
