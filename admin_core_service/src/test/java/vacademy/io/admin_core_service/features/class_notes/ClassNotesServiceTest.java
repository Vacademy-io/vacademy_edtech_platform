package vacademy.io.admin_core_service.features.class_notes;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpStatus;
import vacademy.io.admin_core_service.features.class_notes.dto.ClassRecordDTO;
import vacademy.io.admin_core_service.features.class_notes.dto.LearnerClassRecordDTO;
import vacademy.io.admin_core_service.features.class_notes.dto.SittingProgressRequestDTO;
import vacademy.io.admin_core_service.features.class_notes.dto.StartSittingRequestDTO;
import vacademy.io.admin_core_service.features.class_notes.entity.ClassRecord;
import vacademy.io.admin_core_service.features.class_notes.entity.ClassRecordInk;
import vacademy.io.admin_core_service.features.class_notes.entity.ClassRecordSitting;
import vacademy.io.admin_core_service.features.class_notes.repository.ClassRecordInkRepository;
import vacademy.io.admin_core_service.features.class_notes.repository.ClassRecordRepository;
import vacademy.io.admin_core_service.features.class_notes.repository.ClassRecordSittingRepository;
import vacademy.io.admin_core_service.features.class_notes.service.ClassNotesAccessGuard;
import vacademy.io.admin_core_service.features.class_notes.service.ClassNotesService;
import vacademy.io.admin_core_service.features.institute.service.setting.InstituteSettingService;
import vacademy.io.admin_core_service.features.slide.repository.SlideRepository;
import vacademy.io.common.auth.dto.UserServiceDTO;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.exceptions.ForbiddenException;
import vacademy.io.common.exceptions.VacademyException;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class ClassNotesServiceTest {

    private static final String INSTITUTE = "inst-1";
    private static final String BATCH = "ps-1";
    private static final String SLIDE = "slide-1";

    private final ClassRecordRepository records = mock(ClassRecordRepository.class);
    private final ClassRecordInkRepository inks = mock(ClassRecordInkRepository.class);
    private final ClassRecordSittingRepository sittings = mock(ClassRecordSittingRepository.class);
    private final ClassNotesAccessGuard guard = mock(ClassNotesAccessGuard.class);
    private final InstituteSettingService settings = mock(InstituteSettingService.class);
    private final ObjectMapper mapper = new ObjectMapper().findAndRegisterModules();
    private final ClassNotesService service = new ClassNotesService(records, inks, sittings,
            mock(SlideRepository.class), guard, settings, mapper);

    private final CustomUserDetails teacher = user("teacher-1");

    @BeforeEach
    void setUp() {
        when(records.save(any())).thenAnswer(call -> call.getArgument(0));
        when(sittings.save(any())).thenAnswer(call -> call.getArgument(0));
    }

    private static CustomUserDetails user(String id) {
        UserServiceDTO dto = new UserServiceDTO();
        dto.setUserId(id);
        dto.setUsername(id);
        dto.setFullName(id);
        dto.setAuthorities(List.of("TEACHER"));
        return new CustomUserDetails(dto);
    }

    private static ClassRecord record(int positionSlide, int maxSlide, boolean shared) {
        ClassRecord record = new ClassRecord();
        record.setId("rec-1");
        record.setInstituteId(INSTITUTE);
        record.setPackageSessionId(BATCH);
        record.setSlideId(SLIDE);
        record.setPositionSlide(positionSlide);
        record.setPositionIndex(positionSlide * 2);
        record.setMaxSlideReached(maxSlide);
        record.setTotalSlides(30);
        record.setSharedWithLearners(shared);
        record.setLastTeacherUserId("teacher-9");
        record.setLastTaughtAt(Instant.parse("2026-11-20T10:00:00Z"));
        return record;
    }

    private static ClassRecordSitting sitting(String teacherId, int from, int to) {
        ClassRecordSitting sitting = new ClassRecordSitting();
        sitting.setId("sit-1");
        sitting.setRecordId("rec-1");
        sitting.setTeacherUserId(teacherId);
        sitting.setStartedAt(Instant.parse("2026-11-20T09:00:00Z"));
        sitting.setFromSlide(from);
        sitting.setToSlide(to);
        return sitting;
    }

    private static SittingProgressRequestDTO progress(Integer index, Integer slide) {
        SittingProgressRequestDTO body = new SittingProgressRequestDTO();
        body.setPositionIndex(index);
        body.setPositionSlide(slide);
        return body;
    }

    private static StartSittingRequestDTO startBody() {
        StartSittingRequestDTO body = new StartSittingRequestDTO();
        body.setInstituteId(INSTITUTE);
        body.setPackageSessionId(BATCH);
        body.setSlideId(SLIDE);
        body.setChapterId("ch-1");
        body.setTotalSlides(30);
        return body;
    }

    // ── progress / max ──

    @Test
    @DisplayName("moving forward raises the furthest slide and the sitting's last slide")
    void progressForward() {
        ClassRecord record = record(4, 6, false);
        ClassRecordSitting sitting = sitting("teacher-1", 4, 4);
        when(sittings.findById("sit-1")).thenReturn(Optional.of(sitting));
        when(records.findById("rec-1")).thenReturn(Optional.of(record));

        service.saveProgress(teacher, "sit-1", progress(19, 9));

        assertEquals(19, record.getPositionIndex());
        assertEquals(9, record.getPositionSlide());
        assertEquals(9, record.getMaxSlideReached());
        assertEquals("teacher-1", record.getLastTeacherUserId());
        assertNotNull(record.getLastTaughtAt());
        assertEquals(9, sitting.getToSlide());
        assertEquals(4, sitting.getFromSlide());
        assertEquals(record.getLastTaughtAt(), sitting.getEndedAt());
        verify(guard).requireStaffForBatch(teacher, INSTITUTE, BATCH);
    }

    @Test
    @DisplayName("going back moves the position but never lowers the furthest slide or the sitting's last slide")
    void progressBackwardKeepsMax() {
        ClassRecord record = record(9, 9, false);
        ClassRecordSitting sitting = sitting("teacher-1", 4, 9);
        when(sittings.findById("sit-1")).thenReturn(Optional.of(sitting));
        when(records.findById("rec-1")).thenReturn(Optional.of(record));

        service.saveProgress(teacher, "sit-1", progress(5, 2));

        assertEquals(2, record.getPositionSlide());
        assertEquals(5, record.getPositionIndex());
        assertEquals(9, record.getMaxSlideReached());
        assertEquals(9, sitting.getToSlide());
    }

    @Test
    @DisplayName("negative positions are stored as zero; missing ones are refused")
    void progressValidation() {
        ClassRecord record = record(3, 3, false);
        when(sittings.findById("sit-1")).thenReturn(Optional.of(sitting("teacher-1", 3, 3)));
        when(records.findById("rec-1")).thenReturn(Optional.of(record));

        service.saveProgress(teacher, "sit-1", progress(-4, -1));
        assertEquals(0, record.getPositionSlide());
        assertEquals(0, record.getPositionIndex());
        assertEquals(3, record.getMaxSlideReached());

        VacademyException refused = assertThrows(VacademyException.class,
                () -> service.saveProgress(teacher, "sit-1", progress(null, 2)));
        assertEquals(HttpStatus.BAD_REQUEST, refused.getStatus());
    }

    @Test
    @DisplayName("progress on a sitting is refused when the access check on the record's own batch refuses")
    void progressChecksRecordInstitute() {
        when(sittings.findById("sit-1")).thenReturn(Optional.of(sitting("teacher-1", 0, 0)));
        ClassRecord record = record(0, 0, false);
        when(records.findById("rec-1")).thenReturn(Optional.of(record));
        doThrow(new ForbiddenException("no")).when(guard).requireStaffForBatch(teacher, INSTITUTE, BATCH);

        assertThrows(ForbiddenException.class, () -> service.saveProgress(teacher, "sit-1", progress(1, 1)));
        verify(records, never()).save(any());
        assertEquals(0, record.getPositionSlide());
    }

    @Test
    @DisplayName("a sitting can only be advanced by the teacher who started it; unknown sittings are 404")
    void progressOwnSittingOnly() {
        when(sittings.findById("sit-1")).thenReturn(Optional.of(sitting("someone-else", 0, 0)));
        when(records.findById("rec-1")).thenReturn(Optional.of(record(0, 0, false)));
        assertThrows(ForbiddenException.class, () -> service.saveProgress(teacher, "sit-1", progress(1, 1)));
        verify(records, never()).save(any());

        when(sittings.findById("nope")).thenReturn(Optional.empty());
        VacademyException missing = assertThrows(VacademyException.class,
                () -> service.saveProgress(teacher, "nope", progress(1, 1)));
        assertEquals(HttpStatus.NOT_FOUND, missing.getStatus());
    }

    // ── start ──

    @Test
    @DisplayName("first Teach creates the record with the institute's sharing default and the caller's branch")
    void startCreatesRecord() {
        ClassRecord created = record(0, 0, true);
        when(records.findByPackageSessionIdAndSlideId(BATCH, SLIDE))
                .thenReturn(Optional.empty(), Optional.of(created));
        when(settings.getSettingByInstituteIdAndKey(INSTITUTE, "CLASS_NOTES_SETTING"))
                .thenReturn(Map.of("autoShareWithLearners", true));
        when(guard.callerSubOrgIdForBatch(teacher, BATCH)).thenReturn("sub-9");

        ClassRecordDTO dto = service.startSitting(teacher, startBody());

        verify(guard).requireStaffForBatch(teacher, INSTITUTE, BATCH);
        verify(records).insertIfAbsent(anyString(), eq(INSTITUTE), eq(BATCH), eq(SLIDE), eq("ch-1"),
                eq("sub-9"), eq(30), eq(true));
        assertTrue(dto.isExists());
        assertEquals("rec-1", dto.getId());
        assertNotNull(dto.getSittingId());
        ArgumentCaptor<ClassRecordSitting> saved = ArgumentCaptor.forClass(ClassRecordSitting.class);
        verify(sittings).save(saved.capture());
        assertEquals(0, saved.getValue().getFromSlide());
        assertEquals("teacher-1", saved.getValue().getTeacherUserId());
        assertEquals(dto.getSittingId(), saved.getValue().getId());
    }

    @Test
    @DisplayName("Teach again resumes: no new record, sitting starts at the last position, sharing untouched")
    void startResumes() {
        ClassRecord existing = record(7, 12, false);
        when(records.findByPackageSessionIdAndSlideId(BATCH, SLIDE)).thenReturn(Optional.of(existing));

        ClassRecordDTO dto = service.startSitting(teacher, startBody());

        verify(records, never()).insertIfAbsent(any(), any(), any(), any(), any(), any(), any(), anyBoolean());
        verifyNoInteractions(settings);
        assertEquals(7, dto.getPositionSlide());
        assertEquals(12, dto.getMaxSlideReached());
        assertFalse(dto.isSharedWithLearners());
        ArgumentCaptor<ClassRecordSitting> saved = ArgumentCaptor.forClass(ClassRecordSitting.class);
        verify(sittings).save(saved.capture());
        assertEquals(7, saved.getValue().getFromSlide());
        assertEquals(7, saved.getValue().getToSlide());
    }

    @Test
    @DisplayName("the sharing default is off when the setting is absent, malformed or unreadable")
    void sharingDefaultOff() {
        ClassRecord created = record(0, 0, false);
        when(records.findByPackageSessionIdAndSlideId(BATCH, SLIDE))
                .thenReturn(Optional.empty(), Optional.of(created));
        when(settings.getSettingByInstituteIdAndKey(INSTITUTE, "CLASS_NOTES_SETTING")).thenReturn(null);
        service.startSitting(teacher, startBody());
        verify(records).insertIfAbsent(anyString(), eq(INSTITUTE), eq(BATCH), eq(SLIDE), eq("ch-1"),
                isNull(), eq(30), eq(false));

        when(records.findByPackageSessionIdAndSlideId(BATCH, "slide-2"))
                .thenReturn(Optional.empty(), Optional.of(created));
        when(settings.getSettingByInstituteIdAndKey(INSTITUTE, "CLASS_NOTES_SETTING"))
                .thenThrow(new VacademyException("Institute Not Found"));
        StartSittingRequestDTO body = startBody();
        body.setSlideId("slide-2");
        service.startSitting(teacher, body);
        verify(records).insertIfAbsent(anyString(), eq(INSTITUTE), eq(BATCH), eq("slide-2"), eq("ch-1"),
                isNull(), eq(30), eq(false));
    }

    @Test
    @DisplayName("start does nothing when the access check refuses")
    void startRefused() {
        doThrow(new ForbiddenException("no")).when(guard).requireStaffForBatch(teacher, INSTITUTE, BATCH);
        assertThrows(ForbiddenException.class, () -> service.startSitting(teacher, startBody()));
        verifyNoInteractions(records, sittings);
    }

    // ── ink / share ──

    @Test
    @DisplayName("ink is saved per deck slide; oversize, non-JSON and bad page keys are refused")
    void ink() {
        when(records.findById("rec-1")).thenReturn(Optional.of(record(0, 0, false)));
        String strokes = "{\"v\":1,\"strokes\":[{\"t\":\"pen\",\"c\":\"#ff0000\",\"w\":0.004,\"p\":[0.1,0.2,0.3,0.4]}]}";

        service.saveInk(teacher, "rec-1", 3, strokes);
        verify(inks).upsert(anyString(), eq("rec-1"), eq(3), eq(strokes), eq("teacher-1"));
        verify(guard).requireStaffForBatch(teacher, INSTITUTE, BATCH);

        String huge = "{\"v\":1,\"pad\":\"" + "x".repeat(512 * 1024) + "\"}";
        VacademyException tooLarge = assertThrows(VacademyException.class,
                () -> service.saveInk(teacher, "rec-1", 3, huge));
        assertEquals(HttpStatus.PAYLOAD_TOO_LARGE, tooLarge.getStatus());
        assertEquals(HttpStatus.BAD_REQUEST, assertThrows(VacademyException.class,
                () -> service.saveInk(teacher, "rec-1", 3, "not json")).getStatus());
        assertEquals(HttpStatus.BAD_REQUEST, assertThrows(VacademyException.class,
                () -> service.saveInk(teacher, "rec-1", 3, null)).getStatus());
        assertEquals(HttpStatus.BAD_REQUEST, assertThrows(VacademyException.class,
                () -> service.saveInk(teacher, "rec-1", -1, strokes)).getStatus());
        verify(inks).upsert(anyString(), anyString(), anyInt(), anyString(), anyString());
    }

    @Test
    @DisplayName("sharing flips the flag after the access check on the record's batch")
    void share() {
        ClassRecord record = record(0, 0, false);
        when(records.findById("rec-1")).thenReturn(Optional.of(record));
        service.setShared(teacher, "rec-1", true);
        assertTrue(record.isSharedWithLearners());
        verify(guard).requireStaffForBatch(teacher, INSTITUTE, BATCH);

        doThrow(new ForbiddenException("no")).when(guard).requireStaffForBatch(teacher, INSTITUTE, BATCH);
        assertThrows(ForbiddenException.class, () -> service.setShared(teacher, "rec-1", false));
        assertTrue(record.isSharedWithLearners());
    }

    // ── learner ──

    @Test
    @DisplayName("an enrolled learner gets a shared record's ink and progress, and no teacher ids or sittings")
    void learnerSeesSharedRecord() throws Exception {
        CustomUserDetails learner = user("learner-1");
        when(guard.isEnrolledLearner(learner, BATCH)).thenReturn(true);
        when(records.findByPackageSessionIdAndSlideId(BATCH, SLIDE)).thenReturn(Optional.of(record(7, 12, true)));
        ClassRecordInk ink = new ClassRecordInk();
        ink.setPageKey(2);
        ink.setStrokesJson("{\"v\":1,\"strokes\":[]}");
        ink.setUpdatedBy("teacher-9");
        when(inks.findByRecordIdOrderByPageKeyAsc("rec-1")).thenReturn(List.of(ink));

        LearnerClassRecordDTO dto = service.learnerRecord(learner, BATCH, SLIDE);

        JsonNode json = mapper.readTree(mapper.writeValueAsString(dto));
        assertTrue(json.get("available").asBoolean());
        assertEquals(30, json.get("total_slides").asInt());
        assertEquals(12, json.get("max_slide_reached").asInt());
        assertEquals("2026-11-20T10:00:00Z", json.get("last_taught_at").asText());
        assertEquals(2, json.get("ink").get(0).get("page_key").asInt());
        assertEquals("{\"v\":1,\"strokes\":[]}", json.get("ink").get(0).get("strokes_json").asText());
        assertEquals(5, json.size());
        assertEquals(2, json.get("ink").get(0).size());
        assertFalse(json.toString().contains("teacher-9"));
        verifyNoInteractions(sittings);
    }

    @Test
    @DisplayName("not enrolled, not shared and no record all answer exactly {available:false}")
    void learnerUnavailable() throws Exception {
        CustomUserDetails learner = user("learner-1");

        when(guard.isEnrolledLearner(learner, BATCH)).thenReturn(false);
        assertEquals("{\"available\":false}",
                mapper.writeValueAsString(service.learnerRecord(learner, BATCH, SLIDE)));
        verifyNoInteractions(records, inks);

        when(guard.isEnrolledLearner(learner, BATCH)).thenReturn(true);
        when(records.findByPackageSessionIdAndSlideId(BATCH, SLIDE)).thenReturn(Optional.of(record(7, 12, false)));
        assertEquals("{\"available\":false}",
                mapper.writeValueAsString(service.learnerRecord(learner, BATCH, SLIDE)));

        when(records.findByPackageSessionIdAndSlideId(BATCH, SLIDE)).thenReturn(Optional.empty());
        assertEquals("{\"available\":false}",
                mapper.writeValueAsString(service.learnerRecord(learner, BATCH, SLIDE)));
        verifyNoInteractions(inks);
    }

    @Test
    @DisplayName("the staff record goes out in the spec's snake_case shape")
    void staffRecordShape() throws Exception {
        when(records.findByPackageSessionIdAndSlideId(BATCH, SLIDE)).thenReturn(Optional.of(record(7, 12, true)));
        when(sittings.findTop20ByRecordIdOrderByStartedAtDesc("rec-1"))
                .thenReturn(List.of(sitting("teacher-9", 4, 7)));

        ClassRecordDTO dto = service.staffRecord(teacher, INSTITUTE, BATCH, SLIDE).orElseThrow();
        JsonNode json = mapper.readTree(mapper.writeValueAsString(dto));

        for (String field : List.of("exists", "id", "institute_id", "package_session_id", "slide_id", "chapter_id",
                "sub_org_id", "position_index", "position_slide", "total_slides", "max_slide_reached",
                "shared_with_learners", "last_taught_at", "ink", "sittings")) {
            assertTrue(json.has(field), field);
        }
        assertFalse(json.has("sitting_id"));
        assertTrue(json.get("exists").asBoolean());
        assertTrue(json.get("shared_with_learners").asBoolean());
        JsonNode first = json.get("sittings").get(0);
        assertEquals("teacher-9", first.get("teacher_user_id").asText());
        assertEquals("2026-11-20T09:00:00Z", first.get("started_at").asText());
        assertTrue(first.get("ended_at").isNull());
        assertEquals(4, first.get("from_slide").asInt());
        assertEquals(7, first.get("to_slide").asInt());

        when(records.findByPackageSessionIdAndSlideId(BATCH, "other")).thenReturn(Optional.empty());
        assertTrue(service.staffRecord(teacher, INSTITUTE, BATCH, "other").isEmpty());
    }
}
