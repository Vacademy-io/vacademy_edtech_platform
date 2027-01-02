package vacademy.io.admin_core_service.features.common.util;

/**
 * SQL fragments for matching custom_field_values.value against a list of
 * selected filter options.
 *
 * MULTI_SELECT answers (and some DROPDOWN ones) are stored as a JSON array
 * string, e.g. {@code ["SOCIAL MEDIA","WEBSITE"]}, while every other answer is
 * a plain string. The distinct-values dropdowns explode those arrays into one
 * option per element, so a filter on "SOCIAL MEDIA" must match any stored
 * array that contains it, not only the exact string.
 *
 * Free text can also start with "[" without being JSON ("[Free Demo Class] …"),
 * so the cast is guarded by pg_input_is_valid inside a CASE — Postgres
 * guarantees CASE branch order, a bare AND guard could be reordered by the
 * planner and cast invalid text.
 */
public final class CustomFieldValueSql {

    private CustomFieldValueSql() {
    }

    /**
     * Predicate: {@code valueColumn} equals one of {@code :paramName}, or is a
     * JSON array holding one of them. {@code paramName} is bound to a
     * List&lt;String&gt; exactly as for a plain {@code IN (:param)}.
     */
    public static String matchesAnyOf(String valueColumn, String paramName) {
        return "(" + valueColumn + " IN (:" + paramName + ") OR CASE WHEN " + valueColumn + " LIKE '[%'"
                + " AND pg_input_is_valid(" + valueColumn + ", 'jsonb')"
                + " THEN EXISTS (SELECT 1 FROM jsonb_array_elements_text(CAST(" + valueColumn + " AS jsonb)) AS opt(v)"
                + " WHERE opt.v IN (:" + paramName + "))"
                + " ELSE false END)";
    }

    // ── Tolerant matching for learner answers ────────────────────────────────
    //
    // Learner answers arrive from forms, imports and API syncs, so the same option is
    // stored as "Vet Nurse /Tech", "Vet Nurse/Tech", "vet nurse / tech" or, after an
    // option was renamed, "Others" for "Other". A filter on an option must find all of
    // them without the stored answers being rewritten. Both sides are reduced to a key:
    // lower case, letters and digits only, and a key also matches its plural (key + s)
    // and singular forms. The exact value is still matched as is, so nothing that
    // matched before stops matching.

    /** Learner answers live on the user (USER) or on one enrolment (SSIGM / SSM rows). */
    public static final String ENROLMENT_SOURCE_TYPES =
            "('STUDENT_SESSION_INSTITUTE_GROUP_MAPPING', 'STUDENT_SESSION_MAPPING')";

    /** Placeholder bound in place of an empty key list, so IN never gets an empty list. */
    private static final String NO_KEY = " ";

    /** SQL form of {@link #normalizeKey}: lower case with every non letter or digit removed. */
    public static String normalizedExpr(String valueExpr) {
        return "regexp_replace(lower(" + valueExpr + "), '(\\W|_)+', '', 'g')";
    }

    /** Lower case, letters and digits only. "Vet Nurse /Tech" becomes "vetnursetech". */
    public static String normalizeKey(String value) {
        if (value == null) {
            return "";
        }
        String lower = value.toLowerCase(java.util.Locale.ROOT);
        StringBuilder key = new StringBuilder(lower.length());
        lower.codePoints().filter(Character::isLetterOrDigit).forEach(key::appendCodePoint);
        return key.toString();
    }

    /**
     * Keys to bind for the tolerant match of the selected options: each key plus its
     * plural and singular forms. Never empty (an unmatchable placeholder stands in).
     */
    public static java.util.List<String> matchKeys(java.util.Collection<String> values) {
        java.util.LinkedHashSet<String> keys = new java.util.LinkedHashSet<>();
        if (values != null) {
            for (String value : values) {
                String key = normalizeKey(value);
                if (key.isEmpty()) {
                    continue;
                }
                keys.add(key);
                keys.add(key + "s");
                if (key.length() > 3 && key.endsWith("s")) {
                    keys.add(key.substring(0, key.length() - 1));
                }
            }
        }
        if (keys.isEmpty()) {
            keys.add(NO_KEY);
        }
        return new java.util.ArrayList<>(keys);
    }

    /** The selected options as bound for the exact arm: nulls dropped, never empty. */
    public static java.util.List<String> rawValues(java.util.Collection<String> values) {
        java.util.List<String> raw = new java.util.ArrayList<>();
        if (values != null) {
            for (String value : values) {
                if (value != null) {
                    raw.add(value);
                }
            }
        }
        if (raw.isEmpty()) {
            raw.add(NO_KEY);
        }
        return raw;
    }

    /**
     * Predicate: {@code valueExpr} matches one of the selected options exactly or by
     * key ({@link #matchKeys}), or is a JSON array with an element that does. The
     * suppliers return the placeholder for the raw options and for their keys: a fixed
     * named parameter, or a fresh positional one per call.
     */
    public static String matchesAnyOfLoosely(String valueExpr,
            java.util.function.Supplier<String> rawParam,
            java.util.function.Supplier<String> keysParam) {
        return "(" + valueExpr + " IN (" + rawParam.get() + ")"
                + " OR " + normalizedExpr(valueExpr) + " IN (" + keysParam.get() + ")"
                + " OR CASE WHEN " + valueExpr + " LIKE '[%'"
                + " AND pg_input_is_valid(" + valueExpr + ", 'jsonb')"
                + " THEN EXISTS (SELECT 1 FROM jsonb_array_elements_text(CAST(" + valueExpr + " AS jsonb)) AS opt(v)"
                + " WHERE opt.v IN (" + rawParam.get() + ")"
                + " OR " + normalizedExpr("opt.v") + " IN (" + keysParam.get() + "))"
                + " ELSE false END)";
    }

    /** {@link #matchesAnyOfLoosely} with named parameters {@code :rawParam} and {@code :keysParam}. */
    public static String matchesAnyOfLoosely(String valueExpr, String rawParam, String keysParam) {
        return matchesAnyOfLoosely(valueExpr, () -> ":" + rawParam, () -> ":" + keysParam);
    }

    /**
     * Predicate on one enrolment row (correlated): the learner answer for
     * {@code :fieldParam} satisfies {@code valueCondition}. The learner answer is the
     * one the learner list shows: the USER answer, or the answer stored on this
     * enrolment when the user has no USER answer for the field. {@code valueCondition}
     * is written against the alias {@code cfv_m} and is used twice, so it may only use
     * named parameters.
     */
    public static String learnerAnswerMatches(String userIdExpr, String enrolmentIdExpr,
            String fieldParam, java.util.function.Function<String, String> valueCondition) {
        return "(EXISTS (SELECT 1 FROM custom_field_values cfv_m"
                + " WHERE cfv_m.source_type = 'USER' AND cfv_m.source_id = " + userIdExpr
                + " AND cfv_m.custom_field_id = :" + fieldParam
                + " AND " + valueCondition.apply("cfv_m.value") + ")"
                + " OR (EXISTS (SELECT 1 FROM custom_field_values cfv_e"
                + " WHERE cfv_e.source_type IN " + ENROLMENT_SOURCE_TYPES
                + " AND cfv_e.source_id = " + enrolmentIdExpr
                + " AND cfv_e.custom_field_id = :" + fieldParam
                + " AND " + valueCondition.apply("cfv_e.value") + ")"
                + " AND " + noUserAnswer(userIdExpr, ":" + fieldParam) + "))";
    }

    /** No non-blank USER answer exists for the field, so an enrolment answer stands. */
    public static String noUserAnswer(String userIdExpr, String fieldRef) {
        return "NOT EXISTS (SELECT 1 FROM custom_field_values cfv_n"
                + " WHERE cfv_n.source_type = 'USER' AND cfv_n.source_id = " + userIdExpr
                + " AND cfv_n.custom_field_id = " + fieldRef
                + " AND cfv_n.value IS NOT NULL AND cfv_n.value <> '')";
    }
}
