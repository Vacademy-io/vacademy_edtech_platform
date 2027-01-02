package vacademy.io.assessment_service.features.learner_assessment.service;

import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import vacademy.io.assessment_service.core.security.AssessmentInstituteGuard;
import vacademy.io.assessment_service.core.security.AssessmentInstituteGuard.Staff;
import vacademy.io.assessment_service.core.security.TimeLimitedInternalClient;
import vacademy.io.assessment_service.core.security.TimeLimitedInternalClient.NoAnswer;
import vacademy.io.assessment_service.features.assessment.entity.AssessmentBatchRegistration;
import vacademy.io.assessment_service.features.learner_assessment.service.BatchEnrolmentLookup.Batch;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.core.utils.TextSanitizer;
import vacademy.io.common.exceptions.ForbiddenException;
import vacademy.io.common.exceptions.VacademyException;
import vacademy.io.common.student.dto.BasicParticipantDTO;

import javax.sql.DataSource;
import java.sql.Types;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

/**
 * Who gets a registration when a test is opened. It speaks only where the start creates one from a
 * batch: the caller has none for this test, and a batch they name is one of the test's. A learner
 * is registered from the first such batch in which admin_core has an active enrolment of theirs
 * ({@link BatchEnrolmentLookup}); staff of the institute the test is opened in, by the rule of
 * {@link AssessmentInstituteGuard}, and platform super admins from the first one named. The
 * registration carries the caller's own user id.
 *
 * <p>{@code assessment.start-registration.mode} (env ASSESSMENT_START_REGISTRATION_MODE):
 * <ul>
 *   <li>{@code off}: a registration is created as the request says; nothing of the rule runs.</li>
 *   <li>{@code log} (default, and any unknown value): a registration is created as the request says,
 *       and nothing is asked before the answer. Once it is committed it is checked in the background
 *       ({@link StartRegistrationChecker}) by the code enforce mode decides with, and lines say what
 *       was found: TEST_START_NOT_ENROLLED, TEST_START_OTHER_USER_NAMED and
 *       TEST_START_OTHER_USERNAME_NAMED (every mode stores the username the request names).</li>
 *   <li>{@code enforce}: the check comes before the manager and its transaction. 403 without an
 *       active enrolment; 429 for a caller who has
 *       {@code assessment.start-registration.checks-per-caller} checks under way. The same lines
 *       are written.</li>
 * </ul>
 *
 * <p>A test starts unchecked when admin_core, or auth-service for a learner who may be staff too,
 * does not answer: from the first batch named, with TEST_START_CHECK_FAILED. When the exam database
 * does not answer, the start fails. Lines carry ids, stored statuses and fixed words; a value
 * that is no plain id is written as invalid.
 */
@Slf4j
@Component
public class StartRegistrationRule {

    private static final String NOT_ENROLLED = "You are not enrolled in a batch this assessment is assigned to";
    private static final String TRY_AGAIN = "The test could not be opened just now. Please try again in a moment.";

    /** The batches of the test, when it is found by the institute named and the caller has no registration for it. */
    private static final String BATCHES_OF_THE_TEST_WITHOUT_A_REGISTRATION = """
            SELECT abr.batch_id, abr.institute_id
              FROM assessment_batch_registration abr
             WHERE abr.assessment_id = :assessment
               AND EXISTS (SELECT 1 FROM assessment_institute_mapping aim
                            WHERE aim.assessment_id = :assessment AND aim.institute_id = :institute)
               AND NOT EXISTS (SELECT 1 FROM assessment_user_registration r
                                WHERE r.assessment_id = :assessment AND r.user_id = :user)
            """;

    private static final int STATEMENT_LIMIT_SECONDS = 2;

    private static final Pattern ID = Pattern.compile("[A-Za-z0-9_-]{1,64}");

    private final String mode;
    private final int checksPerCaller;
    private final Duration staffLimit;
    private final NamedParameterJdbcTemplate jdbc;
    private final AssessmentInstituteGuard guard;
    private final BatchEnrolmentLookup enrolments;
    private final TimeLimitedInternalClient client;
    private final StartRegistrationChecker checker;
    /** Enforce mode: how many checks are under way for a caller. */
    private final Map<String, Integer> checksUnderWay = new ConcurrentHashMap<>();

    public StartRegistrationRule(@Value("${assessment.start-registration.mode:log}") String mode,
                                 @Value("${assessment.start-registration.checks-per-caller:2}") int checksPerCaller,
                                 @Value("${assessment.start-registration.staff.limit-ms:2000}") long staffLimitMs,
                                 DataSource dataSource, AssessmentInstituteGuard guard,
                                 BatchEnrolmentLookup enrolments, TimeLimitedInternalClient client) {
        String given = mode == null ? "" : mode.trim().toLowerCase(Locale.ROOT);
        this.mode = Set.of("off", "enforce").contains(given) ? given : "log";
        this.checksPerCaller = checksPerCaller;
        JdbcTemplate timed = new JdbcTemplate(dataSource);
        timed.setQueryTimeout(STATEMENT_LIMIT_SECONDS);
        this.jdbc = new NamedParameterJdbcTemplate(timed);
        this.guard = guard;
        this.enrolments = enrolments;
        this.client = client;
        this.staffLimit = Duration.ofMillis(staffLimitMs);
        this.checker = "log".equals(this.mode) ? new StartRegistrationChecker() : null;
    }

    @PreDestroy
    void stop() {
        if (checker != null) {
            checker.stop();
        }
    }

    /** One request to open a test, as the controller hands it to the manager. It lives as long as the request. */
    public record Opening(CustomUserDetails user, String clientId, String assessmentId, String instituteId, Decision decision) {
        @Override
        public String toString() {
            return "Opening";
        }
    }

    /** The caller as the check needs them: ids and, when the assigned roles decide on staff, the names of the authorities. */
    private record Caller(String userId, String assessmentId, String instituteId, Staff staff, Set<String> authorities) {
    }

    /** A registration from a batch: the batches of the test that were named, and what the body names that is not the caller's. */
    private record Start(Caller caller, List<Batch> named, String otherUserId, boolean otherUsername) {
    }

    /**
     * What was found out about the caller: any batch will do (staff, or no answer: {@code failure} says why),
     * or the stored statuses of their enrolment rows in each named batch.
     */
    record Decision(boolean anyBatch, String failure, Map<Batch, List<String>> statuses) {
        boolean admits(Batch batch) {
            return anyBatch || BatchEnrolmentLookup.isActive(statuses.getOrDefault(batch, List.of()));
        }
    }

    public boolean isEnforced() {
        return "enforce".equals(mode);
    }

    /**
     * Before the manager and its transaction. Enforce mode finds out here what the manager needs to know;
     * otherwise nothing is asked. 429 when the caller has as many checks under way as they may have.
     */
    public Opening opening(CustomUserDetails user, String clientId, String assessmentId, String instituteId, String batchIds) {
        Opening opening = new Opening(user, clientId, assessmentId, instituteId, null);
        return isEnforced() ? new Opening(user, clientId, assessmentId, instituteId, check(opening, batchIds)) : opening;
    }

    /** Null = no registration can come of this request: the caller has one, or no batch of the test is named. */
    private Decision check(Opening opening, String batchIds) {
        if (!StringUtils.hasText(batchIds)) {
            return null;
        }
        List<String> ids = Arrays.asList(batchIds.split(","));
        List<Batch> named = jdbc.query(BATCHES_OF_THE_TEST_WITHOUT_A_REGISTRATION, new MapSqlParameterSource()
                        .addValue("assessment", opening.assessmentId(), Types.VARCHAR)
                        .addValue("institute", opening.instituteId(), Types.VARCHAR)
                        .addValue("user", opening.user().getUserId(), Types.VARCHAR),
                (row, index) -> new Batch(row.getString("institute_id"), row.getString("batch_id")))
                .stream().filter(batch -> ids.contains(batch.batchId())).toList();
        if (named.isEmpty()) {
            return null;
        }
        Caller caller = caller(opening);
        if (caller.staff() == Staff.YES) {
            return decide(caller, named);
        }
        String id = String.valueOf(caller.userId());
        try {
            boolean tooMany = checksUnderWay.merge(id, 1, Integer::sum) > checksPerCaller;
            Decision decision = tooMany ? null : decide(caller, named);
            // Interrupted = this service is stopping. That is not a question another service left unanswered.
            if (tooMany || Thread.currentThread().isInterrupted()) {
                throw tryAgain();
            }
            return decision;
        } finally {
            checksUnderWay.computeIfPresent(id, (key, count) -> count > 1 ? count - 1 : null);
        }
    }

    /**
     * Enforce mode, when the manager is about to create a registration: the one of the named batches it is
     * created from. 403 when the caller may be registered from none of them. 429 when nothing was found out
     * about them, because the caller's registration or the test's batches changed after {@link #opening}.
     */
    public AssessmentBatchRegistration batchFor(Opening opening, List<AssessmentBatchRegistration> named, BasicParticipantDTO body) {
        Start start = start(opening, named, body);
        Decision decision = opening.decision();
        if (decision == null || !decision.anyBatch() && !decision.statuses().keySet().containsAll(start.named())) {
            throw tryAgain();
        }
        Batch batch = choose(start, decision);
        if (batch == null) {
            throw new ForbiddenException(NOT_ENROLLED);
        }
        return named.get(start.named().indexOf(batch));
    }

    private static VacademyException tryAgain() {
        return new VacademyException(HttpStatus.TOO_MANY_REQUESTS, TRY_AGAIN);
    }

    /** Log mode: has the registration that was just created checked once it is committed. Never throws. */
    public void registered(Opening opening, List<AssessmentBatchRegistration> named, BasicParticipantDTO body) {
        if (checker == null) {
            return;
        }
        try {
            Start start = start(opening, named, body);
            checker.afterCommit(() -> {
                try {
                    choose(start, decide(start.caller(), start.named()));
                } catch (RuntimeException e) {
                    choose(start, new Decision(true, e.getClass().getSimpleName(), Map.of()));
                }
            });
        } catch (Throwable e) {
            log.warn("Start registration check could not be handed over: {}", e.getClass().getSimpleName());
        }
    }

    private Start start(Opening opening, List<AssessmentBatchRegistration> named, BasicParticipantDTO body) {
        CustomUserDetails user = opening.user();
        String bodyUser = body.getUserId();
        String bodyName = body.getUsername();
        return new Start(caller(opening),
                named.stream().map(batch -> new Batch(batch.getInstituteId(), batch.getBatchId())).toList(),
                StringUtils.hasText(bodyUser) && !bodyUser.equals(user.getUserId()) ? safe(bodyUser) : null,
                StringUtils.hasText(bodyName) && !bodyName.equals(TextSanitizer.cleanIdentifier(user.getUsername())));
    }

    private Caller caller(Opening opening) {
        CustomUserDetails user = opening.user();
        Set<String> authorities = AssessmentInstituteGuard.authorities(user);
        Staff staff = AssessmentInstituteGuard.isSuperAdmin(user) ? Staff.YES
                : opening.instituteId().equals(opening.clientId())
                ? guard.staffOf(user.getUserId(), authorities, opening.clientId(), null) : Staff.NO;
        return new Caller(user.getUserId(), opening.assessmentId(), opening.clientId(), staff,
                staff == Staff.UNKNOWN ? authorities : Set.of());
    }

    private Decision decide(Caller caller, List<Batch> named) {
        if (caller.staff() == Staff.YES) {
            return new Decision(true, null, Map.of());
        }
        try {
            Map<Batch, List<String>> statuses = enrolments.statuses(caller.userId(), named);
            if (caller.staff() == Staff.UNKNOWN && statuses.values().stream().noneMatch(BatchEnrolmentLookup::isActive)) {
                Staff staff = guard.staffOf(caller.userId(), caller.authorities(), caller.instituteId(),
                        client.question(client.secret(), staffLimit)::get);
                if (staff != Staff.NO) {
                    return new Decision(true, staff == Staff.YES ? null : "staff_unknown", Map.of());
                }
            }
            return new Decision(false, null, statuses);
        } catch (NoAnswer e) {
            return new Decision(true, e.getMessage(), Map.of());
        }
    }

    private Batch choose(Start start, Decision decision) {
        Caller caller = start.caller();
        Batch first = start.named().get(0);
        Batch chosen = start.named().stream().filter(decision::admits).findFirst().orElse(null);
        if (decision.failure() != null) {
            log.warn("TEST_START_CHECK_FAILED reason={} user={} assessment={} mode={}",
                    safe(decision.failure()), safe(caller.userId()), safe(caller.assessmentId()), mode);
        }
        if (chosen != first) {
            List<String> statuses = decision.statuses().getOrDefault(first, List.of());
            log.warn("TEST_START_NOT_ENROLLED user={} institute={} assessment={} batch={} status={} enrolled_elsewhere={} mode={}",
                    safe(caller.userId()), safe(first.instituteId()), safe(caller.assessmentId()), safe(first.batchId()),
                    statuses.isEmpty() ? "none" : safe(StringUtils.trimWhitespace(statuses.get(0))), chosen != null, mode);
        }
        if (start.otherUserId() != null) {
            log.warn("TEST_START_OTHER_USER_NAMED user={} named={} assessment={} mode={}",
                    safe(caller.userId()), start.otherUserId(), safe(caller.assessmentId()), mode);
        }
        if (start.otherUsername()) {
            log.warn("TEST_START_OTHER_USERNAME_NAMED user={} assessment={} mode={}",
                    safe(caller.userId()), safe(caller.assessmentId()), mode);
        }
        return chosen;
    }

    private static String safe(String id) {
        if (id == null || id.isBlank()) {
            return "-";
        }
        return ID.matcher(id).matches() ? id : "invalid";
    }
}
