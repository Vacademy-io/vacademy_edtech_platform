package vacademy.io.notification_service.features.firebase_notifications.service;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Vacademy's own Firebase service-account keys, used for an institute that has none of its own. All apps and
 * websites we ship register on one of our Firebase projects, so one key per project covers every institute.
 *
 * <p>{@code push.shared-keys.mode}: {@code off} (default) = only institutes with their own key get push;
 * {@code listed} = also the institutes in {@code push.shared-keys.institutes}; {@code all} = every institute
 * except those in {@code push.shared-keys.excluded}. An unknown value counts as off.</p>
 *
 * <p>Keys come from the environment only ({@code FIREBASE_SHARED_KEY_1..5}, JSON or base64 of it). Key 1 is
 * tried first, so it should be the project most devices are on (the websites').</p>
 */
@Component
public class SharedFirebaseKeys {

    private final String mode;
    private final Set<String> listed;
    private final Set<String> excluded;
    private final List<String> keys;

    @Autowired
    public SharedFirebaseKeys(@Value("${push.shared-keys.mode:off}") String mode,
                              @Value("${push.shared-keys.institutes:}") String listed,
                              @Value("${push.shared-keys.excluded:}") String excluded,
                              @Value("${push.shared-keys.key-1:}") String key1,
                              @Value("${push.shared-keys.key-2:}") String key2,
                              @Value("${push.shared-keys.key-3:}") String key3,
                              @Value("${push.shared-keys.key-4:}") String key4,
                              @Value("${push.shared-keys.key-5:}") String key5) {
        this(mode, listed, excluded, Arrays.asList(key1, key2, key3, key4, key5));
    }

    public SharedFirebaseKeys(String mode, String listed, String excluded, List<String> rawKeys) {
        this.mode = mode == null ? "off" : mode.trim().toLowerCase(Locale.ROOT);
        this.listed = ids(listed);
        this.excluded = ids(excluded);
        List<String> usable = new ArrayList<>();
        for (String raw : rawKeys) {
            String json = toJson(raw);
            if (json != null) {
                usable.add(json);
            }
        }
        this.keys = List.copyOf(usable);
    }

    public static SharedFirebaseKeys none() {
        return new SharedFirebaseKeys("off", "", "", List.of());
    }

    /** May this institute's pushes go out on the shared keys when it has no key of its own? */
    public boolean appliesTo(String instituteId) {
        if (instituteId == null || instituteId.isBlank() || keys.isEmpty() || excluded.contains(instituteId)) {
            return false;
        }
        return "all".equals(mode) || ("listed".equals(mode) && listed.contains(instituteId));
    }

    /** The service-account JSONs in the order to try them; empty while the mode is off. */
    public List<String> keys() {
        return "all".equals(mode) || "listed".equals(mode) ? keys : List.of();
    }

    private static Set<String> ids(String csv) {
        return csv == null ? Set.of() : Arrays.stream(csv.split(","))
                .map(String::trim).filter(s -> !s.isEmpty()).collect(Collectors.toUnmodifiableSet());
    }

    private static String toJson(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String value = raw.trim();
        if (value.startsWith("{")) {
            return value;
        }
        try {
            return new String(Base64.getMimeDecoder().decode(value), StandardCharsets.UTF_8);
        } catch (IllegalArgumentException e) {
            return value; // unusable: the manager logs it (without the value) when it cannot parse it
        }
    }
}
