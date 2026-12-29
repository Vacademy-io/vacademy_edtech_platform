package vacademy.io.admin_core_service.features.live_session.controller;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import vacademy.io.admin_core_service.core.security.InstituteRecord;
import vacademy.io.admin_core_service.core.security.SignedInCaller;
import vacademy.io.admin_core_service.features.live_session.dto.GroupedSessionsByDateDTO;
import vacademy.io.admin_core_service.features.live_session.dto.LearnerPastSessionDTO;
import vacademy.io.admin_core_service.features.live_session.dto.LearnerPastSessionsResponseDTO;
import vacademy.io.common.auth.dto.UserDTO;
import vacademy.io.common.auth.model.CustomUserDetails;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * A learner's own class lists, {@code /get-sessions/learner/live-and-upcoming} and
 * {@code /get-sessions/learner/past}: they answer the person whose classes are asked for, a parent
 * linked to that person and staff of the batch's institute; and for a batch, only when that person
 * holds a live membership in it or the caller is staff of its institute. Everyone else gets the
 * route's empty answer.
 */
class GetSessionsLearnerListsTest extends GetSessionsReadsTestSupport {

    private static final String BATCH = "batch-1";
    private static final String FROM = "2026-01-01";
    private static final String TO = "2026-01-31";

    private static final SignedInCaller LEARNER = learner("learner-1");
    private static final SignedInCaller CLASSMATE = learner("learner-9");
    private static final SignedInCaller PARENT = staff("parent-1", "PARENT");
    private static final SignedInCaller TEACHER = staff("teacher-1", "TEACHER");
    private static final SignedInCaller ADMIN_ELSEWHERE =
            SignedInCaller.of("admin-elsewhere").with(OTHER_INSTITUTE, "ADMIN").selecting(OTHER_INSTITUTE);

    private static String rule(String route) {
        return "live".equals(route) ? "getSessions.learnerLive" : "getSessions.learnerPast";
    }

    /** What the service behind the route answers for exactly this request of this caller. */
    private Object listed(String route, String batchId, String userId, String instituteId, CustomUserDetails user) {
        if ("live".equals(route)) {
            List<GroupedSessionsByDateDTO> list = List.of(new GroupedSessionsByDateDTO());
            // The setting is read outside the cached call and handed to it.
            when(attendanceOnly.hidesLearnerSessions(batchId, instituteId)).thenReturn(true);
            when(lists.getLiveAndUpcomingSessionsForUserAndBatch(batchId, userId, instituteId, 0, 10, FROM, TO, user, true))
                    .thenReturn(list);
            return list;
        }
        LearnerPastSessionsResponseDTO page = LearnerPastSessionsResponseDTO.builder()
                .content(List.of(new LearnerPastSessionDTO())).totalElements(1).build();
        when(pastOfLearner.getPastSessions(batchId, userId, instituteId, 0, 10, FROM, TO, user.getUserId()))
                .thenReturn(page);
        return page;
    }

    private static Object answer(GetSessionsListController controller, String route, String batchId, String userId,
                                 String instituteId, CustomUserDetails user) {
        return "live".equals(route)
                ? controller.getLiveAndUpcomingSessions(batchId, userId, instituteId, 0, 10, FROM, TO, user).getBody()
                : controller.getPastSessionsForLearner(batchId, userId, instituteId, 0, 10, FROM, TO, user).getBody();
    }

    private static void assertTheEmptyAnswer(String route, Object answer) {
        if ("live".equals(route)) {
            assertEquals(List.of(), answer);
            return;
        }
        LearnerPastSessionsResponseDTO page = (LearnerPastSessionsResponseDTO) answer;
        assertTrue(page.getContent().isEmpty());
        assertEquals(0, page.getTotalElements());
        assertEquals(0, page.getTotalPages());
        assertEquals(0, page.getPage());
        assertEquals(10, page.getSize());
        assertTrue(page.isLast());
        LearnerPastSessionsResponseDTO.DisplayFlagsDTO flags = page.getDisplayFlags();
        assertFalse(flags.isShowPastSessions() || flags.isShowRecordings() || flags.isShowAttendance()
                || flags.isShowActivityStats() || flags.isShowClassMaterials() || flags.isShowUnassignedPublicSessions()
                || flags.isRecordingsAttendedOnly());
    }

    private void inTheBatch(SignedInCaller person) {
        when(enrolments.existsActiveMembership(person.userId(), List.of(BATCH))).thenReturn(true);
    }

    private void theBatchBelongsTo(String institute) {
        when(records.institutesOf(InstituteRecord.BATCH, List.of(BATCH))).thenReturn(Map.of(BATCH, Set.of(institute)));
    }

    private void nothingBehindTheRouteWasAsked() {
        verifyNoInteractions(lists, attendanceOnly, pastOfLearner);
    }

    // ------------------------------------------------------------------ the person and the batch

    @ParameterizedTest
    @ValueSource(strings = {"live", "past"})
    void offAnswersEveryoneAsBeforeAndAsksNothing(String route) {
        inTheBatch(CLASSMATE);
        CustomUserDetails learner = signedIn(LEARNER);
        Object notInTheBatch = listed(route, BATCH, LEARNER.userId(), null, learner);
        assertSame(notInTheBatch, answer(controller("off"), route, BATCH, LEARNER.userId(), null, learner));
        Object ofSomeoneElse = listed(route, BATCH, CLASSMATE.userId(), null, learner);
        assertSame(ofSomeoneElse, answer(controller("off"), route, BATCH, CLASSMATE.userId(), null, learner));
        CustomUserDetails outsider = signedIn(ADMIN_ELSEWHERE);
        Object ofAnotherInstitute = listed(route, BATCH, null, null, outsider);
        assertSame(ofAnotherInstitute, answer(controller("off"), route, BATCH, null, null, outsider));
        assertEquals(0, validator.asked.get());
        verifyNoInteractions(enrolments, guardianLinks, records, authService);
        assertTrue(written().isEmpty());
    }

    @ParameterizedTest
    @ValueSource(strings = {"live", "past"})
    void aLearnerGetsTheirOwnClassesOfABatchTheyAreInInEveryModeWithoutALine(String route) {
        inTheBatch(LEARNER);
        CustomUserDetails user = signedIn(LEARNER);
        Object named = listed(route, BATCH, LEARNER.userId(), null, user);
        Object unnamed = listed(route, BATCH, null, null, user);
        for (String mode : MODES) {
            assertSame(named, answer(controller(mode), route, BATCH, LEARNER.userId(), null, user), mode);
            assertSame(unnamed, answer(controller(mode), route, BATCH, null, null, user), mode);
        }
        assertTrue(written().isEmpty(), written().toString());
        verifyNoInteractions(records, guardianLinks, authService);
        assertEquals(0, validator.fetched.get());
    }

    @ParameterizedTest
    @ValueSource(strings = {"live", "past"})
    void aMembershipCostsOneLookupAndNoneWhileItIsKept(String route) {
        inTheBatch(LEARNER);
        CustomUserDetails user = signedIn(LEARNER);
        Object named = listed(route, BATCH, LEARNER.userId(), null, user);
        Object unnamed = listed(route, BATCH, null, null, user);
        for (String mode : List.of("log", "enforce")) {
            GetSessionsListController controller = controller(mode);
            assertSame(named, answer(controller, route, BATCH, LEARNER.userId(), null, user), mode);
            assertSame(named, answer(controller, route, BATCH, LEARNER.userId(), null, user), mode);
            assertSame(unnamed, answer(controller, route, BATCH, null, null, user), mode);
        }
        // One lookup for each of the two controllers, each with its own memory, over six requests.
        verify(enrolments, times(2)).existsActiveMembership(LEARNER.userId(), List.of(BATCH));
        verifyNoInteractions(records, guardianLinks, authService);
        assertEquals(0, validator.fetched.get());
    }

    @ParameterizedTest
    @ValueSource(strings = {"live", "past"})
    void logAnswersALearnerWhoIsNotInTheBatchAsBeforeWithOneLine(String route) {
        CustomUserDetails user = signedIn(LEARNER);
        Object list = listed(route, BATCH, LEARNER.userId(), null, user);
        assertSame(list, answer(controller("log"), route, BATCH, LEARNER.userId(), null, user));
        assertEquals(List.of(line("READ_WOULD_REFUSE", rule(route), "not_member", LEARNER, "log")), written());
        verify(enrolments, times(1)).existsActiveMembership(LEARNER.userId(), List.of(BATCH));
        verifyNoInteractions(records, guardianLinks, authService);
        assertEquals(0, validator.fetched.get());
    }

    @ParameterizedTest
    @ValueSource(strings = {"live", "past"})
    void enforceLeavesTheBatchOutForALearnerWhoIsNotInIt(String route) {
        CustomUserDetails user = signedIn(LEARNER);
        Object withTheBatch = listed(route, BATCH, LEARNER.userId(), null, user);
        Object theirOwn = listed(route, null, LEARNER.userId(), null, user);
        GetSessionsListController controller = controller("enforce");
        Object answered = answer(controller, route, BATCH, LEARNER.userId(), null, user);
        assertSame(theirOwn, answered);
        assertNotSame(withTheBatch, answered);
        String refused = line("READ_REFUSED", rule(route), "not_member", LEARNER, "enforce");
        assertEquals(List.of(refused), written());
        // A membership that was not found is not kept: each request looks it up, with one lookup.
        answer(controller, route, BATCH, LEARNER.userId(), null, user);
        verify(enrolments, times(2)).existsActiveMembership(LEARNER.userId(), List.of(BATCH));
        verifyNoInteractions(records, guardianLinks, authService);
    }

    @ParameterizedTest
    @ValueSource(strings = {"live", "past"})
    void enforceGivesALearnerWhoIsNotInTheBatchAndNamesNobodyTheEmptyAnswer(String route) {
        CustomUserDetails user = signedIn(LEARNER);
        assertTheEmptyAnswer(route, answer(controller("enforce"), route, BATCH, null, null, user));
        nothingBehindTheRouteWasAsked();
        assertEquals(List.of(line("READ_REFUSED", rule(route), "not_member", LEARNER, "enforce")), written());
    }

    @Test
    void theAttendanceOnlySettingIsStillThatOfTheBatchLeftOut() {
        CustomUserDetails user = signedIn(LEARNER);
        when(attendanceOnly.hidesLearnerSessions(BATCH, null)).thenReturn(true);
        answer(controller("enforce"), "live", BATCH, LEARNER.userId(), null, user);
        verify(lists).getLiveAndUpcomingSessionsForUserAndBatch(null, LEARNER.userId(), null, 0, 10, FROM, TO, user, true);
    }

    @ParameterizedTest
    @ValueSource(strings = {"live", "past"})
    void logAnswersWhoAsksForAnotherPersonAsBeforeWithOneLine(String route) {
        inTheBatch(CLASSMATE);
        CustomUserDetails user = signedIn(LEARNER);
        Object list = listed(route, BATCH, CLASSMATE.userId(), null, user);
        assertSame(list, answer(controller("log"), route, BATCH, CLASSMATE.userId(), null, user));
        Object withoutBatch = listed(route, null, CLASSMATE.userId(), null, user);
        assertSame(withoutBatch, answer(controller("log"), route, null, CLASSMATE.userId(), null, user));
        String wouldRefuse = line("READ_WOULD_REFUSE", rule(route), "not_own", LEARNER, "log");
        assertEquals(List.of(wouldRefuse, wouldRefuse), written());
    }

    @ParameterizedTest
    @ValueSource(strings = {"live", "past"})
    void enforceGivesWhoAsksForAnotherPersonTheEmptyAnswer(String route) {
        inTheBatch(CLASSMATE);
        CustomUserDetails user = signedIn(LEARNER);
        listed(route, BATCH, CLASSMATE.userId(), null, user);
        listed(route, null, CLASSMATE.userId(), null, user);
        assertTheEmptyAnswer(route, answer(controller("enforce"), route, BATCH, CLASSMATE.userId(), null, user));
        assertTheEmptyAnswer(route, answer(controller("enforce"), route, null, CLASSMATE.userId(), null, user));
        nothingBehindTheRouteWasAsked();
        String refused = line("READ_REFUSED", rule(route), "not_own", LEARNER, "enforce");
        assertEquals(List.of(refused, refused), written());
        verifyNoInteractions(enrolments, records, guardianLinks, authService);
    }

    @ParameterizedTest
    @ValueSource(strings = {"live", "past"})
    void whoAsksForAnotherPersonInABatchThatPersonIsNotInGetsOneLineAndNoLookup(String route) {
        CustomUserDetails user = signedIn(LEARNER);
        Object list = listed(route, BATCH, CLASSMATE.userId(), null, user);
        assertSame(list, answer(controller("log"), route, BATCH, CLASSMATE.userId(), null, user));
        assertTheEmptyAnswer(route, answer(controller("enforce"), route, BATCH, CLASSMATE.userId(), null, user));
        assertEquals(List.of(line("READ_WOULD_REFUSE", rule(route), "not_own", LEARNER, "log"),
                line("READ_REFUSED", rule(route), "not_own", LEARNER, "enforce")), written());
        verifyNoInteractions(enrolments, records, guardianLinks, authService);
    }

    @ParameterizedTest
    @ValueSource(strings = {"live", "past"})
    void aParentGetsTheClassesOfAChildLinkedToThemAndOfNobodyElse(String route) {
        inTheBatch(LEARNER);
        inTheBatch(CLASSMATE);
        UserDTO child = new UserDTO();
        child.setId(LEARNER.userId());
        when(guardianLinks.childrenOf(PARENT.userId())).thenReturn(List.of(child));
        CustomUserDetails user = signedIn(PARENT);
        Object ofTheChild = listed(route, BATCH, LEARNER.userId(), null, user);
        Object ofTheChildWithoutABatch = listed(route, null, LEARNER.userId(), null, user);
        for (String mode : MODES) {
            assertSame(ofTheChild, answer(controller(mode), route, BATCH, LEARNER.userId(), null, user), mode);
            assertSame(ofTheChildWithoutABatch, answer(controller(mode), route, null, LEARNER.userId(), null, user), mode);
        }
        assertTrue(written().isEmpty(), written().toString());
        assertEquals(0, validator.fetched.get());
        verifyNoInteractions(records, authService);

        Object ofAnother = listed(route, BATCH, CLASSMATE.userId(), null, user);
        assertSame(ofAnother, answer(controller("log"), route, BATCH, CLASSMATE.userId(), null, user));
        assertTheEmptyAnswer(route, answer(controller("enforce"), route, BATCH, CLASSMATE.userId(), null, user));
        assertEquals(List.of(line("READ_WOULD_REFUSE", rule(route), "not_own", PARENT, "log"),
                line("READ_REFUSED", rule(route), "not_own", PARENT, "enforce")), written());
    }

    @ParameterizedTest
    @ValueSource(strings = {"live", "past"})
    void staffOfTheBatchInstituteGetTheListOfTheBatchAndOfALearner(String route) {
        theBatchBelongsTo(INSTITUTE);
        inTheBatch(LEARNER);
        for (SignedInCaller caller : List.of(TEACHER, staff("admin-1", "ADMIN"), staff("branch-head-1", "BRANCH HEAD"))) {
            CustomUserDetails user = signedIn(caller);
            Object ofTheBatch = listed(route, BATCH, null, null, user);
            Object ofALearner = listed(route, BATCH, LEARNER.userId(), null, user);
            Object ofSomeoneNotInIt = listed(route, BATCH, CLASSMATE.userId(), null, user);
            for (String mode : MODES) {
                GetSessionsListController controller = controller(mode);
                assertSame(ofTheBatch, answer(controller, route, BATCH, null, null, user), mode);
                assertSame(ofALearner, answer(controller, route, BATCH, LEARNER.userId(), null, user), mode);
                assertSame(ofSomeoneNotInIt, answer(controller, route, BATCH, CLASSMATE.userId(), null, user), mode);
            }
        }
        assertTrue(written().isEmpty(), written().toString());
        assertEquals(0, validator.fetched.get());
    }

    @ParameterizedTest
    @ValueSource(strings = {"live", "past"})
    void staffOfAnotherInstituteGetTheEmptyAnswerInEnforce(String route) {
        theBatchBelongsTo(INSTITUTE);
        inTheBatch(LEARNER);
        CustomUserDetails user = signedIn(ADMIN_ELSEWHERE);
        Object ofTheBatch = listed(route, BATCH, null, null, user);
        Object ofALearner = listed(route, BATCH, LEARNER.userId(), null, user);
        assertSame(ofTheBatch, answer(controller("log"), route, BATCH, null, null, user));
        assertSame(ofALearner, answer(controller("log"), route, BATCH, LEARNER.userId(), null, user));
        assertEquals(List.of(line("READ_WOULD_REFUSE", rule(route), "not_member", ADMIN_ELSEWHERE, "log"),
                line("READ_WOULD_REFUSE", rule(route), "not_own", ADMIN_ELSEWHERE, "log")), written());
        assertTheEmptyAnswer(route, answer(controller("enforce"), route, BATCH, null, null, user));
        assertTheEmptyAnswer(route, answer(controller("enforce"), route, BATCH, LEARNER.userId(), null, user));
        assertEquals(4, written().size(), written().toString());
    }

    @ParameterizedTest
    @ValueSource(strings = {"live", "past"})
    void staffWhoNameAPersonButNoBatchGetTheEmptyAnswerInEnforce(String route) {
        CustomUserDetails user = signedIn(TEACHER);
        Object list = listed(route, null, LEARNER.userId(), null, user);
        assertSame(list, answer(controller("log"), route, null, LEARNER.userId(), null, user));
        assertTheEmptyAnswer(route, answer(controller("enforce"), route, null, LEARNER.userId(), null, user));
        assertEquals(List.of(line("READ_WOULD_REFUSE", rule(route), "not_own", TEACHER, "log"),
                line("READ_REFUSED", rule(route), "not_own", TEACHER, "enforce")), written());
        verifyNoInteractions(enrolments, records, guardianLinks, authService);
    }

    @ParameterizedTest
    @ValueSource(strings = {"live", "past"})
    void aLearnerWhoAlsoCarriesAStaffRoleNameIsAskedAboutRolesOnlyForABatchTheyAreNotIn(String route) {
        SignedInCaller both = staff("learner-teacher", "STUDENT", "TEACHER");
        theBatchBelongsTo(INSTITUTE);
        inTheBatch(both);
        CustomUserDetails user = signedIn(both);
        Object ofTheirBatch = listed(route, BATCH, both.userId(), null, user);
        for (String mode : MODES) {
            assertSame(ofTheirBatch, answer(controller(mode), route, BATCH, both.userId(), null, user), mode);
        }
        assertTrue(written().isEmpty(), written().toString());
        assertEquals(0, validator.fetched.get());
        verifyNoInteractions(records, guardianLinks, authService);

        // Another batch of the institute, where they hold no membership: the roles decide.
        String other = "batch-2";
        when(records.institutesOf(InstituteRecord.BATCH, List.of(other))).thenReturn(Map.of(other, Set.of(INSTITUTE)));
        Object ofTheOtherBatch = listed(route, other, both.userId(), null, user);
        validator.learnersCreateCourses(true);
        Object theirOwn = listed(route, null, both.userId(), null, user);
        assertSame(theirOwn, answer(controller("enforce"), route, other, both.userId(), null, user));
        assertEquals(List.of(line("READ_REFUSED", rule(route), "not_member", both, "enforce")), written());
        // One statement for the membership, one for the batch's institute, and the validator's two reads.
        verify(enrolments, times(1)).existsActiveMembership(both.userId(), List.of(other));
        verify(records, times(1)).institutesOf(InstituteRecord.BATCH, List.of(other));
        assertEquals(2, validator.fetched.get());

        // Where the institute gives TEACHER to its teachers only, the same person is staff of the batch.
        validator.learnersCreateCourses(false);
        assertSame(ofTheOtherBatch, answer(controller("enforce"), route, other, both.userId(), null, user));
        assertEquals(1, written().size(), written().toString());
    }

    @ParameterizedTest
    @ValueSource(strings = {"live", "past"})
    void aMembershipKeptIsOfThatPersonInThatBatchOnly(String route) {
        inTheBatch(LEARNER);
        CustomUserDetails learner = signedIn(LEARNER);
        Object list = listed(route, BATCH, LEARNER.userId(), null, learner);
        GetSessionsListController controller = controller("enforce");
        assertSame(list, answer(controller, route, BATCH, LEARNER.userId(), null, learner));
        Object ofTheLearner = listed(route, null, LEARNER.userId(), null, learner);
        when(attendanceOnly.hidesLearnerSessions("batch-2", null)).thenReturn(true);
        assertSame(ofTheLearner, answer(controller, route, "batch-2", LEARNER.userId(), null, learner));
        CustomUserDetails classmate = signedIn(CLASSMATE);
        Object ofTheClassmate = listed(route, null, CLASSMATE.userId(), null, classmate);
        assertSame(ofTheClassmate, answer(controller, route, BATCH, CLASSMATE.userId(), null, classmate));
        assertTheEmptyAnswer(route, answer(controller, route, BATCH, null, null, classmate));
        verify(enrolments, times(1)).existsActiveMembership(LEARNER.userId(), List.of(BATCH));
        verify(enrolments, times(1)).existsActiveMembership(LEARNER.userId(), List.of("batch-2"));
        verify(enrolments, times(2)).existsActiveMembership(CLASSMATE.userId(), List.of(BATCH));
        assertEquals(List.of(line("READ_REFUSED", rule(route), "not_member", LEARNER, "enforce"),
                line("READ_REFUSED", rule(route), "not_member", CLASSMATE, "enforce"),
                line("READ_REFUSED", rule(route), "not_member", CLASSMATE, "enforce")), written());
    }

    @Test
    void theTwoListsShareAMembershipFound() {
        inTheBatch(LEARNER);
        CustomUserDetails user = signedIn(LEARNER);
        Object live = listed("live", BATCH, LEARNER.userId(), null, user);
        Object past = listed("past", BATCH, LEARNER.userId(), null, user);
        Object pastWithNobodyNamed = listed("past", BATCH, null, null, user);
        GetSessionsListController controller = controller("enforce");
        assertSame(live, answer(controller, "live", BATCH, LEARNER.userId(), null, user));
        assertSame(past, answer(controller, "past", BATCH, LEARNER.userId(), null, user));
        assertSame(pastWithNobodyNamed, answer(controller, "past", BATCH, null, null, user));
        verify(enrolments, times(1)).existsActiveMembership(LEARNER.userId(), List.of(BATCH));
        assertTrue(written().isEmpty(), written().toString());
    }

    @ParameterizedTest
    @ValueSource(strings = {"live", "past"})
    void ownClassesWithoutABatchAreAnsweredWithoutAnyLookup(String route) {
        CustomUserDetails user = signedIn(LEARNER);
        Object named = listed(route, null, LEARNER.userId(), null, user);
        Object unnamed = listed(route, null, null, null, user);
        for (String mode : MODES) {
            assertSame(named, answer(controller(mode), route, null, LEARNER.userId(), null, user), mode);
            assertSame(unnamed, answer(controller(mode), route, null, null, null, user), mode);
        }
        assertTrue(written().isEmpty(), written().toString());
        verifyNoInteractions(enrolments, records, guardianLinks, authService);
        assertEquals(0, validator.fetched.get());
    }

    @ParameterizedTest
    @ValueSource(strings = {"live", "past"})
    void aPlatformSuperAdminGetsEveryListWithoutAnyLookup(String route) {
        CustomUserDetails user = signedIn(superAdmin());
        Object list = listed(route, BATCH, LEARNER.userId(), null, user);
        for (String mode : MODES) {
            assertSame(list, answer(controller(mode), route, BATCH, LEARNER.userId(), null, user), mode);
        }
        assertTrue(written().isEmpty(), written().toString());
        verifyNoInteractions(enrolments, records, guardianLinks, authService);
    }

    @ParameterizedTest
    @ValueSource(strings = {"live", "past"})
    void aMembershipLookupThatFailsRefusesNobody(String route) {
        when(enrolments.existsActiveMembership(anyString(), anyList()))
                .thenThrow(new IllegalStateException("no connection for " + BATCH));
        CustomUserDetails user = signedIn(LEARNER);
        Object list = listed(route, BATCH, LEARNER.userId(), null, user);
        assertSame(list, answer(controller("enforce"), route, BATCH, LEARNER.userId(), null, user));
        assertEquals(List.of("READ_NOT_CHECKED route=" + rule(route) + " reason=not_member user=learner-1 institute="
                + INSTITUTE + " error=IllegalStateException mode=enforce"), written());
    }

    @ParameterizedTest
    @ValueSource(strings = {"live", "past"})
    void aLinkLookupThatFailsRefusesNobody(String route) {
        inTheBatch(CLASSMATE);
        when(guardianLinks.childrenOf(PARENT.userId())).thenThrow(new IllegalStateException("links could not be read"));
        CustomUserDetails user = signedIn(PARENT);
        Object list = listed(route, BATCH, CLASSMATE.userId(), null, user);
        assertSame(list, answer(controller("enforce"), route, BATCH, CLASSMATE.userId(), null, user));
        assertEquals(List.of("READ_NOT_CHECKED route=" + rule(route) + " reason=not_own user=parent-1 institute="
                + INSTITUTE + " error=IllegalStateException mode=enforce"), written());
    }

    @ParameterizedTest
    @ValueSource(strings = {"live", "past"})
    void aBatchLookupThatFailsRefusesNobody(String route) {
        inTheBatch(LEARNER);
        when(records.institutesOf(any(), any())).thenThrow(new IllegalStateException("no connection for " + BATCH));
        CustomUserDetails user = signedIn(TEACHER);
        Object list = listed(route, BATCH, LEARNER.userId(), null, user);
        assertSame(list, answer(controller("enforce"), route, BATCH, LEARNER.userId(), null, user));
        assertEquals(List.of("READ_NOT_CHECKED route=" + rule(route) + " reason=not_own user=teacher-1 institute="
                + INSTITUTE + " error=IllegalStateException mode=enforce"), written());
    }

    // ------------------------------------------------------------------ the institute of the past list

    private LearnerPastSessionsResponseDTO past(String mode, String batchId, String instituteId, CustomUserDetails user) {
        return controller(mode).getPastSessionsForLearner(batchId, user.getUserId(), instituteId, 0, 10, FROM, TO, user)
                .getBody();
    }

    @Test
    void pastWithoutAnInstituteNamedAsksNothingAboutIt() {
        inTheBatch(LEARNER);
        CustomUserDetails user = signedIn(LEARNER);
        Object page = listed("past", BATCH, LEARNER.userId(), null, user);
        for (String mode : MODES) {
            assertSame(page, past(mode, BATCH, null, user), mode);
        }
        verifyNoInteractions(records);
        verify(enrolments, never()).existsActiveLearnerInInstitute(any(), any());
        assertTrue(written().isEmpty(), written().toString());
    }

    @Test
    void pastUsesTheInstituteNamedWhenItIsAnInstituteOfTheBatch() {
        inTheBatch(LEARNER);
        theBatchBelongsTo(INSTITUTE);
        CustomUserDetails user = signedIn(LEARNER);
        Object page = listed("past", BATCH, LEARNER.userId(), INSTITUTE, user);
        for (String mode : MODES) {
            assertSame(page, past(mode, BATCH, INSTITUTE, user), mode);
        }
        assertTrue(written().isEmpty(), written().toString());
        // Asked in log and in enforce, not while the switch is off.
        verify(records, times(2)).institutesOf(InstituteRecord.BATCH, List.of(BATCH));
    }

    @Test
    void pastOffAndLogUseAnotherInstituteNamedAsBefore() {
        inTheBatch(LEARNER);
        theBatchBelongsTo(INSTITUTE);
        CustomUserDetails user = signedIn(LEARNER);
        Object withTheInstituteNamed = listed("past", BATCH, LEARNER.userId(), OTHER_INSTITUTE, user);
        assertSame(withTheInstituteNamed, past("off", BATCH, OTHER_INSTITUTE, user));
        assertEquals(0, validator.asked.get());
        verifyNoInteractions(records, enrolments);
        assertTrue(written().isEmpty());
        assertSame(withTheInstituteNamed, past("log", BATCH, OTHER_INSTITUTE, user));
        assertEquals(List.of(line("READ_WOULD_REFUSE", "getSessions.learnerPast.institute", "other_institute", LEARNER,
                "log")), written());
    }

    @Test
    void pastEnforceLeavesAnotherInstituteNamedOutSoThatTheBatchDecides() {
        inTheBatch(LEARNER);
        theBatchBelongsTo(INSTITUTE);
        CustomUserDetails user = signedIn(LEARNER);
        listed("past", BATCH, LEARNER.userId(), OTHER_INSTITUTE, user);
        Object withoutAnInstituteNamed = listed("past", BATCH, LEARNER.userId(), null, user);
        assertSame(withoutAnInstituteNamed, past("enforce", BATCH, OTHER_INSTITUTE, user));
        verify(pastOfLearner, never()).getPastSessions(BATCH, LEARNER.userId(), OTHER_INSTITUTE, 0, 10, FROM, TO,
                LEARNER.userId());
        assertEquals(List.of(line("READ_REFUSED", "getSessions.learnerPast.institute", "other_institute", LEARNER,
                "enforce")), written());
    }

    @Test
    void pastWithoutABatchUsesAnInstituteNamedOnlyWhenThePersonIsEnrolledThere() {
        when(enrolments.existsActiveLearnerInInstitute(LEARNER.userId(), INSTITUTE)).thenReturn(true);
        CustomUserDetails user = signedIn(LEARNER);
        Object ofTheirInstitute = listed("past", null, LEARNER.userId(), INSTITUTE, user);
        Object ofAnother = listed("past", null, LEARNER.userId(), OTHER_INSTITUTE, user);
        Object withoutAnInstituteNamed = listed("past", null, LEARNER.userId(), null, user);
        assertSame(ofTheirInstitute, past("enforce", null, INSTITUTE, user));
        assertSame(ofAnother, past("log", null, OTHER_INSTITUTE, user));
        assertSame(withoutAnInstituteNamed, past("enforce", null, OTHER_INSTITUTE, user));
        assertEquals(List.of(
                line("READ_WOULD_REFUSE", "getSessions.learnerPast.institute", "other_institute", LEARNER, "log"),
                line("READ_REFUSED", "getSessions.learnerPast.institute", "other_institute", LEARNER, "enforce")),
                written());
        verifyNoInteractions(records);
    }

    @Test
    void pastABatchWithNoInstituteOnRecordIsDecidedByThePersonsEnrolment() {
        inTheBatch(LEARNER);
        when(records.institutesOf(InstituteRecord.BATCH, List.of(BATCH))).thenReturn(Map.of(BATCH, Set.of()));
        when(enrolments.existsActiveLearnerInInstitute(LEARNER.userId(), INSTITUTE)).thenReturn(true);
        CustomUserDetails user = signedIn(LEARNER);
        Object ofTheirInstitute = listed("past", BATCH, LEARNER.userId(), INSTITUTE, user);
        assertSame(ofTheirInstitute, past("enforce", BATCH, INSTITUTE, user));
        assertTrue(written().isEmpty(), written().toString());
    }

    @Test
    void pastAPlatformSuperAdminMayNameAnyInstitute() {
        CustomUserDetails user = signedIn(superAdmin());
        Object page = listed("past", BATCH, SUPER_ADMIN, OTHER_INSTITUTE, user);
        assertSame(page, past("enforce", BATCH, OTHER_INSTITUTE, user));
        assertTrue(written().isEmpty(), written().toString());
        verifyNoInteractions(records, enrolments);
    }

    @Test
    void pastAnInstituteLookupThatFailsChangesNothing() {
        inTheBatch(LEARNER);
        when(records.institutesOf(any(), any())).thenThrow(new IllegalStateException("no connection for " + BATCH));
        CustomUserDetails user = signedIn(LEARNER);
        Object withTheInstituteNamed = listed("past", BATCH, LEARNER.userId(), OTHER_INSTITUTE, user);
        assertSame(withTheInstituteNamed, past("enforce", BATCH, OTHER_INSTITUTE, user));
        assertEquals(List.of("READ_NOT_CHECKED route=getSessions.learnerPast.institute reason=other_institute user=learner-1"
                + " institute=" + INSTITUTE + " error=IllegalStateException mode=enforce"), written());
    }
}
