package vacademy.io.auth_service.feature.second_step.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import vacademy.io.common.core.utils.TextSanitizer;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * Who may meet a staff sign-in's second step with a code to their own work e-mail, and for how
 * long and how many accounts one code is good. No usable address = support sign-in is off.
 *
 * <p>The addresses are never logged: elsewhere a member of the support team is named by a key,
 * the SHA-256 of the address, or by its first characters ({@link #tag}).
 */
@Component
public class SupportSignInSettings {

    private static final Logger log = LoggerFactory.getLogger(SupportSignInSettings.class);

    static final int DEFAULT_HOURS = 5;
    static final int DEFAULT_ACCOUNTS = 5;
    public static final int TAG_LENGTH = 12;
    private static final int MAX_ADDRESS = 254;
    private static final Pattern ADDRESS = Pattern.compile("[^\\s@,;<>\"\\p{Cntrl}]+@[^\\s@,;<>\"\\p{Cntrl}]+\\.[^\\s@,;<>\"\\p{Cntrl}]+");

    /** Key of the address to the address. */
    private final Map<String, String> addresses = new LinkedHashMap<>();
    private final int hours;
    private final int accounts;

    public SupportSignInSettings(@Value("${security.two-step.support.emails:}") String emails,
                                 @Value("${security.two-step.support.pass-hours:5}") String hours,
                                 @Value("${security.two-step.support.pass-accounts:5}") String accounts) {
        int skipped = 0;
        for (String entry : (emails == null ? "" : emails).split(",")) {
            String address = clean(entry);
            if (address.isEmpty()) {
                continue;
            }
            if (wellFormed(address)) {
                this.addresses.put(key(address), address);
            } else {
                skipped++;
            }
        }
        this.hours = number("pass-hours", hours, DEFAULT_HOURS, 24);
        this.accounts = number("pass-accounts", accounts, DEFAULT_ACCOUNTS, 50);
        log.info("TWO_STEP_SUPPORT_SETTINGS addresses={} skipped={} hours={} accounts={}", this.addresses.size(),
                skipped, this.hours, this.accounts);
        if (skipped > 0) {
            log.warn("security.two-step.support.emails has {} entries that are not e-mail addresses; they are left out",
                    skipped);
        }
    }

    private static int number(String name, String value, int fallback, int max) {
        if (!StringUtils.hasText(value)) {
            return fallback;
        }
        try {
            int number = Integer.parseInt(value.trim());
            if (number >= 1 && number <= max) {
                return number;
            }
        } catch (NumberFormatException e) {
            // Falls through to the default.
        }
        log.warn("security.two-step.support.{} is not a whole number from 1 to {}; {} is used", name, max, fallback);
        return fallback;
    }

    /** True when at least one usable address is listed. */
    public boolean on() {
        return !addresses.isEmpty();
    }

    /** The listed address with this key. */
    public Optional<String> addressFor(String devKey) {
        return Optional.ofNullable(devKey).map(addresses::get);
    }

    /** True when this address is on the list. */
    public boolean listed(String email) {
        return email != null && addresses.containsKey(key(email));
    }

    public Duration passLife() {
        return Duration.ofHours(hours);
    }

    public int passAccounts() {
        return accounts;
    }

    /** Without invisible characters and white space, in lower case; "" for null. */
    static String clean(String email) {
        return email == null ? "" : TextSanitizer.cleanIdentifier(email).toLowerCase(Locale.ROOT);
    }

    /** Whether a cleaned text has the shape of an address. Says nothing about the list. */
    static boolean wellFormed(String cleaned) {
        return cleaned.length() <= MAX_ADDRESS && ADDRESS.matcher(cleaned).matches();
    }

    public static String key(String email) {
        return SecondStepCrypto.sha256Hex(clean(email));
    }

    /** What log lines and the super-admin filter call a member of the support team. */
    public static String tag(String devKey) {
        return devKey == null ? null : devKey.substring(0, Math.min(TAG_LENGTH, devKey.length()));
    }
}
