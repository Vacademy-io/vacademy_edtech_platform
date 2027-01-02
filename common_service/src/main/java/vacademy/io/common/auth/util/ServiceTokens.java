package vacademy.io.common.auth.util;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The X-Internal-Service-Token check. INTERNAL_SERVICE_TOKEN is the main value; while it is being
 * changed, INTERNAL_SERVICE_TOKEN_ACCEPT (comma-separated) lists further accepted values. Unset,
 * only the main value counts.
 */
public final class ServiceTokens {

    private static final Logger log = LoggerFactory.getLogger(ServiceTokens.class);
    private static final long NOTE_EVERY_MS = 60_000;
    private static final Map<String, Long> lastNote = new ConcurrentHashMap<>();

    private ServiceTokens() {
    }

    /** Constant-time; false when no main value is configured. */
    public static boolean matches(String given, String expected, String acceptList) {
        return matches("unnamed", given, expected, acceptList);
    }

    /**
     * Same as {@link #matches(String, String, String)}; when a listed (not the main) value matched,
     * writes {@code SERVICE_TOKEN_LISTED_VALUE_USED where=... slot=...} at most once a minute per
     * place and slot, so it is known when a listed value can be dropped. Never logs the value.
     */
    public static boolean matches(String where, String given, String expected, String acceptList) {
        int slot = matchedSlot(given, expected, acceptList);
        if (slot > 0) {
            noteListedValue(where, slot);
        }
        return slot >= 0;
    }

    /**
     * 0 = the main value, 1..n = the n-th listed value, -1 = none (or no main value configured).
     * Every value is compared, so the time taken does not depend on which one matched.
     */
    public static int matchedSlot(String given, String expected, String acceptList) {
        if (given == null || given.isEmpty() || expected == null || expected.isEmpty()) {
            return -1;
        }
        byte[] token = given.getBytes(StandardCharsets.UTF_8);
        int slot = MessageDigest.isEqual(token, expected.getBytes(StandardCharsets.UTF_8)) ? 0 : -1;
        List<String> extras = extras(acceptList);
        for (int i = 0; i < extras.size(); i++) {
            boolean hit = MessageDigest.isEqual(token, extras.get(i).getBytes(StandardCharsets.UTF_8));
            if (hit && slot < 0) {
                slot = i + 1;
            }
        }
        return slot;
    }

    /** For checks that use the values as signing keys: records that listed value {@code slot} was used. */
    public static void noteListedValue(String where, int slot) {
        long now = System.currentTimeMillis();
        String key = where + "#" + slot;
        Long last = lastNote.get(key);
        if (last == null || now - last >= NOTE_EVERY_MS) {
            lastNote.put(key, now);
            log.warn("SERVICE_TOKEN_LISTED_VALUE_USED where={} slot={}", where, slot);
        }
    }

    public static List<String> extras(String acceptList) {
        if (acceptList == null || acceptList.isBlank()) {
            return List.of();
        }
        return Arrays.stream(acceptList.split(",")).map(String::trim).filter(s -> !s.isEmpty()).toList();
    }
}
