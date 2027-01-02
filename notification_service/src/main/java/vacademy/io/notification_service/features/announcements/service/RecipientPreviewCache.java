package vacademy.io.notification_service.features.announcements.service;

import org.springframework.stereotype.Component;

import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

/**
 * Short-lived memory of resolved audiences for the recipient preview.
 *
 * Resolving an audience runs the full recipient query in admin-core, which takes seconds for a
 * product of a few thousand learners. The preview asks for one page of 20 at a time and the
 * campaign form asks for the count, so without this every page click and every count re-ran
 * the whole resolution. Entries live two minutes: long enough to page through a preview, short
 * enough that the list reflects the audience "as it stands right now". Delivery never reads
 * from here; it always resolves afresh.
 */
@Component
public class RecipientPreviewCache {

    private static final long TTL_MILLIS = 2 * 60 * 1000L;
    private static final int MAX_ENTRIES = 20;

    private record Entry(List<String> userIds, long storedAt) {
    }

    private final Map<String, Entry> entries = new ConcurrentHashMap<>();

    /** The cached audience for {@code key}, or {@code resolve}'s result, remembered for later pages. */
    public List<String> get(String key, Supplier<List<String>> resolve) {
        long now = System.currentTimeMillis();
        Entry hit = entries.get(key);
        if (hit != null && now - hit.storedAt() < TTL_MILLIS) {
            return hit.userIds();
        }
        List<String> userIds = List.copyOf(resolve.get());
        entries.put(key, new Entry(userIds, now));
        prune(now);
        return userIds;
    }

    private void prune(long now) {
        entries.entrySet().removeIf(e -> now - e.getValue().storedAt() >= TTL_MILLIS);
        while (entries.size() > MAX_ENTRIES) {
            entries.entrySet().stream()
                    .min(Comparator.comparingLong(e -> e.getValue().storedAt()))
                    .ifPresent(oldest -> entries.remove(oldest.getKey()));
        }
    }
}
