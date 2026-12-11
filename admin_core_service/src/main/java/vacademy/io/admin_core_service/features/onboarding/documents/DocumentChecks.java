package vacademy.io.admin_core_service.features.onboarding.documents;

import org.springframework.util.StringUtils;
import vacademy.io.common.auth.dto.UserDTO;

import java.text.Normalizer;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * Compares what was read with the person's profile. Lenient on purpose: papers shorten names and
 * drop country codes, and a false alarm on every other paper teaches staff to ignore the flag.
 */
final class DocumentChecks {

    static final String SAME = "SAME";
    static final String DIFFERENT = "DIFFERENT";

    private DocumentChecks() {
    }

    static DocumentReading.Value compare(DocumentsStepConfig.Detail detail, String value, UserDTO person) {
        String onProfile = detail.getCompareWith() == null || person == null ? null : switch (detail.getCompareWith()) {
            case NAME -> person.getFullName();
            case PHONE -> person.getMobileNumber();
            case EMAIL -> person.getEmail();
            case DATE_OF_BIRTH -> person.getDateOfBirth() == null ? null
                    : birthDay(person.getDateOfBirth());
        };
        String match = null;
        if (StringUtils.hasText(value) && StringUtils.hasText(onProfile)) {
            Boolean same = switch (detail.getCompareWith()) {
                case NAME -> sameName(value, onProfile);
                case PHONE -> samePhone(value, onProfile);
                case EMAIL -> value.trim().equalsIgnoreCase(onProfile.trim());
                case DATE_OF_BIRTH -> sameDate(value, onProfile);
            };
            match = same == null ? null : same ? SAME : DIFFERENT;
        }
        return DocumentReading.Value.builder()
                .key(detail.getKey())
                .label(detail.getLabel())
                .value(Boolean.TRUE.equals(detail.getLastFourOnly()) ? lastFour(value) : value)
                .match(match)
                .onProfile(DIFFERENT.equals(match) ? onProfile : null)
                .build();
    }

    /** Null when the two are in different scripts: a Hindi and an English spelling say nothing. */
    static Boolean sameName(String a, String b) {
        List<String> left = words(a);
        List<String> right = words(b);
        if (left.isEmpty() || right.isEmpty() || script(a) != script(b)) return null;
        List<String> shorter = left.size() <= right.size() ? left : right;
        List<String> longer = shorter == left ? right : left;
        return shorter.stream().allMatch(w -> longer.stream().anyMatch(o -> o.equals(w)
                || (w.length() == 1 && o.startsWith(w)) || (o.length() == 1 && w.startsWith(o))));
    }

    static Boolean samePhone(String a, String b) {
        String left = a.replaceAll("\\D", "");
        String right = b.replaceAll("\\D", "");
        int n = Math.min(Math.min(left.length(), right.length()), 10);
        if (n < 7) return null;
        return left.substring(left.length() - n).equals(right.substring(right.length() - n));
    }

    private static Boolean sameDate(String value, String onProfile) {
        try {
            return LocalDate.parse(value.trim()).toString().equals(onProfile);
        } catch (Exception e) {
            return null;
        }
    }

    static String lastFour(String value) {
        if (!StringUtils.hasText(value)) return value;
        String compact = value.replaceAll("\\s", "");
        return compact.length() <= 4 ? "••••" : "••••" + compact.substring(compact.length() - 4);
    }

    /**
     * A birthday is stored as midnight in whatever zone it was typed in, so half a day is added
     * before reading the date: midnight in India is still the evening before in UTC.
     */
    private static String birthDay(Date stored) {
        return Instant.ofEpochMilli(stored.getTime()).plus(Duration.ofHours(12)).atZone(ZoneOffset.UTC).toLocalDate().toString();
    }

    private static Character.UnicodeScript script(String s) {
        return s.codePoints().filter(Character::isLetter).mapToObj(Character.UnicodeScript::of)
                .findFirst().orElse(Character.UnicodeScript.UNKNOWN);
    }

    private static List<String> words(String s) {
        String plain = Normalizer.normalize(s, Normalizer.Form.NFKD).replaceAll("\\p{M}", "")
                .toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{N}]+", " ").trim();
        return Arrays.stream(plain.split(" "))
                .filter(w -> !w.isEmpty() && !List.of("mr", "mrs", "ms", "miss", "dr", "shri", "smt", "kumari").contains(w))
                .toList();
    }
}
