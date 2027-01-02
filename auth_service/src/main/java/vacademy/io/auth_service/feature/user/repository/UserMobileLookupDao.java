package vacademy.io.auth_service.feature.user.repository;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * People by phone number and phone numbers by person, many at a time. A number is compared on its
 * last 10 digits, the expression idx_users_mobile_last10 (V25) is built on.
 */
@Repository
@RequiredArgsConstructor
public class UserMobileLookupDao {

    private static final String LAST10 = "RIGHT(REGEXP_REPLACE(u.mobile_number, '[^0-9]', '', 'g'), 10)";

    private final JdbcTemplate jdbc;

    /** One person and the last 10 digits of their number. */
    public record MobileRow(String userId, String last10, String fullName) {
    }

    public List<MobileRow> findByLast10(Collection<String> last10s) {
        String csv = digitsCsv(last10s);
        if (csv.isEmpty()) return List.of();
        return jdbc.query("SELECT u.id, " + LAST10 + " AS last10, u.full_name FROM users u "
                        + "WHERE u.mobile_number IS NOT NULL AND " + LAST10
                        + " = ANY(STRING_TO_ARRAY(?, ','))",
                (rs, i) -> new MobileRow(rs.getString("id"), rs.getString("last10"), rs.getString("full_name")),
                csv);
    }

    public List<MobileRow> findByUserIds(Collection<String> userIds) {
        Set<String> ids = userIds.stream().filter(Objects::nonNull).map(String::trim)
                .filter(id -> !id.isEmpty() && id.indexOf(',') < 0)
                .collect(Collectors.toCollection(LinkedHashSet::new));
        if (ids.isEmpty()) return List.of();
        return jdbc.query("SELECT u.id, " + LAST10 + " AS last10, u.full_name FROM users u "
                        + "WHERE u.id = ANY(STRING_TO_ARRAY(?, ','))",
                (rs, i) -> new MobileRow(rs.getString("id"), rs.getString("last10"), rs.getString("full_name")),
                String.join(",", ids));
    }

    /** Digits only, last 10 kept; anything shorter than 7 digits is no phone number. */
    private static String digitsCsv(Collection<String> values) {
        return values.stream().filter(Objects::nonNull)
                .map(v -> v.replaceAll("[^0-9]", ""))
                .map(v -> v.length() > 10 ? v.substring(v.length() - 10) : v)
                .filter(v -> v.length() >= 7)
                .distinct()
                .collect(Collectors.joining(","));
    }
}
