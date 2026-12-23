package vacademy.io.notification_service.features.announcements.security;

import java.util.Locale;

/** What a rule of the announcement routes does with a request it does not allow. */
enum AnnouncementRuleMode {
    /** Nothing is checked. */
    OFF,
    /** A line is written and the request is answered. */
    LOG,
    /** A line is written and the answer is 403. */
    ENFORCE;

    /** {@code off} and {@code enforce}, in any case; every other value is {@code log}. */
    static AnnouncementRuleMode parse(String value) {
        String word = value == null ? "" : value.trim();
        if ("off".equalsIgnoreCase(word)) {
            return OFF;
        }
        return "enforce".equalsIgnoreCase(word) ? ENFORCE : LOG;
    }

    /** The mode as a property and a log line write it. */
    String word() {
        return name().toLowerCase(Locale.ROOT);
    }
}
