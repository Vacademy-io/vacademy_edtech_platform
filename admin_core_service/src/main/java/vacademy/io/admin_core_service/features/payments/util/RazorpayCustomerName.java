package vacademy.io.admin_core_service.features.payments.util;

import vacademy.io.common.core.utils.TextSanitizer;

import java.text.Normalizer;

/**
 * Makes a person's name acceptable to Razorpay's customer {@code name} field, which otherwise
 * fails the whole checkout with "BAD_REQUEST_ERROR: The name format is invalid".
 *
 * <p>Razorpay allows letters, digits, spaces and {@code ' - . _ ( ) @ /}; the value has to start
 * and end with a letter, digit, {@code .} or {@code )}, and be 3 to 50 characters long.
 *
 * <p>Only the copy sent to the gateway is changed. The stored name of the user is never touched.
 */
public final class RazorpayCustomerName {

    /** Sent when nothing usable is left, e.g. a name written entirely in a non-Latin script. */
    public static final String FALLBACK = "Student";

    private static final int MIN_LENGTH = 3;
    private static final int MAX_LENGTH = 50;

    private static final String DISALLOWED = "[^A-Za-z0-9 '\\-._()@/]";
    private static final String INVALID_EDGES = "^[^A-Za-z0-9.)]+|[^A-Za-z0-9.)]+$";

    private RazorpayCustomerName() {
    }

    /** Never null: the cleaned name, or {@link #FALLBACK} when too little of it survives. */
    public static String from(String fullName) {
        if (fullName == null) {
            return FALLBACK;
        }
        // NFKD splits accented letters into letter + mark and folds "fancy" Unicode letters
        // (full-width, mathematical script) to plain ones.
        String name = Normalizer.normalize(TextSanitizer.clean(fullName), Normalizer.Form.NFKD)
                .replaceAll("\\p{M}", "")
                .replaceAll("[\\u2018\\u2019\\u02BC]", "'")
                .replaceAll("[\\u2010-\\u2015]", "-")
                .replaceAll(DISALLOWED, " ")
                .replaceAll("\\s+", " ")
                .replaceAll(INVALID_EDGES, "");

        if (name.length() > MAX_LENGTH) {
            name = name.substring(0, MAX_LENGTH).replaceAll(INVALID_EDGES, "");
        }
        return name.length() < MIN_LENGTH ? FALLBACK : name;
    }
}
