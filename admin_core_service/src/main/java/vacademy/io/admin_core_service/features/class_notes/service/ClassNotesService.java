package vacademy.io.admin_core_service.features.class_notes.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;
import vacademy.io.admin_core_service.features.class_notes.dto.ClassInkDTO;
import vacademy.io.admin_core_service.features.class_notes.dto.ClassLogEntryDTO;
import vacademy.io.admin_core_service.features.class_notes.dto.ClassRecordDTO;
import vacademy.io.admin_core_service.features.class_notes.dto.ClassSittingDTO;
import vacademy.io.admin_core_service.features.class_notes.dto.LearnerClassRecordDTO;
import vacademy.io.admin_core_service.features.class_notes.dto.SittingProgressRequestDTO;
import vacademy.io.admin_core_service.features.class_notes.dto.StartSittingRequestDTO;
import vacademy.io.admin_core_service.features.class_notes.entity.ClassRecord;
import vacademy.io.admin_core_service.features.class_notes.entity.ClassRecordSitting;
import vacademy.io.admin_core_service.features.class_notes.repository.ClassRecordInkRepository;
import vacademy.io.admin_core_service.features.class_notes.repository.ClassRecordRepository;
import vacademy.io.admin_core_service.features.class_notes.repository.ClassRecordSittingRepository;
import vacademy.io.admin_core_service.features.institute.enums.SettingKeyEnums;
import vacademy.io.admin_core_service.features.institute.service.setting.InstituteSettingService;
import vacademy.io.admin_core_service.features.slide.entity.Slide;
import vacademy.io.admin_core_service.features.slide.repository.SlideRepository;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.exceptions.ForbiddenException;
import vacademy.io.common.exceptions.VacademyException;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Teach mode's per-batch class record: the pen marks a class left on a lecture, where it
 * stopped, how far it got, and a log of each sitting. One record per batch and lecture, so
 * the same lecture taught to two batches keeps two separate records. Nothing here runs
 * until a teacher presses Teach.
 */
@Slf4j
@Service
public class ClassNotesService {

    static final String AUTO_SHARE_NODE = "autoShareWithLearners";
    static final String PAGES_VIEW_NODE = "learnerPagesView";
    static final int MAX_STROKES_BYTES = 512 * 1024;
    static final int MAX_PAGE_KEY = 5_000;
    static final int RECORD_SITTINGS = 20;

    private final ClassRecordRepository recordRepository;
    private final ClassRecordInkRepository inkRepository;
    private final ClassRecordSittingRepository sittingRepository;
    private final SlideRepository slideRepository;
    private final ClassNotesAccessGuard accessGuard;
    private final InstituteSettingService instituteSettingService;
    private final ObjectMapper objectMapper;

    public ClassNotesService(ClassRecordRepository recordRepository,
            ClassRecordInkRepository inkRepository,
            ClassRecordSittingRepository sittingRepository,
            SlideRepository slideRepository,
            ClassNotesAccessGuard accessGuard,
            InstituteSettingService instituteSettingService,
            ObjectMapper objectMapper) {
        this.recordRepository = recordRepository;
        this.inkRepository = inkRepository;
        this.sittingRepository = sittingRepository;
        this.slideRepository = slideRepository;
        this.accessGuard = accessGuard;
        this.instituteSettingService = instituteSettingService;
        this.objectMapper = objectMapper;
    }

    // ───────────────────────── staff ─────────────────────────

    /** Creates the batch's record for this lecture if it has none, and opens a sitting on it. */
    @Transactional
    public ClassRecordDTO startSitting(CustomUserDetails user, StartSittingRequestDTO body) {
        if (body == null) {
            throw badRequest("A request body is required");
        }
        accessGuard.requireStaffForBatch(user, body.getInstituteId(), body.getPackageSessionId());
        requireText(body.getSlideId(), "slide_id");
        Integer totalSlides = body.getTotalSlides() != null && body.getTotalSlides() > 0
                ? body.getTotalSlides() : null;

        ClassRecord record = recordRepository
                .findByPackageSessionIdAndSlideId(body.getPackageSessionId(), body.getSlideId())
                .orElse(null);
        if (record == null) {
            recordRepository.insertIfAbsent(UUID.randomUUID().toString(), body.getInstituteId(),
                    body.getPackageSessionId(), body.getSlideId(), blankToNull(body.getChapterId()),
                    accessGuard.callerSubOrgIdForBatch(user, body.getPackageSessionId()), totalSlides,
                    autoShareWithLearners(body.getInstituteId()));
            record = recordRepository
                    .findByPackageSessionIdAndSlideId(body.getPackageSessionId(), body.getSlideId())
                    .orElseThrow(() -> new VacademyException("The class record could not be created"));
        }
        // The batch belongs to exactly one institute, so this only fails on a corrupt row.
        if (!body.getInstituteId().equals(record.getInstituteId())) {
            throw new ForbiddenException("Access denied: this class record belongs to another institute");
        }

        Instant now = Instant.now();
        boolean changed = false;
        // The deck can be re-uploaded with a different number of slides.
        if (totalSlides != null && !totalSlides.equals(record.getTotalSlides())) {
            record.setTotalSlides(totalSlides);
            changed = true;
        }
        if (record.getChapterId() == null && StringUtils.hasText(body.getChapterId())) {
            record.setChapterId(body.getChapterId());
            changed = true;
        }
        if (changed) {
            record.setUpdatedAt(now);
            record = recordRepository.save(record);
        }

        ClassRecordSitting sitting = new ClassRecordSitting();
        sitting.setId(UUID.randomUUID().toString());
        sitting.setRecordId(record.getId());
        sitting.setTeacherUserId(user.getUserId());
        sitting.setStartedAt(now);
        sitting.setFromSlide(record.getPositionSlide());
        sitting.setToSlide(record.getPositionSlide());
        sittingRepository.save(sitting);

        ClassRecordDTO dto = toRecordDto(record);
        dto.setSittingId(sitting.getId());
        return dto;
    }

    /** The batch's record for this lecture, or empty when the lecture was never taught to it. */
    @Transactional(readOnly = true)
    public Optional<ClassRecordDTO> staffRecord(CustomUserDetails user, String instituteId,
            String packageSessionId, String slideId) {
        accessGuard.requireStaffForBatch(user, instituteId, packageSessionId);
        requireText(slideId, "slideId");
        return recordRepository.findByPackageSessionIdAndSlideId(packageSessionId, slideId)
                .filter(record -> instituteId.equals(record.getInstituteId()))
                .map(this::toRecordDto);
    }

    /** Saves where the class is now. The furthest slide reached never goes backwards. */
    @Transactional
    public void saveProgress(CustomUserDetails user, String sittingId, SittingProgressRequestDTO body) {
        ClassRecordSitting sitting = sittingRepository.findById(sittingId)
                .orElseThrow(() -> new VacademyException(HttpStatus.NOT_FOUND, "Sitting not found"));
        ClassRecord record = requireRecordForStaff(user, sitting.getRecordId());
        if (!sitting.getTeacherUserId().equals(user.getUserId())) {
            throw new ForbiddenException("Access denied: this sitting was started by another teacher");
        }
        if (body == null || body.getPositionIndex() == null || body.getPositionSlide() == null) {
            throw badRequest("position_index and position_slide are required");
        }
        int positionIndex = Math.max(0, body.getPositionIndex());
        int positionSlide = Math.max(0, body.getPositionSlide());
        Instant now = Instant.now();

        record.setPositionIndex(positionIndex);
        record.setPositionSlide(positionSlide);
        record.setMaxSlideReached(Math.max(record.getMaxSlideReached(), positionSlide));
        record.setLastTeacherUserId(user.getUserId());
        record.setLastTaughtAt(now);
        record.setUpdatedAt(now);
        recordRepository.save(record);

        sitting.setToSlide(Math.max(sitting.getToSlide(), positionSlide));
        sitting.setEndedAt(now);
        sittingRepository.save(sitting);
    }

    /** Replaces the strokes on one deck slide of the record. */
    @Transactional
    public void saveInk(CustomUserDetails user, String recordId, int pageKey, String strokesJson) {
        ClassRecord record = requireRecordForStaff(user, recordId);
        if (pageKey < 0 || pageKey > MAX_PAGE_KEY) {
            throw badRequest("pageKey is out of range");
        }
        if (strokesJson == null) {
            throw badRequest("strokes_json is required");
        }
        if (strokesJson.getBytes(StandardCharsets.UTF_8).length > MAX_STROKES_BYTES) {
            throw new VacademyException(HttpStatus.PAYLOAD_TOO_LARGE,
                    "The ink on this slide is too large to save (limit 512 KB)");
        }
        if (!isJsonObject(strokesJson)) {
            throw badRequest("strokes_json must be a JSON object");
        }
        inkRepository.upsert(UUID.randomUUID().toString(), record.getId(), pageKey, strokesJson,
                user.getUserId());
    }

    @Transactional
    public void setShared(CustomUserDetails user, String recordId, Boolean shared) {
        ClassRecord record = requireRecordForStaff(user, recordId);
        if (shared == null) {
            throw badRequest("shared is required");
        }
        if (record.isSharedWithLearners() != shared) {
            record.setSharedWithLearners(shared);
            record.setUpdatedAt(Instant.now());
            recordRepository.save(record);
        }
    }

    /** Every lecture taught to the batch, newest taught first, each with its sittings. */
    @Transactional(readOnly = true)
    public List<ClassLogEntryDTO> batchLog(CustomUserDetails user, String instituteId, String packageSessionId) {
        accessGuard.requireStaffForBatch(user, instituteId, packageSessionId);
        List<ClassRecord> records = recordRepository.findForBatchNewestTaughtFirst(instituteId, packageSessionId);
        if (records.isEmpty()) {
            return List.of();
        }
        Map<String, String> titles = new HashMap<>();
        for (Slide slide : slideRepository.findAllById(records.stream().map(ClassRecord::getSlideId).toList())) {
            titles.put(slide.getId(), slide.getTitle());
        }
        Map<String, List<ClassSittingDTO>> sittings = new HashMap<>();
        for (ClassRecordSitting sitting : sittingRepository
                .findByRecordIdInOrderByStartedAtDesc(records.stream().map(ClassRecord::getId).toList())) {
            sittings.computeIfAbsent(sitting.getRecordId(), key -> new ArrayList<>()).add(toSittingDto(sitting));
        }
        List<ClassLogEntryDTO> log = new ArrayList<>(records.size());
        for (ClassRecord record : records) {
            ClassLogEntryDTO entry = new ClassLogEntryDTO();
            entry.setId(record.getId());
            entry.setSlideId(record.getSlideId());
            entry.setSlideTitle(titles.get(record.getSlideId()));
            entry.setChapterId(record.getChapterId());
            entry.setSubOrgId(record.getSubOrgId());
            entry.setPositionIndex(record.getPositionIndex());
            entry.setPositionSlide(record.getPositionSlide());
            entry.setTotalSlides(record.getTotalSlides());
            entry.setMaxSlideReached(record.getMaxSlideReached());
            entry.setSharedWithLearners(record.isSharedWithLearners());
            entry.setLastTeacherUserId(record.getLastTeacherUserId());
            entry.setLastTaughtAt(record.getLastTaughtAt());
            entry.setSittings(sittings.getOrDefault(record.getId(), List.of()));
            log.add(entry);
        }
        return log;
    }

    // ───────────────────────── learner ─────────────────────────

    /**
     * A learner's view of their own class: only when the record exists, is shared, and the
     * caller is enrolled in that batch. Every other case answers the same "not available".
     */
    @Transactional(readOnly = true)
    public LearnerClassRecordDTO learnerRecord(CustomUserDetails user, String packageSessionId, String slideId) {
        if (!StringUtils.hasText(packageSessionId) || !StringUtils.hasText(slideId)) {
            return LearnerClassRecordDTO.unavailable();
        }
        // Enrolment first, so a learner of another batch cannot even cause a record lookup.
        if (!accessGuard.isEnrolledLearner(user, packageSessionId)) {
            return LearnerClassRecordDTO.unavailable();
        }
        // An institute switch, not batch data: told to every learner of the batch, notes or not.
        Boolean pagesView = accessGuard.instituteOfBatch(packageSessionId)
                .filter(instituteId -> settingOn(instituteId, PAGES_VIEW_NODE)).map(on -> Boolean.TRUE).orElse(null);
        ClassRecord record = recordRepository.findByPackageSessionIdAndSlideId(packageSessionId, slideId)
                .orElse(null);
        if (record == null || !record.isSharedWithLearners()) {
            LearnerClassRecordDTO none = LearnerClassRecordDTO.unavailable();
            none.setPagesView(pagesView);
            return none;
        }
        LearnerClassRecordDTO dto = new LearnerClassRecordDTO();
        dto.setPagesView(pagesView);
        dto.setAvailable(true);
        dto.setTotalSlides(record.getTotalSlides());
        dto.setMaxSlideReached(record.getMaxSlideReached());
        dto.setLastTaughtAt(record.getLastTaughtAt());
        dto.setInk(inkOf(record.getId()));
        return dto;
    }

    // ───────────────────────── helpers ─────────────────────────

    /** The record, after checking the caller is staff of ITS institute and may act on ITS batch. */
    private ClassRecord requireRecordForStaff(CustomUserDetails user, String recordId) {
        ClassRecord record = recordRepository.findById(recordId)
                .orElseThrow(() -> new VacademyException(HttpStatus.NOT_FOUND, "Class record not found"));
        accessGuard.requireStaffForBatch(user, record.getInstituteId(), record.getPackageSessionId());
        return record;
    }

    /**
     * {@code CLASS_NOTES_SETTING.autoShareWithLearners}; false when absent or unreadable. Public
     * because the class board starts its boards from the same institute default.
     */
    public boolean autoShareWithLearners(String instituteId) {
        return settingOn(instituteId, AUTO_SHARE_NODE);
    }

    /** One true/false node of {@code CLASS_NOTES_SETTING}; false when absent or unreadable. */
    private boolean settingOn(String instituteId, String node) {
        try {
            Object raw = instituteSettingService.getSettingByInstituteIdAndKey(instituteId,
                    SettingKeyEnums.CLASS_NOTES_SETTING.name());
            if (raw == null) {
                return false;
            }
            return objectMapper.valueToTree(raw).path(node).asBoolean(false);
        } catch (Exception e) {
            log.warn("class_notes.settings_read_failed instituteId={}: {}", instituteId, e.getMessage());
            return false;
        }
    }

    private ClassRecordDTO toRecordDto(ClassRecord record) {
        ClassRecordDTO dto = new ClassRecordDTO();
        dto.setId(record.getId());
        dto.setInstituteId(record.getInstituteId());
        dto.setPackageSessionId(record.getPackageSessionId());
        dto.setSlideId(record.getSlideId());
        dto.setChapterId(record.getChapterId());
        dto.setSubOrgId(record.getSubOrgId());
        dto.setPositionIndex(record.getPositionIndex());
        dto.setPositionSlide(record.getPositionSlide());
        dto.setTotalSlides(record.getTotalSlides());
        dto.setMaxSlideReached(record.getMaxSlideReached());
        dto.setSharedWithLearners(record.isSharedWithLearners());
        dto.setLastTaughtAt(record.getLastTaughtAt());
        dto.setInk(inkOf(record.getId()));
        dto.setSittings(sittingRepository.findTop20ByRecordIdOrderByStartedAtDesc(record.getId())
                .stream().limit(RECORD_SITTINGS).map(ClassNotesService::toSittingDto).toList());
        return dto;
    }

    private List<ClassInkDTO> inkOf(String recordId) {
        return inkRepository.findByRecordIdOrderByPageKeyAsc(recordId).stream()
                .map(ink -> new ClassInkDTO(ink.getPageKey(), ink.getStrokesJson()))
                .toList();
    }

    private static ClassSittingDTO toSittingDto(ClassRecordSitting sitting) {
        return new ClassSittingDTO(sitting.getId(), sitting.getTeacherUserId(), sitting.getStartedAt(),
                sitting.getEndedAt(), sitting.getFromSlide(), sitting.getToSlide());
    }

    private boolean isJsonObject(String value) {
        try {
            JsonNode node = objectMapper.readTree(value);
            return node != null && node.isObject();
        } catch (Exception e) {
            return false;
        }
    }

    private static String blankToNull(String value) {
        return StringUtils.hasText(value) ? value : null;
    }

    private static void requireText(String value, String name) {
        if (!StringUtils.hasText(value)) {
            throw badRequest(name + " is required");
        }
    }

    private static VacademyException badRequest(String message) {
        return new VacademyException(HttpStatus.BAD_REQUEST, message);
    }
}
