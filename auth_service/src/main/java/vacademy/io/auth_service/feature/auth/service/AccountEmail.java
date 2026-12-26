package vacademy.io.auth_service.feature.auth.service;

import vacademy.io.common.core.utils.TextSanitizer;

import java.util.Locale;

/**
 * An e-mail address in the form accounts store it. "Does this address already have an account?"
 * must be asked with exactly this form: a looser clean-up answers no for an address that then
 * turns out to be taken.
 */
public final class AccountEmail {

    private AccountEmail() {
    }

    /** Null when nothing is left. */
    public static String normalize(String email) {
        String cleaned = TextSanitizer.cleanIdentifier(email);
        return cleaned == null || cleaned.isEmpty() ? null : cleaned.toLowerCase(Locale.ROOT);
    }
}
