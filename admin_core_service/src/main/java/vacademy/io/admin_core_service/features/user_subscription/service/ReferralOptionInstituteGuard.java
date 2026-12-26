package vacademy.io.admin_core_service.features.user_subscription.service;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import vacademy.io.admin_core_service.core.security.InstituteStaffCheck;
import vacademy.io.admin_core_service.core.security.RuleMode;
import vacademy.io.admin_core_service.features.institute.repository.InstituteRepository;
import vacademy.io.admin_core_service.features.user_subscription.dto.ReferralOptionDTO;
import vacademy.io.admin_core_service.features.user_subscription.entity.ReferralOption;
import vacademy.io.admin_core_service.features.user_subscription.enums.ReferralOptionSource;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.exceptions.ForbiddenException;

import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

/**
 * Who may list, add, change and delete referral options ({@code /v1/referral-option}), and name
 * one in the body of an invite route ({@code /v1/enroll-invite}): someone who works in the
 * institute the option belongs to, which need not be the one the caller has selected
 * ({@link InstituteStaffCheck} says who that is), or a platform super admin.
 * <ul>
 *   <li>change: the institute of the stored option and, when the body names another source or
 *       source id, the institute the option would then belong to;</li>
 *   <li>delete: the institute of every option found; one that is not the caller's keeps them all;</li>
 *   <li>add and list: the institute the request names by its source id;</li>
 *   <li>an invite that is created or changed with options named for its payment plans: the
 *       institute of every option found, as for delete; one that is not the caller's keeps the
 *       whole request.</li>
 * </ul>
 * An option belongs to the institute in its source id when its source is INSTITUTE. One with
 * another source, without a source id or with a source id no institute has belongs to none: it is
 * for a platform super admin.
 *
 * <p>{@code security.referral-option.mode} (env SECURITY_REFERRAL_OPTION_MODE), read at startup:
 * {@code log} (default) answers every caller and writes
 * {@code REFERRAL_OPTION_WOULD_REFUSE route=... user=... institute=... reason=... mode=...} for a
 * request outside the rule, where the route is update, delete, add or list, or invite-create,
 * invite-update or invite-payment-option for an invite; {@code enforce} writes the same line and
 * answers 403 before anything is stored; {@code off} does neither. Any other value means log.
 * <ul>
 *   <li>{@code not_staff}: the caller does not work in that institute; with the institute selected
 *       this includes a learner role next to TEACHER where the institute lets learners create
 *       courses;</li>
 *   <li>{@code no_institute}: the request names none (add, list);</li>
 *   <li>{@code institute_unresolved}: the option, or the source id, belongs to no institute;</li>
 *   <li>{@code moved}: the body would give the option to an institute the caller does not work in, or
 *       to none; the line names the option's present one;</li>
 *   <li>{@code id_in_body}: an option to add came with an id. Not refused: the route leaves the id
 *       out in every mode, so what is added is always a new row.</li>
 * </ul>
 * The list is read when a page opens, so its line is written once per caller and reason in ten
 * minutes. {@code institute} is {@code -} when no institute has the id.
 *
 * <p>A lookup of the rule that fails changes no answer in {@code log} mode, where
 * {@code REFERRAL_OPTION_CHECK_FAILED route=... mode=... error=...} is written with the class of
 * the error; in {@code enforce} mode the error is the answer.
 */
@Slf4j
@Component
public class ReferralOptionInstituteGuard implements InitializingBean {

    public static final String PROPERTY = "security.referral-option.mode";

    private static final String NOT_STAFF = "not_staff";
    private static final String NO_INSTITUTE = "no_institute";
    private static final String INSTITUTE_UNRESOLVED = "institute_unresolved";
    private static final String MOVED = "moved";
    private static final String ID_IN_BODY = "id_in_body";

    private static final String LIST = "list";

    private final InstituteStaffCheck staff;
    private final InstituteRepository institutes;
    private final RuleMode mode;

    /** The time in nanoseconds; a test supplies its own. */
    LongSupplier clock = System::nanoTime;

    /** Caller and reason of the lines the list route wrote in the last ten minutes. */
    private final Cache<String, Boolean> listLines = Caffeine.newBuilder()
            .expireAfterWrite(Duration.ofMinutes(10)).maximumSize(20_000).ticker(() -> clock.getAsLong()).build();

    public ReferralOptionInstituteGuard(InstituteStaffCheck staff, InstituteRepository institutes,
                                        @Value("${" + PROPERTY + ":log}") String mode) {
        this.staff = staff;
        this.institutes = institutes;
        this.mode = RuleMode.of(mode);
    }

    @Override
    public void afterPropertiesSet() {
        log.info("Referral options are for staff of the institute they belong to: {}={}.", PROPERTY, mode);
    }

    /** True when a request outside the rule is refused. */
    public boolean enforces() {
        return mode == RuleMode.ENFORCE;
    }

    /**
     * Call with the stored option before any field of it is set.
     *
     * @throws ForbiddenException (403) in enforce mode, for a request outside the rule; so do the others
     */
    public void checkUpdate(CustomUserDetails user, ReferralOption stored, ReferralOptionDTO body) {
        check("update", user, () -> {
            String institute = instituteOf(stored.getSource(), stored.getSourceId());
            Refusal refusal = refusal(user, institute, INSTITUTE_UNRESOLVED);
            if (refusal != null) {
                return refusal;
            }
            // A null in the body leaves the stored value; an empty text replaces it.
            String afterwards = instituteOf(body.getSource() != null ? body.getSource() : stored.getSource(),
                    body.getSourceId() != null ? body.getSourceId() : stored.getSourceId());
            return Objects.equals(afterwards, institute) || staff.worksIn(user, afterwards)
                    ? null : new Refusal(MOVED, institute);
        });
    }

    /** Call with every option found for the ids of the request, before any of them is changed. */
    public void checkDelete(CustomUserDetails user, List<ReferralOption> stored) {
        check("delete", user, () -> firstRefusal(user, stored));
    }

    /**
     * Call before an invite route stores anything, with what reads the stored options its body names:
     * a save links them to the invite's payment plans. Nothing is read when the rule is off.
     *
     * @param route the route in the line: invite-create, invite-update or invite-payment-option
     */
    public void checkNamedInInvite(String route, CustomUserDetails user, Supplier<List<ReferralOption>> named) {
        check(route, user, () -> firstRefusal(user, named.get()));
    }

    /** Call before the option is stored. Leaving out an id that came with it is the route's part. */
    public void checkAdd(CustomUserDetails user, ReferralOptionDTO body) {
        String institute = instituteOf(body.getSource(), body.getSourceId());
        Refusal refusal = check("add", user, () -> refusal(user, institute,
                StringUtils.hasText(body.getSourceId()) ? INSTITUTE_UNRESOLVED : NO_INSTITUTE));
        if (mode != RuleMode.OFF && StringUtils.hasText(body.getId())) {
            write("add", user, new Refusal(ID_IN_BODY, refusal == null ? institute : refusal.institute()));
        }
    }

    /** Call before the options of {@code sourceId} are read. */
    public void checkList(CustomUserDetails user, String sourceId) {
        check(LIST, user, () -> refusal(user, sourceId, NO_INSTITUTE));
    }

    /** What the line says: why, and the institute when there is one. */
    private record Refusal(String reason, String institute) {
    }

    /** The refusal for the first institute among these options that the caller does not work in, or null. */
    private Refusal firstRefusal(CustomUserDetails user, List<ReferralOption> stored) {
        return stored.stream()
                .map(option -> instituteOf(option.getSource(), option.getSourceId())).distinct()
                .map(institute -> refusal(user, institute, INSTITUTE_UNRESOLVED))
                .filter(Objects::nonNull).findFirst().orElse(null);
    }

    /** The institute an option belongs to, or null. */
    private static String instituteOf(String source, String sourceId) {
        return ReferralOptionSource.INSTITUTE.name().equalsIgnoreCase(source) && StringUtils.hasText(sourceId)
                ? sourceId : null;
    }

    /** Null when the caller works in {@code institute}; {@code whenNone} is the reason when there is no institute. */
    private Refusal refusal(CustomUserDetails user, String institute, String whenNone) {
        if (staff.worksIn(user, institute)) {
            return null;
        }
        if (!StringUtils.hasText(institute)) {
            return new Refusal(whenNone, null);
        }
        return institutes.existsById(institute) ? new Refusal(NOT_STAFF, institute)
                : new Refusal(INSTITUTE_UNRESOLVED, null);
    }

    /** Null when the request is inside the rule or the rule is off. */
    private Refusal check(String route, CustomUserDetails user, Supplier<Refusal> rule) {
        if (mode == RuleMode.OFF) {
            return null;
        }
        Refusal refusal;
        try {
            refusal = rule.get();
        } catch (RuntimeException e) {
            if (enforces()) {
                throw e;
            }
            log.warn("REFERRAL_OPTION_CHECK_FAILED route={} mode={} error={}", route, mode,
                    e.getClass().getSimpleName());
            return null; // log mode changes no answer, not even when a lookup fails
        }
        if (refusal == null) {
            return null;
        }
        if (!LIST.equals(route) || firstInTenMinutes(user, refusal.reason())) {
            write(route, user, refusal);
        }
        if (enforces()) {
            throw new ForbiddenException("Only staff of the institute a referral option belongs to can do this");
        }
        return refusal;
    }

    private boolean firstInTenMinutes(CustomUserDetails user, String reason) {
        String caller = user == null ? null : user.getUserId();
        return listLines.asMap().putIfAbsent(caller + "|" + reason, Boolean.TRUE) == null;
    }

    private void write(String route, CustomUserDetails user, Refusal refusal) {
        log.info("REFERRAL_OPTION_WOULD_REFUSE route={} user={} institute={} reason={} mode={}", route,
                InstituteStaffCheck.logId(user == null ? null : user.getUserId()),
                InstituteStaffCheck.logId(refusal.institute()), refusal.reason(), mode);
    }
}
