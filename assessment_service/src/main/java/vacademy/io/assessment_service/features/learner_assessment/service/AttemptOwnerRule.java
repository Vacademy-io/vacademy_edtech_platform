package vacademy.io.assessment_service.features.learner_assessment.service;

import jakarta.annotation.PostConstruct;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import vacademy.io.assessment_service.core.config.RegistrationUserDetails;
import vacademy.io.assessment_service.core.security.AssessmentInstituteGuard;
import vacademy.io.assessment_service.core.security.RecordInstituteChecks;
import vacademy.io.assessment_service.core.security.SignedTokenIdentity;
import vacademy.io.assessment_service.features.assessment.entity.Assessment;
import vacademy.io.assessment_service.features.assessment.entity.AssessmentInstituteMapping;
import vacademy.io.assessment_service.features.assessment.entity.AssessmentSetMapping;
import vacademy.io.assessment_service.features.assessment.entity.AssessmentUserRegistration;
import vacademy.io.assessment_service.features.assessment.entity.StudentAttempt;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.auth.util.SuperAdminAuthUtil;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * Whose attempt it is, on the routes that act on one attempt.
 *
 * <p><b>Saving, handing in and reopening</b> (status/update, status/submit, status/restart). The
 * rule compares the verified token of the request with the attempt's own registration:
 * <ul>
 *   <li>{@code basis=id}: the token's signed user id is the user id of the registration;</li>
 *   <li>{@code basis=name_own_row}: it is not, or the token carries none, and the token's
 *       username is the non-blank username of the registration. The two are compared as the
 *       lookup of a registration compares them: the token subject in its cleaned form against the
 *       stored text, exactly, case included;</li>
 *   <li>{@code basis=neither}: none of the two;</li>
 *   <li>{@code basis=unknown}: the request holds no verified token to read, and the check of the
 *       route decides in every mode.</li>
 * </ul>
 * In enforce mode the caller with basis id or name_own_row is the owner; anyone else is refused
 * like any caller of an attempt that is not theirs, except a platform super admin by the token's
 * signed user id. {@code assessment.attempt-owner.name-on-own-row=refuse} (env
 * ASSESSMENT_ATTEMPT_OWNER_NAME_ON_OWN_ROW, applied in enforce mode only; {@code allow} is the
 * default and any other value) refuses name_own_row as well. {@code ATTEMPT_IDENTITY_MISMATCH} is
 * written when the basis is not id, or when the check of the route and this rule decide
 * differently; {@code today} is what the check of the route says, {@code pass} or {@code refuse}.
 * Nothing is read for it: the attempt and its registration are the ones the route has loaded.
 *
 * <p><b>Acting on a learner's attempt as staff</b> (starting it, handing in an uploaded sheet, and
 * any other operation of the shared check). A caller who is not the owner passes with a staff
 * authority. {@code ATTEMPT_STAFF_BRANCH_USED} is written for such a pass, with
 * {@code same_institute}: {@code true} = the attempt is of the institute in the {@code clientId}
 * header, by its registration or the test's mapping as {@link RecordInstituteChecks} reads it, and
 * the caller is staff of that institute by the rule of {@link AssessmentInstituteGuard};
 * {@code false} = it is not, or they are not; {@code unknown} = one of the two is not known, or
 * the caller is a platform super admin and nothing was asked. {@code reason} says which. The
 * attempt's institute costs one statement in log and enforce mode. Whether the caller is staff is
 * mostly in their authorities; where a learner role stands next to another authority, auth-service
 * and admin_core know it. Enforce mode asks them ({@code reason=unknown} when there is no answer)
 * and refuses {@code false} only. Log mode asks nobody and reads nothing kept from another request:
 * for such a caller it writes {@code reason=not_cached}. The owner costs nothing. On the three
 * routes above only a platform super admin passes this way; the line is written for them too and
 * nothing is read.
 *
 * <p><b>Handing in an uploaded sheet.</b> An id that names no set is ignored in every mode. A set
 * of another test is not linked in enforce mode ({@code MANUAL_SUBMIT_SET_NOT_OF_TEST}). The
 * evaluators come from the test's mapping to the institute the request names. In enforce mode
 * they come from its mapping to the institute of the attempt's registration where it has one,
 * else to the named institute, else from any mapping it has.
 * {@code MANUAL_SUBMIT_INSTITUTE_DIFFERS} is written when that is another mapping than the named
 * institute's. The named institute's mapping is read in every mode, and at most one more read
 * follows it in log and enforce mode.
 *
 * <p>{@code assessment.attempt-owner.mode} (env ASSESSMENT_ATTEMPT_OWNER_MODE): {@code off} =
 * nothing is checked or written; {@code log} (default, and any unknown value) = the lines are
 * written and nothing else changes; {@code enforce} = as above. No error of the rule reaches the
 * caller, and a line that cannot be written leaves the decision as it is. A line is written once
 * within ten minutes for the same attempt, route and finding: ATTEMPT_IDENTITY_MISMATCH per basis
 * and per {@code today}, ATTEMPT_STAFF_BRANCH_USED per reason and caller, the two lines of a sheet
 * per attempt. The lines carry ids and fixed words only.
 */
@Slf4j
@Component
public class AttemptOwnerRule {

    /** The operations of the three routes that compare the token, and their names in a line. */
    private static final Map<String, String> STATUS_ROUTES = Map.of(
            "status-update", "update", "submit", "submit", "restart", "restart");

    private static final StaffAnswer NOT_ASKED = new StaffAnswer("unknown", "super_admin");
    private static final StaffAnswer UNREAD = new StaffAnswer("unknown", "unknown");
    private static final StaffAnswer NOT_CACHED = new StaffAnswer("unknown", "not_cached");

    /** The rule the shared check asks: the configured one once the service has started. */
    private static volatile AttemptOwnerRule current = new AttemptOwnerRule("log", "allow", null, null);

    private final String mode;
    private final String nameOnOwnRow;
    private final AssessmentInstituteGuard instituteGuard;
    private final RecordInstituteChecks records;
    private final AttemptLines.Limiter lines;

    @Autowired
    public AttemptOwnerRule(@Value("${assessment.attempt-owner.mode:log}") String mode,
                            @Value("${assessment.attempt-owner.name-on-own-row:allow}") String nameOnOwnRow,
                            AssessmentInstituteGuard instituteGuard, RecordInstituteChecks records) {
        this(mode, nameOnOwnRow, instituteGuard, records, new AttemptLines.Limiter());
    }

    AttemptOwnerRule(String mode, String nameOnOwnRow, AssessmentInstituteGuard instituteGuard,
                     RecordInstituteChecks records, AttemptLines.Limiter lines) {
        String given = mode == null ? "" : mode.trim().toLowerCase(Locale.ROOT);
        this.mode = Set.of("off", "enforce").contains(given) ? given : "log";
        String name = nameOnOwnRow == null ? "" : nameOnOwnRow.trim().toLowerCase(Locale.ROOT);
        this.nameOnOwnRow = "refuse".equals(name) ? name : "allow";
        this.instituteGuard = instituteGuard;
        this.records = records;
        this.lines = lines;
    }

    /** Makes this the rule the shared check asks, and says once how it is configured. */
    @PostConstruct
    public void install() {
        log.info("assessment.attempt-owner.mode={}", mode);
        log.info("assessment.attempt-owner.name-on-own-row={}", nameOnOwnRow);
        current = this;
    }

    public static AttemptOwnerRule current() {
        return current;
    }

    /**
     * What this rule says about one call of the shared check.
     *
     * @param owner        the caller's user id is the one on the attempt's registration
     * @param allowedToday the caller passes as that owner or by a staff authority
     * @return {@code TRUE} = the request goes on, {@code FALSE} = it is refused, null = as
     *         {@code allowedToday} says
     */
    public Boolean decide(StudentAttempt attempt, CustomUserDetails user, String operation, boolean owner,
                          boolean allowedToday) {
        if ("off".equals(mode)) {
            return null;
        }
        try {
            if (STATUS_ROUTES.containsKey(operation)) {
                return onStatusRoute(operation, attempt, user, owner, allowedToday);
            }
            return owner || !allowedToday ? null : throughStaffBranch(operation, attempt, user);
        } catch (RuntimeException e) {
            noteNotApplied(operation, e);
            return null;
        }
    }

    private Boolean onStatusRoute(String operation, StudentAttempt attempt, CustomUserDetails user, boolean owner,
                                  boolean allowedToday) {
        SignedTokenIdentity token = SignedTokenIdentity.current();
        AssessmentUserRegistration own = attempt.getRegistration();
        String basis = basis(token, own);
        boolean enforce = "enforce".equals(mode);
        boolean ownerByToken = switch (basis) {
            case "id" -> true;
            case "name_own_row" -> !(enforce && "refuse".equals(nameOnOwnRow));
            default -> false;
        };
        boolean ruled = "unknown".equals(basis) ? allowedToday
                : ownerByToken || SuperAdminAuthUtil.isSuperAdminUserId(token.userId());
        if (!"id".equals(basis) || ruled != allowedToday) {
            write(() -> mismatchLine(STATUS_ROUTES.get(operation), attempt, basis, allowedToday, token, own, user));
        }
        // Whoever passes without being the owner, by the decision that counts in this mode.
        boolean byToken = enforce && !"unknown".equals(basis);
        if (byToken ? ruled && !ownerByToken : allowedToday && !owner) {
            String caller = byToken ? token.userId() : user.getUserId();
            write(() -> staffLine(operation, attempt, caller, AttemptLines.header("clientId"),
                    SuperAdminAuthUtil.isSuperAdminUserId(caller) ? NOT_ASKED : UNREAD));
        }
        return enforce ? ruled : null;
    }

    /** Writes a line. The decision is made by then: a line that cannot be written leaves it as it is. */
    private static void write(Runnable line) {
        try {
            line.run();
        } catch (RuntimeException e) {
            // The request goes on without its line.
        }
    }

    private static String basis(SignedTokenIdentity token, AssessmentUserRegistration own) {
        if (token == null) {
            return "unknown";
        }
        if (own == null) {
            return "neither";
        }
        if (token.userId() != null && token.userId().equals(own.getUserId())) {
            return "id";
        }
        String name = own.getUsername();
        return token.username() != null && name != null && !name.isBlank() && token.username().equals(name)
                ? "name_own_row" : "neither";
    }

    private void mismatchLine(String route, StudentAttempt attempt, String basis, boolean allowedToday,
                              SignedTokenIdentity token, AssessmentUserRegistration own, CustomUserDetails user) {
        String today = allowedToday ? "pass" : "refuse";
        if (!lines.first("owner|" + route + "|" + attempt.getId() + "|" + basis + "|" + today)) {
            return;
        }
        log.warn("ATTEMPT_IDENTITY_MISMATCH route={} attempt={} basis={} today={} token_user={} registration_user={}"
                        + " row_user={} own_row={} header_institute={} attempt_institute={} mode={} app={}",
                route, AttemptLines.id(attempt.getId()), basis, today,
                AttemptLines.idOrNone(token == null ? null : token.userId()),
                AttemptLines.id(own == null ? null : own.getUserId()),
                AttemptLines.idOrNone(user.getUserId()), ownRow(user, own),
                AttemptLines.id(AttemptLines.header("clientId")),
                AttemptLines.id(own == null ? null : own.getInstituteId()), mode, AttemptLines.app());
    }

    /** Whether the row the caller was built from is the attempt's own registration. */
    private static String ownRow(CustomUserDetails user, AssessmentUserRegistration own) {
        if (!(user instanceof RegistrationUserDetails row) || row.getRegistrationId() == null) {
            return "unknown";
        }
        return String.valueOf(own != null && row.getRegistrationId().equals(own.getId()));
    }

    private record StaffAnswer(String sameInstitute, String reason) {
    }

    private Boolean throughStaffBranch(String operation, StudentAttempt attempt, CustomUserDetails user) {
        String header = AttemptLines.header("clientId");
        StaffAnswer answer = SuperAdminAuthUtil.isSuperAdminUserId(user.getUserId())
                ? NOT_ASKED : staffOfTheAttemptsInstitute(attempt, user, header);
        write(() -> staffLine(operation, attempt, user.getUserId(), header, answer));
        return "enforce".equals(mode) && "false".equals(answer.sameInstitute()) ? Boolean.FALSE : null;
    }

    private void staffLine(String operation, StudentAttempt attempt, String caller, String header, StaffAnswer answer) {
        if (!lines.first("staff|" + operation + "|" + attempt.getId() + "|" + answer.reason() + "|" + caller)) {
            return;
        }
        AssessmentUserRegistration own = attempt.getRegistration();
        log.warn("ATTEMPT_STAFF_BRANCH_USED operation={} attempt={} caller={} header_institute={}"
                        + " attempt_institute={} same_institute={} mode={} reason={} app={}",
                AttemptLines.id(operation), AttemptLines.id(attempt.getId()), AttemptLines.id(caller),
                AttemptLines.id(header), AttemptLines.id(own == null ? null : own.getInstituteId()),
                answer.sameInstitute(), mode, answer.reason(), AttemptLines.app());
    }

    private StaffAnswer staffOfTheAttemptsInstitute(StudentAttempt attempt, CustomUserDetails user, String header) {
        if (header == null || header.isBlank()) {
            return new StaffAnswer("false", "no_header_institute");
        }
        if (records == null || instituteGuard == null) {
            return UNREAD;
        }
        boolean enforce = "enforce".equals(mode);
        AssessmentInstituteGuard.Staff staff;
        try {
            boolean ofInstitute = records.refusal(header, user.getUserId(), new AssessmentInstituteGuard.Claim(false,
                    List.of(), List.of(), List.of(), List.of(attempt.getId()), List.of(), List.of(), List.of(),
                    List.of(), List.of(), List.of(), List.of())) == null;
            if (!ofInstitute) {
                return new StaffAnswer("false", "other_institute");
            }
            // Asking auth-service or admin_core can take seconds, and only enforce mode needs the answer.
            staff = instituteGuard.staffOf(user, header, enforce);
        } catch (RuntimeException e) {
            return UNREAD;
        }
        return switch (staff) {
            case YES -> new StaffAnswer("true", "staff_of_institute");
            case NO -> new StaffAnswer("false", "not_staff_of_institute");
            case UNKNOWN -> enforce ? UNREAD : NOT_CACHED;
        };
    }

    /**
     * Handing in an uploaded sheet: whether the set found for the id the request carries is linked
     * to the attempt.
     */
    public boolean linksSet(StudentAttempt attempt, Assessment assessment, AssessmentSetMapping set) {
        if ("off".equals(mode)) {
            return true;
        }
        try {
            Assessment of = set.getAssessment();
            if (of != null && of.getId() != null && of.getId().equals(assessment.getId())) {
                return true;
            }
            write(() -> {
                if (lines.first("set|" + attempt.getId())) {
                    log.warn("MANUAL_SUBMIT_SET_NOT_OF_TEST attempt={} mode={} app={}",
                            AttemptLines.id(attempt.getId()), mode, AttemptLines.app());
                }
            });
            return !"enforce".equals(mode);
        } catch (RuntimeException e) {
            noteNotApplied("set", e);
            return true;
        }
    }

    /**
     * Handing in an uploaded sheet: the mapping of the test whose evaluation setting assigns the
     * evaluators, or empty when none is found.
     *
     * @param named       the institute the request names
     * @param ofInstitute reads the test's mapping to one institute
     * @param ofTest      reads every mapping of the test, the oldest first
     */
    public Optional<AssessmentInstituteMapping> mappingForManualSubmit(
            StudentAttempt attempt, String named, Function<String, Optional<AssessmentInstituteMapping>> ofInstitute,
            Supplier<List<AssessmentInstituteMapping>> ofTest) {
        Optional<AssessmentInstituteMapping> ofNamed = ofInstitute.apply(named);
        if ("off".equals(mode)) {
            return ofNamed;
        }
        try {
            Optional<AssessmentInstituteMapping> other = mappingBeforeTheNamed(attempt, named, ofNamed, ofInstitute, ofTest);
            if (other.isEmpty()) {
                return ofNamed;
            }
            write(() -> {
                if (lines.first("institute|" + attempt.getId())) {
                    log.warn("MANUAL_SUBMIT_INSTITUTE_DIFFERS attempt={} mode={} app={}",
                            AttemptLines.id(attempt.getId()), mode, AttemptLines.app());
                }
            });
            return "enforce".equals(mode) ? other : ofNamed;
        } catch (RuntimeException e) {
            noteNotApplied("institute", e);
            return ofNamed;
        }
    }

    /**
     * The mapping enforce mode takes instead of the named institute's: the one to the institute of
     * the attempt's registration, or, when the named institute has none, the first the test has.
     * Empty when the named institute's stays. One read at most.
     */
    private static Optional<AssessmentInstituteMapping> mappingBeforeTheNamed(
            StudentAttempt attempt, String named, Optional<AssessmentInstituteMapping> ofNamed,
            Function<String, Optional<AssessmentInstituteMapping>> ofInstitute,
            Supplier<List<AssessmentInstituteMapping>> ofTest) {
        AssessmentUserRegistration own = attempt.getRegistration();
        String registered = own == null ? null : own.getInstituteId();
        boolean another = registered != null && !registered.isBlank() && !registered.equals(named);
        if (ofNamed.isPresent()) {
            return another ? ofInstitute.apply(registered) : Optional.empty();
        }
        List<AssessmentInstituteMapping> all = ofTest.get();
        return all.stream().filter(mapping -> another && registered.equals(mapping.getInstituteId())).findFirst()
                .or(() -> all.stream().findFirst());
    }

    private void noteNotApplied(String operation, RuntimeException e) {
        try {
            if (lines.first("failed|" + operation + "|" + e.getClass().getSimpleName())) {
                log.warn("Attempt owner rule could not be applied to {}: {}", AttemptLines.id(operation),
                        e.getClass().getSimpleName());
            }
        } catch (RuntimeException ignored) {
            // the request goes on
        }
    }
}
