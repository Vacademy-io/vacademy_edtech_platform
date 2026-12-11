package vacademy.io.admin_core_service.features.class_timetable.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import vacademy.io.admin_core_service.features.class_timetable.dto.ClassTimetableDtos.DeliveryMode;
import vacademy.io.admin_core_service.features.class_timetable.repository.ClassTimetableRepository;
import vacademy.io.admin_core_service.features.class_timetable.repository.ClassTimetableRepository.ClassDate;
import vacademy.io.admin_core_service.features.class_timetable.service.ClassScheduleGuard.Place;
import vacademy.io.admin_core_service.features.live_session.dto.LiveSessionStep1RequestDTO;
import vacademy.io.admin_core_service.features.live_session.dto.LiveSessionStep2RequestDTO;
import vacademy.io.admin_core_service.features.live_session.entity.LiveSession;
import vacademy.io.admin_core_service.features.live_session.repository.SessionScheduleRepository;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.exceptions.VacademyException;

import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class ClassScheduleGuardTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 12, 14); // Monday

    private final ClassTimetableRepository repository = mock(ClassTimetableRepository.class);
    private final ClassClashService clashService = mock(ClassClashService.class);
    private final ClassVenueService venueService = mock(ClassVenueService.class);
    private final SessionScheduleRepository schedules = mock(SessionScheduleRepository.class);
    private final ClassScheduleGuard guard = new ClassScheduleGuard(repository, clashService, venueService, schedules);
    private final CustomUserDetails user = mock(CustomUserDetails.class);

    private LiveSession session;
    private LiveSessionStep1RequestDTO request;

    @BeforeEach
    void setUp() {
        session = new LiveSession();
        session.setId("s1");
        session.setInstituteId("inst");
        session.setStatus("LIVE");
        session.setTimezone("Asia/Kolkata");
        request = new LiveSessionStep1RequestDTO();
    }

    @Test
    void anOrdinaryOnlineClassIsLeftAlone() {
        assertThat(guard.placeAfter(session, request)).isEqualTo(new Place(null, null));
        guard.beforeEdit(session, request, new Place(null, null), user);
        guard.beforePublish(session, new LiveSessionStep2RequestDTO(), null, user);
        verifyNoInteractions(repository, schedules, venueService);
        verify(clashService, never()).enforce(any(), any(), any(), any(), any(), any());
    }

    @Test
    void aClientThatSendsNoPlaceKeepsTheStoredOne() {
        session.setDeliveryMode("IN_PERSON");
        session.setVenueId("r1");
        assertThat(guard.placeAfter(session, request)).isEqualTo(new Place("IN_PERSON", "r1"));
    }

    @Test
    void goingOnlineDropsTheRoom() {
        session.setDeliveryMode("IN_PERSON");
        session.setVenueId("r1");
        request.setDeliveryMode("ONLINE");
        assertThat(guard.placeAfter(session, request)).isEqualTo(new Place(null, null));
    }

    @Test
    void anotherInstitutesRoomOrAnUnknownModeIsRefused() {
        request.setDeliveryMode("IN_PERSON");
        request.setVenueId("theirs");
        doThrow(new VacademyException("Room not found")).when(venueService).requireOwn("theirs", "inst");
        assertThatThrownBy(() -> guard.placeAfter(session, request)).hasMessageContaining("Room not found");
        request.setDeliveryMode("ON_THE_MOON");
        assertThatThrownBy(() -> guard.placeAfter(session, request)).hasMessageContaining("Unknown class type");
    }

    @Test
    void systemBookingsAreNotCheckedEvenWhenTheInstituteBlocks() {
        when(clashService.isEnforced("inst")).thenReturn(true);
        session.setSource("MEETING_BOOKING");
        guard.beforePublish(session, new LiveSessionStep2RequestDTO(), null, user);
        verify(clashService, never()).enforce(any(), any(), any(), any(), any(), any());
    }

    @Test
    void weeklyEditGivesEveryUpcomingDayAndKeepsASubstituteAndARoomOfOneDate() {
        ClassDate wed = date("d1", TODAY.plusDays(2), "10:00", List.of("sub"), true, false, null);
        ClassDate ownRoom = date("d2", TODAY.plusDays(9), "10:00", List.of("t1"), false, true, "lab");
        request.setStartTime(Timestamp.from(java.time.Instant.parse("2026-12-01T10:00:00Z")));
        request.setSessionEndDate("2026-12-31");
        request.setAddedSchedules(List.of(row(null, "WEDNESDAY", "10:00:00", "90")));

        List<ClassDate> dates = ClassScheduleGuard.projectEdit(session, request, new Place("IN_PERSON", "r1"),
                List.of(wed, ownRoom), List.of("t1"), TODAY);

        assertThat(dates).extracting(ClassDate::date)
                .containsExactly(TODAY.plusDays(2), TODAY.plusDays(9), TODAY.plusDays(16));
        assertThat(dates).extracting(ClassDate::venueId).containsExactly("r1", "lab", "r1");
        assertThat(dates).extracting(ClassDate::teacherIds).containsExactly(List.of("sub"), List.of("t1"), List.of("t1"));
        assertThat(dates).allSatisfy(d -> assertThat(d.end()).isEqualTo(LocalTime.of(11, 30)));
        assertThat(dates).allSatisfy(d -> assertThat(d.batchIds()).containsExactly("b1"));
    }

    @Test
    void movingAOneTimeClassUsesItsNewTime() {
        request.setStartTime(Timestamp.from(java.time.Instant.parse("2026-12-20T15:00:00Z")));
        request.setLastEntryTime(Timestamp.from(java.time.Instant.parse("2026-12-20T16:00:00Z")));
        List<ClassDate> dates = ClassScheduleGuard.projectEdit(session, request, new Place(null, null),
                List.of(date("d1", TODAY.plusDays(1), "10:00", List.of("t1"), false, false, null)), List.of("t1"), TODAY);
        assertThat(dates).singleElement().satisfies(d -> {
            assertThat(d.date()).isEqualTo(LocalDate.of(2026, 12, 20));
            assertThat(d.start()).isEqualTo(LocalTime.of(15, 0));
            assertThat(d.end()).isEqualTo(LocalTime.of(16, 0));
        });
    }

    @Test
    void publishChecksTheTeachersAndBatchesThisSaveLeaves() {
        when(clashService.isEnforced("inst")).thenReturn(true);
        LocalDate next = LocalDate.now().plusDays(3);
        when(repository.findBySession("s1")).thenReturn(List.of(
                date("past", LocalDate.now().minusDays(3), "10:00", List.of("t1"), false, false, null),
                date("d1", next, "10:00", List.of("t1"), false, false, null),
                date("d2", next.plusDays(1), "10:00", List.of("sub"), true, false, null)));
        LiveSessionStep2RequestDTO step2 = new LiveSessionStep2RequestDTO();
        step2.setPackageSessionIds(List.of("b2"));
        step2.setDeletedPackageSessionIds(List.of("b1"));

        guard.beforePublish(session, step2, List.of("t9"), user);

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<ClassDate>> dates = ArgumentCaptor.forClass(List.class);
        verify(clashService).enforce(eq("inst"), dates.capture(), eq("s1"), isNull(), isNull(), eq(user));
        assertThat(dates.getValue()).extracting(ClassDate::scheduleId).containsExactly("d1", "d2");
        assertThat(dates.getValue()).extracting(ClassDate::teacherIds).containsExactly(List.of("t9"), List.of("sub"));
        assertThat(dates.getValue()).allSatisfy(d -> assertThat(d.batchIds()).containsExactly("b2"));
        verify(schedules).flush();
    }

    private static LiveSessionStep1RequestDTO.ScheduleDTO row(String id, String day, String start, String minutes) {
        LiveSessionStep1RequestDTO.ScheduleDTO row = new LiveSessionStep1RequestDTO.ScheduleDTO();
        row.setId(id);
        row.setDay(day);
        row.setStartTime(start);
        row.setDuration(minutes);
        return row;
    }

    private static ClassDate date(String id, LocalDate date, String start, List<String> teachers, boolean substituted,
                                  boolean placeChanged, String venue) {
        LocalTime from = LocalTime.parse(start);
        return new ClassDate(id, "s1", "inst", "Physics", null, date, from, from.plusHours(1), "Asia/Kolkata",
                DeliveryMode.IN_PERSON, venue, teachers, substituted, placeChanged, List.of("b1"));
    }
}
