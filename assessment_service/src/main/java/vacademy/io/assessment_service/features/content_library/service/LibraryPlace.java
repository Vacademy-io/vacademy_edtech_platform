package vacademy.io.assessment_service.features.content_library.service;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * What the place of an item in the topic tree says about it. Boards are filed as
 * "NCERT › Class 10 › Science › Electricity"; everything else as "STEM › Physics › Motion".
 *
 * @param name  the topic itself
 * @param above the topics over it, as one text
 * @param topic the chapter, null for a place that is only a board, a class or a subject
 */
public record LibraryPlace(String path, String name, String above, String board, String classNumber, String subject, String topic) {

    private static final Pattern CLASS = Pattern.compile("^Class (\\d{1,2})$", Pattern.CASE_INSENSITIVE);
    /** "Biology (Hindi medium)" is Biology; the language is a tag of its own. */
    private static final Pattern NOTE = Pattern.compile("\\s*\\([^)]*\\)\\s*$");

    public static LibraryPlace of(String path) {
        String[] parts = path.split(" › ");
        int n = parts.length;
        String number = null;
        if (n > 1) {
            Matcher m = CLASS.matcher(parts[1].trim());
            if (m.matches()) number = m.group(1);
        }
        // NIOS is split into two stages instead of classes.
        int at = number != null || "NIOS".equals(parts[0]) ? 2 : 1;
        String subject = n > at ? NOTE.matcher(parts[at]).replaceAll("").trim() : null;
        String topic = n > at + 1 ? parts[n - 1].trim() : null;
        String above = n > 1 ? path.substring(0, path.lastIndexOf(" › ")).replace(" › ", " ") : "";
        return new LibraryPlace(path, parts[n - 1].trim(), above, parts[0], number, subject, topic);
    }
}
