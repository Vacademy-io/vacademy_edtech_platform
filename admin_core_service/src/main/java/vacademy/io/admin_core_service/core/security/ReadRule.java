package vacademy.io.admin_core_service.core.security;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import jakarta.annotation.PostConstruct;
import jakarta.servlet.http.HttpServletRequest;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.exceptions.VacademyException;

import java.time.Duration;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;
import java.util.function.BooleanSupplier;

/**
 * Who a reading route answers, where the route names a record by id and the answer belongs to an
 * institute or to one person.
 *
 * <p>{@code security.reads.mode}: {@code off} leaves a route as it is and looks nothing up;
 * {@code log} (default) writes {@code READ_WOULD_REFUSE route=... reason=... user=... institute=...}
 * and answers as before; {@code enforce} writes {@code READ_REFUSED ...} and the route answers 403,
 * or its empty answer where it has one. A check that cannot be made refuses nobody and writes
 * {@code READ_NOT_CHECKED}. The lines carry ids only.
 *
 * <p>{@code security.reads.same-line-minutes} (default 60): a line for the same caller, route,
 * reason and institute is written once in that many minutes, so a page that asks every few seconds
 * writes one line and not one per request. It decides lines only, never an answer. 0 writes every
 * line; a value that is not a number means 60.
 *
 * <p>{@code security.reads.watch-routes} (empty by default): while the mode is {@code enforce}, the
 * routes that are treated as in {@code log}, separated by commas: the name of a route, or
 * {@code route:reason} for one reason of it. The other modes do not read it.
 */
@Slf4j
@Component
public class ReadRule {

    public enum Mode { OFF, LOG, ENFORCE }

    static final String REFUSAL = "You do not have access to this record.";

    static final long SAME_LINE_MINUTES = 60;
    private static final long LINES_REMEMBERED = 20_000;

    private final Mode mode;
    /** Names of routes, or {@code route:reason}, that only write their line while the mode is enforce. */
    private final Set<String> watched;
    private final long sameLineMinutes;
    /** The lines written in the last {@link #sameLineMinutes} minutes; null where every line is written. */
    private final Cache<String, Boolean> written;

    @Autowired
    public ReadRule(@Value("${security.reads.mode:log}") String mode,
            @Value("${security.reads.same-line-minutes:60}") String sameLineMinutes,
            @Value("${security.reads.watch-routes:}") String watchRoutes) {
        this.mode = resolve(mode);
        this.watched = names(watchRoutes);
        this.sameLineMinutes = minutes(sameLineMinutes);
        this.written = this.sameLineMinutes == 0 ? null : Caffeine.newBuilder()
                .maximumSize(LINES_REMEMBERED)
                .expireAfterWrite(Duration.ofMinutes(this.sameLineMinutes))
                .build();
    }

    /** The rule for every route. */
    public ReadRule(String mode, String sameLineMinutes) {
        this(mode, sameLineMinutes, "");
    }

    /** The rule for every route, with every line written. */
    public ReadRule(String mode) {
        this(mode, "0");
    }

    /** The names in a setting separated by commas, in its order; blanks around and between them are dropped. */
    static Set<String> names(String setting) {
        Set<String> names = new LinkedHashSet<>();
        for (String name : (setting == null ? "" : setting).split(",")) {
            if (!name.isBlank()) {
                names.add(name.trim());
            }
        }
        return names;
    }

    static long minutes(String setting) {
        try {
            long value = Long.parseLong(setting == null ? "" : setting.trim());
            return value < 0 ? SAME_LINE_MINUTES : value;
        } catch (NumberFormatException e) {
            return SAME_LINE_MINUTES;
        }
    }

    static Mode resolve(String setting) {
        String value = setting == null ? "" : setting.trim().toLowerCase(Locale.ROOT);
        return "off".equals(value) ? Mode.OFF : "enforce".equals(value) ? Mode.ENFORCE : Mode.LOG;
    }

    @PostConstruct
    void announce() {
        log.info("Reads: security.reads.mode={}; the same line once in {} minutes (0 = every line).",
                nameOf(mode), sameLineMinutes);
        if (mode == Mode.ENFORCE && !watched.isEmpty()) {
            log.info("Reads: security.reads.watch-routes: {} only written, not refused: {}", watched.size(),
                    String.join(", ", watched));
        }
    }

    public Mode mode() {
        return mode;
    }

    /** The mode for one route and reason: log for one that is only watched, otherwise the mode of the rule. */
    private Mode modeFor(String route, String reason) {
        return mode == Mode.ENFORCE && (watched.contains(route) || watched.contains(route + ':' + reason))
                ? Mode.LOG : mode;
    }

    /**
     * Whether the route goes on as before. {@code allowed} is the rule: it is not asked while the
     * switch is off. False only in enforce mode, on a route that is not only watched, for a caller
     * the rule does not allow: the route then gives its empty answer.
     *
     * @param route  a fixed name of the route, never text of the request
     * @param reason one fixed word for what the caller lacks
     */
    public boolean allows(String route, String reason, CustomUserDetails user, BooleanSupplier allowed) {
        if (mode == Mode.OFF) {
            return true;
        }
        Mode here = modeFor(route, reason);
        boolean ok;
        try {
            ok = allowed.getAsBoolean();
        } catch (RuntimeException e) {
            String who = userId(user);
            String where = clientInstitute();
            if (writesNow("READ_NOT_CHECKED", route, reason, who, where)) {
                log.warn("READ_NOT_CHECKED route={} reason={} user={} institute={} error={} mode={}", route, reason,
                        who, where, e.getClass().getSimpleName(), nameOf(here));
            }
            return true;
        }
        if (ok) {
            return true;
        }
        String line = here == Mode.ENFORCE ? "READ_REFUSED" : "READ_WOULD_REFUSE";
        String who = userId(user);
        String where = clientInstitute();
        if (writesNow(line, route, reason, who, where)) {
            log.warn("{} route={} reason={} user={} institute={} mode={}", line, route, reason, who, where, nameOf(here));
        }
        return here != Mode.ENFORCE;
    }

    /** False when this line was written for the same caller, route, reason and institute a short while ago. */
    private boolean writesNow(String line, String route, String reason, String who, String where) {
        if (written == null) {
            return true;
        }
        String key = line + ' ' + route + ' ' + reason + ' ' + who + ' ' + where;
        return written.asMap().putIfAbsent(key, Boolean.TRUE) == null;
    }

    /** {@link #allows}, answering 403 where the route does not go on. */
    public void require(String route, String reason, CustomUserDetails user, BooleanSupplier allowed) {
        if (!allows(route, reason, user, allowed)) {
            throw new VacademyException(HttpStatus.FORBIDDEN, REFUSAL);
        }
    }

    private static String nameOf(Mode mode) {
        return mode.name().toLowerCase(Locale.ROOT);
    }

    private static String userId(CustomUserDetails user) {
        return user == null ? "-" : id(user.getUserId());
    }

    private static String id(String value) {
        String id = InstituteAccessValidator.logId(value);
        return id == null ? "-" : id;
    }

    /** The institute the request says it is made in (the clientId header); "-" without one. */
    private static String clientInstitute() {
        if (RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attributes) {
            HttpServletRequest request = attributes.getRequest();
            return id(request.getHeader("clientId"));
        }
        return "-";
    }
}
