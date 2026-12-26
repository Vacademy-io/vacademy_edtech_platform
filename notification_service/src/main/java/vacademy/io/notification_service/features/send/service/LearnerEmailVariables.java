package vacademy.io.notification_service.features.send.service;

import com.fasterxml.jackson.databind.JsonNode;
import vacademy.io.notification_service.features.send.dto.UnifiedSendRequest;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * A learner's email variables, filled the way the admin app fills them for a bulk email
 * (bulkEmailService.createStudentPlaceholders over studentDataEnrichmentService's record), so a send
 * built here reads the same as one where the browser listed every recipient.
 *
 * <p>The app sends what is the same for everyone (institute details, today's date in the admin's own
 * format, the fixed defaults) as {@code sharedVariables}; this adds what comes from the learner's row.
 */
final class LearnerEmailVariables {

    private static final String DEFAULT_DATE_PATTERN = "d/M/yyyy";

    private LearnerEmailVariables() {
    }

    /** The recipient for a learner row; with no row (not in the institute any more) a recipient with no address. */
    static UnifiedSendRequest.Recipient recipient(String userId, JsonNode row, UnifiedSendRequest.LearnerRecipients learners) {
        if (row == null || row.isNull() || row.isMissingNode()) {
            return UnifiedSendRequest.Recipient.builder().userId(userId).variables(Map.of()).build();
        }
        return UnifiedSendRequest.Recipient.builder()
                .email(text(row, "email"))
                .userId(userId)
                .variables(variables(row, learners))
                .build();
    }

    static Map<String, String> variables(JsonNode row, UnifiedSendRequest.LearnerRecipients learners) {
        String userId = text(row, "user_id");
        String fullName = text(row, "full_name");
        String email = text(row, "email");

        // A message with no {{variables}}: the app sends name and email only.
        if (Boolean.TRUE.equals(learners.getMinimalVariables())) {
            String name = or(fullName, text(row, "name"), "Student");
            Map<String, String> minimal = new LinkedHashMap<>();
            minimal.put("name", name);
            minimal.put("student_name", name);
            minimal.put("email", or(email, ""));
            minimal.put("student_email", or(email, ""));
            return minimal;
        }

        Map<String, String> vars = new LinkedHashMap<>();
        if (learners.getSharedVariables() != null) {
            learners.getSharedVariables().forEach((key, value) -> {
                if (key != null && value != null) vars.put(key, value);
            });
        }

        // The enrichment record, copied key by key when not null.
        String mobile = text(row, "mobile_number");
        String username = text(row, "username");
        String createdAt = text(row, "created_at");
        String enrollmentNumber = or(text(row, "institute_enrollment_id"), userId);
        String uniqueLink = or(learners.getStudentLinkBase(), "") + "/student/login?ref="
                + (userId == null ? "undefined" : userId);
        putIfNotNull(vars, "user_id", userId);
        putIfNotNull(vars, "full_name", fullName);
        putIfNotNull(vars, "email", email);
        putIfNotNull(vars, "mobile_number", mobile);
        putIfNotNull(vars, "username", username);
        putIfNotNull(vars, "created_at", createdAt);
        putIfNotNull(vars, "enrollment_number", enrollmentNumber);
        vars.put("student_unique_link", uniqueLink);

        // The common placeholders, always set.
        String name = or(fullName, "");
        vars.put("name", name);
        vars.put("student_name", name);
        String[] words = name.split(" ", -1);
        vars.put("first_name", words[0]);
        vars.put("last_name", words.length > 1 ? String.join(" ", java.util.Arrays.copyOfRange(words, 1, words.length)) : "");
        vars.put("email", or(email, ""));
        vars.put("student_email", or(email, ""));
        vars.put("mobile_number", or(mobile, ""));
        vars.put("student_phone", or(mobile, ""));
        vars.put("student_id", or(userId, ""));
        vars.put("enrollment_number", or(enrollmentNumber, userId, ""));
        vars.put("username", or(username, email, ""));
        vars.put("registration_date", isTruthy(createdAt)
                ? localDate(createdAt, learners.getDatePattern(), learners.getTimeZone()) : "");
        vars.put("student_unique_link", uniqueLink);
        return vars;
    }

    /**
     * {@code new Date(createdAt).toLocaleDateString()} in the admin's browser: the date in their time
     * zone, in their date format. "Invalid Date" when it cannot be read, as the browser shows it.
     */
    static String localDate(String createdAt, String pattern, String timeZone) {
        Instant instant;
        try {
            instant = OffsetDateTime.parse(createdAt).toInstant();
        } catch (Exception notOffset) {
            try {
                instant = Instant.parse(createdAt);
            } catch (Exception notInstant) {
                return "Invalid Date";
            }
        }
        ZoneId zone;
        try {
            zone = timeZone == null || timeZone.isBlank() ? ZoneOffset.UTC : ZoneId.of(timeZone);
        } catch (Exception e) {
            zone = ZoneOffset.UTC;
        }
        DateTimeFormatter format;
        try {
            format = DateTimeFormatter.ofPattern(pattern == null || pattern.isBlank() ? DEFAULT_DATE_PATTERN : pattern);
        } catch (Exception e) {
            format = DateTimeFormatter.ofPattern(DEFAULT_DATE_PATTERN);
        }
        return instant.atZone(zone).format(format);
    }

    /** A field's text, or null when it is missing or null (as undefined/null in the app). */
    private static String text(JsonNode row, String field) {
        JsonNode value = row.get(field);
        return value == null || value.isNull() || value.isMissingNode() ? null : value.asText();
    }

    private static void putIfNotNull(Map<String, String> vars, String key, String value) {
        if (value != null) vars.put(key, value);
    }

    /** JavaScript's {@code a || b || ...}: the first value that is neither null nor empty, else the last. */
    private static String or(String... values) {
        for (int i = 0; i < values.length - 1; i++) {
            if (isTruthy(values[i])) return values[i];
        }
        return values[values.length - 1];
    }

    private static boolean isTruthy(String value) {
        return value != null && !value.isEmpty();
    }
}
