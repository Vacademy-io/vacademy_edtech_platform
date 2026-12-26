package vacademy.io.assessment_service.features.learner_assessment.service;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.Appender;
import ch.qos.logback.core.AppenderBase;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;
import org.slf4j.LoggerFactory;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import vacademy.io.assessment_service.core.config.RegistrationUserDetails;
import vacademy.io.assessment_service.core.security.AssessmentInstituteGuard;
import vacademy.io.assessment_service.core.security.InstituteRoleLookup;
import vacademy.io.assessment_service.core.security.RecordInstituteChecks;
import vacademy.io.assessment_service.core.security.SignedTokenIdentity;
import vacademy.io.assessment_service.features.assessment.entity.Assessment;
import vacademy.io.assessment_service.features.assessment.entity.AssessmentInstituteMapping;
import vacademy.io.assessment_service.features.assessment.entity.AssessmentSetMapping;
import vacademy.io.assessment_service.features.assessment.entity.AssessmentUserRegistration;
import vacademy.io.assessment_service.features.assessment.entity.StudentAttempt;
import vacademy.io.common.auth.dto.UserServiceDTO;
import vacademy.io.common.auth.entity.User;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.auth.util.SuperAdminAuthUtil;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Whose attempt it is. On the routes that save, hand in and reopen an attempt the caller is
 * judged by the verified token against the attempt's own registration row; a caller who starts
 * or hands in a learner's attempt by a staff authority is staff of the attempt's institute. In
 * log mode the lines are written and every decision stays with the caller the request arrived
 * with; in off mode nothing is written.
 */
class AttemptOwnerRuleTest {

    private static final String A = "aaaaaaaa-0000-4000-8000-00000000000a";
    private static final String B = "bbbbbbbb-0000-4000-8000-00000000000b";
    private static final String C = "cccccccc-0000-4000-8000-00000000000c";
    private static final String SUPER_ADMIN = "sa-1";

    /** The operations of the three routes as the shared check names them, and their names in a line. */
    private static final Map<String, String> ROUTES = routes();

    private final InstituteRoleLookup roles = mock(InstituteRoleLookup.class);
    private final RecordInstituteChecks records = mock(RecordInstituteChecks.class);
    private final AssessmentInstituteGuard guard = new AssessmentInstituteGuard("enforce", roles, records);
    private final AtomicLong nanos = new AtomicLong(1_000_000_000_000L);

    private ListAppender<ILoggingEvent> logs;
    private Logger logger;

    private static Map<String, String> routes() {
        Map<String, String> routes = new LinkedHashMap<>();
        routes.put("status-update", "update");
        routes.put("submit", "submit");
        routes.put("restart", "restart");
        return routes;
    }

    @BeforeEach
    void captureLogs() {
        logger = (Logger) LoggerFactory.getLogger(AttemptOwnerRule.class);
        logs = new ListAppender<>();
        logs.start();
        logger.addAppender(logs);
    }

    @AfterEach
    void release() {
        logger.detachAppender(logs);
        RequestContextHolder.resetRequestAttributes();
    }

    private AttemptOwnerRule rule(String mode) {
        return rule(mode, "allow");
    }

    private AttemptOwnerRule rule(String mode, String nameOnOwnRow) {
        return new AttemptOwnerRule(mode, nameOnOwnRow, guard, records,
                new AttemptLines.Limiter(1_000, Duration.ofMinutes(10), nanos::get));
    }

    private List<String> lines() {
        return logs.list.stream().map(ILoggingEvent::getFormattedMessage).toList();
    }

    /** The request as the filter leaves it: the institute header and what the verified token says. */
    private static void request(String clientId, SignedTokenIdentity token) {
        MockHttpServletRequest request = new MockHttpServletRequest();
        if (clientId != null) {
            request.addHeader("clientId", clientId);
        }
        if (token != null) {
            request.setAttribute(SignedTokenIdentity.ATTRIBUTE, token);
        }
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
    }

    private static AssessmentUserRegistration row(String id, String userId, String username, String institute) {
        AssessmentUserRegistration row = new AssessmentUserRegistration();
        row.setId(id);
        row.setUserId(userId);
        row.setUsername(username);
        row.setInstituteId(institute);
        return row;
    }

    private static StudentAttempt attempt(String id, AssessmentUserRegistration own) {
        StudentAttempt attempt = new StudentAttempt();
        attempt.setId(id);
        attempt.setRegistration(own);
        return attempt;
    }

    /** The caller of the three routes: built from the registration row found for the token's username. */
    private static CustomUserDetails foundBy(AssessmentUserRegistration row) {
        UserServiceDTO dto = new UserServiceDTO();
        dto.setUserId(row.getUserId());
        dto.setUsername(row.getUsername());
        dto.setRoles(List.of("STUDENT"));
        return new RegistrationUserDetails(dto, row.getId());
    }

    /** The caller of every other route: the account, with its authorities in the institute of the header. */
    private static CustomUserDetails account(String id, String... authorities) {
        User user = new User();
        user.setId(id);
        user.setUsername(id);
        user.setRootUser(true);
        return new CustomUserDetails(user, A, List.of()) {
            @Override
            public Collection<? extends GrantedAuthority> getAuthorities() {
                return Arrays.stream(authorities).map(SimpleGrantedAuthority::new).toList();
            }
        };
    }

    private static SignedTokenIdentity token(String userId, String username) {
        return new SignedTokenIdentity(userId, username);
    }

    /**
     * One request on a route that saves, hands in or reopens an attempt.
     *
     * @param today              the decision of the row found: its user id is the attempt's, or a
     *                           platform super admin's
     * @param enforced           what enforce mode decides
     * @param enforcedNameRefuse what enforce mode decides with name-on-own-row=refuse
     * @param line               the fields of the line between the attempt and the institutes; null = no line
     * @param staffToday         who passes without being the owner by the row found, so in log mode; null = nobody
     * @param staffEnforced      who passes without being the owner in enforce mode; null = nobody
     */
    private record Case(String name, SignedTokenIdentity token, AssessmentUserRegistration own,
                        AssessmentUserRegistration found, boolean today, Boolean enforced,
                        Boolean enforcedNameRefuse, String line, String staffToday, String staffEnforced) {

        Case(String name, SignedTokenIdentity token, AssessmentUserRegistration own, AssessmentUserRegistration found,
             boolean today, Boolean enforced, Boolean enforcedNameRefuse, String line) {
            this(name, token, own, found, today, enforced, enforcedNameRefuse, line, null, null);
        }

        /** The lines of this case on one route in one mode. */
        List<String> lines(Map.Entry<String, String> route, String mode) {
            List<String> lines = new ArrayList<>();
            if (line != null) {
                lines.add(mismatch(route.getValue(), line, mode));
            }
            String staff = "enforce".equals(mode) ? staffEnforced : staffToday;
            if (staff != null) {
                lines.add(staffLine(route.getKey(), staff, A, A, "unknown", mode, "super_admin"));
            }
            return lines;
        }
    }

    private static List<Case> cases() {
        AssessmentUserRegistration own = row("reg-own", "u-own", "amy", A);
        AssessmentUserRegistration earlier = row("reg-own", "u-earlier", "amy", A);
        AssessmentUserRegistration bob = row("reg-bob", "u-bob", "bob", A);
        AssessmentUserRegistration rollNumber = row("reg-own", "u-own", "ROLL-17", A);
        AssessmentUserRegistration blankName = row("reg-own", "u-own", " ", A);
        AssessmentUserRegistration noName = row("reg-own", "u-own", null, A);
        List<Case> cases = new ArrayList<>();
        cases.add(new Case("the learner, by the id of the token", token("u-own", "amy"), own, own,
                true, true, true, null));
        cases.add(new Case("a child's token used by a guardian is the child", token("u-own", "amy"), own, own,
                true, true, true, null));
        cases.add(new Case("the row carries an earlier id of the learner", token("u-now", "amy"), earlier, earlier,
                true, true, false,
                "basis=name_own_row today=pass token_user=u-now registration_user=u-earlier row_user=u-earlier own_row=true"));
        cases.add(new Case("a token without a user id, the name on the own row", token(null, "amy"), own, own,
                true, true, false,
                "basis=name_own_row today=pass token_user=none registration_user=u-own row_user=u-own own_row=true"));
        cases.add(new Case("the own row carries a roll number, another row of the learner was found",
                token("u-own", "amy"), rollNumber, row("reg-other", "u-own", "amy", A),
                true, true, true, null));
        cases.add(new Case("the own row carries a blank name", token("u-own", "amy"), blankName,
                row("reg-other", "u-own", "amy", A), true, true, true, null));
        cases.add(new Case("the own row carries no name", token("u-own", "amy"), noName,
                row("reg-other", "u-own", "amy", A), true, true, true, null));
        cases.add(new Case("the newest row with the caller's name carries another learner's id",
                token("u-cara", "cara"), bob, row("reg-newer", "u-bob", "cara", A),
                true, false, false,
                "basis=neither today=pass token_user=u-cara registration_user=u-bob row_user=u-bob own_row=false"));
        cases.add(new Case("the newest row with the caller's name carries a platform super admin's id",
                token("u-cara", "cara"), bob, row("reg-newer", SUPER_ADMIN, "cara", A),
                true, false, false,
                "basis=neither today=pass token_user=u-cara registration_user=u-bob row_user=sa-1 own_row=false",
                SUPER_ADMIN, null));
        cases.add(new Case("a platform super admin by the token", token(SUPER_ADMIN, "root"), bob,
                row("reg-root", SUPER_ADMIN, "root", A), true, true, true,
                "basis=neither today=pass token_user=sa-1 registration_user=u-bob row_user=sa-1 own_row=false",
                SUPER_ADMIN, SUPER_ADMIN));
        cases.add(new Case("a platform super admin by the token, another learner's row found", token(SUPER_ADMIN, "root"),
                bob, row("reg-other", "u-other", "root", A), false, true, true,
                "basis=neither today=refuse token_user=sa-1 registration_user=u-bob row_user=u-other own_row=false",
                null, SUPER_ADMIN));
        cases.add(new Case("a platform super admin's own attempt", token(SUPER_ADMIN, "root"),
                row("reg-root", SUPER_ADMIN, "root", A), row("reg-root", SUPER_ADMIN, "root", A), true, true, true, null));
        cases.add(new Case("the newest row with the learner's name carries another id", token("u-own", "amy"), own,
                row("reg-other", "u-foreign", "amy", A), false, true, true,
                "basis=id today=refuse token_user=u-own registration_user=u-own row_user=u-foreign own_row=false"));
        cases.add(new Case("an earlier id on the own row, another id on the newest row", token("u-now", "amy"),
                earlier, row("reg-other", "u-foreign", "amy", A), false, true, false,
                "basis=name_own_row today=refuse token_user=u-now registration_user=u-earlier row_user=u-foreign own_row=false"));
        cases.add(new Case("another learner's attempt", token("u-cara", "cara"), bob,
                row("reg-cara", "u-cara", "cara", A), false, false, false,
                "basis=neither today=refuse token_user=u-cara registration_user=u-bob row_user=u-cara own_row=false"));
        cases.add(new Case("names that differ in case only are different names", token("u-now", "Amy"), earlier,
                row("reg-other", "u-earlier", "Amy", A), true, false, false,
                "basis=neither today=pass token_user=u-now registration_user=u-earlier row_user=u-earlier own_row=false"));
        cases.add(new Case("a name with the institute before it is another name", token("u-now", "amy"),
                row("reg-own", "u-earlier", A + "@amy", A), row("reg-other", "u-earlier", "amy", A),
                true, false, false,
                "basis=neither today=pass token_user=u-now registration_user=u-earlier row_user=u-earlier own_row=false"));
        cases.add(new Case("no user id in the token and no name on the own row", token(null, "amy"), blankName,
                row("reg-other", "u-own", "amy", A), true, false, false,
                "basis=neither today=pass token_user=none registration_user=u-own row_user=u-own own_row=false"));
        for (String blank : new String[] {"", " "}) {
            AssessmentUserRegistration nameless = row("reg-own", "u-earlier", blank, A);
            cases.add(new Case("a blank name is no name, also when the token carries the same '" + blank + "'",
                    token("u-now", blank), nameless, nameless, true, false, false,
                    "basis=neither today=pass token_user=u-now registration_user=u-earlier row_user=u-earlier own_row=true"));
        }
        cases.add(new Case("no verified token on the request, the row found passes", null, bob,
                row("reg-newer", "u-bob", "cara", A), true, true, true,
                "basis=unknown today=pass token_user=none registration_user=u-bob row_user=u-bob own_row=false"));
        cases.add(new Case("no verified token on the request, the row found does not pass", null, bob,
                row("reg-cara", "u-cara", "cara", A), false, false, false,
                "basis=unknown today=refuse token_user=none registration_user=u-bob row_user=u-cara own_row=false"));
        cases.add(new Case("no verified token on the request, a platform super admin's row found", null, bob,
                row("reg-root", SUPER_ADMIN, "root", A), true, true, true,
                "basis=unknown today=pass token_user=none registration_user=u-bob row_user=sa-1 own_row=false",
                SUPER_ADMIN, SUPER_ADMIN));
        return cases;
    }

    private static String mismatch(String route, String fields, String mode) {
        return "ATTEMPT_IDENTITY_MISMATCH route=" + route + " attempt=attempt-1 " + fields + " header_institute=" + A
                + " attempt_institute=" + A + " mode=" + mode + " app=none";
    }

    @Test
    void onTheThreeRoutesTheTokenAndTheAttemptsOwnRowDecideInEnforceModeOnly() {
        try (MockedStatic<SuperAdminAuthUtil> util = mockStatic(SuperAdminAuthUtil.class)) {
            util.when(() -> SuperAdminAuthUtil.isSuperAdminUserId(SUPER_ADMIN)).thenReturn(true);
            for (Case c : cases()) {
                for (Map.Entry<String, String> route : ROUTES.entrySet()) {
                    String at = c.name() + " / " + route.getValue();
                    StudentAttempt attempt = attempt("attempt-1", c.own());
                    CustomUserDetails caller = foundBy(c.found());
                    boolean owner = c.own().getUserId().equals(caller.getUserId());
                    request(A, c.token());

                    logs.list.clear();
                    assertThat(rule("off").decide(attempt, caller, route.getKey(), owner, c.today())).as(at).isNull();
                    assertThat(rule("off", "refuse").decide(attempt, caller, route.getKey(), owner, c.today()))
                            .as(at).isNull();
                    assertThat(lines()).as(at).isEmpty();

                    assertThat(rule("log").decide(attempt, caller, route.getKey(), owner, c.today())).as(at).isNull();
                    assertThat(lines()).as(at).isEqualTo(c.lines(route, "log"));

                    // The second switch belongs to enforce mode: in log mode it changes neither answer nor line.
                    logs.list.clear();
                    assertThat(rule("log", "refuse").decide(attempt, caller, route.getKey(), owner, c.today()))
                            .as(at).isNull();
                    assertThat(lines()).as(at).isEqualTo(c.lines(route, "log"));

                    logs.list.clear();
                    assertThat(rule("enforce").decide(attempt, caller, route.getKey(), owner, c.today()))
                            .as(at).isEqualTo(c.enforced());
                    assertThat(lines()).as(at).isEqualTo(c.lines(route, "enforce"));

                    logs.list.clear();
                    assertThat(rule("enforce", "refuse").decide(attempt, caller, route.getKey(), owner, c.today()))
                            .as(at).isEqualTo(c.enforcedNameRefuse());
                    assertThat(lines()).as(at).isEqualTo(c.lines(route, "enforce"));
                }
            }
        }
        // Nothing was read for any of it: neither a record nor a role.
        verifyNoInteractions(records, roles);
    }

    @Test
    void onTheThreeRoutesAStaffAuthorityIsNoPassInEnforceModeAndNothingIsRead() {
        // A caller built from an account instead of a registration row: the token decides all the same.
        AssessmentUserRegistration bob = row("reg-bob", "u-bob", "bob", A);
        StudentAttempt attempt = attempt("attempt-1", bob);
        request(A, token("staff-1", "staff"));
        String fields = "basis=neither today=pass token_user=staff-1 registration_user=u-bob row_user=staff-1"
                + " own_row=unknown";
        for (Map.Entry<String, String> route : ROUTES.entrySet()) {
            logs.list.clear();
            assertThat(rule("log").decide(attempt, account("staff-1", "ADMIN"), route.getKey(), false, true)).isNull();
            assertThat(lines()).containsExactly(mismatch(route.getValue(), fields, "log"),
                    staffLine(route.getKey(), "staff-1", A, A, "unknown", "log", "unknown"));
            logs.list.clear();
            assertThat(rule("enforce").decide(attempt, account("staff-1", "ADMIN"), route.getKey(), false, true))
                    .isFalse();
            assertThat(lines()).containsExactly(mismatch(route.getValue(), fields, "enforce"));
        }
        verifyNoInteractions(records, roles);
    }

    @Test
    void theLineOfTheThreeRoutesNamesTheInstituteOfTheHeaderAndOfTheAttempt() {
        AssessmentUserRegistration bob = row("reg-bob", "u-bob", "bob", B);
        StudentAttempt attempt = attempt("attempt-1", bob);
        CustomUserDetails caller = foundBy(row("reg-newer", "u-bob", "cara", A));
        request(A, token("u-cara", "cara"));
        rule("log").decide(attempt, caller, "submit", true, true);
        request(null, token("u-cara", "cara"));
        rule("log").decide(attempt, caller, "submit", true, true);
        String fields = "basis=neither today=pass token_user=u-cara registration_user=u-bob row_user=u-bob"
                + " own_row=false";
        assertThat(lines()).containsExactly(
                "ATTEMPT_IDENTITY_MISMATCH route=submit attempt=attempt-1 " + fields + " header_institute=" + A
                        + " attempt_institute=" + B + " mode=log app=none",
                "ATTEMPT_IDENTITY_MISMATCH route=submit attempt=attempt-1 " + fields + " header_institute=-"
                        + " attempt_institute=" + B + " mode=log app=none");
    }

    @Test
    void theLineIsWrittenOncePerAttemptRouteBasisAndDecisionWithinTenMinutes() {
        AttemptOwnerRule logging = rule("log");
        AssessmentUserRegistration bob = row("reg-bob", "u-bob", "bob", A);
        CustomUserDetails newer = foundBy(row("reg-newer", "u-bob", "cara", A));
        request(A, token("u-cara", "cara"));
        String fields = "basis=neither today=pass token_user=u-cara registration_user=u-bob row_user=u-bob"
                + " own_row=false header_institute=" + A + " attempt_institute=" + A + " mode=log app=none";

        // Sixty saves of one attempt: one line.
        for (int save = 0; save < 60; save++) {
            assertThat(logging.decide(attempt("attempt-1", bob), newer, "status-update", true, true)).isNull();
        }
        assertThat(lines()).containsExactly("ATTEMPT_IDENTITY_MISMATCH route=update attempt=attempt-1 " + fields);

        // Another caller of the same attempt with the same basis and decision has no second line.
        logging.decide(attempt("attempt-1", bob), foundBy(row("reg-dan", "u-bob", "dan", A)), "status-update",
                true, true);
        assertThat(lines()).hasSize(1);

        // Another route, another attempt and another basis have lines of their own.
        logging.decide(attempt("attempt-1", bob), newer, "submit", true, true);
        logging.decide(attempt("attempt-2", bob), newer, "status-update", true, true);
        logging.decide(attempt("attempt-2", bob), newer, "status-update", true, true);
        request(A, token("u-now", "bob"));
        logging.decide(attempt("attempt-1", bob), foundBy(bob), "status-update", true, true);
        assertThat(lines()).containsExactly(
                "ATTEMPT_IDENTITY_MISMATCH route=update attempt=attempt-1 " + fields,
                "ATTEMPT_IDENTITY_MISMATCH route=submit attempt=attempt-1 " + fields,
                "ATTEMPT_IDENTITY_MISMATCH route=update attempt=attempt-2 " + fields,
                "ATTEMPT_IDENTITY_MISMATCH route=update attempt=attempt-1 basis=name_own_row today=pass"
                        + " token_user=u-now registration_user=u-bob row_user=u-bob own_row=true header_institute=" + A
                        + " attempt_institute=" + A + " mode=log app=none");
        request(A, token("u-cara", "cara"));

        // Ten minutes on, the next save of the first attempt is written again.
        logs.list.clear();
        nanos.addAndGet(Duration.ofMinutes(10).plusSeconds(1).toNanos());
        logging.decide(attempt("attempt-1", bob), newer, "status-update", true, true);
        logging.decide(attempt("attempt-1", bob), newer, "status-update", true, true);
        assertThat(lines()).containsExactly("ATTEMPT_IDENTITY_MISMATCH route=update attempt=attempt-1 " + fields);
    }

    @Test
    void aRefusedRequestNeverHidesAPassingOneNorTheOtherWayRound() {
        AssessmentUserRegistration bob = row("reg-bob", "u-bob", "bob", A);
        CustomUserDetails refused = foundBy(row("reg-cara", "u-cara", "cara", A));
        CustomUserDetails passing = foundBy(row("reg-newer", "u-bob", "cara", A));
        request(A, token("u-cara", "cara"));
        String refusedLine = mismatch("update", "basis=neither today=refuse token_user=u-cara registration_user=u-bob"
                + " row_user=u-cara own_row=false", "log");
        String passingLine = mismatch("update", "basis=neither today=pass token_user=u-cara registration_user=u-bob"
                + " row_user=u-bob own_row=false", "log");

        AttemptOwnerRule logging = rule("log");
        for (int call = 0; call < 3; call++) {
            logging.decide(attempt("attempt-1", bob), refused, "status-update", false, false);
        }
        for (int call = 0; call < 3; call++) {
            logging.decide(attempt("attempt-1", bob), passing, "status-update", true, true);
        }
        assertThat(lines()).containsExactly(refusedLine, passingLine);

        logs.list.clear();
        logging = rule("log");
        logging.decide(attempt("attempt-1", bob), passing, "status-update", true, true);
        logging.decide(attempt("attempt-1", bob), refused, "status-update", false, false);
        assertThat(lines()).containsExactly(passingLine, refusedLine);
    }

    @Test
    void theLineCarriesIdsAndFixedWordsOnly() {
        AssessmentUserRegistration own = row("reg-own", "an earlier id", "someone@example.com", "institute one");
        StudentAttempt attempt = attempt("attempt 1\nsecond line", own);
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("clientId", "not an id");
        request.addHeader("User-Agent", "someone@example.com (+91 98765 43210)");
        request.setAttribute(SignedTokenIdentity.ATTRIBUTE, token("someone@example.com", "someone@example.com"));
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));

        assertThat(rule("log").decide(attempt, foundBy(own), "status-update", true, true)).isNull();

        assertThat(lines()).containsExactly("ATTEMPT_IDENTITY_MISMATCH route=update attempt=invalid basis=name_own_row"
                + " today=pass token_user=invalid registration_user=invalid row_user=invalid own_row=true"
                + " header_institute=invalid attempt_institute=invalid mode=log app=other");
        assertThat(token("u-1", "someone@example.com").toString()).isEqualTo("SignedTokenIdentity[userId=u-1]");
    }

    @Test
    void onlyTheWordsOffAndEnforceChangeTheMode() {
        AssessmentUserRegistration bob = row("reg-bob", "u-bob", "bob", A);
        CustomUserDetails newer = foundBy(row("reg-newer", "u-bob", "cara", A));
        request(A, token("u-cara", "cara"));
        for (String mode : new String[] {"log", " LOG ", "", " ", null, "enforced", "on", "true", "refuse"}) {
            logs.list.clear();
            assertThat(rule(mode).decide(attempt("attempt-1", bob), newer, "submit", true, true))
                    .as(String.valueOf(mode)).isNull();
            assertThat(lines()).as(String.valueOf(mode)).hasSize(1).first().asString().endsWith(" mode=log app=none");
        }
        for (String mode : new String[] {"off", " Off ", "OFF"}) {
            logs.list.clear();
            assertThat(rule(mode).decide(attempt("attempt-1", bob), newer, "submit", true, true)).isNull();
            assertThat(lines()).as(mode).isEmpty();
        }
        for (String mode : new String[] {"enforce", " Enforce ", "ENFORCE"}) {
            logs.list.clear();
            assertThat(rule(mode).decide(attempt("attempt-1", bob), newer, "submit", true, true)).isFalse();
            assertThat(lines()).as(mode).hasSize(1).first().asString().endsWith(" mode=enforce app=none");
        }
    }

    @Test
    void onlyTheWordRefuseRefusesTheNameOnTheOwnRow() {
        AssessmentUserRegistration earlier = row("reg-own", "u-earlier", "amy", A);
        request(A, token("u-now", "amy"));
        for (String name : new String[] {"allow", " ALLOW ", "", null, "refused", "deny", "off", "enforce"}) {
            assertThat(rule("enforce", name).decide(attempt("attempt-1", earlier), foundBy(earlier), "submit", true, true))
                    .as(String.valueOf(name)).isTrue();
        }
        for (String name : new String[] {"refuse", " Refuse ", "REFUSE"}) {
            assertThat(rule("enforce", name).decide(attempt("attempt-1", earlier), foundBy(earlier), "submit", true, true))
                    .as(name).isFalse();
        }
    }

    @Test
    void aRuleThatCannotBeAppliedLeavesTheDecisionAsItIs() {
        StudentAttempt broken = mock(StudentAttempt.class);
        when(broken.getRegistration()).thenThrow(new IllegalStateException("registration unreadable"));
        CustomUserDetails caller = foundBy(row("reg-own", "u-own", "amy", A));
        request(A, token("u-own", "amy"));
        AttemptOwnerRule enforcing = rule("enforce");

        assertThat(enforcing.decide(broken, caller, "submit", false, true)).isNull();
        assertThat(enforcing.decide(broken, caller, "submit", false, false)).isNull();
        CustomUserDetails unreadable = mock(CustomUserDetails.class);
        when(unreadable.getUserId()).thenThrow(new IllegalStateException("caller unreadable"));
        assertThat(enforcing.decide(attempt("attempt-1", row("reg-own", "u-own", "amy", A)), unreadable,
                "start-assessment", false, true)).isNull();

        assertThat(lines()).containsExactly(
                "Attempt owner rule could not be applied to submit: IllegalStateException",
                "Attempt owner rule could not be applied to start-assessment: IllegalStateException");
    }

    @Test
    void aRegistrationOnlyTheLineNeedsLeavesTheDecisionOnStaffAsItIs() {
        StudentAttempt broken = mock(StudentAttempt.class);
        when(broken.getId()).thenReturn("attempt-1");
        when(broken.getRegistration()).thenThrow(new IllegalStateException("registration unreadable"));
        request(A, token("staff-1", "staff"));
        assertThat(rule("enforce").decide(broken, account("staff-1", "ADMIN"), "start-assessment", false, true)).isNull();
        when(records.refusal(any(), any(), any())).thenReturn("attempt_not_in_institute");
        assertThat(rule("enforce").decide(broken, account("staff-1", "ADMIN"), "start-assessment", false, true))
                .isFalse();
        assertThat(lines()).isEmpty();
    }

    /** A log that fails on every event; it is asked after the list that keeps them. */
    private static Appender<ILoggingEvent> failingLog() {
        Appender<ILoggingEvent> failing = new AppenderBase<>() {
            @Override
            public synchronized void doAppend(ILoggingEvent event) {
                throw new IllegalStateException("the log cannot be written");
            }

            @Override
            protected void append(ILoggingEvent event) {
            }
        };
        failing.start();
        return failing;
    }

    @Test
    void aLineThatCannotBeWrittenNeverChangesTheDecision() {
        Appender<ILoggingEvent> failing = failingLog();
        logger.addAppender(failing);
        try (MockedStatic<SuperAdminAuthUtil> util = mockStatic(SuperAdminAuthUtil.class)) {
            util.when(() -> SuperAdminAuthUtil.isSuperAdminUserId(SUPER_ADMIN)).thenReturn(true);
            int wouldBeWritten = 0;
            for (Case c : cases()) {
                request(A, c.token());
                StudentAttempt attempt = attempt("attempt-1", c.own());
                CustomUserDetails caller = foundBy(c.found());
                boolean owner = c.own().getUserId().equals(caller.getUserId());
                for (Map.Entry<String, String> route : ROUTES.entrySet()) {
                    String at = c.name() + " / " + route.getValue();
                    assertThat(rule("log").decide(attempt, caller, route.getKey(), owner, c.today())).as(at).isNull();
                    assertThat(rule("enforce").decide(attempt, caller, route.getKey(), owner, c.today())).as(at)
                            .isEqualTo(c.enforced());
                    assertThat(rule("enforce", "refuse").decide(attempt, caller, route.getKey(), owner, c.today()))
                            .as(at).isEqualTo(c.enforcedNameRefuse());
                    wouldBeWritten += c.lines(route, "log").size() + 2 * c.lines(route, "enforce").size();
                }
            }
            // Every line of the table was due, and none of them was written.
            assertThat(lines()).hasSize(wouldBeWritten);
        } finally {
            logger.detachAppender(failing);
        }
    }

    @Test
    void aLineThatCannotBeWrittenNeverLetsStaffOfAnotherInstitutePass() {
        when(records.refusal(eq(A), any(), any())).thenReturn("attempt_not_in_institute");
        StudentAttempt attempt = attempt("attempt-1", row("reg-own", "u-own", "amy", B));
        request(A, token("staff-1", "staff"));
        Appender<ILoggingEvent> failing = failingLog();
        logger.addAppender(failing);
        try {
            assertThat(rule("log").decide(attempt, account("staff-1", "ADMIN"), "start-assessment", false, true)).isNull();
            assertThat(rule("enforce").decide(attempt, account("staff-1", "ADMIN"), "start-assessment", false, true))
                    .isFalse();
        } finally {
            logger.detachAppender(failing);
        }
        assertThat(lines()).hasSize(2);
    }

    @Test
    void whenTheCountOfTheLinesFailsTheDecisionIsTheSame() {
        when(records.refusal(eq(A), any(), any())).thenReturn("attempt_not_in_institute");
        AtomicBoolean broken = new AtomicBoolean();
        AttemptLines.Limiter counting = new AttemptLines.Limiter(1_000, Duration.ofMinutes(10), () -> {
            if (broken.get()) {
                throw new IllegalStateException("no time");
            }
            return nanos.get();
        });
        AttemptOwnerRule enforcing = new AttemptOwnerRule("enforce", "allow", guard, records, counting);
        broken.set(true);
        AssessmentUserRegistration bob = row("reg-bob", "u-bob", "bob", A);
        request(A, token("u-cara", "cara"));
        assertThat(enforcing.decide(attempt("attempt-1", bob), foundBy(row("reg-newer", "u-bob", "cara", A)), "submit",
                true, true)).isFalse();
        request(A, token("u-bob", "bob"));
        assertThat(enforcing.decide(attempt("attempt-1", bob), foundBy(row("reg-newer", "u-foreign", "bob", A)),
                "submit", false, false)).isTrue();
        request(A, token("staff-1", "staff"));
        assertThat(enforcing.decide(attempt("attempt-1", bob), account("staff-1", "ADMIN"), "start-assessment", false,
                true)).isFalse();
        assertThat(lines()).isEmpty();
    }

    @Test
    void theConfiguredRuleIsTheOneTheSharedCheckAsksAndSaysHowItIsSet() {
        AttemptOwnerRule before = AttemptOwnerRule.current();
        try {
            AttemptOwnerRule configured = rule(" Enforce ", "REFUSE");
            assertThat(AttemptOwnerRule.current()).isNotSameAs(configured);
            assertThat(lines()).isEmpty();

            configured.install();

            assertThat(AttemptOwnerRule.current()).isSameAs(configured);
            assertThat(logs.list).extracting(ILoggingEvent::getLevel).containsExactly(Level.INFO, Level.INFO);
            assertThat(lines()).containsExactly("assessment.attempt-owner.mode=enforce",
                    "assessment.attempt-owner.name-on-own-row=refuse");

            logs.list.clear();
            rule("anything", "anything").install();
            assertThat(lines()).containsExactly("assessment.attempt-owner.mode=log",
                    "assessment.attempt-owner.name-on-own-row=allow");
        } finally {
            before.install();
        }
    }

    // ---- a caller who is not the owner and passes by a staff authority ----

    private static String staffLine(String operation, String caller, String header, String attemptInstitute,
                                    String sameInstitute, String mode, String reason) {
        return "ATTEMPT_STAFF_BRANCH_USED operation=" + operation + " attempt=attempt-1 caller=" + caller
                + " header_institute=" + header + " attempt_institute=" + attemptInstitute + " same_institute="
                + sameInstitute + " mode=" + mode + " reason=" + reason + " app=none";
    }

    /** One pass by a staff authority, in the three modes: the decisions and the lines. */
    private void assertStaffBranch(String operation, CustomUserDetails caller, String header, String attemptInstitute,
                                   String sameInstitute, String reason, Boolean enforced) {
        assertStaffBranch(operation, caller, header, attemptInstitute, sameInstitute, reason, sameInstitute, reason,
                enforced);
    }

    /** The same where the line of log mode, which asks nobody, is another one. */
    private void assertStaffBranch(String operation, CustomUserDetails caller, String header, String attemptInstitute,
                                   String sameInLogMode, String reasonInLogMode, String sameInstitute, String reason,
                                   Boolean enforced) {
        StudentAttempt attempt = attempt("attempt-1", row("reg-own", "u-own", "amy", attemptInstitute));
        request(header, token(caller.getUserId(), "staff"));
        logs.list.clear();
        assertThat(rule("off").decide(attempt, caller, operation, false, true)).as(reason).isNull();
        assertThat(lines()).as(reason).isEmpty();
        assertThat(rule("log").decide(attempt, caller, operation, false, true)).as(reason).isNull();
        assertThat(rule("enforce").decide(attempt, caller, operation, false, true)).as(reason).isEqualTo(enforced);
        String shown = header == null ? "-" : header;
        assertThat(lines()).as(reason).containsExactly(
                staffLine(operation, caller.getUserId(), shown, attemptInstitute, sameInLogMode, "log", reasonInLogMode),
                staffLine(operation, caller.getUserId(), shown, attemptInstitute, sameInstitute, "enforce", reason));
    }

    @Test
    void staffOfTheAttemptsInstituteKeepPassingEveryOperation() {
        for (String operation : List.of("start-assessment", "submitManualAssessment", "test")) {
            for (String role : List.of("ADMIN", "TEACHER", "EVALUATOR", "MENTOR", "COUNSELLOR", "Exam cell")) {
                assertStaffBranch(operation, account("staff-1", role), A, A, "true", "staff_of_institute", null);
            }
            assertStaffBranch(operation, account("staff-1", "STUDENT", "ADMIN"), A, A, "true", "staff_of_institute",
                    null);
        }
        verifyNoInteractions(roles);
    }

    @Test
    void theAttemptsInstituteIsAskedOncePerPassAndNamesTheAttemptOnly() {
        StudentAttempt attempt = attempt("attempt-1", row("reg-own", "u-own", "amy", A));
        request(A, token("staff-1", "staff"));
        rule("log").decide(attempt, account("staff-1", "ADMIN"), "start-assessment", false, true);

        ArgumentCaptor<AssessmentInstituteGuard.Claim> named = ArgumentCaptor.forClass(AssessmentInstituteGuard.Claim.class);
        verify(records, times(1)).refusal(eq(A), eq("staff-1"), named.capture());
        List<String> none = List.of();
        assertThat(named.getValue()).isEqualTo(new AssessmentInstituteGuard.Claim(false, none, none, none,
                List.of("attempt-1"), none, none, none, none, none, none, none));
        verifyNoInteractions(roles);

        rule("enforce").decide(attempt, account("staff-1", "ADMIN"), "start-assessment", false, true);
        verify(records, times(2)).refusal(eq(A), eq("staff-1"), any());
        rule("off").decide(attempt, account("staff-1", "ADMIN"), "start-assessment", false, true);
        verify(records, times(2)).refusal(any(), any(), any());
    }

    @Test
    void staffOfATestMappedToTheirInstitutePassThoughTheRegistrationIsOfAnother() {
        // RecordInstituteChecks answers for the registration's institute and for the test's mapping.
        assertStaffBranch("start-assessment", account("staff-1", "TEACHER"), A, B, "true", "staff_of_institute", null);
    }

    @Test
    void staffOfAnotherInstituteAreRefusedInEnforceMode() {
        when(records.refusal(eq(A), any(), any())).thenReturn("attempt_not_in_institute");
        for (String operation : List.of("start-assessment", "submitManualAssessment")) {
            assertStaffBranch(operation, account("staff-1", "ADMIN"), A, B, "false", "other_institute", false);
            assertStaffBranch(operation, account("staff-1", "EVALUATOR"), A, B, "false", "other_institute", false);
        }
        // The staff question is not asked once the institute has answered.
        verifyNoInteractions(roles);
    }

    @Test
    void aLearnerWhoHoldsTeacherBySignUpIsNotStaff() {
        when(roles.activeRoles(A, "u-2")).thenReturn(Set.of("STUDENT", "TEACHER"));
        when(roles.learnersMayCreateCourses(A)).thenReturn(true);
        assertStaffBranch("start-assessment", account("u-2", "STUDENT", "TEACHER"), A, A, "unknown", "not_cached",
                "false", "not_staff_of_institute", false);
        assertStaffBranch("submitManualAssessment", account("u-2", "STUDENT", "TEACHER"), A, A, "unknown", "not_cached",
                "false", "not_staff_of_institute", false);
    }

    @Test
    void aTeacherWhoIsAlsoEnrolledPassesWhereTheInstituteAssignedTheRole() {
        when(roles.activeRoles(A, "u-2")).thenReturn(Set.of("STUDENT", "TEACHER"));
        when(roles.learnersMayCreateCourses(A)).thenReturn(false);
        assertStaffBranch("start-assessment", account("u-2", "STUDENT", "TEACHER"), A, A, "unknown", "not_cached",
                "true", "staff_of_institute", null);
    }

    @Test
    void inLogModeNobodyIsAskedForTheRoles() {
        StudentAttempt attempt = attempt("attempt-1", row("reg-own", "u-own", "amy", A));
        request(A, token("u-2", "staff"));
        for (String operation : List.of("start-assessment", "submitManualAssessment")) {
            assertThat(rule("log").decide(attempt, account("u-2", "STUDENT", "TEACHER"), operation, false, true)).isNull();
        }
        assertThat(lines()).containsExactly(
                staffLine("start-assessment", "u-2", A, A, "unknown", "log", "not_cached"),
                staffLine("submitManualAssessment", "u-2", A, A, "unknown", "log", "not_cached"));
        // Nobody was asked for a role or a setting; the attempt's own institute is one read, as before.
        verify(roles, never()).activeRoles(any(), any());
        verify(roles, never()).learnersMayCreateCourses(any());
        verify(roles, never()).activeRolesByInstitute(any());
        verify(records, times(2)).refusal(any(), any(), any());

        // Enforce mode asks for the same caller.
        rule("enforce").decide(attempt, account("u-2", "STUDENT", "TEACHER"), "start-assessment", false, true);
        verify(roles, times(1)).activeRoles(A, "u-2");
    }

    @Test
    void whenTheRolesCannotBeReadTheRequestGoesOnAndTheLineSaysUnknown() {
        when(roles.activeRoles(A, "u-2")).thenThrow(new IllegalStateException("auth-service down"));
        assertStaffBranch("start-assessment", account("u-2", "STUDENT", "TEACHER"), A, A, "unknown", "not_cached",
                "unknown", "unknown", null);

        when(roles.activeRoles(A, "u-3")).thenReturn(Set.of("STUDENT", "TEACHER"));
        when(roles.learnersMayCreateCourses(A)).thenThrow(new IllegalStateException("admin-core down"));
        assertStaffBranch("submitManualAssessment", account("u-3", "STUDENT", "TEACHER"), A, A, "unknown", "not_cached",
                "unknown", "unknown", null);
    }

    @Test
    void whenTheAttemptsInstituteCannotBeReadTheRequestGoesOnAndTheLineSaysUnknown() {
        when(records.refusal(any(), any(), any())).thenThrow(new IllegalStateException("database down"));
        assertStaffBranch("start-assessment", account("staff-1", "ADMIN"), A, A, "unknown", "unknown", null);
        assertStaffBranch("submitManualAssessment", account("staff-1", "ADMIN"), A, B, "unknown", "unknown", null);
        verifyNoInteractions(roles);
    }

    @Test
    void aRuleBuiltWithoutItsReadersGoesOnAndSaysUnknown() {
        AttemptOwnerRule bare = new AttemptOwnerRule("enforce", "allow", null, null);
        StudentAttempt attempt = attempt("attempt-1", row("reg-own", "u-own", "amy", A));
        request(A, token("staff-1", "staff"));
        assertThat(bare.decide(attempt, account("staff-1", "ADMIN"), "start-assessment", false, true)).isNull();
        assertThat(lines()).containsExactly(
                staffLine("start-assessment", "staff-1", A, A, "unknown", "enforce", "unknown"));
    }

    @Test
    void aCallerWhoNamesNoInstituteIsNotStaffOfTheAttemptsInstitute() {
        for (String header : new String[] {null, "", " "}) {
            StudentAttempt attempt = attempt("attempt-1", row("reg-own", "u-own", "amy", A));
            request(header, token("staff-1", "staff"));
            logs.list.clear();
            assertThat(rule("log").decide(attempt, account("staff-1", "ADMIN"), "start-assessment", false, true)).isNull();
            assertThat(rule("enforce").decide(attempt, account("staff-1", "ADMIN"), "start-assessment", false, true))
                    .isFalse();
            assertThat(lines()).containsExactly(
                    staffLine("start-assessment", "staff-1", "-", A, "false", "log", "no_header_institute"),
                    staffLine("start-assessment", "staff-1", "-", A, "false", "enforce", "no_header_institute"));
        }
        verifyNoInteractions(records, roles);
    }

    @Test
    void aPlatformSuperAdminPassesAndNothingIsAsked() {
        when(records.refusal(any(), any(), any())).thenReturn("attempt_not_in_institute");
        try (MockedStatic<SuperAdminAuthUtil> util = mockStatic(SuperAdminAuthUtil.class)) {
            util.when(() -> SuperAdminAuthUtil.isSuperAdminUserId(SUPER_ADMIN)).thenReturn(true);
            for (String header : new String[] {A, null}) {
                assertStaffBranch("start-assessment", account(SUPER_ADMIN), header, B, "unknown", "super_admin", null);
                assertStaffBranch("submitManualAssessment", account(SUPER_ADMIN), header, B, "unknown", "super_admin",
                        null);
            }
        }
        verifyNoInteractions(records, roles);
    }

    @Test
    void theOwnerAndACallerWhoDoesNotPassCostNothingAndWriteNothing() {
        StudentAttempt attempt = attempt("attempt-1", row("reg-own", "u-own", "amy", A));
        request(A, token("u-own", "amy"));
        for (String mode : new String[] {"off", "log", "enforce"}) {
            for (String operation : List.of("start-assessment", "submitManualAssessment", "test")) {
                // The owner, whatever else they hold.
                assertThat(rule(mode).decide(attempt, account("u-own", "STUDENT"), operation, true, true)).isNull();
                assertThat(rule(mode).decide(attempt, account("u-own", "ADMIN"), operation, true, true)).isNull();
                // Another learner: the shared check refuses them as it does without this rule.
                assertThat(rule(mode).decide(attempt, account("u-other", "STUDENT"), operation, false, false)).isNull();
            }
        }
        assertThat(lines()).isEmpty();
        verifyNoInteractions(records, roles);
    }

    @Test
    void theStaffLineIsWrittenOncePerOperationAttemptReasonAndCallerWithinTenMinutes() {
        AttemptOwnerRule logging = rule("log");
        StudentAttempt attempt = attempt("attempt-1", row("reg-own", "u-own", "amy", A));
        request(A, token("staff-1", "staff"));
        for (int call = 0; call < 5; call++) {
            logging.decide(attempt, account("staff-1", "ADMIN"), "start-assessment", false, true);
        }
        assertThat(lines()).hasSize(1);
        // Another caller, operation or reason has a line of its own.
        for (int call = 0; call < 2; call++) {
            logging.decide(attempt, account("staff-2", "ADMIN"), "start-assessment", false, true);
        }
        logging.decide(attempt, account("staff-1", "ADMIN"), "submitManualAssessment", false, true);
        request(null, token("staff-1", "staff"));
        logging.decide(attempt, account("staff-1", "ADMIN"), "start-assessment", false, true);
        request(A, token("staff-1", "staff"));
        assertThat(lines()).containsExactly(
                staffLine("start-assessment", "staff-1", A, A, "true", "log", "staff_of_institute"),
                staffLine("start-assessment", "staff-2", A, A, "true", "log", "staff_of_institute"),
                staffLine("submitManualAssessment", "staff-1", A, A, "true", "log", "staff_of_institute"),
                staffLine("start-assessment", "staff-1", "-", A, "false", "log", "no_header_institute"));
        logs.list.clear();
        nanos.addAndGet(Duration.ofMinutes(10).plusSeconds(1).toNanos());
        logging.decide(attempt, account("staff-1", "ADMIN"), "start-assessment", false, true);
        assertThat(lines()).containsExactly(
                staffLine("start-assessment", "staff-1", A, A, "true", "log", "staff_of_institute"));
    }

    @Test
    void theStaffLineCarriesIdsAndFixedWordsOnly() {
        StudentAttempt attempt = attempt("attempt-1", row("reg-own", "u-own", "someone@example.com", "institute one"));
        request("not an id", token("staff-1", "someone@example.com"));
        rule("log").decide(attempt, account("someone@example.com", "ADMIN"), "an operation", false, true);
        assertThat(lines()).containsExactly("ATTEMPT_STAFF_BRANCH_USED operation=invalid attempt=attempt-1"
                + " caller=invalid header_institute=invalid attempt_institute=invalid same_institute=true mode=log"
                + " reason=staff_of_institute app=none");
    }

    // ---- handing in an uploaded sheet: the set and the institute ----

    private static Assessment test(String id) {
        Assessment assessment = new Assessment();
        assessment.setId(id);
        return assessment;
    }

    private static AssessmentSetMapping set(String id, Assessment of) {
        AssessmentSetMapping set = new AssessmentSetMapping();
        set.setId(id);
        set.setAssessment(of);
        return set;
    }

    @Test
    void aSetOfTheTestIsLinkedInEveryModeWithoutALine() {
        StudentAttempt attempt = attempt("attempt-1", row("reg-own", "u-own", "amy", A));
        for (String mode : new String[] {"off", "log", "enforce"}) {
            assertThat(rule(mode).linksSet(attempt, test("test-1"), set("set-1", test("test-1")))).as(mode).isTrue();
        }
        assertThat(lines()).isEmpty();
    }

    @Test
    void aSetOfAnotherTestIsNotLinkedInEnforceMode() {
        StudentAttempt attempt = attempt("attempt-1", row("reg-own", "u-own", "amy", A));
        for (AssessmentSetMapping other : List.of(set("set-9", test("test-2")), set("set-9", null),
                set("set-9", test(null)))) {
            logs.list.clear();
            assertThat(rule("off").linksSet(attempt, test("test-1"), other)).isTrue();
            assertThat(lines()).isEmpty();
            assertThat(rule("log").linksSet(attempt, test("test-1"), other)).isTrue();
            assertThat(rule("enforce").linksSet(attempt, test("test-1"), other)).isFalse();
            assertThat(lines()).containsExactly("MANUAL_SUBMIT_SET_NOT_OF_TEST attempt=attempt-1 mode=log app=none",
                    "MANUAL_SUBMIT_SET_NOT_OF_TEST attempt=attempt-1 mode=enforce app=none");
        }
    }

    private static AssessmentInstituteMapping mapping(String institute) {
        AssessmentInstituteMapping mapping = new AssessmentInstituteMapping();
        mapping.setId("mapping-of-" + institute);
        mapping.setInstituteId(institute);
        return mapping;
    }

    private static String instituteOf(Optional<AssessmentInstituteMapping> mapping) {
        return mapping.map(AssessmentInstituteMapping::getInstituteId).orElse("none");
    }

    /** One hand-in asked of the rule: the mappings of the test by institute, the oldest first; every read is noted. */
    private static String mappingUsed(AttemptOwnerRule rule, StudentAttempt attempt, String named,
                                      List<String> mappedTo, List<String> asked) {
        return instituteOf(rule.mappingForManualSubmit(attempt, named, institute -> {
            asked.add(institute);
            return mappedTo.contains(institute) ? Optional.of(mapping(institute)) : Optional.empty();
        }, () -> {
            asked.add("every");
            return mappedTo.stream().map(AttemptOwnerRuleTest::mapping).toList();
        }));
    }

    /**
     * One hand-in: the institute of the attempt's registration, the institute the request names
     * and the institutes the test is mapped to; then the mapping used. {@code today} is the one of
     * the institute the request names. The named institute is always read first; log and enforce
     * mode read {@code added} after it (null = nothing).
     */
    private void assertInstitute(String registrationInstitute, String named, List<String> mappedTo, String today,
                                 String enforced, String added) {
        String at = registrationInstitute + " / " + named + " / " + mappedTo;
        StudentAttempt attempt = attempt("attempt-1", row("reg-own", "u-own", "amy", registrationInstitute));
        List<String> asked = new ArrayList<>();
        logs.list.clear();

        assertThat(mappingUsed(rule("off"), attempt, named, mappedTo, asked)).as(at).isEqualTo(today);
        assertThat(asked).as(at).containsExactly(named);
        assertThat(lines()).as(at).isEmpty();

        List<String> reads = added == null ? List.of(named) : List.of(named, added);
        asked.clear();
        assertThat(mappingUsed(rule("log"), attempt, named, mappedTo, asked)).as(at).isEqualTo(today);
        assertThat(asked).as(at).isEqualTo(reads);

        asked.clear();
        assertThat(mappingUsed(rule("enforce"), attempt, named, mappedTo, asked)).as(at).isEqualTo(enforced);
        assertThat(asked).as(at).isEqualTo(reads);

        // The line is written exactly where enforce mode uses another mapping.
        assertThat(lines()).as(at).isEqualTo(enforced.equals(today) ? List.of()
                : List.of("MANUAL_SUBMIT_INSTITUTE_DIFFERS attempt=attempt-1 mode=log app=none",
                        "MANUAL_SUBMIT_INSTITUTE_DIFFERS attempt=attempt-1 mode=enforce app=none"));
    }

    @Test
    void theMappingOfTheRegistrationsInstituteComesFirstInEnforceMode() {
        // The app names the learner's own institute: one read, as without the rule.
        assertInstitute(A, A, List.of(A), A, A, null);
        assertInstitute(A, A, List.of(B, A), A, A, null);
        // The request names another institute the test is mapped to; the registration's is mapped too.
        assertInstitute(A, B, List.of(A, B), B, A, A);
        assertInstitute(A, B, List.of(B, A), B, A, A);
        // The request names an institute the test is not mapped to.
        assertInstitute(A, B, List.of(A), "none", A, "every");
        assertInstitute(A, B, List.of(C, A), "none", A, "every");
        assertInstitute(A, "", List.of(A), "none", A, "every");
    }

    @Test
    void whereTheTestIsNotMappedToTheRegistrationsInstituteItsOwnMappingDecidesInEnforceMode() {
        // The institute the request names has a mapping: it stays, also where the test has an older one.
        assertInstitute(A, B, List.of(B), B, B, A);
        assertInstitute(A, B, List.of(C, B), B, B, A);
        // It has none: the first the test has.
        assertInstitute(A, B, List.of(C), "none", C, "every");
        assertInstitute(A, A, List.of(C, B), "none", C, "every");
        // The test has no mapping at all: nothing changes and nothing is written.
        assertInstitute(A, B, List.of(), "none", "none", "every");
        assertInstitute(A, A, List.of(), "none", "none", "every");
    }

    @Test
    void aRegistrationWithoutAnInstituteUsesTheOneTheRequestNamesAndElseTheTestsOwn() {
        for (String empty : new String[] {null, "", " "}) {
            assertInstitute(empty, A, List.of(A), A, A, null);
            assertInstitute(empty, A, List.of(B, A), A, A, null);
            assertInstitute(empty, B, List.of(A), "none", A, "every");
            assertInstitute(empty, B, List.of(), "none", "none", "every");
        }
        // The same for an attempt whose registration is not there.
        List<String> asked = new ArrayList<>();
        assertThat(mappingUsed(rule("enforce"), attempt("attempt-1", null), A, List.of(A), asked)).isEqualTo(A);
        assertThat(asked).containsExactly(A);
    }

    @Test
    void anAddedReadThatFailsLeavesTheMappingOfTheInstituteTheRequestNames() {
        StudentAttempt attempt = attempt("attempt-1", row("reg-own", "u-own", "amy", A));
        for (String mode : new String[] {"log", "enforce"}) {
            // The registration's institute cannot be read.
            assertThat(instituteOf(rule(mode).mappingForManualSubmit(attempt, B, institute -> {
                if (A.equals(institute)) {
                    throw new IllegalStateException("database down");
                }
                return Optional.of(mapping(institute));
            }, List::of))).isEqualTo(B);
            // The mappings of the test cannot be read.
            assertThat(instituteOf(rule(mode).mappingForManualSubmit(attempt, B, institute -> Optional.empty(), () -> {
                throw new IllegalStateException("database down");
            }))).isEqualTo("none");
        }
        assertThat(lines()).hasSize(4)
                .containsOnly("Attempt owner rule could not be applied to institute: IllegalStateException");
    }

    @Test
    void aLineOfASheetThatCannotBeWrittenLeavesTheSetAndTheMappingAsDecided() {
        StudentAttempt attempt = attempt("attempt-1", row("reg-own", "u-own", "amy", A));
        Appender<ILoggingEvent> failing = failingLog();
        logger.addAppender(failing);
        try {
            AssessmentSetMapping other = set("set-9", test("test-2"));
            assertThat(rule("log").linksSet(attempt, test("test-1"), other)).isTrue();
            assertThat(rule("enforce").linksSet(attempt, test("test-1"), other)).isFalse();
            assertThat(mappingUsed(rule("log"), attempt, B, List.of(A, B), new ArrayList<>())).isEqualTo(B);
            assertThat(mappingUsed(rule("enforce"), attempt, B, List.of(A, B), new ArrayList<>())).isEqualTo(A);
        } finally {
            logger.detachAppender(failing);
        }
        assertThat(lines()).hasSize(4);
    }

    @Test
    void theReadEveryModeMakesFailsAsItDoesWithoutTheRule() {
        StudentAttempt attempt = attempt("attempt-1", row("reg-own", "u-own", "amy", A));
        for (String mode : new String[] {"off", "log", "enforce"}) {
            assertThatThrownBy(() -> rule(mode).mappingForManualSubmit(attempt, B, institute -> {
                throw new IllegalStateException("database down");
            }, List::of)).as(mode).isInstanceOf(IllegalStateException.class).hasMessage("database down");
        }
        assertThat(lines()).isEmpty();
    }

    @Test
    void theSetLineAndTheInstituteLineAreWrittenOncePerAttemptWithinTenMinutes() {
        AttemptOwnerRule logging = rule("log");
        StudentAttempt attempt = attempt("attempt-1", row("reg-own", "u-own", "amy", A));
        for (int handIn = 0; handIn < 5; handIn++) {
            assertThat(logging.linksSet(attempt, test("test-1"), set("set-9", test("test-2")))).isTrue();
            assertThat(mappingUsed(logging, attempt, B, List.of(A, B), new ArrayList<>())).isEqualTo(B);
        }
        assertThat(lines()).containsExactly("MANUAL_SUBMIT_SET_NOT_OF_TEST attempt=attempt-1 mode=log app=none",
                "MANUAL_SUBMIT_INSTITUTE_DIFFERS attempt=attempt-1 mode=log app=none");
    }
}
