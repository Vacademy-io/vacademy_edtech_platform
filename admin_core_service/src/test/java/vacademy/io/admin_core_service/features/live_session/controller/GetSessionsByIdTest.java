package vacademy.io.admin_core_service.features.live_session.controller;

import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.http.HttpStatus;
import vacademy.io.admin_core_service.core.security.InstituteRecord;
import vacademy.io.admin_core_service.core.security.SignedInCaller;
import vacademy.io.admin_core_service.features.live_session.dto.GetSessionDetailsBySessionIdResponseDTO;
import vacademy.io.admin_core_service.features.live_session.service.GetSessionByIdService;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.exceptions.ForbiddenException;
import vacademy.io.common.exceptions.VacademyException;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * One class by id. {@code /get-sessions/by-session-id}, the payload of the edit screen, answers
 * staff of the class's institute. {@code /get-sessions/by-schedule-id} answers a member of the
 * class's institute, and with the organiser's start link only its staff.
 */
class GetSessionsByIdTest extends GetSessionsReadsTestSupport {

    private static final String SESSION = "ses-1";
    private static final String SCHEDULE = "sch-1";
    private static final String START_LINK = "https://meet.example.com/start/host-key";

    private static final SignedInCaller LEARNER = learner("learner-1");
    private static final SignedInCaller ADMIN_ELSEWHERE =
            SignedInCaller.of("admin-elsewhere").with(OTHER_INSTITUTE, "ADMIN").selecting(OTHER_INSTITUTE);
    private static final SignedInCaller LEARNER_ELSEWHERE =
            SignedInCaller.of("learner-elsewhere").with(OTHER_INSTITUTE, "STUDENT").selecting(OTHER_INSTITUTE);
    private static final List<SignedInCaller> STAFF = List.of(
            staff("admin-1", "ADMIN"),
            staff("teacher-1", "TEACHER"),
            staff("branch-head-1", "BRANCH HEAD"),
            staff("counsellor-1", "COUNSELLOR", "STUDENT"),
            superAdmin());

    // ------------------------------------------------------------------ by session id

    /** The class belongs to {@link #INSTITUTE}; the service answers its edit payload. */
    private GetSessionByIdService.SessionDetailsResponse editPayload() {
        when(records.institutesOf(InstituteRecord.LIVE_SESSION, List.of(SESSION)))
                .thenReturn(Map.of(SESSION, Set.of(INSTITUTE)));
        GetSessionByIdService.SessionDetailsResponse payload = new GetSessionByIdService.SessionDetailsResponse();
        when(byId.getFullSessionDetails(SESSION)).thenReturn(payload);
        return payload;
    }

    @Test
    void bySessionOffAnswersEveryoneAsBeforeAndAsksNothing() {
        GetSessionByIdService.SessionDetailsResponse payload = editPayload();
        for (SignedInCaller caller : List.of(LEARNER, ADMIN_ELSEWHERE)) {
            CustomUserDetails user = signedIn(caller);
            assertSame(payload, controller("off").getSessionById(SESSION, user).getBody());
            verify(visibility).assertCanAccessSession(SESSION, user);
        }
        assertEquals(0, validator.asked.get());
        verifyNoInteractions(records, authService);
        assertTrue(written().isEmpty());
    }

    @Test
    void bySessionLogAnswersALearnerAsBeforeWithOneLineAndNoLookup() {
        GetSessionByIdService.SessionDetailsResponse payload = editPayload();
        CustomUserDetails user = signedIn(LEARNER);
        assertSame(payload, controller("log").getSessionById(SESSION, user).getBody());
        verify(visibility).assertCanAccessSession(SESSION, user);
        assertEquals(List.of(line("READ_WOULD_REFUSE", "getSessions.bySession", "not_staff", LEARNER, "log")), written());
        verifyNoInteractions(records, authService);
        assertEquals(0, validator.fetched.get());
    }

    @Test
    void bySessionLogAnswersStaffOfAnotherInstituteAsBeforeWithOneLine() {
        GetSessionByIdService.SessionDetailsResponse payload = editPayload();
        CustomUserDetails user = signedIn(ADMIN_ELSEWHERE);
        assertSame(payload, controller("log").getSessionById(SESSION, user).getBody());
        assertEquals(List.of(line("READ_WOULD_REFUSE", "getSessions.bySession", "not_staff", ADMIN_ELSEWHERE, "log")),
                written());
        verify(records, times(1)).institutesOf(InstituteRecord.LIVE_SESSION, List.of(SESSION));
    }

    @Test
    void bySessionEnforceRefusesWhoIsNotStaffOfTheClassInstituteBeforeAnythingIsRead() {
        editPayload();
        List<SignedInCaller> refused = List.of(LEARNER, staff("parent-1", "PARENT"), ADMIN_ELSEWHERE,
                SignedInCaller.of("admin-of-both").with(INSTITUTE, "ADMIN").with(OTHER_INSTITUTE, "ADMIN")
                        .selecting(OTHER_INSTITUTE));
        for (SignedInCaller caller : refused) {
            CustomUserDetails user = signedIn(caller);
            VacademyException answer = assertThrows(VacademyException.class,
                    () -> controller("enforce").getSessionById(SESSION, user), caller.userId());
            assertEquals(HttpStatus.FORBIDDEN, answer.getStatus());
        }
        verifyNoInteractions(byId, visibility);
        assertEquals(refused.stream()
                .map(caller -> line("READ_REFUSED", "getSessions.bySession", "not_staff", caller, "enforce")).toList(),
                written());
    }

    @Test
    void bySessionStaffOfTheClassInstituteGetThePayloadInEveryModeWithoutALine() {
        GetSessionByIdService.SessionDetailsResponse payload = editPayload();
        for (String mode : MODES) {
            for (SignedInCaller caller : STAFF) {
                CustomUserDetails user = signedIn(caller);
                assertSame(payload, controller(mode).getSessionById(SESSION, user).getBody(), mode + " " + caller.userId());
                InOrder order = inOrder(visibility, byId);
                order.verify(visibility).assertCanAccessSession(SESSION, user);
                order.verify(byId, times(1)).getFullSessionDetails(SESSION);
                clearInvocations(visibility, byId);
            }
        }
        assertTrue(written().isEmpty(), written().toString());
    }

    @Test
    void bySessionCostsStaffOneStatementAndNoRoleLookup() {
        GetSessionByIdService.SessionDetailsResponse payload = editPayload();
        CustomUserDetails user = signedIn(staff("teacher-1", "TEACHER"));
        assertSame(payload, controller("enforce").getSessionById(SESSION, user).getBody());
        verify(records, times(1)).institutesOf(InstituteRecord.LIVE_SESSION, List.of(SESSION));
        verifyNoInteractions(authService);
        assertEquals(0, validator.fetched.get());
    }

    @Test
    void bySessionTheVisibilityOfTheCallersRoleStillDecidesAfterTheRule() {
        editPayload();
        CustomUserDetails user = signedIn(staff("teacher-1", "TEACHER"));
        doThrow(new ForbiddenException("Not visible to this role")).when(visibility).assertCanAccessSession(SESSION, user);
        for (String mode : MODES) {
            assertThrows(ForbiddenException.class, () -> controller(mode).getSessionById(SESSION, user), mode);
        }
        verify(byId, never()).getFullSessionDetails(anyString());
        assertTrue(written().isEmpty(), written().toString());
    }

    @Test
    void bySessionAnIdThatNamesNoClassIsAnsweredAsBefore() {
        CustomUserDetails user = signedIn(staff("teacher-1", "TEACHER"));
        when(byId.getFullSessionDetails("no-such-class")).thenThrow(new VacademyException("Session not found"));
        for (String mode : MODES) {
            VacademyException answer = assertThrows(VacademyException.class,
                    () -> controller(mode).getSessionById("no-such-class", user), mode);
            assertEquals("Session not found", answer.getMessage());
        }
        assertTrue(written().isEmpty(), written().toString());
    }

    @Test
    void bySessionAClassWithNoInstituteOnRecordAnswersAPlatformSuperAdminOnly() {
        GetSessionByIdService.SessionDetailsResponse payload = editPayload();
        when(records.institutesOf(InstituteRecord.LIVE_SESSION, List.of(SESSION))).thenReturn(Map.of(SESSION, Set.of()));
        CustomUserDetails teacher = signedIn(staff("teacher-1", "TEACHER"));
        assertSame(payload, controller("log").getSessionById(SESSION, teacher).getBody());
        assertThrows(VacademyException.class, () -> controller("enforce").getSessionById(SESSION, teacher));
        CustomUserDetails operations = signedIn(superAdmin());
        assertSame(payload, controller("enforce").getSessionById(SESSION, operations).getBody());
        assertEquals(2, written().size(), written().toString());
    }

    @Test
    void bySessionALookupThatFailsRefusesNobody() {
        GetSessionByIdService.SessionDetailsResponse payload = editPayload();
        when(records.institutesOf(any(), any())).thenThrow(new IllegalStateException("no connection for " + SESSION));
        CustomUserDetails user = signedIn(ADMIN_ELSEWHERE);
        assertSame(payload, controller("enforce").getSessionById(SESSION, user).getBody());
        assertEquals(List.of("READ_NOT_CHECKED route=getSessions.bySession reason=not_staff user=admin-elsewhere institute="
                + OTHER_INSTITUTE + " error=IllegalStateException mode=enforce"), written());
    }

    // ------------------------------------------------------------------ by schedule id

    /** The class date as the service reads it, a new answer for every request. */
    private void classOf(String linkType, String startLink, String accessLevel) {
        when(byId.getSessionByScheduleId(SCHEDULE)).thenAnswer(read -> GetSessionDetailsBySessionIdResponseDTO.builder()
                .sessionId(SESSION).scheduleId(SCHEDULE).instituteId(INSTITUTE).title("Algebra").accessLevel(accessLevel)
                .linkType(linkType).defaultMeetLink("https://meet.example.com/join/room").providerMeetingId("room-1")
                .providerHostUrl(startLink).build());
    }

    private void roleRows(SignedInCaller person, String institute, String role, String status) {
        when(authService.getRoleMembershipsStrict(person.userId()))
                .thenReturn(List.of(Map.of("institute_id", institute, "role_name", role, "status", status)));
    }

    private GetSessionDetailsBySessionIdResponseDTO bySchedule(String mode, CustomUserDetails user) {
        return controller(mode).getSessionByScheduleId(SCHEDULE, user).getBody();
    }

    private static void assertTheClassWithoutItsStartLink(GetSessionDetailsBySessionIdResponseDTO answer) {
        assertNull(answer.getProviderHostUrl());
        assertEquals("Algebra", answer.getTitle());
        assertEquals("https://meet.example.com/join/room", answer.getDefaultMeetLink());
        assertEquals("room-1", answer.getProviderMeetingId());
        assertEquals(INSTITUTE, answer.getInstituteId());
    }

    @Test
    void byScheduleOffAnswersEveryoneWithTheStartLinkAndAsksNothing() {
        classOf("bbb", START_LINK, "private");
        for (SignedInCaller caller : List.of(LEARNER, LEARNER_ELSEWHERE, ADMIN_ELSEWHERE)) {
            CustomUserDetails user = signedIn(caller);
            assertEquals(START_LINK, bySchedule("off", user).getProviderHostUrl(), caller.userId());
            verify(classStart).assertStarted(SCHEDULE, caller.userId());
        }
        assertEquals(0, validator.asked.get());
        verifyNoInteractions(records, authService);
        assertTrue(written().isEmpty());
    }

    @Test
    void byScheduleLogAnswersALearnerOfTheInstituteWithTheStartLinkAndOneLine() {
        classOf("bbb", START_LINK, "private");
        CustomUserDetails user = signedIn(LEARNER);
        GetSessionDetailsBySessionIdResponseDTO answer = bySchedule("log", user);
        assertEquals(START_LINK, answer.getProviderHostUrl());
        assertEquals("Algebra", answer.getTitle());
        assertEquals(List.of(line("READ_WOULD_REFUSE", "getSessions.bySchedule.hostLink", "not_staff", LEARNER, "log")),
                written());
        verifyNoInteractions(records, authService);
        assertEquals(0, validator.fetched.get());
    }

    @Test
    void byScheduleEnforceAnswersALearnerOfTheInstituteWithoutTheStartLink() {
        classOf("bbb", START_LINK, "private");
        CustomUserDetails user = signedIn(LEARNER);
        assertTheClassWithoutItsStartLink(bySchedule("enforce", user));
        assertEquals(List.of(line("READ_REFUSED", "getSessions.bySchedule.hostLink", "not_staff", LEARNER, "enforce")),
                written());
        verifyNoInteractions(records, authService);
        assertEquals(0, validator.fetched.get());
    }

    @Test
    void byScheduleLogAnswersAnOutsiderAsBeforeWithOneLineForEachRule() {
        classOf("bbb", START_LINK, "private");
        for (SignedInCaller caller : List.of(LEARNER_ELSEWHERE, ADMIN_ELSEWHERE)) {
            CustomUserDetails user = signedIn(caller);
            assertEquals(START_LINK, bySchedule("log", user).getProviderHostUrl(), caller.userId());
        }
        assertEquals(List.of(
                line("READ_WOULD_REFUSE", "getSessions.bySchedule", "not_member", LEARNER_ELSEWHERE, "log"),
                line("READ_WOULD_REFUSE", "getSessions.bySchedule.hostLink", "not_staff", LEARNER_ELSEWHERE, "log"),
                line("READ_WOULD_REFUSE", "getSessions.bySchedule", "not_member", ADMIN_ELSEWHERE, "log"),
                line("READ_WOULD_REFUSE", "getSessions.bySchedule.hostLink", "not_staff", ADMIN_ELSEWHERE, "log")),
                written());
    }

    @Test
    void byScheduleEnforceRefusesAnOutsider() {
        classOf("bbb", START_LINK, "private");
        for (SignedInCaller caller : List.of(LEARNER_ELSEWHERE, ADMIN_ELSEWHERE)) {
            CustomUserDetails user = signedIn(caller);
            VacademyException answer = assertThrows(VacademyException.class, () -> bySchedule("enforce", user),
                    caller.userId());
            assertEquals(HttpStatus.FORBIDDEN, answer.getStatus());
            assertEquals("You do not have access to this record.", answer.getMessage());
        }
        assertEquals(List.of(
                line("READ_REFUSED", "getSessions.bySchedule", "not_member", LEARNER_ELSEWHERE, "enforce"),
                line("READ_REFUSED", "getSessions.bySchedule", "not_member", ADMIN_ELSEWHERE, "enforce")), written());
    }

    @Test
    void byScheduleAPublicClassIsRefusedToASignedInOutsiderInEnforceAndAnsweredInLog() {
        classOf("bbb", START_LINK, "public");
        CustomUserDetails user = signedIn(LEARNER_ELSEWHERE);
        assertEquals(START_LINK, bySchedule("log", user).getProviderHostUrl());
        assertEquals(HttpStatus.FORBIDDEN,
                assertThrows(VacademyException.class, () -> bySchedule("enforce", user)).getStatus());
    }

    @Test
    void byScheduleStaffOfTheInstituteGetTheStartLinkInEveryModeWithoutALine() {
        classOf("bbb", START_LINK, "private");
        for (String mode : MODES) {
            for (SignedInCaller caller : STAFF) {
                CustomUserDetails user = signedIn(caller);
                GetSessionDetailsBySessionIdResponseDTO answer = bySchedule(mode, user);
                assertEquals(START_LINK, answer.getProviderHostUrl(), mode + " " + caller.userId());
                assertEquals("Algebra", answer.getTitle());
            }
        }
        assertTrue(written().isEmpty(), written().toString());
        verifyNoInteractions(records, authService);
    }

    @Test
    void byScheduleALearnerKeepsTheEmbedSourceOfAZohoClass() {
        for (String linkType : List.of("zoho", "zoho_meeting", "ZOHO_RECORDED")) {
            classOf(linkType, START_LINK, "private");
            CustomUserDetails user = signedIn(LEARNER);
            assertEquals(START_LINK, bySchedule("enforce", user).getProviderHostUrl(), linkType);
            assertEquals(START_LINK, bySchedule("log", user).getProviderHostUrl(), linkType);
        }
    }

    @Test
    void byScheduleAClassWithoutAStartLinkAsksNothingAboutIt() {
        classOf("youtube", null, "private");
        CustomUserDetails user = signedIn(LEARNER);
        for (String mode : MODES) {
            GetSessionDetailsBySessionIdResponseDTO answer = bySchedule(mode, user);
            assertTheClassWithoutItsStartLink(answer);
        }
        assertTrue(written().isEmpty(), written().toString());
    }

    @Test
    void byScheduleAMemberWhoseAppNamedNoInstituteIsKnownByTheirRoleRows() {
        classOf("bbb", START_LINK, "private");
        SignedInCaller learner = SignedInCaller.of("learner-2").with(INSTITUTE, "STUDENT");
        SignedInCaller parent = SignedInCaller.of("parent-2").with(INSTITUTE, "PARENT").with(OTHER_INSTITUTE, "PARENT")
                .selecting(OTHER_INSTITUTE);
        SignedInCaller invited = SignedInCaller.of("learner-3").with(INSTITUTE, "STUDENT");
        roleRows(learner, INSTITUTE, "STUDENT", "ACTIVE");
        roleRows(parent, INSTITUTE, "PARENT", "ACTIVE");
        roleRows(invited, INSTITUTE, "STUDENT", "INVITED");
        GetSessionsListController enforcing = controller("enforce");
        for (SignedInCaller caller : List.of(learner, parent, invited)) {
            CustomUserDetails user = signedIn(caller);
            assertTheClassWithoutItsStartLink(enforcing.getSessionByScheduleId(SCHEDULE, user).getBody());
            assertTheClassWithoutItsStartLink(enforcing.getSessionByScheduleId(SCHEDULE, user).getBody());
            // Read once, then kept: the second request made no call.
            verify(authService, times(1)).getRoleMembershipsStrict(caller.userId());
        }
        assertEquals(6, written().size(), written().toString());
        assertTrue(written().stream().allMatch(line -> line.startsWith("READ_REFUSED route=getSessions.bySchedule.hostLink ")),
                written().toString());
    }

    @Test
    void byScheduleARoleThatIsSwitchedOffIsNoMembership() {
        classOf("bbb", START_LINK, "private");
        SignedInCaller paused = SignedInCaller.of("learner-4");
        roleRows(paused, INSTITUTE, "STUDENT", "DISABLED");
        CustomUserDetails user = signedIn(paused);
        assertEquals(START_LINK, bySchedule("log", user).getProviderHostUrl());
        assertEquals(HttpStatus.FORBIDDEN,
                assertThrows(VacademyException.class, () -> bySchedule("enforce", user)).getStatus());
    }

    @Test
    void byScheduleStaffWhoseAppSelectedAnotherInstituteGetTheClassWithoutTheStartLink() {
        classOf("bbb", START_LINK, "private");
        SignedInCaller admin = SignedInCaller.of("admin-of-both").with(INSTITUTE, "ADMIN").with(OTHER_INSTITUTE, "ADMIN")
                .selecting(OTHER_INSTITUTE);
        roleRows(admin, INSTITUTE, "ADMIN", "ACTIVE");
        CustomUserDetails user = signedIn(admin);
        assertEquals(START_LINK, bySchedule("log", user).getProviderHostUrl());
        assertTheClassWithoutItsStartLink(bySchedule("enforce", user));
    }

    @Test
    void byScheduleARoleLookupThatFailsRefusesNobody() {
        classOf("bbb", START_LINK, "private");
        when(authService.getRoleMembershipsStrict(anyString())).thenThrow(new VacademyException("memberships lookup failed"));
        CustomUserDetails user = signedIn(LEARNER_ELSEWHERE);
        assertTheClassWithoutItsStartLink(bySchedule("enforce", user));
        assertEquals(List.of(
                "READ_NOT_CHECKED route=getSessions.bySchedule reason=not_member user=learner-elsewhere institute="
                        + OTHER_INSTITUTE + " error=VacademyException mode=enforce",
                line("READ_REFUSED", "getSessions.bySchedule.hostLink", "not_staff", LEARNER_ELSEWHERE, "enforce")),
                written());
    }

    @Test
    void byScheduleTheFirstClassDayStillDecidesFirst() {
        classOf("bbb", START_LINK, "private");
        CustomUserDetails user = signedIn(LEARNER);
        doThrow(new VacademyException(HttpStatus.FORBIDDEN, "Your classes start on 2 January"))
                .when(classStart).assertStarted(SCHEDULE, LEARNER.userId());
        for (String mode : MODES) {
            VacademyException answer = assertThrows(VacademyException.class, () -> bySchedule(mode, user), mode);
            assertEquals("Your classes start on 2 January", answer.getMessage());
        }
        verifyNoInteractions(byId);
        assertTrue(written().isEmpty(), written().toString());
    }
}
