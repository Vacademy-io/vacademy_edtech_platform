package vacademy.io.auth_service.feature.user.service;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.test.util.ReflectionTestUtils;
import vacademy.io.auth_service.feature.admin_core_service.dto.InstituteSignupPolicy;
import vacademy.io.auth_service.feature.admin_core_service.service.InstitutePolicyService;
import vacademy.io.auth_service.feature.admin_core_service.service.InstitutePolicyService.SignupPolicyAnswer;
import vacademy.io.auth_service.feature.admin_core_service.service.UserInstituteLinkClient;
import vacademy.io.auth_service.feature.user.repository.UserInstituteRoleRepository;
import vacademy.io.auth_service.feature.user.repository.UserInstituteRoleRepository.InstituteRoleRow;
import vacademy.io.common.auth.entity.User;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.exceptions.VacademyException;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Where an institute lets learners create courses, public sign-up gives a learner TEACHER besides
 * STUDENT. Such a person is a learner for the member list, the user search and other users'
 * details too ({@code security.signup-teacher.mode}: log answers as before and writes
 * SIGNUP_TEACHER_NOT_STAFF, enforce applies the rule). Everyone else keeps what they had.
 */
class SignupTeacherGuardTest {

    /** Lets learners create courses. */
    private static final String A = "inst-a";
    /** Does not. */
    private static final String B = "inst-b";
    /** Lets learners create courses, like A. */
    private static final String C = "inst-c";

    private static final String MARKER = "SIGNUP_TEACHER_NOT_STAFF";
    private static final String NO_SETTINGS = "Course settings of institute";

    private final UserInstituteRoleRepository repo = mock(UserInstituteRoleRepository.class);
    private final UserInstituteLinkClient links = mock(UserInstituteLinkClient.class);
    private final InstitutePolicyService settings = mock(InstitutePolicyService.class);
    private final UserAccountAccessGuard guard = new UserAccountAccessGuard(repo, links, settings);
    private final Map<String, List<InstituteRoleRow>> rows = new HashMap<>();

    private final ListAppender<ILoggingEvent> logs = new ListAppender<>();
    private final Logger guardLog = (Logger) LoggerFactory.getLogger(UserAccountAccessGuard.class);

    SignupTeacherGuardTest() {
        when(repo.findInstituteRolesByUserId(anyString()))
                .thenAnswer(inv -> rows.getOrDefault(inv.getArgument(0, String.class), List.of()));
        when(settings.fetchSignupPolicyAnswerCached(A)).thenReturn(learnersCreateCourses(true));
        when(settings.fetchSignupPolicyAnswerCached(B)).thenReturn(learnersCreateCourses(false));
        when(settings.fetchSignupPolicyAnswerCached(C)).thenReturn(learnersCreateCourses(true));
        logs.start();
        guardLog.addAppender(logs);
    }

    @AfterEach
    void detachLogs() {
        guardLog.detachAppender(logs);
    }

    private static SignupPolicyAnswer learnersCreateCourses(boolean allowed) {
        return new SignupPolicyAnswer(
                InstituteSignupPolicy.builder().allowLearnersToCreateCourses(allowed).build(), true);
    }

    private void role(String userId, String institute, String roleName) {
        InstituteRoleRow row = new InstituteRoleRow() {
            public String getInstituteId() { return institute; }
            public String getRoleName() { return roleName; }
            public String getStatus() { return "ACTIVE"; }
        };
        rows.computeIfAbsent(userId, k -> new ArrayList<>()).add(row);
    }

    private static CustomUserDetails caller(String userId) {
        User user = new User();
        user.setId(userId);
        user.setUsername(userId);
        user.setRootUser(false);
        return new CustomUserDetails(user, A, List.of());
    }

    private void mode(String value) {
        ReflectionTestUtils.setField(guard, "signupTeacherMode", value);
    }

    private List<String> lines(String start) {
        return logs.list.stream().map(ILoggingEvent::getFormattedMessage).filter(m -> m.startsWith(start)).toList();
    }

    /** A learner of A who signed up there, and a classmate. */
    private void signedUpLearner() {
        role("author", A, "STUDENT");
        role("author", A, "TEACHER");
        role("classmate", A, "STUDENT");
    }

    /** The member list, the user search and another member's details, all in {@code institute}. */
    private void assertKeepsEverything(String who, String institute, String member) {
        for (String value : List.of("log", "enforce")) {
            mode(value);
            assertDoesNotThrow(() -> guard.requireWorksIn(caller(who), institute), who + " " + value);
            assertDoesNotThrow(() -> guard.requireCanSearchUsers(caller(who), institute), who + " " + value);
            assertDoesNotThrow(() -> guard.requireCanReadUser(caller(who), member), who + " " + value);
            assertEquals(List.of(member, who), guard.loginsCallerMaySend(caller(who), List.of(member, who)),
                    who + " " + value);
        }
        assertEquals(List.of(), lines(MARKER), who);
    }

    // ---- a learner who got TEACHER at sign-up -------------------------------------

    @Test
    void enforceRefusesTheMemberListTheUserSearchAndOtherUsersDetails() {
        signedUpLearner();
        mode("enforce");
        assertThrows(VacademyException.class, () -> guard.requireWorksIn(caller("author"), A));
        assertThrows(VacademyException.class, () -> guard.requireCanSearchUsers(caller("author"), A));
        assertThrows(VacademyException.class, () -> guard.requireCanReadUser(caller("author"), "classmate"));
        assertThrows(VacademyException.class, () -> guard.requireCanReadUser(caller("author"), "lead-without-role"));
        assertEquals(List.of("author"), guard.loginsCallerMaySend(caller("author"), List.of("classmate", "author")));
        assertEquals(List.of(), lines(MARKER));
    }

    @Test
    void logAnswersAsBeforeAndWritesOneLinePerRequest() {
        signedUpLearner();
        assertDoesNotThrow(() -> guard.requireWorksIn(caller("author"), A));
        assertEquals(List.of(MARKER + " route=listMembers user=author institute=inst-a"), lines(MARKER));

        logs.list.clear();
        assertDoesNotThrow(() -> guard.requireCanSearchUsers(caller("author"), A));
        assertEquals(List.of(MARKER + " route=searchUsers user=author institute=inst-a"), lines(MARKER));

        logs.list.clear();
        assertDoesNotThrow(() -> guard.requireCanReadUser(caller("author"), "classmate"));
        assertEquals(List.of(MARKER + " route=readUser user=author institute=inst-a"), lines(MARKER));

        logs.list.clear();
        assertEquals(List.of("classmate", "author"),
                guard.loginsCallerMaySend(caller("author"), List.of("classmate", "author")));
        assertEquals(List.of(MARKER + " route=readUsers user=author institute=inst-a"), lines(MARKER));
    }

    @Test
    void theirOwnDetailsAreReadInBothModes() {
        signedUpLearner();
        for (String value : List.of("log", "enforce")) {
            mode(value);
            assertDoesNotThrow(() -> guard.requireCanReadUser(caller("author"), "author"), value);
            assertEquals(List.of("author"), guard.loginsCallerMaySend(caller("author"), List.of("author")), value);
        }
        assertEquals(List.of(), lines(MARKER));
    }

    @Test
    void aParentOrGuardianWhoAlsoHoldsTeacherIsALearnerToo() {
        role("parent", A, "PARENT");
        role("parent", A, "TEACHER");
        role("guardian", A, "GUARDIAN");
        role("guardian", A, "STUDENT");
        role("guardian", A, "TEACHER");
        mode("enforce");
        for (String who : List.of("parent", "guardian")) {
            assertThrows(VacademyException.class, () -> guard.requireWorksIn(caller(who), A), who);
            assertThrows(VacademyException.class, () -> guard.requireCanSearchUsers(caller(who), A), who);
        }
    }

    @Test
    void anUnknownValueOfTheSwitchAnswersAsBefore() {
        signedUpLearner();
        for (String value : new String[] {"on", "", null}) {
            mode(value);
            logs.list.clear();
            assertDoesNotThrow(() -> guard.requireWorksIn(caller("author"), A), "mode " + value);
            assertEquals(1, lines(MARKER).size(), "mode " + value);
        }
        mode(" ENFORCE ");
        assertThrows(VacademyException.class, () -> guard.requireWorksIn(caller("author"), A));
    }

    // ---- everyone else keeps what they had ----------------------------------------

    @Test
    void aTeacherWhoIsAlsoEnrolledKeepsEverythingWhereLearnersDoNotCreateCourses() {
        role("teacher", B, "STUDENT");
        role("teacher", B, "TEACHER");
        role("pupil", B, "STUDENT");
        assertKeepsEverything("teacher", B, "pupil");
    }

    @Test
    void anAdminACounsellorOrACustomRoleHeldBesidesKeepsEverything() {
        role("pupil", A, "STUDENT");
        for (String other : List.of("ADMIN", "COUNSELLOR", "Branch head", "COMMERCE_POS_CASHIER")) {
            String who = "staff-" + other;
            role(who, A, "STUDENT");
            role(who, A, "TEACHER");
            role(who, A, other);
            assertKeepsEverything(who, A, "pupil");
        }
        verify(settings, never()).fetchSignupPolicyAnswerCached(any());
    }

    @Test
    void aTeacherWhoIsNotALearnerKeepsEverything() {
        role("teacher", A, "TEACHER");
        role("pupil", A, "STUDENT");
        assertKeepsEverything("teacher", A, "pupil");
        verify(settings, never()).fetchSignupPolicyAnswerCached(any());
    }

    @Test
    void aLearnerWithoutTeacherIsRefusedAsBeforeAndNothingIsAsked() {
        role("learner", A, "STUDENT");
        role("classmate", A, "STUDENT");
        for (String value : List.of("log", "enforce")) {
            mode(value);
            assertThrows(VacademyException.class, () -> guard.requireWorksIn(caller("learner"), A), value);
            assertThrows(VacademyException.class, () -> guard.requireCanSearchUsers(caller("learner"), A), value);
            assertThrows(VacademyException.class, () -> guard.requireCanReadUser(caller("learner"), "classmate"), value);
            assertEquals(List.of("learner"),
                    guard.loginsCallerMaySend(caller("learner"), List.of("classmate", "learner")), value);
        }
        assertEquals(List.of(), lines(MARKER));
        verify(settings, never()).fetchSignupPolicyAnswerCached(any());
    }

    @Test
    void someoneWhoAlsoWorksInAnotherInstituteKeepsThatInstitute() {
        signedUpLearner();
        role("author", B, "TEACHER");
        role("pupil", B, "STUDENT");

        mode("enforce");
        assertDoesNotThrow(() -> guard.requireWorksIn(caller("author"), B));
        assertDoesNotThrow(() -> guard.requireCanSearchUsers(caller("author"), B));
        assertDoesNotThrow(() -> guard.requireCanReadUser(caller("author"), "pupil"));
        assertThrows(VacademyException.class, () -> guard.requireWorksIn(caller("author"), A));
        assertThrows(VacademyException.class, () -> guard.requireCanSearchUsers(caller("author"), A));
        assertThrows(VacademyException.class, () -> guard.requireCanReadUser(caller("author"), "classmate"));
        // Only the institute they work in is asked whether it holds the classmate as a lead.
        verify(links).isHeldByAny("classmate", List.of(B));
        assertEquals(List.of("pupil", "author"),
                guard.loginsCallerMaySend(caller("author"), List.of("classmate", "pupil", "author")));

        mode("log");
        assertDoesNotThrow(() -> guard.requireWorksIn(caller("author"), B));
        assertDoesNotThrow(() -> guard.requireCanSearchUsers(caller("author"), B));
        assertDoesNotThrow(() -> guard.requireCanReadUser(caller("author"), "pupil"));
        assertEquals(List.of(), lines(MARKER));
        assertDoesNotThrow(() -> guard.requireCanReadUser(caller("author"), "classmate"));
        assertEquals(List.of(MARKER + " route=readUser user=author institute=inst-a"), lines(MARKER));
    }

    // ---- asking the institute -----------------------------------------------------

    @Test
    void whenCourseSettingsCannotBeReadTheyKeepEverythingAndItIsLoggedOnce() {
        signedUpLearner();
        List<String> many = IntStream.range(0, 40).mapToObj(i -> "member-" + i).toList();
        many.forEach(id -> role(id, A, "STUDENT"));
        when(settings.fetchSignupPolicyAnswerCached(A)).thenReturn(new SignupPolicyAnswer(null, false));
        for (String value : List.of("log", "enforce")) {
            mode(value);
            logs.list.clear();
            assertDoesNotThrow(() -> guard.requireWorksIn(caller("author"), A), value);
            assertEquals(1, lines(NO_SETTINGS).size(), value);

            logs.list.clear();
            assertDoesNotThrow(() -> guard.requireCanSearchUsers(caller("author"), A), value);
            assertDoesNotThrow(() -> guard.requireCanReadUser(caller("author"), "classmate"), value);
            assertEquals(2, lines(NO_SETTINGS).size(), value);

            logs.list.clear();
            assertEquals(many, guard.loginsCallerMaySend(caller("author"), many), value);
            assertEquals(1, lines(NO_SETTINGS).size(), value);
            assertEquals(List.of(), lines(MARKER), value);
        }

        when(settings.fetchSignupPolicyAnswerCached(A)).thenThrow(new IllegalStateException("no connection"));
        for (String value : List.of("log", "enforce")) {
            mode(value);
            logs.list.clear();
            assertDoesNotThrow(() -> guard.requireWorksIn(caller("author"), A), value);
            assertEquals(1, lines(NO_SETTINGS).size(), value);
            assertEquals(List.of(), lines(MARKER), value);
        }
    }

    @Test
    void anInstituteWithoutSettingsDoesNotLetLearnersCreateCourses() {
        signedUpLearner();
        when(settings.fetchSignupPolicyAnswerCached(A)).thenReturn(new SignupPolicyAnswer(null, true));
        assertKeepsEverything("author", A, "classmate");
        assertEquals(List.of(), lines(NO_SETTINGS));
    }

    @Test
    void theInstituteIsAskedOncePerRequestHoweverManyUsersAreRead() {
        signedUpLearner();
        role("author", B, "TEACHER");
        List<String> ofA = IntStream.range(0, 30).mapToObj(i -> "a-member-" + i).toList();
        List<String> ofB = IntStream.range(0, 30).mapToObj(i -> "b-member-" + i).toList();
        ofA.forEach(id -> role(id, A, "STUDENT"));
        ofB.forEach(id -> role(id, B, "STUDENT"));
        List<String> asked = new ArrayList<>(ofA);
        asked.addAll(ofB);

        mode("enforce");
        assertEquals(ofB, guard.loginsCallerMaySend(caller("author"), asked));
        verify(settings, times(1)).fetchSignupPolicyAnswerCached(A);
        // TEACHER alone in B: nothing to ask there.
        verify(settings, never()).fetchSignupPolicyAnswerCached(B);

        clearInvocations(settings, repo);
        mode("log");
        assertEquals(asked, guard.loginsCallerMaySend(caller("author"), asked));
        verify(settings, times(1)).fetchSignupPolicyAnswerCached(A);
        verify(settings, never()).fetchSignupPolicyAnswerCached(B);
        // Each user's roles are read once, as before.
        verify(repo, times(asked.size() + 1)).findInstituteRolesByUserId(anyString());
        assertEquals(List.of(MARKER + " route=readUsers user=author institute=inst-a"), lines(MARKER));
    }

    // ---- the default mode asks no more than the request needs ----------------------

    @Test
    void aRequestAboutAnotherInstituteDoesNotAskTheOneWhereTheyAreSuchALearner() {
        signedUpLearner();
        role("author", B, "ADMIN");
        role("pupil", B, "STUDENT");
        // A cannot be asked at all: a request about B must neither wait for it nor mention it.
        when(settings.fetchSignupPolicyAnswerCached(A)).thenThrow(new IllegalStateException("no connection"));

        assertDoesNotThrow(() -> guard.requireWorksIn(caller("author"), B));
        assertDoesNotThrow(() -> guard.requireCanSearchUsers(caller("author"), B));
        assertDoesNotThrow(() -> guard.requireCanReadUser(caller("author"), "pupil"));
        assertEquals(List.of("pupil"), guard.loginsCallerMaySend(caller("author"), List.of("pupil")));

        verify(settings, never()).fetchSignupPolicyAnswerCached(any());
        assertEquals(List.of(), lines(MARKER));
        assertEquals(List.of(), lines(NO_SETTINGS));
        assertEquals(List.of(), lines("Could not tell"));
    }

    @Test
    void theSameHoldsWhenTheRuleIsApplied() {
        signedUpLearner();
        role("author", B, "ADMIN");
        role("pupil", B, "STUDENT");
        mode("enforce");

        assertDoesNotThrow(() -> guard.requireWorksIn(caller("author"), B));
        assertDoesNotThrow(() -> guard.requireCanSearchUsers(caller("author"), B));
        assertDoesNotThrow(() -> guard.requireCanReadUser(caller("author"), "pupil"));

        verify(settings, never()).fetchSignupPolicyAnswerCached(any());
    }

    @Test
    void theLineNamesOnlyTheInstituteTheRequestWasAbout() {
        signedUpLearner();
        role("author", C, "STUDENT");
        role("author", C, "TEACHER");

        assertDoesNotThrow(() -> guard.requireWorksIn(caller("author"), A));

        assertEquals(List.of(MARKER + " route=listMembers user=author institute=inst-a"), lines(MARKER));
        verify(settings, never()).fetchSignupPolicyAnswerCached(C);
    }

    @Test
    void whereTheyAreSuchALearnerInTwoInstitutesBothAreNamedInOrder() {
        signedUpLearner();
        role("author", C, "STUDENT");
        role("author", C, "TEACHER");

        // The search asks whether they work anywhere, so both institutes decide the answer.
        assertDoesNotThrow(() -> guard.requireCanSearchUsers(caller("author"), A));

        assertEquals(List.of(MARKER + " route=searchUsers user=author institute=inst-a,inst-c"), lines(MARKER));
    }

    @Test
    void readingOnlyTheirOwnDetailsAsksNothing() {
        signedUpLearner();

        assertEquals(List.of("author"), guard.loginsCallerMaySend(caller("author"), List.of("author")));
        assertDoesNotThrow(() -> guard.requireCanReadUser(caller("author"), "author"));

        verify(settings, never()).fetchSignupPolicyAnswerCached(any());
        assertEquals(List.of(), lines(MARKER));
    }

    @Test
    void staffWithoutThatPairOfRolesCostNoExtraLookups() {
        role("admin", B, "ADMIN");
        List<String> leads = IntStream.range(0, 10).mapToObj(i -> "lead-" + i).toList();
        // Their role rows are in another institute; B holds them as leads.
        leads.forEach(id -> role(id, A, "STUDENT"));
        when(links.isHeldByAny(anyString(), any())).thenReturn(true);

        assertEquals(leads, guard.loginsCallerMaySend(caller("admin"), leads));

        verify(links, times(leads.size())).isHeldByAny(anyString(), any());
        verify(settings, never()).fetchSignupPolicyAnswerCached(any());
        assertEquals(List.of(), lines(MARKER));
    }

    @Test
    void forACallerTheRuleConcernsTheNoteLooksAtEachUserOnceMore() {
        signedUpLearner();
        role("author", B, "TEACHER");
        List<String> leads = IntStream.range(0, 5).mapToObj(i -> "lead-" + i).toList();
        leads.forEach(id -> role(id, C, "STUDENT"));
        when(links.isHeldByAny(anyString(), any())).thenReturn(true);

        assertEquals(leads, guard.loginsCallerMaySend(caller("author"), leads));

        // Once for the answer and once for the note: B still holds them, so the rule agrees.
        verify(links, times(2 * leads.size())).isHeldByAny(anyString(), any());
        assertEquals(List.of(), lines(MARKER));
    }

    // ---- what ships ----------------------------------------------------------------

    @Test
    void theShippedDefaultIsLog() throws Exception {
        Value onField = UserAccountAccessGuard.class.getDeclaredField("signupTeacherMode").getAnnotation(Value.class);
        assertNotNull(onField);
        assertEquals("${security.signup-teacher.mode:log}", onField.value());
        assertEquals("log", ReflectionTestUtils.getField(guard, "signupTeacherMode"));

        Properties shipped = new Properties();
        try (InputStream in = getClass().getResourceAsStream("/application.properties")) {
            assertNotNull(in);
            shipped.load(in);
        }
        assertEquals("${SECURITY_SIGNUP_TEACHER_MODE:log}", shipped.getProperty("security.signup-teacher.mode"));
    }
}
