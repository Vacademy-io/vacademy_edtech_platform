package vacademy.io.notification_service.config;

import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.Predicate;
import jakarta.persistence.criteria.Root;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.notification_service.features.notification_log.entity.NotificationLog;
import vacademy.io.notification_service.features.notification_log.repository.NotificationLogRepository;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Supplier;

/**
 * Message-history lookups by e-mail address or phone (and by message id) match the address,
 * not the institute, so staff of one institute could read what another institute sent to the
 * same person. This keeps only rows of the caller's {@code clientId} institute.
 *
 * <p>Which rows belong to the caller's institute:
 * <ul>
 *   <li>a row with an institute recorded: only when it is that institute;</li>
 *   <li>a row with none (older mail): only when every attributed message of that address or user
 *       is that institute's, so there is no other institute it could have come from;</li>
 *   <li>a sign-in code with no institute recorded: never, it is not message history.</li>
 * </ul>
 *
 * <p>Mode from {@code security.message-history.institute-filter.mode} (env
 * {@code MESSAGE_HISTORY_INSTITUTE_FILTER_MODE}): {@code off} does nothing; {@code log}
 * returns every row and writes {@code MESSAGE_HISTORY_WOULD_HIDE route= count= other_institute=
 * unattributed= sign_in_code= institute=}; {@code enforce} (default) puts the rule in the query, so
 * pages stay full and totals count only what is shown. Platform super admins see everything.
 */
@Slf4j
public final class MessageHistoryInstituteFilter {

    static final String SIGN_IN_CODE_SOURCE = "OTP_SERVICE";

    private MessageHistoryInstituteFilter() {}

    /** The rows asked for: one user's, or those of one or more addresses, each with its types. */
    public record Lookup(String userId, List<String> userTypes, Map<String, List<String>> typesByChannel,
                         Instant from, Instant to) {

        public static Lookup ofUser(String userId, List<String> types, Instant from, Instant to) {
            return new Lookup(userId, types, Map.of(), from, to);
        }

        public static Lookup ofChannels(Map<String, List<String>> typesByChannel, Instant from, Instant to) {
            return new Lookup(null, List.of(), typesByChannel, from, to);
        }
    }

    static String mode() {
        String m = System.getProperty("security.message-history.institute-filter.mode");
        if (m == null) {
            m = System.getenv("MESSAGE_HISTORY_INSTITUTE_FILTER_MODE");
        }
        return m == null ? "enforce" : m.trim().toLowerCase(Locale.ROOT);
    }

    public static boolean isEnforcing() {
        return "enforce".equals(mode());
    }

    /** True when rows must be limited to {@code clientId} for this caller. */
    public static boolean applies(CustomUserDetails user, String clientId) {
        return user != null && clientId != null && !clientId.isBlank()
                && !InstituteStaffAccess.isPlatformSuperAdmin(user);
    }

    /**
     * One page of history, newest first. Without an institute to limit to, or while not enforcing,
     * it is what {@code everyInstitute} returns.
     */
    public static Page<NotificationLog> page(String route, NotificationLogRepository repository, Lookup lookup,
                                             String clientId, Pageable pageable,
                                             Supplier<Page<NotificationLog>> everyInstitute) {
        if (clientId == null || clientId.isBlank() || "off".equals(mode())) {
            return everyInstitute.get();
        }
        String institute = clientId.trim();
        if (isEnforcing()) {
            return repository.findAll(ownRows(repository, lookup, institute),
                    PageRequest.of(pageable.getPageNumber(), pageable.getPageSize(),
                            Sort.by(Sort.Direction.DESC, "notificationDate")));
        }
        Page<NotificationLog> page = everyInstitute.get();
        try {
            report(route, repository, lookup.userId() != null, page.getContent(), institute);
        } catch (RuntimeException e) {
            log.warn("MESSAGE_HISTORY_CHECK_FAILED route={} reason={}", route, e.getClass().getSimpleName());
        }
        return page;
    }

    /** For a single message: true when it must be answered as not found. */
    public static boolean hideSingle(String route, NotificationLogRepository repository, NotificationLog row,
                                     String clientId) {
        if (row == null || clientId == null || clientId.isBlank() || "off".equals(mode())) {
            return false;
        }
        boolean enforcing = isEnforcing();
        try {
            return report(route, repository, false, List.of(row), clientId.trim()) > 0 && enforcing;
        } catch (RuntimeException e) {
            if (enforcing) {
                throw e;
            }
            log.warn("MESSAGE_HISTORY_CHECK_FAILED route={} reason={}", route, e.getClass().getSimpleName());
            return false;
        }
    }

    private static long report(String route, NotificationLogRepository repository, boolean byUser,
                               List<NotificationLog> rows, String institute) {
        long other = 0;
        long unattributed = 0;
        long signInCodes = 0;
        Map<String, Boolean> soleInstitute = new HashMap<>();
        for (NotificationLog row : rows) {
            String recorded = row.getInstituteId();
            if (recorded != null && !recorded.isBlank()) {
                other += recorded.trim().equals(institute) ? 0 : 1;
            } else if (SIGN_IN_CODE_SOURCE.equals(row.getSource())) {
                signInCodes++;
            } else {
                String key = byUser ? row.getUserId() : row.getChannelId();
                unattributed += soleInstitute.computeIfAbsent(String.valueOf(key), k -> isOnlyInstitute(
                        byUser ? repository.findTwoInstitutesOfUser(k) : repository.findTwoInstitutesOfChannel(k),
                        institute)) ? 0 : 1;
            }
        }
        long hidden = other + unattributed + signInCodes;
        if (hidden > 0) {
            log.warn("MESSAGE_HISTORY_WOULD_HIDE route={} count={} other_institute={} unattributed={} sign_in_code={} institute={}",
                    route, hidden, other, unattributed, signInCodes, safe(institute));
        }
        return hidden;
    }

    private static boolean isOnlyInstitute(List<String> institutes, String institute) {
        return institutes != null && institutes.size() == 1 && institute.equals(institutes.get(0).trim());
    }

    private static Specification<NotificationLog> ownRows(NotificationLogRepository repository, Lookup lookup,
                                                          String institute) {
        Map<String, Boolean> soleByChannel = new HashMap<>();
        lookup.typesByChannel().keySet().forEach(channel -> soleByChannel.put(channel,
                isOnlyInstitute(repository.findTwoInstitutesOfChannel(channel), institute)));
        boolean soleOfUser = lookup.userId() != null
                && isOnlyInstitute(repository.findTwoInstitutesOfUser(lookup.userId()), institute);

        return (root, query, cb) -> {
            List<Predicate> people = new ArrayList<>();
            if (lookup.userId() != null) {
                people.add(cb.and(cb.equal(root.get("userId"), lookup.userId()),
                        root.get("notificationType").in(lookup.userTypes()),
                        ownedBy(root, cb, institute, soleOfUser)));
            }
            lookup.typesByChannel().forEach((channel, types) -> people.add(cb.and(
                    cb.equal(root.get("channelId"), channel),
                    root.get("notificationType").in(types),
                    ownedBy(root, cb, institute, soleByChannel.get(channel)))));

            List<Predicate> all = new ArrayList<>();
            all.add(cb.or(people.toArray(new Predicate[0])));
            if (lookup.from() != null) {
                all.add(cb.greaterThanOrEqualTo(root.get("notificationDate"), lookup.from()));
            }
            if (lookup.to() != null) {
                all.add(cb.lessThanOrEqualTo(root.get("notificationDate"), lookup.to()));
            }
            return cb.and(all.toArray(new Predicate[0]));
        };
    }

    private static Predicate ownedBy(Root<NotificationLog> root, CriteriaBuilder cb, String institute,
                                     boolean withUnattributed) {
        Predicate own = cb.equal(root.get("instituteId"), institute);
        if (!withUnattributed) {
            return own;
        }
        return cb.or(own, cb.and(
                cb.or(cb.isNull(root.get("instituteId")), cb.equal(root.get("instituteId"), "")),
                cb.or(cb.isNull(root.get("source")), cb.notEqual(root.get("source"), SIGN_IN_CODE_SOURCE))));
    }

    private static String safe(String id) {
        return id.matches("[A-Za-z0-9_-]{1,64}") ? id : "invalid";
    }
}
