package vacademy.io.admin_core_service.features.free_preview.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import vacademy.io.admin_core_service.features.audience.dto.CatalogueLeadRequestDTO;
import vacademy.io.admin_core_service.features.audience.service.AudienceService;
import vacademy.io.admin_core_service.features.free_preview.dto.FreePreviewDTOs.AdminView;
import vacademy.io.admin_core_service.features.free_preview.dto.FreePreviewDTOs.Choice;
import vacademy.io.admin_core_service.features.free_preview.dto.FreePreviewDTOs.CourseLessons;
import vacademy.io.admin_core_service.features.free_preview.dto.FreePreviewDTOs.Funnel;
import vacademy.io.admin_core_service.features.free_preview.dto.FreePreviewDTOs.LeadRequest;
import vacademy.io.admin_core_service.features.free_preview.dto.FreePreviewDTOs.LeadResponse;
import vacademy.io.admin_core_service.features.free_preview.dto.FreePreviewDTOs.LessonCard;
import vacademy.io.admin_core_service.features.free_preview.dto.FreePreviewDTOs.LessonContent;
import vacademy.io.admin_core_service.features.free_preview.dto.FreePreviewDTOs.Mark;
import vacademy.io.admin_core_service.features.free_preview.dto.FreePreviewDTOs.NextLesson;
import vacademy.io.admin_core_service.features.free_preview.dto.FreePreviewDTOs.SaveRequest;
import vacademy.io.admin_core_service.features.free_preview.entity.CourseFreePreview;
import vacademy.io.admin_core_service.features.free_preview.repository.CourseFreePreviewRepository;
import vacademy.io.admin_core_service.features.free_preview.repository.FreePreviewLessonQuery;
import vacademy.io.admin_core_service.features.free_preview.repository.FreePreviewLessonQuery.Lesson;
import vacademy.io.admin_core_service.features.media_service.service.MediaService;
import vacademy.io.admin_core_service.features.packages.repository.PackageInstituteRepository;
import vacademy.io.common.exceptions.VacademyException;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * Free previews: the lessons of a course a visitor may open before enrolling.
 *
 * <p>This is the only open (no-login) path that returns lesson content, and it does so only for
 * a lesson that is marked, still visible to learners, and in a course on the public catalogue.
 * Everything else about a course stays outline-only (see PublicSlideOutlines).
 *
 * <p>A page limit is applied here: the visitor is given a shorter file. A minutes limit is only
 * sent to the player, because the video's host serves the whole video.
 */
@Service
public class FreePreviewService {

    private static final Logger log = LoggerFactory.getLogger(FreePreviewService.class);

    static final String LEAD_SOURCE = "FREE_PREVIEW";
    private static final int MAX_LIMIT = 600;
    private static final int MAX_CHANGES = 2_000;
    private static final int MAX_COURSES = 60;
    private static final int NEXT_LESSONS = 3;

    private final CourseFreePreviewRepository repository;
    private final FreePreviewLessonQuery lessonQuery;
    private final PackageInstituteRepository packageInstituteRepository;
    private final PdfPreviewCutter pdfCutter;
    private final MediaService mediaService;
    private final AudienceService audienceService;

    public FreePreviewService(CourseFreePreviewRepository repository, FreePreviewLessonQuery lessonQuery,
                              PackageInstituteRepository packageInstituteRepository, PdfPreviewCutter pdfCutter,
                              MediaService mediaService, AudienceService audienceService) {
        this.repository = repository;
        this.lessonQuery = lessonQuery;
        this.packageInstituteRepository = packageInstituteRepository;
        this.pdfCutter = pdfCutter;
        this.mediaService = mediaService;
        this.audienceService = audienceService;
    }

    // ── Admin ───────────────────────────────────────────────────────────────

    public AdminView adminView(String instituteId, String courseId, String packageSessionId) {
        requireCourse(instituteId, courseId);
        List<Mark> marks = repository.findByPackageId(courseId).stream()
                .map(m -> new Mark(m.getSlideId(), m.getLimitValue())).toList();
        long[] f = lessonQuery.funnel(instituteId, courseId, Timestamp.from(Instant.now().minus(30, ChronoUnit.DAYS)));
        return AdminView.builder()
                .lessons(marks)
                .choices(StringUtils.hasText(packageSessionId) ? choices(courseId, packageSessionId) : List.of())
                .coursePublic(lessonQuery.isPublic(courseId))
                .funnel(Funnel.builder().pageVisitors(f[0]).previewVisitors(f[1]).leads(f[2]).enrolled(f[3]).build())
                .build();
    }

    private List<Choice> choices(String courseId, String packageSessionId) {
        return lessonQuery.choices(courseId, packageSessionId).stream()
                .map(c -> Choice.builder().slideId(c.slideId()).title(c.title())
                        .kind(kindOf(c.sourceType(), c.documentType()))
                        .chapterId(c.chapterId()).chapterName(c.chapterName())
                        .moduleName(c.moduleName()).subjectName(c.subjectName())
                        .durationMillis(c.durationMillis()).totalPages(c.totalPages()).build())
                .toList();
    }

    /**
     * Applies a change. Not one transaction on purpose: shortening a PDF downloads and uploads
     * it, and a database connection must not be held for that long.
     */
    public AdminView save(String instituteId, String courseId, String packageSessionId, SaveRequest request, String userId) {
        requireCourse(instituteId, courseId);
        Map<String, Integer> wanted = new LinkedHashMap<>();
        if (request != null && request.getSet() != null) {
            for (Mark m : request.getSet()) {
                if (m != null && StringUtils.hasText(m.getSlideId())) wanted.put(m.getSlideId(), m.getLimitValue());
            }
        }
        List<String> remove = request == null || request.getRemove() == null ? List.of()
                : request.getRemove().stream().filter(StringUtils::hasText).filter(id -> !wanted.containsKey(id)).distinct().toList();
        if (wanted.size() + remove.size() > MAX_CHANGES) {
            throw new VacademyException("Too many lessons in one change.");
        }

        Map<String, Lesson> lessons = new HashMap<>();
        lessonQuery.lessons(courseId, wanted.keySet(), true).forEach(l -> lessons.put(l.slideId(), l));
        Map<String, CourseFreePreview> existing = new HashMap<>();
        if (!wanted.isEmpty()) {
            repository.findByPackageIdAndSlideIdIn(courseId, wanted.keySet()).forEach(m -> existing.put(m.getSlideId(), m));
        }

        // Everything is checked and every PDF is ready before the first row is written.
        List<CourseFreePreview> rows = new ArrayList<>();
        for (Map.Entry<String, Integer> e : wanted.entrySet()) {
            Lesson lesson = lessons.get(e.getKey());
            if (lesson == null) {
                throw new VacademyException("A selected lesson is not published in this course.");
            }
            String kind = kindOf(lesson.sourceType(), lesson.documentType());
            if (kind == null) {
                throw new VacademyException("\"" + lesson.title() + "\" cannot be a free preview. Choose a video, audio, PDF, document or SCORM lesson.");
            }
            Integer limit = limitFor(kind, e.getValue());
            CourseFreePreview row = existing.get(e.getKey());
            Instant now = Instant.now();
            if (row == null) {
                row = new CourseFreePreview();
                row.setId(UUID.randomUUID().toString());
                row.setInstituteId(instituteId);
                row.setPackageId(courseId);
                row.setSlideId(lesson.slideId());
                row.setCreatedBy(userId);
                row.setCreatedAt(now);
            }
            row.setLimitValue(limit);
            row.setUpdatedAt(now);
            if ("PDF".equals(kind)) ensureShortPdf(row, lesson);
            rows.add(row);
        }
        repository.saveAll(rows);
        if (!remove.isEmpty()) {
            repository.deleteAll(repository.findByPackageIdAndSlideIdIn(courseId, remove));
        }
        return adminView(instituteId, courseId, packageSessionId);
    }

    private void requireCourse(String instituteId, String courseId) {
        if (!StringUtils.hasText(courseId) || !packageInstituteRepository.existsLink(courseId, instituteId)) {
            throw new VacademyException("Course not found in this institute.");
        }
    }

    // ── Visitor ─────────────────────────────────────────────────────────────

    public CourseLessons courseLessons(String courseId) {
        if (!StringUtils.hasText(courseId)) throw new VacademyException("courseId is required");
        List<CourseFreePreview> marks = repository.findByPackageId(courseId);
        List<LessonCard> cards = marks.isEmpty() || !lessonQuery.isPublic(courseId) ? List.of() : cards(courseId, marks);
        return CourseLessons.builder().courseId(courseId).lessons(cards).build();
    }

    /** Every public course of the institute that has free lessons, newest course first. */
    public List<CourseLessons> instituteLessons(String instituteId) {
        if (!StringUtils.hasText(instituteId)) throw new VacademyException("instituteId is required");
        List<CourseLessons> out = new ArrayList<>();
        for (FreePreviewLessonQuery.Course c : lessonQuery.coursesWithPreviews(instituteId, MAX_COURSES)) {
            List<LessonCard> cards = cards(c.packageId(), repository.findByPackageId(c.packageId()));
            if (cards.isEmpty()) continue;
            out.add(CourseLessons.builder().courseId(c.packageId()).courseName(c.name())
                    .imageFileId(c.imageFileId()).lessons(cards).build());
        }
        return out;
    }

    private List<LessonCard> cards(String courseId, List<CourseFreePreview> marks) {
        Map<String, CourseFreePreview> bySlide = new HashMap<>();
        marks.forEach(m -> bySlide.put(m.getSlideId(), m));
        return lessonQuery.lessons(courseId, bySlide.keySet(), false).stream()
                .map(l -> card(l, bySlide.get(l.slideId())))
                .filter(Objects::nonNull)
                .toList();
    }

    /** A free lesson's content, or empty when the lesson is not (or no longer) free. */
    public Optional<LessonContent> lesson(String courseId, String slideId) {
        if (!StringUtils.hasText(courseId) || !StringUtils.hasText(slideId)) return Optional.empty();
        CourseFreePreview mark = repository.findByPackageIdAndSlideId(courseId, slideId).orElse(null);
        if (mark == null || !lessonQuery.isPublic(courseId)) return Optional.empty();
        Lesson lesson = lessonQuery.lessons(courseId, List.of(slideId), true).stream().findFirst().orElse(null);
        if (lesson == null || !StringUtils.hasText(lesson.content())) return Optional.empty();
        LessonCard card = card(lesson, mark);
        if (card == null) return Optional.empty();

        LessonContent.LessonContentBuilder out = LessonContent.builder();
        switch (card.getKind()) {
            case "VIDEO" -> out.videoUrl(addressOf(lesson.content()));
            case "AUDIO" -> out.audioUrl(addressOf(lesson.content()));
            case "SCORM" -> out.scormUrl(addressOf(lesson.content()));
            case "PDF" -> {
                if (mark.getLimitValue() == null) {
                    out.documentUrl(addressOf(lesson.content()));
                } else {
                    // The lesson's PDF was replaced since it was marked: shorten the new one.
                    if (ensureShortPdf(mark, lesson)) repository.save(mark);
                    out.documentUrl(mediaService.getFilePublicUrlByIdWithoutExpiry(mark.getPreviewFileId()));
                }
            }
            default -> out.html(lesson.content());
        }
        out.lesson(card);
        out.next(lessonQuery.lockedAfter(courseId, lesson, NEXT_LESSONS).stream()
                .map(n -> new NextLesson(n.title(), kindOf(n.sourceType(), n.documentType()))).toList());
        return Optional.of(out.build());
    }

    /** Name and phone from a visitor who wants to keep watching: a CRM lead. */
    public LeadResponse captureLead(LeadRequest request) {
        if (request == null || !StringUtils.hasText(request.getInstituteId())
                || !StringUtils.hasText(request.getCourseId())
                || !packageInstituteRepository.existsLink(request.getCourseId(), request.getInstituteId())) {
            throw new VacademyException("Course not found.");
        }
        String name = request.getFullName() == null ? "" : request.getFullName().trim();
        String digits = request.getMobileNumber() == null ? "" : request.getMobileNumber().replaceAll("[^0-9]", "");
        if (name.length() < 2 || name.length() > 120) throw new VacademyException("Please enter your name.");
        if (digits.length() < 8 || digits.length() > 15) throw new VacademyException("Please enter a valid phone number.");
        audienceService.submitCatalogueLead(CatalogueLeadRequestDTO.builder()
                .instituteId(request.getInstituteId())
                .fullName(name)
                .mobileNumber("+" + digits)
                .sourceType(LEAD_SOURCE)
                .sourceId(request.getCourseId())
                .build(), true);
        return new LeadResponse(audienceService.catalogueAudienceId(request.getInstituteId()));
    }

    // ── Shared rules ────────────────────────────────────────────────────────

    /**
     * VIDEO, AUDIO, SCORM, PDF, DOC or HTML; null for a lesson that cannot be previewed. Tests,
     * quizzes and assignments need a signed-in learner to answer, so they are never free.
     */
    static String kindOf(String sourceType, String documentType) {
        if ("VIDEO".equals(sourceType) || "AUDIO".equals(sourceType) || "SCORM".equals(sourceType)) return sourceType;
        if ("DOCUMENT".equals(sourceType) && documentType != null
                && List.of("PDF", "DOC", "HTML").contains(documentType)) return documentType;
        return null;
    }

    private static Integer limitFor(String kind, Integer limit) {
        if (limit == null || !("VIDEO".equals(kind) || "PDF".equals(kind))) return null;
        if (limit < 1 || limit > MAX_LIMIT) {
            throw new VacademyException("The limit must be between 1 and " + MAX_LIMIT + ".");
        }
        return limit;
    }

    private static LessonCard card(Lesson l, CourseFreePreview mark) {
        String kind = kindOf(l.sourceType(), l.documentType());
        if (kind == null) return null;
        return LessonCard.builder().slideId(l.slideId()).title(l.title()).kind(kind).chapterName(l.chapterName())
                .durationMillis("VIDEO".equals(kind) || "AUDIO".equals(kind) ? l.durationMillis() : null)
                .totalPages("PDF".equals(kind) ? l.totalPages() : null)
                .limitValue(mark.getLimitValue()).build();
    }

    /** Makes the row's short PDF match the lesson's file and limit. True when the row changed. */
    private boolean ensureShortPdf(CourseFreePreview row, Lesson lesson) {
        if (row.getLimitValue() == null) {
            return false;
        }
        String source = lesson.content();
        if (!StringUtils.hasText(source) || isWebAddress(source)) {
            throw new VacademyException("\"" + lesson.title() + "\" is a linked PDF, so it cannot be limited to some pages.");
        }
        if (StringUtils.hasText(row.getPreviewFileId()) && source.equals(row.getPreviewSourceFileId())
                && row.getLimitValue().equals(row.getPreviewPages())) {
            return false;
        }
        row.setPreviewFileId(pdfCutter.cut(source, row.getLimitValue()));
        row.setPreviewSourceFileId(source);
        row.setPreviewPages(row.getLimitValue());
        row.setUpdatedAt(Instant.now());
        log.info("[free-preview] course {} lesson {}: PDF cut to {} pages", row.getPackageId(), row.getSlideId(), row.getLimitValue());
        return true;
    }

    private String addressOf(String content) {
        return isWebAddress(content) ? content : mediaService.getFilePublicUrlByIdWithoutExpiry(content);
    }

    private static boolean isWebAddress(String s) {
        return s.startsWith("http://") || s.startsWith("https://");
    }
}
