package vacademy.io.notification_service.service;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * The mail servers an institute's own login (EMAIL_SETTING) may be used with. Its mail also carries
 * sign-in codes and login details, so it only ever goes through servers on this list; "*" stands for
 * one part of a name. Anything else is sent by the platform's own sender.
 */
final class SenderHosts {

    private final List<Pattern> allowed = new ArrayList<>();

    SenderHosts(String commaSeparated) {
        for (String entry : (commaSeparated == null ? "" : commaSeparated).split(",")) {
            String host = entry.trim().toLowerCase(Locale.ROOT);
            if (!host.isEmpty()) {
                allowed.add(Pattern.compile(Pattern.quote(host).replace("*", "\\E[a-z0-9-]+\\Q")));
            }
        }
    }

    boolean allows(String host) {
        String name = host == null ? "" : host.trim().toLowerCase(Locale.ROOT);
        return allowed.stream().anyMatch(pattern -> pattern.matcher(name).matches());
    }
}
