package vacademy.io.admin_core_service.features.fee_control.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;
import vacademy.io.admin_core_service.features.fee_control.repository.FeeDayCloseRepository;
import vacademy.io.admin_core_service.features.institute.service.InstituteTimezoneService;
import vacademy.io.admin_core_service.features.user_subscription.entity.PaymentLog;
import vacademy.io.admin_core_service.features.user_subscription.service.PaymentDateDefaults;
import vacademy.io.common.exceptions.VacademyException;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Collection;
import java.util.Collections;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.Supplier;

/**
 * The date rules an institute has put on its hand-recorded fee payments, checked in one place
 * by every route that records, voids or deletes one.
 *
 * <p>Three opt-in rules, each off until the institute sets it:
 * <ul>
 *   <li>a period lock ({@code fee_period_lock}): nothing dated on or before the locked date
 *       is recorded, voided or deleted;</li>
 *   <li>payment-date limits ({@code FEE_CONTROL_SETTING.maxBackdateDays},
 *       {@code allowFutureDatedPayments}): how far from today a new payment may be dated;</li>
 *   <li>day close ({@code FEE_CONTROL_SETTING.dayClose} and {@code fee_day_close}): a day a
 *       centre has closed takes no further payment, void or delete for that centre.</li>
 * </ul>
 * Nobody is exempt, an institute admin included: the lock is released, or the day reopened,
 * first. Changes to a bill (discount, split, stop dues, reopen, plan cancel, adjustments) are
 * not date-checked here.
 *
 * <p>A day is the payment's business date ({@link BusinessDates}) in the institute's time zone.
 *
 * <p>Cost: one read per institute per request (the institute's settings and its lock in force,
 * together). An institute with no setting and no lock stops there; the closed days are read
 * only when {@code dayClose} is on.
 */
@Slf4j
@Component
public class FeeControlGuard {

    private static final String STATE_KEY = "feeControl.state.";
    private static final String CLOSED_KEY = "feeControl.closed.";
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH);

    /** What applies to an institute right now. */
    record State(FeeControlSettings.Values settings, LocalDate lockedThrough, ZoneId zone) {

        static final State NONE = new State(FeeControlSettings.DEFAULTS, null, InstituteTimezoneService.DEFAULT_ZONE);

        boolean inert() {
            return lockedThrough == null && !settings.dayClose() && !settings.limitsPaymentDates();
        }
    }

    private final FeeDayCloseRepository dayCloseRepository;
    private final ObjectMapper objectMapper;

    @PersistenceContext
    private EntityManager entityManager;

    public FeeControlGuard(FeeDayCloseRepository dayCloseRepository, ObjectMapper objectMapper) {
        this.dayCloseRepository = dayCloseRepository;
        this.objectMapper = objectMapper;
    }

    // ------------------------------------------------------------------ recording a payment

    /** {@link #requirePaymentDateAllowed(String, Supplier, Date)} for a payment of one known centre. */
    public void requirePaymentDateAllowed(String instituteId, String subOrgId, Date paymentDate) {
        requirePaymentDateAllowed(instituteId, () -> Collections.singletonList(subOrgId), paymentDate);
    }

    /**
     * Refuses a payment about to be recorded when its date is on or before the lock, further
     * back than the institute allows, after today when that is not allowed, or on a day that
     * is closed for the centre it will be filed under.
     *
     * @param centres     the centre(s) the payment may be filed under; a null or blank entry is
     *                    the institute itself. Asked for only when the institute uses day close.
     * @param paymentDate the date that will be stored; null means today
     */
    public void requirePaymentDateAllowed(String instituteId, Supplier<? extends Collection<String>> centres,
            Date paymentDate) {
        State state = state(instituteId);
        if (state.inert()) {
            return;
        }
        LocalDate today = LocalDate.now(state.zone());
        LocalDate typed = paymentDate != null ? BusinessDates.dayOf(paymentDate) : today;
        LocalDate business = BusinessDates.of(typed, LocalDateTime.now(), state.zone());
        refuse(newPaymentRefusalOf(state.settings(), state.lockedThrough(), today, typed, business));
        if (state.settings().dayClose()) {
            Collection<String> filedUnder = centres == null ? null : centres.get();
            refuse(closedRefusalOf(closedCentres(instituteId, business), filedUnder, business));
            if (!typed.equals(business)) {
                refuse(closedRefusalOf(closedCentres(instituteId, typed), filedUnder, typed));
            }
        }
    }

    /** Non-throwing form of {@link #requirePaymentDateAllowed(String, String, Date)}: the reason, or null. */
    public String paymentDateRefusal(String instituteId, String subOrgId, Date paymentDate) {
        try {
            requirePaymentDateAllowed(instituteId, subOrgId, paymentDate);
            return null;
        } catch (VacademyException refused) {
            return refused.getMessage();
        }
    }

    // ------------------------------------------------------------------ changing a recorded payment

    /**
     * Refuses a void or a delete of a payment whose business date is on or before the lock, or
     * (for a hand-recorded payment) on a day that is closed for its centre.
     */
    public void requirePaymentChangeAllowed(String instituteId, PaymentLog payment) {
        if (payment == null) {
            return;
        }
        State state = state(instituteId);
        if (state.inert()) {
            return;
        }
        LocalDateTime writtenAt = payment.getCreatedAt() != null ? payment.getCreatedAt() : LocalDateTime.now();
        LocalDate business = BusinessDates.of(BusinessDates.dayOf(payment.getDate()), writtenAt, state.zone());
        requireChangeAllowed(instituteId, payment.getSubOrgId(), business,
                PaymentDateDefaults.isHandRecorded(payment.getVendor()));
    }

    /**
     * Refuses a change to an existing record of {@code subOrgId} (null = the institute itself)
     * whose business date is {@code businessDate}: on or before the lock, or on a closed day.
     */
    public void requireChangeAllowed(String instituteId, String subOrgId, LocalDate businessDate) {
        requireChangeAllowed(instituteId, subOrgId, businessDate, true);
    }

    private void requireChangeAllowed(String instituteId, String subOrgId, LocalDate businessDate,
            boolean countedInDayClose) {
        State state = state(instituteId);
        if (state.inert() || businessDate == null) {
            return;
        }
        refuse(lockRefusalOf(state.lockedThrough(), businessDate));
        if (countedInDayClose && state.settings().dayClose()) {
            refuse(closedRefusalOf(closedCentres(instituteId, businessDate),
                    Collections.singletonList(subOrgId), businessDate));
        }
    }

    // ------------------------------------------------------------------ reads other parts use

    /** Whether the institute has any of these rules at all. Shares this request's read. */
    public boolean applies(String instituteId) {
        return !state(instituteId).inert();
    }

    /** Whether the institute has turned day close on. Shares this request's read. */
    public boolean dayCloseEnabled(String instituteId) {
        return state(instituteId).settings().dayClose();
    }

    /** The institute's fee control settings. Shares this request's read; defaults when none are saved. */
    public FeeControlSettings.Values settingsOf(String instituteId) {
        return state(instituteId).settings();
    }

    /** The institute's time zone as the guard resolves it. */
    public ZoneId zoneOf(String instituteId) {
        return state(instituteId).zone();
    }

    /** Drops what this request has remembered about the institute, after its lock or a close changed. */
    public void forget(String instituteId) {
        RequestAttributes request = RequestContextHolder.getRequestAttributes();
        if (request == null || instituteId == null) {
            return;
        }
        for (String name : request.getAttributeNames(RequestAttributes.SCOPE_REQUEST)) {
            if (name.equals(STATE_KEY + instituteId) || name.startsWith(CLOSED_KEY + instituteId + ".")) {
                request.removeAttribute(name, RequestAttributes.SCOPE_REQUEST);
            }
        }
    }

    // ------------------------------------------------------------------ the decisions

    /** A refusal: the sentence shown and the code that names the rule ({@link FeeControlRefusal}). */
    record Refusal(String code, String message) {
    }

    private static String sentence(Refusal refusal) {
        return refusal == null ? null : refusal.message();
    }

    /** Why a new payment is refused, or null. {@code typed} is the date stored, {@code business} the day it counts on. */
    static String newPaymentRefusal(FeeControlSettings.Values settings, LocalDate lockedThrough, LocalDate today,
            LocalDate typed, LocalDate business) {
        return sentence(newPaymentRefusalOf(settings, lockedThrough, today, typed, business));
    }

    static Refusal newPaymentRefusalOf(FeeControlSettings.Values settings, LocalDate lockedThrough, LocalDate today,
            LocalDate typed, LocalDate business) {
        if (!settings.allowFutureDatedPayments() && typed.isAfter(today)) {
            return new Refusal(FeeControlRefusal.FUTURE_DATE,
                    "A payment cannot be dated after today (" + DAY.format(today) + ").");
        }
        if (settings.maxBackdateDays() != null) {
            LocalDate earliest = today.minusDays(settings.maxBackdateDays());
            if (typed.isBefore(earliest)) {
                return new Refusal(FeeControlRefusal.BACKDATE_LIMIT, settings.maxBackdateDays() == 0
                        ? "A payment can only be dated today (" + DAY.format(today) + ")."
                        : "A payment can be dated at most " + settings.maxBackdateDays()
                                + (settings.maxBackdateDays() == 1 ? " day" : " days") + " back (earliest "
                                + DAY.format(earliest) + ").");
            }
        }
        Refusal locked = lockRefusalOf(lockedThrough, typed);
        return locked != null ? locked : lockRefusalOf(lockedThrough, business);
    }

    static String lockRefusal(LocalDate lockedThrough, LocalDate day) {
        return sentence(lockRefusalOf(lockedThrough, day));
    }

    static Refusal lockRefusalOf(LocalDate lockedThrough, LocalDate day) {
        if (lockedThrough != null && day != null && !day.isAfter(lockedThrough)) {
            return new Refusal(FeeControlRefusal.PERIOD_LOCKED,
                    "Payments dated on or before " + DAY.format(lockedThrough) + " are locked.");
        }
        return null;
    }

    /**
     * @param closedCentres centres whose {@code day} is closed, '' for the institute itself
     * @param filedUnder    the centre(s) the payment is filed under; null or blank = the institute
     */
    static String closedRefusal(Set<String> closedCentres, Collection<String> filedUnder, LocalDate day) {
        return sentence(closedRefusalOf(closedCentres, filedUnder, day));
    }

    static Refusal closedRefusalOf(Set<String> closedCentres, Collection<String> filedUnder, LocalDate day) {
        if (closedCentres == null || closedCentres.isEmpty()) {
            return null;
        }
        Collection<String> centres = filedUnder == null || filedUnder.isEmpty()
                ? Collections.singletonList((String) null) : filedUnder;
        for (String centre : centres) {
            boolean institute = !StringUtils.hasText(centre);
            if (closedCentres.contains(institute ? "" : centre)) {
                return new Refusal(FeeControlRefusal.DAY_CLOSED,
                        DAY.format(day) + (institute ? " is closed." : " is closed for this centre."));
            }
        }
        return null;
    }

    private static void refuse(Refusal refusal) {
        if (refusal != null) {
            throw new FeeControlRefusal(refusal.code(), refusal.message());
        }
    }

    // ------------------------------------------------------------------ the reads

    private State state(String instituteId) {
        if (!StringUtils.hasText(instituteId)) {
            return State.NONE;
        }
        RequestAttributes request = RequestContextHolder.getRequestAttributes();
        String key = STATE_KEY + instituteId;
        if (request != null && request.getAttribute(key, RequestAttributes.SCOPE_REQUEST) instanceof State known) {
            return known;
        }
        State state = load(instituteId);
        if (request != null) {
            request.setAttribute(key, state, RequestAttributes.SCOPE_REQUEST);
        }
        return state;
    }

    /** One statement: the institute's settings text and the furthest lock in force. */
    private State load(String instituteId) {
        try {
            @SuppressWarnings("unchecked")
            List<Object[]> rows = entityManager.createNativeQuery("""
                            SELECT i.setting_json,
                                   (SELECT MAX(l.locked_through)
                                      FROM fee_period_lock l
                                     WHERE l.institute_id = i.id
                                       AND l.released_at IS NULL)
                              FROM institutes i
                             WHERE i.id = :instituteId
                            """)
                    .setParameter("instituteId", instituteId)
                    .getResultList();
            if (rows.isEmpty()) {
                return State.NONE;
            }
            String settingJson = rows.get(0)[0] == null ? null : rows.get(0)[0].toString();
            LocalDate lockedThrough = toLocalDate(rows.get(0)[1]);
            boolean configured = settingJson != null && settingJson.contains(FeeControlSettings.KEY);
            if (!configured && lockedThrough == null) {
                return State.NONE;
            }
            JsonNode settings = objectMapper.readTree(settingJson == null ? "{}" : settingJson).path("setting");
            FeeControlSettings.Values values = configured
                    ? FeeControlSettings.parse(settings.path(FeeControlSettings.KEY).path("data"))
                    : FeeControlSettings.DEFAULTS;
            ZoneId zone = InstituteTimezoneService.safeZone(
                    settings.path("LANGUAGE_SETTING").path("data").path("timezone").asText(null));
            return new State(values, lockedThrough, zone);
        } catch (Exception e) {
            log.warn("fee_control.state_read_failed instituteId={}: {}", instituteId, e.getMessage());
            return State.NONE;
        }
    }

    private Set<String> closedCentres(String instituteId, LocalDate day) {
        RequestAttributes request = RequestContextHolder.getRequestAttributes();
        String key = CLOSED_KEY + instituteId + "." + day;
        if (request != null && request.getAttribute(key, RequestAttributes.SCOPE_REQUEST) instanceof Set<?> known) {
            @SuppressWarnings("unchecked")
            Set<String> cached = (Set<String>) known;
            return cached;
        }
        Set<String> closed = new HashSet<>(dayCloseRepository.findClosedCentres(instituteId, day));
        if (request != null) {
            request.setAttribute(key, closed, RequestAttributes.SCOPE_REQUEST);
        }
        return closed;
    }

    private static LocalDate toLocalDate(Object value) {
        if (value == null) {
            return null;
        }
        if (value instanceof LocalDate date) {
            return date;
        }
        if (value instanceof java.sql.Date date) {
            return date.toLocalDate();
        }
        return LocalDate.parse(value.toString().substring(0, 10));
    }
}
