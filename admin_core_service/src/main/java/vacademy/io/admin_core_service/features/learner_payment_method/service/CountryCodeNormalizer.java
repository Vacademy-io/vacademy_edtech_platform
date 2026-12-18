package vacademy.io.admin_core_service.features.learner_payment_method.service;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Turns whatever a learner typed in the billing "Country" box into an ISO
 * 3166-1 alpha-2 code. eWay rejects anything else with V6053 (Invalid
 * Customer CountryCode) and Stripe rejects a non-ISO address country, so free
 * text such as "HK " (trailing space), "Hong Kong" or "Hong Kong SAR" must be
 * resolved before it reaches a gateway.
 */
final class CountryCodeNormalizer {

    private static final Set<String> ISO2 = Set.of(Locale.getISOCountries());
    private static final Map<String, String> BY_ALIAS = new HashMap<>();

    static {
        for (String code : Locale.getISOCountries()) {
            Locale locale = new Locale.Builder().setRegion(code).build();
            try {
                BY_ALIAS.put(locale.getISO3Country(), code);
            } catch (Exception ignored) {
                // a few codes have no alpha-3 mapping
            }
            BY_ALIAS.put(key(locale.getDisplayCountry(Locale.ENGLISH)), code);
        }
        // Common spellings the JDK English names do not cover
        alias("GB", "UK", "GREAT BRITAIN", "BRITAIN", "ENGLAND", "SCOTLAND", "WALES", "NORTHERN IRELAND",
                "UNITED KINGDOM OF GREAT BRITAIN AND NORTHERN IRELAND");
        alias("US", "USA", "UNITED STATES OF AMERICA", "AMERICA");
        alias("HK", "HONG KONG", "HONG KONG SAR", "HONG KONG SAR CHINA", "HONG KONG CHINA", "HKSAR");
        alias("MO", "MACAU", "MACAO", "MACAU SAR", "MACAO SAR", "MACAO SAR CHINA");
        alias("AE", "UAE", "EMIRATES");
        alias("KR", "SOUTH KOREA", "KOREA", "REPUBLIC OF KOREA");
        alias("KP", "NORTH KOREA");
        alias("NZ", "AOTEAROA");
        alias("RU", "RUSSIA");
        alias("VN", "VIETNAM", "VIET NAM");
        alias("TW", "TAIWAN");
        alias("CZ", "CZECH REPUBLIC", "CZECHIA");
        alias("NL", "HOLLAND", "THE NETHERLANDS");
    }

    private CountryCodeNormalizer() {
    }

    /**
     * @return the upper-case alpha-2 code, or {@code null} when the input is
     *         blank or cannot be recognised
     */
    static String toAlpha2(String input) {
        if (input == null) {
            return null;
        }
        String k = key(input);
        if (k.isEmpty()) {
            return null;
        }
        if (k.length() == 2 && ISO2.contains(k)) {
            return k;
        }
        String code = BY_ALIAS.get(k);
        if (code == null && k.startsWith("THE ")) {
            code = BY_ALIAS.get(k.substring(4));
        }
        return code;
    }

    private static void alias(String code, String... names) {
        for (String name : names) {
            BY_ALIAS.put(key(name), code);
        }
    }

    /** Upper-case letters and single spaces only: "Hong Kong S.A.R., China " -> "HONG KONG SAR CHINA". */
    private static String key(String value) {
        return value.replace(".", "")
                .replaceAll("[^\\p{L} ]", " ")
                .trim()
                .replaceAll("\\s+", " ")
                .toUpperCase(Locale.ROOT);
    }
}
