package vacademy.io.media_service.service;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import vacademy.io.common.exceptions.VacademyException;
import vacademy.io.media_service.dto.PrivateMediaSignResponse.Item;
import vacademy.io.media_service.entity.PrivateMediaAccess;
import vacademy.io.media_service.repository.PrivateMediaAccessRepository;
import vacademy.io.media_service.security.PrivateMediaAccessPolicy;
import vacademy.io.media_service.security.PrivateMediaAccessPolicy.Caller;
import vacademy.io.media_service.security.PrivateMediaAccessPolicy.Reason;
import vacademy.io.media_service.security.PrivateMediaKey;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.BiFunction;
import java.util.function.Function;

/**
 * Short-lived signed links for private-bucket objects that older records still reference by
 * their raw bucket URL (form file fields, assistant chat images, doubt images, support and
 * chat attachments, call recordings). The bucket refuses anonymous reads, so the apps
 * exchange those URLs here, and only for callers {@link PrivateMediaAccessPolicy} allows.
 *
 * <p>Mode {@code security.media.private-sign.mode}: {@code off} signs nothing,
 * {@code log} signs and logs {@code PRIVATE_MEDIA_SIGN_WOULD_REFUSE} for callers the
 * rules would refuse, {@code enforce} (default) refuses them ({@code PRIVATE_MEDIA_SIGN_REFUSED}).
 * Reserved folders are refused in every mode.
 */
@Slf4j
@Service
public class PrivateMediaSignService {

    public static final int MAX_ITEMS = 50;
    private static final int MAX_TTL_MINUTES = 24 * 60;

    public enum Mode { OFF, LOG, ENFORCE }

    private final Mode mode;
    private final int ttlMinutes;
    private final String bucket;
    private final Function<Set<String>, List<PrivateMediaAccess>> grantLookup;
    private final BiFunction<String, Date, String> signer;

    @Autowired
    public PrivateMediaSignService(@Value("${security.media.private-sign.mode:enforce}") String mode,
                                   @Value("${security.media.private-sign.ttl-minutes:60}") int ttlMinutes,
                                   @Value("${aws.bucket.name}") String bucket,
                                   PrivateMediaAccessRepository grants,
                                   FileService fileService) {
        this(mode, ttlMinutes, bucket, grants::findByObjectKeyIn, fileService::signedGetUrlUntil);
    }

    PrivateMediaSignService(String mode, int ttlMinutes, String bucket,
                            Function<Set<String>, List<PrivateMediaAccess>> grantLookup,
                            BiFunction<String, Date, String> signer) {
        this.mode = parseMode(mode);
        this.ttlMinutes = Math.max(1, Math.min(ttlMinutes, MAX_TTL_MINUTES));
        this.bucket = bucket;
        this.grantLookup = grantLookup;
        this.signer = signer;
    }

    static Mode parseMode(String mode) {
        String m = mode == null ? "" : mode.trim().toLowerCase(Locale.ROOT);
        return switch (m) {
            case "off" -> Mode.OFF;
            case "enforce" -> Mode.ENFORCE;
            default -> Mode.LOG;
        };
    }

    public Mode mode() {
        return mode;
    }

    public List<Item> sign(List<String> values, Caller caller) {
        if (values == null || values.isEmpty()) {
            return List.of();
        }
        if (values.size() > MAX_ITEMS) {
            throw new VacademyException(HttpStatus.BAD_REQUEST, "At most " + MAX_ITEMS + " links per request");
        }
        String callerId = caller == null ? null : caller.userId();

        List<String> keys = new ArrayList<>(values.size());
        Set<String> needGrants = new LinkedHashSet<>();
        for (String v : values) {
            String key = PrivateMediaKey.isBucketLink(v, bucket) || isBareKey(v) ? PrivateMediaKey.keyOf(v, bucket) : null;
            keys.add(key);
            if (key != null && PrivateMediaKey.instituteOf(key) == null) {
                needGrants.add(key);
            }
        }
        Map<String, List<PrivateMediaAccess>> grantsByKey = new HashMap<>();
        if (!needGrants.isEmpty() && mode != Mode.OFF) {
            try {
                for (PrivateMediaAccess g : grantLookup.apply(needGrants)) {
                    grantsByKey.computeIfAbsent(g.getObjectKey(), k -> new ArrayList<>()).add(g);
                }
            } catch (Exception e) {
                log.warn("PRIVATE_MEDIA_SIGN grant lookup failed: {}", e.getMessage());
            }
        }

        Date expiresAt = new Date(System.currentTimeMillis() + ttlMinutes * 60_000L);
        List<Item> out = new ArrayList<>(values.size());
        for (int i = 0; i < values.size(); i++) {
            String value = values.get(i);
            String key = keys.get(i);
            if (key == null) {
                out.add(new Item(value, looksPrivate(value) ? "INVALID" : "NOT_PRIVATE", null, null));
                continue;
            }
            if (mode == Mode.OFF) {
                out.add(new Item(value, "DISABLED", null, null));
                continue;
            }
            Reason reason = PrivateMediaAccessPolicy.decide(key, caller,
                    grantsByKey.getOrDefault(key, Collections.emptyList()));
            if (!reason.allowed()) {
                String institute = PrivateMediaKey.instituteOf(key);
                if (mode == Mode.ENFORCE || reason == Reason.RESERVED || reason == Reason.NOT_SIGNED_IN) {
                    log.warn("PRIVATE_MEDIA_SIGN_REFUSED reason={} caller={} folder={} institute={}",
                            reason, callerId, folderOf(key), institute);
                    out.add(new Item(value, "REFUSED", null, null));
                    continue;
                }
                log.warn("PRIVATE_MEDIA_SIGN_WOULD_REFUSE reason={} caller={} folder={} institute={}",
                        reason, callerId, folderOf(key), institute);
            }
            try {
                String signed = signer.apply(key, expiresAt);
                out.add(signed == null
                        ? new Item(value, "ERROR", null, null)
                        : new Item(value, "SIGNED", signed, expiresAt.getTime()));
            } catch (Exception e) {
                log.warn("PRIVATE_MEDIA_SIGN could not sign folder={}: {}", folderOf(key), e.getMessage());
                out.add(new Item(value, "ERROR", null, null));
            }
        }
        return out;
    }

    private static boolean isBareKey(String v) {
        return v != null && !v.contains("://") && !v.isBlank();
    }

    private boolean looksPrivate(String v) {
        return v != null && bucket != null && v.toLowerCase(Locale.ROOT).contains(bucket.toLowerCase(Locale.ROOT));
    }

    /** First path segment only: keys can hold file names, which stay out of the logs. */
    private static String folderOf(String key) {
        String[] parts = key.split("/", 3);
        if (parts.length == 1) {
            return "-";
        }
        if (parts[0].length() == 36 && PrivateMediaKey.instituteOf(key) != null) {
            return parts.length == 3 ? "<institute>/" + parts[1] : "<institute>";
        }
        return parts[0];
    }
}
