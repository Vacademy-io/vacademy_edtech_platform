package vacademy.io.admin_core_service.features.class_notes.service;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;
import vacademy.io.admin_core_service.features.class_notes.dto.ContinueTeachingDTO;
import vacademy.io.admin_core_service.features.class_notes.dto.ContinueTeachingDTO.NextItem;
import vacademy.io.admin_core_service.features.class_notes.dto.ContinueTeachingDTO.Place;
import vacademy.io.admin_core_service.features.class_notes.dto.ContinueTeachingDTO.RecentItem;
import vacademy.io.admin_core_service.features.class_notes.entity.ClassRecord;
import vacademy.io.admin_core_service.features.class_notes.repository.ClassContinueRepository;
import vacademy.io.admin_core_service.features.class_notes.repository.ClassContinueRepository.RecordPlacement;
import vacademy.io.admin_core_service.features.class_notes.repository.ClassContinueRepository.TaughtRecord;
import vacademy.io.admin_core_service.features.class_notes.repository.ClassRecordRepository;
import vacademy.io.admin_core_service.features.class_notes.service.ContinueTeachingPlanner.ModuleSlide;
import vacademy.io.common.auth.model.CustomUserDetails;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * What a teacher should teach next, for the home card: the lectures they taught last (resume),
 * and for each batch whose last lecture is finished, the lecture that follows it. Read-only.
 *
 * <p>Everything is resolved for the batch in question: a lecture counts only while its chapter
 * is still linked to that batch and the slide is still in that chapter, and the course, subject
 * and module ids are the ones through which that batch reaches the chapter.
 */
@Service
public class ClassContinueService {

    static final int MAX_RECENT = 8;
    /** How far back the caller's own records are read. Far more than a card can show. */
    static final int MAX_TAUGHT_RECORDS = 200;

    private final ClassContinueRepository continueRepository;
    private final ClassRecordRepository recordRepository;
    private final ClassNotesAccessGuard accessGuard;

    public ClassContinueService(ClassContinueRepository continueRepository,
            ClassRecordRepository recordRepository,
            ClassNotesAccessGuard accessGuard) {
        this.continueRepository = continueRepository;
        this.recordRepository = recordRepository;
        this.accessGuard = accessGuard;
    }

    @Transactional(readOnly = true)
    public ContinueTeachingDTO continueTeaching(CustomUserDetails user, String instituteId) {
        Set<String> batchLimit = accessGuard.requireStaffAndBatchLimit(user, instituteId);
        ContinueTeachingDTO out = new ContinueTeachingDTO();

        List<TaughtRecord> taught = continueRepository.findTaughtBy(user.getUserId(), instituteId, MAX_TAUGHT_RECORDS)
                .stream()
                .filter(row -> batchLimit == null || batchLimit.contains(row.getBatchId()))
                .toList();
        if (taught.isEmpty()) {
            return out;
        }

        // First row per record is the path to use; a record with no row lost its lecture.
        Map<String, RecordPlacement> placements = new HashMap<>();
        for (RecordPlacement placement : continueRepository
                .findPlacements(taught.stream().map(TaughtRecord::getRecordId).toList())) {
            placements.putIfAbsent(placement.getRecordId(), placement);
        }

        // Newest first. The first surviving lecture of each batch is that batch's latest.
        Map<String, RecentItem> latestOfBatch = new LinkedHashMap<>();
        for (TaughtRecord row : taught) {
            RecordPlacement placement = placements.get(row.getRecordId());
            if (placement == null) {
                continue;
            }
            RecentItem item = recentItem(row, placement);
            if (out.getRecent().size() < MAX_RECENT) {
                out.getRecent().add(item);
            }
            latestOfBatch.putIfAbsent(item.getPackageSessionId(), item);
        }

        List<RecentItem> finishedLatest = latestOfBatch.values().stream().filter(RecentItem::isFinished).toList();
        if (finishedLatest.isEmpty()) {
            return out;
        }
        out.setNext(nextItems(finishedLatest));
        return out;
    }

    private List<NextItem> nextItems(List<RecentItem> finishedLatest) {
        Set<String> batchIds = new HashSet<>();
        Set<String> moduleIds = new HashSet<>();
        Set<String> currentSlideIds = new HashSet<>();
        for (RecentItem item : finishedLatest) {
            batchIds.add(item.getPackageSessionId());
            moduleIds.add(item.getModuleId());
            currentSlideIds.add(item.getSlideId());
        }

        // The module of each batch, in display order.
        Map<String, List<ModuleSlide>> slidesOf = new HashMap<>();
        for (ClassContinueRepository.ModuleSlide row : continueRepository.findModuleSlides(batchIds, moduleIds,
                currentSlideIds, ContinueTeachingPlanner.TEACHABLE_DOCUMENT_TYPES)) {
            slidesOf.computeIfAbsent(key(row.getBatchId(), row.getModuleId()), k -> new ArrayList<>())
                    .add(new ModuleSlide(row.getChapterId(), row.getChapterName(), row.getSlideId(),
                            row.getSlideTitle(), row.getSlideType(), row.getDocumentType(), row.getSlideStatus()));
        }

        // Lectures each batch has already finished, whoever taught them.
        Map<String, Set<String>> finishedOf = new HashMap<>();
        for (ClassRecord record : recordRepository.findByPackageSessionIdIn(batchIds)) {
            if (ContinueTeachingPlanner.finished(record.getTotalSlides(), record.getMaxSlideReached())) {
                finishedOf.computeIfAbsent(record.getPackageSessionId(), k -> new HashSet<>())
                        .add(record.getSlideId());
            }
        }

        List<NextItem> next = new ArrayList<>();
        for (RecentItem current : finishedLatest) {
            ModuleSlide following = ContinueTeachingPlanner.nextAfter(
                    slidesOf.getOrDefault(key(current.getPackageSessionId(), current.getModuleId()), List.of()),
                    current.getChapterId(), current.getSlideId(),
                    finishedOf.getOrDefault(current.getPackageSessionId(), Set.of()));
            if (following == null) {
                continue;
            }
            NextItem item = new NextItem();
            copyBatchAndPath(current, item);
            item.setChapterId(following.chapterId());
            item.setChapterName(following.chapterName());
            item.setSlideId(following.slideId());
            item.setSlideTitle(following.slideTitle());
            item.setSlideType(following.slideType());
            item.setDocumentType(following.documentType());
            item.setAfterChapterName(current.getChapterName());
            item.setAfterSlideId(current.getSlideId());
            item.setAfterSlideTitle(current.getSlideTitle());
            next.add(item);
        }
        return next;
    }

    private static RecentItem recentItem(TaughtRecord row, RecordPlacement placement) {
        RecentItem item = new RecentItem();
        item.setRecordId(row.getRecordId());
        item.setPackageSessionId(row.getBatchId());
        item.setBatchName(batchName(row.getLevelName(), row.getCourseName()));
        item.setCourseId(row.getCourseId());
        item.setCourseName(row.getCourseName());
        item.setLevelId(row.getLevelId());
        item.setLevelName(row.getLevelName());
        item.setSessionId(row.getSessionId());
        item.setSessionName(row.getSessionName());
        item.setSubjectId(placement.getSubjectId());
        item.setSubjectName(placement.getSubjectName());
        item.setModuleId(placement.getModuleId());
        item.setModuleName(placement.getModuleName());
        item.setChapterId(placement.getChapterId());
        item.setChapterName(placement.getChapterName());
        item.setSlideId(row.getSlideId());
        item.setSlideTitle(placement.getSlideTitle());
        item.setSlideType(placement.getSlideType());
        item.setDocumentType(placement.getDocumentType());
        item.setPositionIndex(row.getPositionIndex() == null ? 0 : row.getPositionIndex());
        item.setPositionSlide(row.getPositionSlide() == null ? 0 : row.getPositionSlide());
        item.setTotalSlides(row.getTotalSlides());
        item.setMaxSlideReached(row.getMaxSlideReached() == null ? 0 : row.getMaxSlideReached());
        item.setFinished(ContinueTeachingPlanner.finished(item.getTotalSlides(), item.getMaxSlideReached()));
        item.setLastTaughtAt(toInstant(row.getLastTaughtAt()));
        item.setSharedWithLearners(Boolean.TRUE.equals(row.getSharedWithLearners()));
        return item;
    }

    private static void copyBatchAndPath(Place from, Place to) {
        to.setPackageSessionId(from.getPackageSessionId());
        to.setBatchName(from.getBatchName());
        to.setCourseId(from.getCourseId());
        to.setCourseName(from.getCourseName());
        to.setLevelId(from.getLevelId());
        to.setLevelName(from.getLevelName());
        to.setSessionId(from.getSessionId());
        to.setSessionName(from.getSessionName());
        to.setSubjectId(from.getSubjectId());
        to.setSubjectName(from.getSubjectName());
        to.setModuleId(from.getModuleId());
        to.setModuleName(from.getModuleName());
    }

    /** The batch label the classroom "today" screen shows: level name, then course name. */
    static String batchName(String levelName, String courseName) {
        return (Objects.toString(levelName, "") + " " + Objects.toString(courseName, "")).trim();
    }

    private static String key(String batchId, String moduleId) {
        return batchId + "|" + moduleId;
    }

    /** A native timestamptz column arrives as one of several types depending on the driver path. */
    static Instant toInstant(Object value) {
        if (value == null) {
            return null;
        }
        if (value instanceof Instant instant) {
            return instant;
        }
        if (value instanceof OffsetDateTime offset) {
            return offset.toInstant();
        }
        if (value instanceof ZonedDateTime zoned) {
            return zoned.toInstant();
        }
        if (value instanceof Timestamp timestamp) {
            return timestamp.toInstant();
        }
        if (value instanceof java.util.Date date) {
            return date.toInstant();
        }
        String text = value.toString();
        return StringUtils.hasText(text) ? OffsetDateTime.parse(text).toInstant() : null;
    }
}
