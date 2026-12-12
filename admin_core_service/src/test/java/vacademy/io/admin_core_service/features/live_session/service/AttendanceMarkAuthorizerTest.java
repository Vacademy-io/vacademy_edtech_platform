package vacademy.io.admin_core_service.features.live_session.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import vacademy.io.admin_core_service.features.live_session.dto.MarkAttendanceRequestDTO;
import vacademy.io.admin_core_service.features.live_session.entity.SessionGuestRegistration;
import vacademy.io.admin_core_service.features.live_session.provider.security.LiveSessionJoinAuthorizer;
import vacademy.io.admin_core_service.features.live_session.repository.SessionGuestRegistrationRepository;
import vacademy.io.admin_core_service.features.live_session.repository.SessionScheduleRepository;
import vacademy.io.admin_core_service.features.live_session.repository.SessionScheduleRepository.MarkContext;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.exceptions.VacademyException;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class AttendanceMarkAuthorizerTest {

    private final SessionScheduleRepository schedules = mock(SessionScheduleRepository.class);
    private final SessionGuestRegistrationRepository registrations = mock(SessionGuestRegistrationRepository.class);
    private final LiveSessionJoinAuthorizer joinAuthorizer = mock(LiveSessionJoinAuthorizer.class);
    private final AttendanceMarkAuthorizer authorizer =
            new AttendanceMarkAuthorizer(schedules, registrations, joinAuthorizer);
    private final MarkContext context = mock(MarkContext.class);
    private final CustomUserDetails me = mock(CustomUserDetails.class);

    @BeforeEach
    void classOn10DecAt10InIndia() {
        when(me.getUserId()).thenReturn("me");
        when(context.getSessionId()).thenReturn("ses");
        when(context.getInstituteId()).thenReturn("inst");
        when(context.getAccessLevel()).thenReturn("private");
        when(context.getTimezone()).thenReturn("Asia/Kolkata");
        when(context.getMeetingDate()).thenReturn("2026-12-10");
        when(context.getStartTime()).thenReturn("10:00:00");
        when(context.getEndTime()).thenReturn("11:00:00");
        when(context.getBelongs()).thenReturn(true);
        when(schedules.findMarkContext(eq("sch"), anyString())).thenReturn(Optional.of(context));
        SessionGuestRegistration mine = mock(SessionGuestRegistration.class);
        when(mine.getSessionId()).thenReturn("ses");
        when(registrations.findById("reg")).thenReturn(Optional.of(mine));
        SessionGuestRegistration other = mock(SessionGuestRegistration.class);
        when(other.getSessionId()).thenReturn("another-class");
        when(registrations.findById("reg-other")).thenReturn(Optional.of(other));
        at("2026-12-10T04:40:00Z"); // 10:10 in India
    }

    private void at(String instant) {
        authorizer.clock = Clock.fixed(Instant.parse(instant), ZoneOffset.UTC);
    }

    private static MarkAttendanceRequestDTO request(String type, String id) {
        MarkAttendanceRequestDTO r = new MarkAttendanceRequestDTO();
        r.setSessionId("ses");
        r.setScheduleId("sch");
        r.setUserSourceType(type);
        r.setUserSourceId(id);
        return r;
    }

    private void refusedSignedIn(HttpStatus status, MarkAttendanceRequestDTO r) {
        assertEquals(status, assertThrows(VacademyException.class,
                () -> authorizer.forSignedInUser(r, me)).getStatus());
    }

    @Test
    void learnerMarksThemselves_withTheBlankIdEveryAppSends() {
        var expected = new AttendanceMarkAuthorizer.Mark("ses", "sch", "USER", "me");
        assertEquals(expected, authorizer.forSignedInUser(request("USER", ""), me));
        assertEquals(expected, authorizer.forSignedInUser(request("USER", null), me));
        assertEquals(expected, authorizer.forSignedInUser(request("USER", "me"), me));
    }

    @Test
    void learnerCannotMarkAClassmate() {
        refusedSignedIn(HttpStatus.FORBIDDEN, request("USER", "classmate"));
        refusedSignedIn(HttpStatus.FORBIDDEN, request(null, "classmate"));
        // nor by calling the classmate a guest
        refusedSignedIn(HttpStatus.FORBIDDEN, request("EXTERNAL_USER", "classmate"));
    }

    @Test
    void onlyPeopleOfTheClass_unlessItIsPublicOrTheyAreStaff() {
        when(context.getBelongs()).thenReturn(false);
        refusedSignedIn(HttpStatus.FORBIDDEN, request("USER", ""));

        when(joinAuthorizer.isStaffOfInstitute(me, "inst")).thenReturn(true);
        assertEquals("me", authorizer.forSignedInUser(request("USER", ""), me).sourceId());

        when(joinAuthorizer.isStaffOfInstitute(any(), any())).thenReturn(false);
        when(context.getAccessLevel()).thenReturn("public");
        assertEquals("me", authorizer.forSignedInUser(request("USER", ""), me).sourceId());
    }

    @Test
    void nobodyMarksThemselvesPresentForAClassInARoom() {
        when(context.getDeliveryMode()).thenReturn("IN_PERSON");
        refusedSignedIn(HttpStatus.FORBIDDEN, request("USER", ""));
        when(context.getDeliveryMode()).thenReturn("BOTH");
        assertEquals("me", authorizer.forSignedInUser(request("USER", ""), me).sourceId());
    }

    @Test
    void scheduleMustBelongToTheNamedClass() {
        MarkAttendanceRequestDTO r = request("USER", "");
        r.setSessionId("another-class");
        refusedSignedIn(HttpStatus.NOT_FOUND, r);
        r.setSessionId("ses");
        r.setScheduleId("");
        refusedSignedIn(HttpStatus.NOT_FOUND, r);
    }

    @Test
    void onlyAroundTheClass() {
        at("2026-12-09T17:00:00Z"); // evening before, waiting room open early
        authorizer.forSignedInUser(request("USER", ""), me);
        at("2026-12-10T16:00:00Z"); // overran by hours
        authorizer.forSignedInUser(request("USER", ""), me);
        at("2026-12-12T04:40:00Z");
        refusedSignedIn(HttpStatus.FORBIDDEN, request("USER", ""));
        at("2026-12-08T04:40:00Z");
        refusedSignedIn(HttpStatus.FORBIDDEN, request("USER", ""));
    }

    @Test
    void usesTheClassTimeZone_andClassesPastMidnight() {
        when(context.getTimezone()).thenReturn("America/Los_Angeles");
        when(context.getStartTime()).thenReturn("22:00:00");
        when(context.getEndTime()).thenReturn("00:30:00");
        at("2026-12-11T08:20:00Z"); // 00:20 on the 11th in Los Angeles
        authorizer.forSignedInUser(request("USER", ""), me);
        at("2026-12-11T20:00:00Z"); // 11.5 h after it ended
        authorizer.forSignedInUser(request("USER", ""), me);
    }

    @Test
    void classWithNoOrBadTimeZoneIsNotCutOffWrongly() {
        for (String zone : new String[] {null, "", "Not/AZone"}) {
            when(context.getTimezone()).thenReturn(zone);
            at("2026-12-10T19:00:00Z"); // really 10:00 in Los Angeles, plus an hour
            authorizer.forSignedInUser(request("USER", ""), me);
        }
    }

    @Test
    void guestMarksOnlyTheirOwnRegistrationForThisClass() {
        var expected = new AttendanceMarkAuthorizer.Mark("ses", "sch", "EXTERNAL_USER", "reg");
        assertEquals(expected, authorizer.forGuest(request("EXTERNAL_USER", "reg")));
        assertEquals(expected, authorizer.forSignedInUser(request("EXTERNAL_USER", "reg"), me));
        // the client cannot turn a guest mark into a learner's
        assertEquals("EXTERNAL_USER", authorizer.forGuest(request("USER", "reg")).sourceType());

        for (String id : new String[] {"reg-other", "a-learner-id", "", null}) {
            assertEquals(HttpStatus.FORBIDDEN, assertThrows(VacademyException.class,
                    () -> authorizer.forGuest(request("EXTERNAL_USER", id))).getStatus());
        }
    }
}
