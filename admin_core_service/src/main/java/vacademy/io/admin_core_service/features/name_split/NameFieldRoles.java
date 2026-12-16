package vacademy.io.admin_core_service.features.name_split;

import org.springframework.util.StringUtils;

import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Which part of a person's name a custom field holds, read from its field key (or, for
 * forms that only carry labels, its label).
 *
 * <p>Keys are compared after dropping the per-institute suffix ({@code _inst_<instituteId>})
 * and every non-alphanumeric character, so {@code full_name_inst_0bd9...}, {@code fullName}
 * and "Full Name" all read as {@code fullname}.
 *
 * <p>With split names on, the institute's default name field ({@code full_name...}) is the
 * FIRST name field; it keeps its key, so {@code fullname} and {@code name} count as FIRST.
 * The frontends mirror these sets in {@code name-split.ts}; keep them in step.
 */
public final class NameFieldRoles {

    public enum Role { FIRST, LAST, NONE }

    private static final Pattern INST_SUFFIX = Pattern.compile("_inst_.*$");
    private static final Pattern NON_ALNUM = Pattern.compile("[^a-z0-9]");

    private static final Set<String> FIRST = Set.of("fullname", "name", "firstname", "givenname");
    private static final Set<String> LAST = Set.of("lastname", "surname", "familyname");

    private NameFieldRoles() {
    }

    /** {@code full_name_inst_abc} becomes {@code fullname}. */
    public static String normalize(String keyOrLabel) {
        if (!StringUtils.hasText(keyOrLabel)) {
            return "";
        }
        String k = keyOrLabel.trim().toLowerCase(Locale.ROOT);
        k = INST_SUFFIX.matcher(k).replaceAll("");
        return NON_ALNUM.matcher(k).replaceAll("");
    }

    public static Role roleOf(String keyOrLabel) {
        String n = normalize(keyOrLabel);
        if (FIRST.contains(n)) {
            return Role.FIRST;
        }
        if (LAST.contains(n)) {
            return Role.LAST;
        }
        return Role.NONE;
    }

    /**
     * How strongly a FIRST-role key or label points at the first name, for forms that carry
     * more than one name-like field: 2 for first / full / given name, 1 for a bare "name",
     * 0 when it is not a first-name field. The institute's configured First Name field
     * outranks both (see PersonNameService).
     */
    public static int firstRank(String keyOrLabel) {
        String n = normalize(keyOrLabel);
        if (!FIRST.contains(n)) {
            return 0;
        }
        return "name".equals(n) ? 1 : 2;
    }

    /** Role from the field key, falling back to the label when the key says nothing. */
    public static Role roleOf(String fieldKey, String label) {
        Role byKey = roleOf(fieldKey);
        return byKey != Role.NONE ? byKey : roleOf(label);
    }
}
