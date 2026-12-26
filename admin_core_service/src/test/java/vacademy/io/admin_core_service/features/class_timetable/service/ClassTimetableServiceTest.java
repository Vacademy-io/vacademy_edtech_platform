package vacademy.io.admin_core_service.features.class_timetable.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import vacademy.io.admin_core_service.core.security.InstituteAccessValidator;
import vacademy.io.admin_core_service.features.class_timetable.dto.ClassTimetableDtos.DateChangeRequest;
import vacademy.io.admin_core_service.features.class_timetable.dto.ClassTimetableDtos.DeliveryMode;
import vacademy.io.admin_core_service.features.class_timetable.dto.ClassTimetableDtos.RollCallEntry;
import vacademy.io.admin_core_service.features.class_timetable.dto.ClassTimetableDtos.RollCallSaveRequest;
import vacademy.io.admin_core_service.features.class_timetable.dto.ClassTimetableDtos.RollCallStatus;
import vacademy.io.admin_core_service.features.class_timetable.dto.ClassTimetableDtos.TimetableClass;
import vacademy.io.admin_core_service.features.class_timetable.repository.ClassTimetableRepository;
import vacademy.io.admin_core_service.features.class_timetable.repository.ClassTimetableRepository.ClassDate;
import vacademy.io.admin_core_service.features.class_timetable.repository.ClassTimetableRepository.RosterRow;
import vacademy.io.admin_core_service.features.live_session.client.LiveSessionUserDirectoryClient;
import vacademy.io.admin_core_service.features.live_session.dto.LiveSessionListDTO;
import vacademy.io.admin_core_service.features.live_session.dto.LiveSessionVisibilityScope;
import vacademy.io.admin_core_service.features.live_session.repository.LiveSessionRepository;
import vacademy.io.admin_core_service.features.live_session.scheduler.LiveSessionNotificationProcessor;
import vacademy.io.admin_core_service.features.live_session.service.LiveSessionInstructorService;
import vacademy.io.admin_core_service.features.live_session.service.LiveSessionVisibilityService;
import vacademy.io.common.auth.model.CustomUserDetails;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

class ClassTimetableServiceTest {

    private static final LocalDate TODAY = LocalDate.now(ClassTimetableRepository.zone("Asia/Kolkata"));

    private final ClassTimetableRepository repository = mock(ClassTimetableRepository.class);
    private final LiveSessionVisibilityService visibility = mock(LiveSessionVisibilityService.class);
    private final LiveSessionNotificationProcessor notifications = mock(LiveSessionNotificationProcessor.class);
    private final InstituteAccessValidator validator = mock(InstituteAccessValidator.class);
    private final CustomUserDetails user = mock(CustomUserDetails.class);
    private final ClassTimetableService service = new ClassTimetableService(repository, mock(ClassClashService.class),
            mock(ClassVenueService.class), mock(LiveSessionInstructorService.class), visibility,
            mock(LiveSessionUserDirectoryClient.class), mock(LiveSessionRepository.class), notifications, validator);

    @BeforeEach
    void setUp() {
        when(user.getUserId()).thenReturn("sub");
        when(visibility.canAccess(any(), any())).thenReturn(false);
        when(repository.findBySchedule("today")).thenReturn(Optional.of(date("today", TODAY, "sub")));
        when(repository.findRoster("s", "today")).thenReturn(List.of(
                new RosterRow("u1", "Asha", "PRESENT", null, null, null, null),
                new RosterRow("u2", "Bela", null, null, null, null, null),
                new RosterRow("u3", "Chitra", null, null, null, null, null)));
    }

    @Test
    void aSubstituteTakesTheRollOfAClassTheirRoleCannotSee() {
        assertThat(service.rollCall("today", user).entries()).hasSize(3);
        when(user.getUserId()).thenReturn("somebody");
        assertThatThrownBy(() -> service.rollCall("today", user)).hasMessageContaining("do not have access");
    }

    @Test
    void rollCallStoresLateAndLeaveAndTellsOnlyWhoseStatusChanged() {
        service.saveRollCall("today", roll(new RollCallEntry("u1", null, RollCallStatus.LATE, 12, null),
                new RollCallEntry("u2", null, RollCallStatus.LEAVE, null, null),
                new RollCallEntry("u3", null, RollCallStatus.ABSENT, null, null)), user);
        verify(repository).saveRollCallMark(any(), any(), eq("u1"), eq("PRESENT"), eq(12), isNull(), isNull(), eq("sub"));
        verify(repository).saveRollCallMark(any(), any(), eq("u2"), eq("ABSENT"), isNull(), eq("LEAVE"), isNull(), eq("sub"));
        verify(notifications).sendAttendanceNotification("s", "u3", "ABSENT");
        verifyNoMoreInteractions(notifications);
    }

    @Test
    void refusesAStrangerAndAClassThatHasNotHappened() {
        assertThatThrownBy(() -> service.saveRollCall("today",
                roll(new RollCallEntry("x", null, RollCallStatus.PRESENT, null, null)), user))
                .hasMessageContaining("not in this class");
        when(repository.findBySchedule("later")).thenReturn(Optional.of(date("later", TODAY.plusDays(1), "sub")));
        assertThatThrownBy(() -> service.saveRollCall("later", roll(), user)).hasMessageContaining("not happened");
        verify(repository, never()).saveRollCallMark(any(), any(), any(), any(), any(), any(), any(), any());
    }

    @Test
    void onlyAnAdminChangesAPastDate() {
        when(visibility.canAccess(any(), any())).thenReturn(true);
        when(repository.findBySchedule("past")).thenReturn(Optional.of(date("past", TODAY.minusDays(1), "t1")));
        assertThatThrownBy(() -> service.changeDate("past", new DateChangeRequest(List.of(), null, null, null, null), user))
                .hasMessageContaining("Only an admin");
    }

    @Test
    void ownClassesAlwaysShow_othersFollowTheRolesLimits() {
        when(repository.findPublished("inst", TODAY, TODAY)).thenReturn(
                List.of(date("mine", TODAY, "sub"), date("theirs", TODAY, "t1")));
        when(visibility.resolveScope("inst", user)).thenReturn(new LiveSessionVisibilityScope(true, "sub", Set.of("sub")));
        assertThat(service.timetable("inst", TODAY, TODAY, null, null, null, user))
                .extracting(TimetableClass::scheduleId).containsExactly("mine");
        assertThat(service.timetable("inst", TODAY, TODAY, "t1", null, null, user)).isEmpty();
        assertThat(service.timetable("inst", TODAY, TODAY, null, null, "b1", user))
                .extracting(TimetableClass::scheduleId).containsExactly("mine");
    }

    @Test
    void aBrokenRoomLookupNeverBreaksTheLearnersList() {
        when(repository.findSpecial(any())).thenThrow(new IllegalStateException("db"));
        LiveSessionListDTO dto = new LiveSessionListDTO();
        dto.setScheduleId("today");
        assertThatCode(() -> service.addPlaces(List.of(dto))).doesNotThrowAnyException();
        assertThat(dto.getDeliveryMode()).isNull();
    }

    private static RollCallSaveRequest roll(RollCallEntry... entries) {
        return new RollCallSaveRequest(List.of(entries));
    }

    private static ClassDate date(String id, LocalDate date, String teacher) {
        return new ClassDate(id, "s", "inst", "Physics", null, date, LocalTime.of(10, 0), LocalTime.of(11, 0),
                "Asia/Kolkata", DeliveryMode.IN_PERSON, null, List.of(teacher), false, false, List.of("b1"));
    }
}
