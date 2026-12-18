package vacademy.io.admin_core_service.features.class_timetable.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import vacademy.io.admin_core_service.core.security.InstituteAccessValidator;
import vacademy.io.admin_core_service.features.class_timetable.dto.ClassTimetableDtos.DeliveryMode;
import vacademy.io.admin_core_service.features.class_timetable.dto.TeachingReportDtos.TeacherReport;
import vacademy.io.admin_core_service.features.class_timetable.dto.TeachingReportDtos.TeacherSummary;
import vacademy.io.admin_core_service.features.class_timetable.dto.TeachingReportDtos.TeachingCorrectionRequest;
import vacademy.io.admin_core_service.features.class_timetable.dto.TeachingReportDtos.TeachingRecord;
import vacademy.io.admin_core_service.features.class_timetable.dto.TeachingReportDtos.TeachingStatus;
import vacademy.io.admin_core_service.features.class_timetable.dto.TeachingReportDtos.TimeBasis;
import vacademy.io.admin_core_service.features.class_timetable.repository.ClassTimetableRepository;
import vacademy.io.admin_core_service.features.class_timetable.repository.ClassTimetableRepository.ClassDate;
import vacademy.io.admin_core_service.features.class_timetable.repository.TeachingRecordRepository;
import vacademy.io.admin_core_service.features.class_timetable.repository.TeachingRecordRepository.Correction;
import vacademy.io.admin_core_service.features.class_timetable.repository.TeachingRecordRepository.PresentLog;
import vacademy.io.admin_core_service.features.class_timetable.repository.TeachingRecordRepository.StaffEvent;
import vacademy.io.admin_core_service.features.hr_payroll.service.HrMonthLockService;
import vacademy.io.admin_core_service.features.live_session.dto.LiveSessionVisibilityScope;
import vacademy.io.admin_core_service.features.live_session.service.LiveSessionInstructorService;
import vacademy.io.admin_core_service.features.live_session.service.LiveSessionVisibilityService;
import vacademy.io.common.auth.model.CustomUserDetails;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** A class from 10:00 to 11:00 in India, which is 04:30 to 05:30 UTC. */
class TeachingRecordServiceTest {

    private static final LocalDate DAY = LocalDate.of(2026, 12, 1);
    private static final Instant AFTER = Instant.parse("2026-12-03T00:00:00Z");

    private final ClassTimetableRepository classes = mock(ClassTimetableRepository.class);
    private final TeachingRecordRepository repository = mock(TeachingRecordRepository.class);
    private final ClassSettingsService settings = mock(ClassSettingsService.class);
    private final LiveSessionVisibilityService visibility = mock(LiveSessionVisibilityService.class);
    private final InstituteAccessValidator validator = mock(InstituteAccessValidator.class);
    private final HrMonthLockService monthLock = mock(HrMonthLockService.class);
    private final TeacherReportRoleGrant roleGrant = mock(TeacherReportRoleGrant.class);
    private final CustomUserDetails user = mock(CustomUserDetails.class);
    private final TeachingRecordService service = new TeachingRecordService(classes, repository, settings,
            mock(LiveSessionInstructorService.class), visibility, validator, monthLock, roleGrant);

    @BeforeEach
    void setUp() {
        when(user.getUserId()).thenReturn("boss");
        when(settings.teacherGraceMinutes(any())).thenReturn(5);
        when(visibility.resolveScope(any(), any())).thenReturn(LiveSessionVisibilityScope.unrestricted("boss"));
    }

    @Test
    void readsArrivalDepartureAndTimeFromTheMeetingReport() {
        events(in("t", "04:38:30"), reportedIn("t", "04:39:00"), reportedOut("t", "05:00:00"),
                reportedIn("t", "05:05:00"), reportedOut("t", "05:20:00"));
        TeachingRecord r = only(DeliveryMode.ONLINE);
        assertThat(r.status()).isEqualTo(TeachingStatus.TAUGHT);
        assertThat(r.basis()).isEqualTo(TimeBasis.MEASURED);
        assertThat(r.getTaughtMinutes()).isEqualTo(36);
        assertThat(r.lateMinutes()).isEqualTo(8);
        assertThat(r.earlyMinutes()).isEqualTo(10);
        assertThat(r.overMinutes()).isZero();
        assertThat(r.reportPending()).isFalse();
    }

    @Test
    void twoDevicesAtOnceCountOnce() {
        events(reportedIn("t", "04:30:00"), reportedIn("t", "04:40:00"), reportedOut("t", "05:00:00"),
                reportedOut("t", "05:40:00"));
        TeachingRecord r = only(DeliveryMode.ONLINE);
        assertThat(r.getTaughtMinutes()).isEqualTo(70);
        assertThat(r.overMinutes()).isEqualTo(10);
    }

    @Test
    void sayingNothingIsKnownIsNotSayingTheClassWasMissed() {
        TeachingRecord r = only(DeliveryMode.ONLINE);
        assertThat(r.status()).isEqualTo(TeachingStatus.NO_RECORD);
        assertThat(r.taughtSeconds()).isNull();
        assertThat(r.lateMinutes()).isNull();
        assertThat(r.leftAt()).isNull();
    }

    @Test
    void aJoinWithNoReportCountsTheScheduledHourAndSaysTheReportIsDue() {
        events(in("t", "04:29:00"));
        TeachingRecord r = service.describe(List.of(date(DeliveryMode.ONLINE, false, "t")),
                Instant.parse("2026-12-01T06:00:00Z")).get(0);
        assertThat(r.basis()).isEqualTo(TimeBasis.SCHEDULED);
        assertThat(r.getTaughtMinutes()).isEqualTo(60);
        assertThat(r.lateMinutes()).isZero();
        assertThat(r.reportPending()).isTrue();
        assertThat(only(DeliveryMode.ONLINE).reportPending()).isFalse();
    }

    @Test
    void openingTheRoomTheDayBeforeIsNotAnArrival() {
        when(repository.findStaffEvents(any())).thenReturn(List.of(
                new StaffEvent("s", "t", true, false, Instant.parse("2026-11-30T10:00:00Z"))));
        assertThat(only(DeliveryMode.ONLINE).status()).isEqualTo(TeachingStatus.NO_RECORD);
    }

    @Test
    void aClassInARoomCountsOnceTheRollIsTaken() {
        assertThat(only(DeliveryMode.IN_PERSON).status()).isEqualTo(TeachingStatus.NO_RECORD);
        when(repository.findRollCallTimes(any())).thenReturn(Map.of("s", Instant.parse("2026-12-01T05:00:00Z")));
        TeachingRecord r = only(DeliveryMode.IN_PERSON);
        assertThat(r.getTaughtMinutes()).isEqualTo(60);
        assertThat(r.basis()).isEqualTo(TimeBasis.SCHEDULED);
        assertThat(r.joinedAt()).as("a roll taken mid-class is not an arrival").isNull();
        // Attendance marked by hand says nothing about who taught an online class.
        assertThat(only(DeliveryMode.ONLINE).status()).isEqualTo(TeachingStatus.NO_RECORD);
    }

    @Test
    void theSubstituteGetsTheTimeAndTheRegularTeacherDoesNot() {
        when(repository.findReplaced(any())).thenReturn(Map.of("s", "regular"));
        when(repository.findPresentLogs(any(), any())).thenReturn(List.of(new PresentLog("s", "sub", 3000L)));
        List<TeachingRecord> records = service.describe(List.of(date(DeliveryMode.ONLINE, true, "sub")), AFTER);
        assertThat(records).extracting(r -> r.teacher().id() + ":" + r.status() + ":" + r.getTaughtMinutes())
                .containsExactly("sub:TAUGHT:50", "regular:COVERED:null");
        assertThat(records.get(0).covering().id()).isEqualTo("regular");
        TeacherSummary regular = TeachingRecordService.summarise(records, 5).stream()
                .filter(s -> s.teacher().id().equals("regular")).findFirst().orElseThrow();
        assertThat(regular.classes()).isZero();
        assertThat(regular.coveredByOthers()).isEqualTo(1);
    }

    @Test
    void aCorrectionWinsAndZeroMeansNotTaught() {
        when(repository.findPresentLogs(any(), any())).thenReturn(List.of(new PresentLog("s", "t", 3000L)));
        when(repository.findCorrections(any())).thenReturn(List.of(new Correction("s", "t", 45, "left the room open")));
        assertThat(only(DeliveryMode.ONLINE).getTaughtMinutes()).isEqualTo(45);
        when(repository.findCorrections(any())).thenReturn(List.of(new Correction("s", "t", 0, "was away")));
        assertThat(only(DeliveryMode.ONLINE).status()).isEqualTo(TeachingStatus.NOT_TAUGHT);
        when(repository.findCorrections(any())).thenReturn(List.of(new Correction("s", "t", null, "my mistake")));
        assertThat(only(DeliveryMode.ONLINE).getTaughtMinutes()).isEqualTo(50);
    }

    @Test
    void onTimeIsOutOfTheArrivalsThatWereMeasured() {
        ClassDate later = new ClassDate("s2", "x", "inst", "Physics", null, DAY, LocalTime.of(12, 0), LocalTime.of(13, 0),
                "Asia/Kolkata", DeliveryMode.ONLINE, null, List.of("t"), false, false, List.of());
        ClassDate unknown = new ClassDate("s3", "x", "inst", "Physics", null, DAY, LocalTime.of(15, 0), LocalTime.of(16, 0),
                "Asia/Kolkata", DeliveryMode.ONLINE, null, List.of("t"), false, false, List.of());
        when(repository.findStaffEvents(any())).thenReturn(List.of(in("t", "04:35:00"),
                new StaffEvent("s2", "t", true, false, Instant.parse("2026-12-01T06:36:00Z"))));
        TeacherSummary s = TeachingRecordService.summarise(
                service.describe(List.of(date(DeliveryMode.ONLINE, false, "t"), later, unknown), AFTER), 5).get(0);
        assertThat(s.classes()).isEqualTo(3);
        assertThat(s.noRecord()).isEqualTo(1);
        assertThat(s.arrivalsMeasured()).isEqualTo(2);
        assertThat(s.onTime()).isEqualTo(1);
    }

    @Test
    void onlyAdminsSeeOtherTeachers() {
        when(classes.findPublished(any(), any(), any())).thenReturn(List.of(date(DeliveryMode.ONLINE, false, "t", "u")));
        when(user.getUserId()).thenReturn("t");
        assertThat(service.report("inst", DAY, DAY, user).records()).extracting(r -> r.teacher().id()).containsExactly("t");
        when(validator.isInstituteAdminOrSuperAdmin(user)).thenReturn(true);
        assertThat(service.report("inst", DAY, DAY, user).records()).hasSize(2);
        when(visibility.resolveScope(any(), any())).thenReturn(new LiveSessionVisibilityScope(true, "t", Set.of("u")));
        assertThat(service.report("inst", DAY, DAY, user).teachers()).hasSize(2);
        when(user.getUserId()).thenReturn("boss");
        assertThat(service.report("inst", DAY, DAY, user).records()).extracting(r -> r.teacher().id()).containsExactly("u");
    }

    @Test
    void aRoleWithTheReportSwitchedOnSeesEveryTeacherButCannotCorrect() {
        when(classes.findPublished(any(), any(), any())).thenReturn(List.of(date(DeliveryMode.ONLINE, false, "t", "u")));
        when(user.getUserId()).thenReturn("coordinator");
        assertThat(service.report("inst", DAY, DAY, user).records()).isEmpty();
        when(roleGrant.grants("inst", "coordinator")).thenReturn(true);
        TeacherReport report = service.report("inst", DAY, DAY, user);
        assertThat(report.records()).hasSize(2);
        assertThat(report.canCorrect()).isFalse();
    }

    @Test
    void refusesACorrectionThatCannotBeRight() {
        when(classes.findBySchedule("s")).thenReturn(Optional.of(date(DeliveryMode.ONLINE, false, "t")));
        assertThatThrownBy(() -> correct("stranger", 30, "x")).hasMessageContaining("does not teach");
        assertThatThrownBy(() -> correct("t", -1, "x")).hasMessageContaining("minutes");
        assertThatThrownBy(() -> correct("t", 30, " ")).hasMessageContaining("reason");
        doThrow(new IllegalStateException("payroll done")).when(monthLock).requireUnlocked(eq("inst"), eq(DAY), any());
        assertThatThrownBy(() -> correct("t", 30, "x")).hasMessageContaining("payroll done");
        verify(repository, never()).insertCorrection(any(), any(), any(), any(), any(), any(), any());
    }

    private void correct(String userId, Integer minutes, String reason) {
        service.correct(new TeachingCorrectionRequest("s", userId, minutes, reason), user);
    }

    private TeachingRecord only(DeliveryMode mode) {
        List<TeachingRecord> records = service.describe(List.of(date(mode, false, "t")), AFTER);
        assertThat(records).hasSize(1);
        return records.get(0);
    }

    private void events(StaffEvent... events) {
        when(repository.findStaffEvents(any())).thenReturn(List.of(events));
    }

    private static StaffEvent in(String user, String utc) {
        return new StaffEvent("s", user, true, false, Instant.parse("2026-12-01T" + utc + "Z"));
    }

    private static StaffEvent reportedIn(String user, String utc) {
        return new StaffEvent("s", user, true, true, Instant.parse("2026-12-01T" + utc + "Z"));
    }

    private static StaffEvent reportedOut(String user, String utc) {
        return new StaffEvent("s", user, false, true, Instant.parse("2026-12-01T" + utc + "Z"));
    }

    private static ClassDate date(DeliveryMode mode, boolean substituted, String... teachers) {
        return new ClassDate("s", "x", "inst", "Physics", null, DAY, LocalTime.of(10, 0), LocalTime.of(11, 0),
                "Asia/Kolkata", mode, null, List.of(teachers), substituted, false, List.of());
    }
}
