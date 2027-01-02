package vacademy.io.admin_core_service.features.name_split;

import org.springframework.util.StringUtils;

/**
 * A person's name as first and last name. {@code last} may be empty: a one-word name has
 * no last name.
 */
public record NameParts(String first, String last) {

    /** Answers that mean "no last name" on imported data. */
    private static final java.util.Set<String> PLACEHOLDERS = java.util.Set.of("n/a", "na", "-", ".", "none", "null");

    public NameParts {
        first = first == null ? "" : first.trim().replaceAll("\\s+", " ");
        last = last == null || isPlaceholder(last) ? "" : last.trim().replaceAll("\\s+", " ");
    }

    /** True for blank answers and placeholders such as N/A. */
    public static boolean isPlaceholder(String value) {
        return !StringUtils.hasText(value) || PLACEHOLDERS.contains(value.trim().toLowerCase());
    }

    /** "First Last", or whichever half is present. */
    public String full() {
        return compose(first, last);
    }

    public static String compose(String first, String last) {
        String f = first == null ? "" : first.trim().replaceAll("\\s+", " ");
        String l = last == null ? "" : last.trim().replaceAll("\\s+", " ");
        if (!StringUtils.hasText(f)) {
            return l;
        }
        if (!StringUtils.hasText(l)) {
            return f;
        }
        return f + " " + l;
    }

    /**
     * Like {@link #compose} but never doubles the last name: when the first answer already
     * holds the whole name ("Jane Smith" + "Smith", older forms) it is returned as it is.
     */
    public static String composeOnce(String first, String last) {
        String f = first == null ? "" : first.trim().replaceAll("\\s+", " ");
        String l = isPlaceholder(last) ? "" : last.trim().replaceAll("\\s+", " ");
        if (StringUtils.hasText(f) && StringUtils.hasText(l)) {
            String lf = f.toLowerCase();
            String ll = l.toLowerCase();
            if (lf.equals(ll) || lf.endsWith(" " + ll)) {
                return f;
            }
        }
        return compose(f, l);
    }

    /**
     * A full name written surname first with one comma: "Smith, Mary Anne" gives first
     * "Mary Anne" and last "Smith". Lets a name that is read surname first keep a correct
     * First / Last Name. Null for every other name: no comma, more than one, or a blank or
     * placeholder side.
     */
    public static NameParts surnameFirst(String fullName) {
        if (!StringUtils.hasText(fullName)) {
            return null;
        }
        int comma = fullName.indexOf(',');
        if (comma < 0 || comma != fullName.lastIndexOf(',')) {
            return null;
        }
        String last = fullName.substring(0, comma);
        String first = fullName.substring(comma + 1);
        if (isPlaceholder(last) || !StringUtils.hasText(first)) {
            return null;
        }
        return new NameParts(first, last);
    }

    /**
     * The name as it is printed: "Smith, Mary Anne" keeps its order and drops the comma
     * ("Smith Mary Anne"); any other name comes back trimmed and otherwise unchanged.
     */
    public static String printed(String fullName) {
        if (fullName == null) {
            return "";
        }
        NameParts surnameFirst = surnameFirst(fullName);
        return surnameFirst == null ? fullName.trim() : surnameFirst.last() + " " + surnameFirst.first();
    }

    /**
     * Splits a full name at its first space: "Mary Anne Smith" becomes "Mary" / "Anne Smith".
     * Used only when no stored last name is available.
     */
    public static NameParts splitFullName(String fullName) {
        if (!StringUtils.hasText(fullName)) {
            return new NameParts("", "");
        }
        String[] parts = fullName.trim().split("\\s+", 2);
        return new NameParts(parts[0], parts.length > 1 ? parts[1] : "");
    }

    /**
     * Splits {@code fullName} knowing the person's last name: when the full name ends with it,
     * the rest is the first name ("Mary Anne Smith" + "Smith" gives "Mary Anne"). A one-word
     * full name takes the stored last name. Otherwise the full name is split as usual and the
     * stored last name is ignored.
     */
    public static NameParts withKnownLast(String fullName, String knownLast) {
        if (isPlaceholder(knownLast)) {
            return splitFullName(fullName);
        }
        String last = knownLast.trim().replaceAll("\\s+", " ");
        String full = fullName == null ? "" : fullName.trim().replaceAll("\\s+", " ");
        if (full.length() > last.length()
                && full.toLowerCase().endsWith(" " + last.toLowerCase())) {
            return new NameParts(full.substring(0, full.length() - last.length()).trim(), last);
        }
        if (full.equalsIgnoreCase(last) || !StringUtils.hasText(full)) {
            return new NameParts("", last);
        }
        if (!full.contains(" ")) {
            // A one-word account name: the stored last name fills the gap.
            return new NameParts(full, last);
        }
        // The account name does not end with the stored last name - an old lead-form answer
        // ("Admin" on a clinic account), a changed or misspelt surname. The account name is the
        // one people keep up to date, so it wins.
        return splitFullName(full);
    }
}
