package vacademy.io.admin_core_service.features.class_timetable.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import vacademy.io.admin_core_service.core.security.InstituteAccessValidator;
import vacademy.io.admin_core_service.features.class_timetable.dto.ClassTimetableDtos.ClashKind;
import vacademy.io.admin_core_service.features.class_timetable.dto.ClassTimetableDtos.ClashPolicy;
import vacademy.io.admin_core_service.features.class_timetable.dto.ClassTimetableDtos.ClashResult;
import vacademy.io.admin_core_service.features.class_timetable.dto.ClassTimetableDtos.DeliveryMode;
import vacademy.io.admin_core_service.features.class_timetable.repository.ClassTimetableRepository;
import vacademy.io.admin_core_service.features.class_timetable.repository.ClassTimetableRepository.ClassDate;
import vacademy.io.admin_core_service.features.live_session.service.LiveSessionInstructorService;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.exceptions.VacademyException;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class ClassClashServiceTest {

    private static final LocalDate DAY = LocalDate.of(2026, 12, 14);

    private final ClassTimetableRepository repository = mock(ClassTimetableRepository.class);
    private final ClassSettingsService settings = mock(ClassSettingsService.class);
    private final InstituteAccessValidator validator = mock(InstituteAccessValidator.class);
    private final CustomUserDetails user = mock(CustomUserDetails.class);
    private final ClassClashService service = new ClassClashService(repository, settings,
            mock(LiveSessionInstructorService.class), validator);

    @BeforeEach
    void setUp() {
        policy(ClashPolicy.WARN);
        when(user.getUserId()).thenReturn("me");
    }

    @Test
    void findsTheSharedTeacherRoomAndBatch() {
        others(at("o", DAY, "10:30", "11:30", "Asia/Kolkata", "t1", "r1", "b1"));
        ClashResult result = check(at(null, DAY, "10:00", "11:00", "Asia/Kolkata", "t1", "r1", "b1"));
        assertThat(result.clashes()).extracting(c -> c.kind())
                .containsExactlyInAnyOrder(ClashKind.TEACHER, ClashKind.ROOM, ClashKind.BATCH);
        assertThat(result.blocked()).isFalse();
    }

    @Test
    void backToBackClassesAndDifferentPeopleDoNotClash() {
        others(at("next", DAY, "11:00", "12:00", "Asia/Kolkata", "t1", "r1", "b1"),
                at("same time", DAY, "10:00", "11:00", "Asia/Kolkata", "t2", "r2", "b2"));
        assertThat(check(at(null, DAY, "10:00", "11:00", "Asia/Kolkata", "t1", "r1", "b1")).clashes()).isEmpty();
    }

    @Test
    void comparesRealTimeAcrossTimeZonesAndMidnight() {
        // 10:00 in Dubai is 11:30 in India; a class from 23:30 runs into the next day.
        others(at("dubai", DAY, "10:00", "11:00", "Asia/Dubai", "t1", null, "b9"),
                at("late", DAY.minusDays(1), "23:30", "00:30", "Asia/Kolkata", "t2", null, "b9"));
        assertThat(check(at(null, DAY, "10:00", "11:00", "Asia/Kolkata", "t1", null, "b1")).clashes()).isEmpty();
        assertThat(check(at(null, DAY, "11:45", "12:15", "Asia/Kolkata", "t1", null, "b1")).clashes()).hasSize(1);
        assertThat(check(at(null, DAY, "00:00", "01:00", "Asia/Kolkata", "t2", null, "b1")).clashes()).hasSize(1);
    }

    @Test
    void theClassBeingEditedDoesNotClashWithItself() {
        others(new ClassDate("d", "mine", "inst", "x", null, DAY, LocalTime.of(10, 0), LocalTime.of(11, 0), null,
                DeliveryMode.ONLINE, null, List.of("t1"), false, false, List.of()));
        assertThat(service.check("inst", List.of(at(null, DAY, "10:00", "11:00", null, "t1", null, "b1")), "mine", null)
                .clashes()).isEmpty();
    }

    @Test
    void offMeansNoLookupAtAll() {
        policy(ClashPolicy.OFF);
        assertThat(service.isEnforced("inst")).isFalse();
        service.enforce("inst", List.of(at(null, DAY, "10:00", "11:00", null, "t1", null, "b1")), "s", null, null, user);
        verifyNoInteractions(repository);
    }

    @Test
    void blockRefusesUnlessAnAdminGivesAReason() {
        policy(ClashPolicy.BLOCK);
        others(at("o", DAY, "10:00", "11:00", null, "t1", null, "b9"));
        List<ClassDate> mine = List.of(at(null, DAY, "10:00", "11:00", null, "t1", null, "b1"));

        assertThatThrownBy(() -> service.enforce("inst", mine, "s", null, " ", user))
                .isInstanceOfSatisfying(VacademyException.class, e -> assertThat(e.getStatus()).isEqualTo(HttpStatus.CONFLICT));
        assertThatThrownBy(() -> service.enforce("inst", mine, "s", null, "fine", user))
                .isInstanceOfSatisfying(VacademyException.class, e -> assertThat(e.getStatus()).isEqualTo(HttpStatus.FORBIDDEN));
        verify(repository, never()).insertClashOverride(any(), any(), any(), any(), any(), any(), any());

        when(validator.isInstituteAdminOrSuperAdmin(user)).thenReturn(true);
        service.enforce("inst", mine, "s", null, "fine", user);
        verify(repository).insertClashOverride(any(), eq("inst"), eq("s"), any(), eq("me"), eq("fine"), contains("Class o"));
    }

    @Test
    void aMovedDateAlwaysSeesItsTeacherAndBatchButIsBlockedOnlyWhereTheInstituteBlocks() {
        policy(ClashPolicy.OFF);
        others(at("o", DAY, "10:30", "11:30", null, "t1", null, "b1"));
        ClassDate moved = at("m", DAY, "10:00", "11:00", null, "t1", null, "b1");

        ClashResult seen = service.checkMove("inst", moved);
        assertThat(seen.clashes()).extracting(c -> c.kind())
                .containsExactlyInAnyOrder(ClashKind.TEACHER, ClashKind.BATCH);
        assertThat(seen.clashes()).allSatisfy(c -> assertThat(c.otherScheduleId()).isEqualTo("o"));
        assertThat(seen.blocked()).isFalse();

        policy(ClashPolicy.BLOCK);
        assertThat(service.checkMove("inst", moved).blocked()).isTrue();
    }

    @Test
    void aMovedDateDoesNotClashWithItsOwnOldSlot() {
        policy(ClashPolicy.OFF);
        others(at("m", DAY, "10:00", "11:00", null, "t1", null, "b1"));
        assertThat(service.checkMove("inst", at("m", DAY, "10:00", "11:00", null, "t1", null, "b1")).clashes())
                .isEmpty();
    }

    @Test
    void movingIntoABlockedSlotNeedsAnAdminReasonExceptForTheClassWhoseRoomItUses() {
        policy(ClashPolicy.BLOCK);
        others(at("o", DAY, "10:00", "11:00", null, "t1", null, "b9"));
        ClassDate moved = at("m", DAY, "10:00", "11:00", null, "t1", null, "b1");

        assertThatThrownBy(() -> service.enforceMove("inst", moved, null, null, user))
                .isInstanceOfSatisfying(VacademyException.class, e -> assertThat(e.getStatus()).isEqualTo(HttpStatus.CONFLICT));
        service.enforceMove("inst", moved, "o", null, user);
        verify(repository, never()).insertClashOverride(any(), any(), any(), any(), any(), any(), any());

        when(validator.isInstituteAdminOrSuperAdmin(user)).thenReturn(true);
        service.enforceMove("inst", moved, null, "combined on purpose", user);
        verify(repository).insertClashOverride(any(), eq("inst"), eq("session-m"), eq("m"), eq("me"),
                eq("combined on purpose"), contains("Class o"));
    }

    @Test
    void movingWhereTheInstituteBlocksNothingIsNeverRefused() {
        policy(ClashPolicy.WARN);
        others(at("o", DAY, "10:00", "11:00", null, "t1", null, "b1"));
        service.enforceMove("inst", at("m", DAY, "10:00", "11:00", null, "t1", null, "b1"), null, null, user);
        verify(repository, never()).insertClashOverride(any(), any(), any(), any(), any(), any(), any());
    }

    private void policy(ClashPolicy policy) {
        when(settings.clashPolicy("inst")).thenAnswer(i -> {
            Map<ClashKind, ClashPolicy> map = new EnumMap<>(ClashKind.class);
            for (ClashKind kind : ClashKind.values()) {
                map.put(kind, policy);
            }
            return map;
        });
    }

    private void others(ClassDate... dates) {
        when(repository.findPublished(eq("inst"), any(), any())).thenReturn(List.of(dates));
    }

    private ClashResult check(ClassDate mine) {
        return service.check("inst", List.of(mine), null, null);
    }

    private static ClassDate at(String id, LocalDate date, String start, String end, String zone, String teacher,
                                String room, String batch) {
        return new ClassDate(id, "session-" + id, "inst", "Class " + id, null, date, LocalTime.parse(start),
                LocalTime.parse(end), zone, DeliveryMode.IN_PERSON, room, List.of(teacher), false, false, List.of(batch));
    }
}
