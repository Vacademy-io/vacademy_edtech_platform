package vacademy.io.media_service.security;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import vacademy.io.media_service.entity.FileMetadata;

import java.util.Arrays;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Decides whether a file that so far exists only in the private bucket may be copied to the
 * public bucket when someone asks for its permanent URL.
 *
 * <p>Staged by {@code security.media.public-copy.mode}: {@code log} (default) writes
 * {@code MEDIA_PUBLIC_COPY_WOULD_REFUSE} and lets the copy happen, {@code enforce} skips the copy
 * (the caller still gets the same URL string; it only resolves once the file is public).
 *
 * <p>Refused (when enforcing):
 * <ul>
 *   <li>{@code anonymous}: the caller is neither signed in nor a signed internal client, and the
 *       file's source / source id is not listed in {@code security.media.public-copy.public-sources};</li>
 *   <li>{@code private_source}: the file's source or source id is listed in
 *       {@code security.media.public-copy.private-sources}, whoever asks.</li>
 * </ul>
 * Files already in the public bucket are never affected: no copy is needed.
 */
@Slf4j
@Component
public class MediaPublicCopyGuard {

    private final boolean enforce;
    private final Set<String> publicSources;
    private final Set<String> privateSources;

    @Autowired
    public MediaPublicCopyGuard(@Value("${security.media.public-copy.mode:log}") String mode,
                                @Value("${security.media.public-copy.public-sources:}") String publicSources,
                                @Value("${security.media.public-copy.private-sources:}") String privateSources) {
        this.enforce = "enforce".equals(mode == null ? "" : mode.trim().toLowerCase(Locale.ROOT));
        this.publicSources = tokens(publicSources);
        this.privateSources = tokens(privateSources);
    }

    public boolean isEnforcing() {
        return enforce;
    }

    /** True when the copy may go ahead (always true while only logging). */
    public boolean allowCopy(FileMetadata file, boolean callerTrusted) {
        String reason = null;
        if (listed(file, privateSources)) {
            reason = "private_source";
        } else if (!callerTrusted && !listed(file, publicSources)) {
            reason = "anonymous";
        }
        if (reason == null) {
            return true;
        }
        log.warn("MEDIA_PUBLIC_COPY_WOULD_REFUSE file={} reason={} source={} folder={}",
                safe(file.getId()), reason, safe(file.getSource()), safe(file.getSourceId()));
        return !enforce;
    }

    private static boolean listed(FileMetadata file, Set<String> set) {
        if (set.isEmpty()) {
            return false;
        }
        return contains(set, file.getSource()) || contains(set, file.getSourceId());
    }

    private static boolean contains(Set<String> set, String value) {
        return value != null && set.contains(value.trim().toUpperCase(Locale.ROOT));
    }

    private static Set<String> tokens(String raw) {
        return Arrays.stream((raw == null ? "" : raw).split(","))
                .map(s -> s.trim().toUpperCase(Locale.ROOT))
                .filter(s -> !s.isEmpty())
                .collect(Collectors.toUnmodifiableSet());
    }

    /** Ids and folder labels only; anything else (free text, an address) is not written to the log. */
    private static String safe(String s) {
        if (s == null || s.isBlank()) {
            return "-";
        }
        return s.matches("[A-Za-z0-9_-]{1,64}") ? s : "other";
    }
}
