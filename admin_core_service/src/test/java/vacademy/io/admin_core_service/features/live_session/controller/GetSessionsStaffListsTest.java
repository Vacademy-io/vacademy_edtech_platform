package vacademy.io.admin_core_service.features.live_session.controller;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpStatus;
import vacademy.io.admin_core_service.core.security.InstituteAccessValidator;
import vacademy.io.admin_core_service.core.security.ReadTestsGetSessions;
import vacademy.io.admin_core_service.core.security.SignedInCaller;
import vacademy.io.admin_core_service.features.live_session.dto.GroupedSessionsByDateDTO;
import vacademy.io.admin_core_service.features.live_session.dto.LiveSessionListDTO;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.exceptions.VacademyException;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * The four class lists of an institute ({@code /get-sessions/live}, {@code /upcoming}, {@code /past},
 * {@code /draft}) answer staff of the institute the request names.
 */
class GetSessionsStaffListsTest extends GetSessionsReadsTestSupport {

    private static final SignedInCaller LEARNER = learner("learner-1");

    /** The people the lists are for: each is staff of the institute their app selected. */
    private static final List<SignedInCaller> STAFF = List.of(
            staff("admin-1", "ADMIN"),
            staff("teacher-1", "TEACHER"),
            staff("branch-head-1", "BRANCH HEAD"),
            staff("counsellor-1", "COUNSELLOR", "STUDENT"),
            staff("evaluator-1", "STUDENT", "EVALUATOR"),
            superAdmin());

    /** Members of the institute, or staff elsewhere, who are not staff of it in this request. */
    private static final List<SignedInCaller> NOT_STAFF = List.of(
            LEARNER,
            staff("parent-1", "PARENT"),
            staff("learner-who-creates-courses", "STUDENT", "TEACHER"),
            staff("cashier-1", "COMMERCE_POS_CASHIER"),
            SignedInCaller.of("admin-elsewhere").with(OTHER_INSTITUTE, "ADMIN").selecting(OTHER_INSTITUTE),
            SignedInCaller.of("admin-of-both").with(INSTITUTE, "ADMIN").with(OTHER_INSTITUTE, "ADMIN")
                    .selecting(OTHER_INSTITUTE),
            SignedInCaller.of("admin-without-header").with(INSTITUTE, "ADMIN"));

    /** What the service behind the route answers for this caller; the route hands it on untouched. */
    private Object listed(String route, CustomUserDetails user) {
        switch (route) {
            case "live" -> {
                List<LiveSessionListDTO> live = List.of(new LiveSessionListDTO());
                when(lists.getLiveSession(INSTITUTE, user)).thenReturn(live);
                return live;
            }
            case "upcoming" -> {
                List<GroupedSessionsByDateDTO> upcoming = List.of(new GroupedSessionsByDateDTO());
                when(lists.getUpcomingSession(INSTITUTE, user)).thenReturn(upcoming);
                return upcoming;
            }
            case "past" -> {
                List<GroupedSessionsByDateDTO> past = List.of(new GroupedSessionsByDateDTO());
                when(lists.getPreviousSession(INSTITUTE, user)).thenReturn(past);
                return past;
            }
            default -> {
                List<LiveSessionListDTO> drafts = List.of(new LiveSessionListDTO());
                when(lists.getDraftedSession(INSTITUTE, user)).thenReturn(drafts);
                return drafts;
            }
        }
    }

    private static Object answer(GetSessionsListController controller, String route, CustomUserDetails user) {
        return switch (route) {
            case "live" -> controller.getLiveSessions(INSTITUTE, user).getBody();
            case "upcoming" -> controller.getUpcomingSessions(INSTITUTE, user).getBody();
            case "past" -> controller.getPreviousSessions(INSTITUTE, user).getBody();
            default -> controller.getDraftedSessions(INSTITUTE, user).getBody();
        };
    }

    @ParameterizedTest
    @ValueSource(strings = {"live", "upcoming", "past", "draft"})
    void offAnswersEveryoneAsBeforeAndAsksNothing(String route) {
        for (SignedInCaller caller : NOT_STAFF) {
            CustomUserDetails user = signedIn(caller);
            Object list = listed(route, user);
            assertSame(list, answer(controller("off"), route, user), caller.userId());
        }
        assertEquals(0, validator.asked.get());
        assertEquals(0, validator.fetched.get());
        assertTrue(written().isEmpty());
    }

    @ParameterizedTest
    @ValueSource(strings = {"live", "upcoming", "past", "draft"})
    void logAnswersALearnerAsBeforeAndWritesOneLine(String route) {
        CustomUserDetails user = signedIn(LEARNER);
        Object list = listed(route, user);
        assertSame(list, answer(controller("log"), route, user));
        assertEquals(List.of(line("READ_WOULD_REFUSE", "getSessions." + route, "not_staff", LEARNER, "log")), written());
        assertEquals(0, validator.fetched.get());
    }

    @ParameterizedTest
    @ValueSource(strings = {"live", "upcoming", "past", "draft"})
    void logAnswersEveryoneElseWhoIsNotStaffAsBeforeWithOneLineEach(String route) {
        for (SignedInCaller caller : NOT_STAFF) {
            CustomUserDetails user = signedIn(caller);
            Object list = listed(route, user);
            assertSame(list, answer(controller("log"), route, user), caller.userId());
        }
        assertEquals(NOT_STAFF.stream()
                .map(caller -> line("READ_WOULD_REFUSE", "getSessions." + route, "not_staff", caller, "log")).toList(),
                written());
    }

    @ParameterizedTest
    @ValueSource(strings = {"live", "upcoming", "past", "draft"})
    void enforceRefusesWhoIsNotStaffBeforeTheListIsRead(String route) {
        for (SignedInCaller caller : NOT_STAFF) {
            CustomUserDetails user = signedIn(caller);
            listed(route, user);
            VacademyException refused = assertThrows(VacademyException.class,
                    () -> answer(controller("enforce"), route, user), caller.userId());
            assertEquals(HttpStatus.FORBIDDEN, refused.getStatus());
        }
        verifyNoInteractions(lists);
        assertEquals(NOT_STAFF.stream()
                .map(caller -> line("READ_REFUSED", "getSessions." + route, "not_staff", caller, "enforce")).toList(),
                written());
    }

    @ParameterizedTest
    @ValueSource(strings = {"live", "upcoming", "past", "draft"})
    void staffOfTheInstituteGetTheListInEveryModeWithoutALine(String route) {
        for (String mode : MODES) {
            for (SignedInCaller caller : STAFF) {
                CustomUserDetails user = signedIn(caller);
                Object list = listed(route, user);
                assertSame(list, answer(controller(mode), route, user), mode + " " + caller.userId());
            }
        }
        assertTrue(written().isEmpty(), written().toString());
    }

    @ParameterizedTest
    @ValueSource(strings = {"live", "upcoming", "past", "draft"})
    void staffWithOrdinaryRolesCostNoLookup(String route) {
        for (SignedInCaller caller : List.of(staff("admin-1", "ADMIN"), staff("teacher-1", "TEACHER"),
                staff("branch-head-1", "BRANCH HEAD"), staff("counsellor-1", "COUNSELLOR", "STUDENT"))) {
            CustomUserDetails user = signedIn(caller);
            Object list = listed(route, user);
            assertSame(list, answer(controller("enforce"), route, user), caller.userId());
        }
        assertEquals(0, validator.fetched.get());
    }

    @ParameterizedTest
    @ValueSource(strings = {"live", "upcoming", "past", "draft"})
    void aTestThatCannotBeMadeRefusesNobody(String route) {
        CustomUserDetails user = signedIn(staff("teacher-1", "TEACHER"));
        InstituteAccessValidator failing = mock(InstituteAccessValidator.class);
        when(failing.isStaffPrincipal(user)).thenReturn(true);
        when(failing.isStaffOfInstitute(user, INSTITUTE)).thenThrow(new IllegalStateException("roles could not be read"));
        Object list = listed(route, user);
        assertSame(list, answer(controller("enforce", new ReadTestsGetSessions(failing)), route, user));
        assertEquals(List.of("READ_NOT_CHECKED route=getSessions." + route + " reason=not_staff user=teacher-1 institute="
                + INSTITUTE + " error=IllegalStateException mode=enforce"), written());
    }
}
