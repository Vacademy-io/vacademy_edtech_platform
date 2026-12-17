package vacademy.io.admin_core_service.features.survey.service;

import java.math.BigDecimal;
import java.net.URI;
import java.net.URISyntaxException;
import java.util.regex.Pattern;

/**
 * The shape of the answer to a contact-style field (email, phone, number, link).
 * These are the same field kinds the live-session registration form offers; a survey
 * keeps what the person typed, after checking it looks like what the field asks for.
 */
final class SurveyFieldFormats {

    static final int MAX_EMAIL = 254;
    static final int MAX_PHONE = 32;
    static final int MAX_NUMBER = 40;
    static final int MAX_URL = 2000;

    private static final Pattern EMAIL = Pattern.compile("^[^\\s@]+@[^\\s@]+\\.[^\\s@]{2,}$");
    private static final Pattern PHONE_CHARS = Pattern.compile("^\\+?[0-9()\\-\\s.]+$");

    private SurveyFieldFormats() {
    }

    static boolean validEmail(String s) {
        return s != null && s.length() <= MAX_EMAIL && EMAIL.matcher(s).matches();
    }

    /** 7 to 15 digits, which is what international numbers allow, with an optional leading +. */
    static boolean validPhone(String s) {
        if (s == null || s.length() > MAX_PHONE || !PHONE_CHARS.matcher(s).matches()) {
            return false;
        }
        long digits = s.chars().filter(Character::isDigit).count();
        return digits >= 7 && digits <= 15;
    }

    static boolean validNumber(String s) {
        if (s == null || s.length() > MAX_NUMBER) {
            return false;
        }
        try {
            new BigDecimal(s);
            return true;
        } catch (NumberFormatException e) {
            return false;
        }
    }

    /** An http or https address with a host. */
    static boolean validUrl(String s) {
        if (s == null || s.length() > MAX_URL) {
            return false;
        }
        try {
            URI uri = new URI(s);
            String scheme = uri.getScheme();
            return scheme != null
                    && (scheme.equalsIgnoreCase("http") || scheme.equalsIgnoreCase("https"))
                    && uri.getHost() != null
                    && !uri.getHost().isBlank();
        } catch (URISyntaxException e) {
            return false;
        }
    }
}
