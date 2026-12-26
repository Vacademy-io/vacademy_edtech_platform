package vacademy.io.admin_core_service.features.content_library;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.util.HtmlUtils;
import vacademy.io.admin_core_service.features.content_scope.service.ContentScopeGuard;
import vacademy.io.admin_core_service.features.chapter.dto.ChapterDTO;
import vacademy.io.admin_core_service.features.chapter.repository.ChapterPackageSessionMappingRepository;
import vacademy.io.admin_core_service.features.chapter.repository.ChapterToSlidesRepository;
import vacademy.io.admin_core_service.features.chapter.service.ChapterService;
import vacademy.io.admin_core_service.features.content_library.ContentLibraryDeliveryDtos.AddToChapterRequest;
import vacademy.io.admin_core_service.features.content_library.ContentLibraryDeliveryDtos.ChapterItems;
import vacademy.io.admin_core_service.features.content_library.ContentLibraryDeliveryDtos.Item;
import vacademy.io.admin_core_service.features.content_library.ContentLibraryDeliveryDtos.NewCourseRequest;
import vacademy.io.admin_core_service.features.content_library.ContentLibraryDeliveryDtos.Result;
import vacademy.io.admin_core_service.features.course.dto.AddCourseDTO;
import vacademy.io.admin_core_service.features.course.service.BatchStructureSeedService;
import vacademy.io.admin_core_service.features.course.service.CourseService;
import vacademy.io.admin_core_service.features.module.repository.SubjectModuleMappingRepository;
import vacademy.io.admin_core_service.features.packages.repository.PackageSessionRepository;
import vacademy.io.admin_core_service.features.slide.dto.AddDocumentSlideDTO;
import vacademy.io.admin_core_service.features.slide.dto.AddVideoSlideDTO;
import vacademy.io.admin_core_service.features.slide.dto.DocumentSlideDTO;
import vacademy.io.admin_core_service.features.slide.dto.VideoSlideDTO;
import vacademy.io.admin_core_service.features.slide.service.SlideService;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.exceptions.VacademyException;

import java.util.IntSummaryStatistics;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Turns Content Library items into slides: a whole new course from a pack, or a few items into
 * a chapter that exists. Each call is one transaction, so a failure never leaves half a course.
 * <p>
 * A new course is always a draft for learners: its slides are saved as DRAFT for the teacher to
 * check. Every chapter that gets items also gets a "Content credits" page, because the open
 * licences ask that the people watching can see whose work it is.
 */
@Service
@RequiredArgsConstructor
public class ContentLibraryDeliveryService {

    static final String CREDITS_TITLE = "Content credits";
    private static final String DRAFT = "DRAFT";
    private static final String PUBLISHED = "PUBLISHED";
    /** Course > chapter > slides, the plainest shape. */
    private static final int COURSE_DEPTH = 3;
    private static final int MAX_CHAPTERS = 60;
    private static final int MAX_ITEMS = 500;
    private static final Pattern FILE_ID = Pattern.compile("^[A-Za-z0-9_-]{8,64}$");
    private static final Pattern YOUTUBE = Pattern.compile("^https://(www\\.)?(youtube\\.com|youtu\\.be)/\\S+$");
    /** Our own interactive pages (interactive_library/ in this repository). Only these may run inside a lesson. */
    private static final Pattern OUR_INTERACTIVE = Pattern.compile(
            "^https://d1om4dxj9e7kkd\\.cloudfront\\.net/content-library/interactive/v\\d+(/[a-z0-9-]+)+/index\\.html(\\?[A-Za-z0-9=&,._-]*)?$");
    private static final Set<String> KINDS = Set.of("VIDEO", "PDF", "INTERACTIVE");

    private final CourseService courseService;
    private final BatchStructureSeedService structureService;
    private final ChapterService chapterService;
    private final SlideService slideService;
    private final ContentScopeGuard contentScopeGuard;
    private final PackageSessionRepository packageSessionRepository;
    private final SubjectModuleMappingRepository subjectModuleMappingRepository;
    private final ChapterPackageSessionMappingRepository chapterBatchRepository;
    private final ChapterToSlidesRepository chapterToSlidesRepository;

    @Transactional
    public Result createCourse(String instituteId, NewCourseRequest request, CustomUserDetails user) {
        if (request == null || request.courseName() == null || request.courseName().isBlank()) {
            throw new VacademyException("Give the course a name");
        }
        List<ChapterItems> chapters = request.chapters() == null ? List.of() : request.chapters();
        if (chapters.isEmpty() || chapters.size() > MAX_CHAPTERS) {
            throw new VacademyException("Choose 1 to " + MAX_CHAPTERS + " chapters");
        }
        chapters.forEach(c -> {
            if (c == null || c.name() == null || c.name().isBlank()) throw new VacademyException("A chapter has no name");
        });
        check(chapters.stream().flatMap(c -> c.items() == null ? java.util.stream.Stream.of((Item) null) : c.items().stream()).toList());

        AddCourseDTO course = new AddCourseDTO();
        course.setNewCourse(true);
        course.setForceNewCourse(true);
        course.setCourseName(cut(request.courseName().trim(), 200));
        course.setContainLevels(false);
        course.setCourseDepth(COURSE_DEPTH);
        course.setIsCoursePublishedToCatalaouge(false);
        course.setStatus("ACTIVE");
        String courseId = courseService.addCourse(course, user, instituteId);

        String batchId = courseService.getBatchesForCourse(courseId).stream().findFirst()
                .orElseThrow(() -> new VacademyException("The new course has no batch")).getId();
        String userId = user == null ? null : user.getUserId();
        structureService.seed(instituteId, List.of(batchId), userId);
        var subject = structureService.resolveOrCreateBatchSubject(batchId, userId);
        String moduleId = subjectModuleMappingRepository.findModulesBySubjectIdAndPackageSessionId(subject.getId(), batchId)
                .stream().findFirst().orElseThrow(() -> new VacademyException("The new course has no module")).getId();

        int slides = 0;
        for (int i = 0; i < chapters.size(); i++) {
            ChapterDTO chapter = new ChapterDTO();
            chapter.setChapterName(cut(chapters.get(i).name().trim(), 250));
            chapter.setChapterOrder(i + 1);
            String chapterId = chapterService.addChapter(chapter, moduleId, subject.getId(), batchId, user).getId();
            slides += addItems(chapterId, instituteId, chapters.get(i).items(), DRAFT, 1);
        }
        return new Result(courseId, chapters.size(), slides);
    }

    @Transactional
    public Result addToChapter(String instituteId, AddToChapterRequest request, CustomUserDetails user) {
        if (request == null || request.chapterId() == null || request.packageSessionId() == null) {
            throw new VacademyException("Choose a chapter");
        }
        check(request.items() == null ? List.of() : request.items());
        String owner = packageSessionRepository.findInstituteIdByPackageSessionId(request.packageSessionId()).orElse(null);
        if (!instituteId.equals(owner)
                || chapterBatchRepository.findByChapterIdAndPackageSessionIdAndStatusNotDeleted(request.chapterId(), request.packageSessionId()).isEmpty()) {
            throw new VacademyException("This chapter is not in that batch");
        }
        contentScopeGuard.requireSlideEdit(user, request.chapterId(), (String) null);
        IntSummaryStatistics orders = chapterToSlidesRepository.findByChapterId(request.chapterId()).stream()
                .mapToInt(slide -> slide.getSlideOrder() == null ? 0 : slide.getSlideOrder()).summaryStatistics();
        // Above the first slide: the items and their credits page take the places just before it.
        int first = orders.getCount() == 0 ? 1
                : request.atTop() ? orders.getMin() - request.items().size() - 1 : orders.getMax() + 1;
        int slides = addItems(request.chapterId(), instituteId, request.items(), request.publish() ? PUBLISHED : DRAFT, first);
        return new Result(null, 1, slides);
    }

    /** The items in order, then their credits page. Returns how many items were added. */
    private int addItems(String chapterId, String instituteId, List<Item> items, String status, int firstOrder) {
        int order = firstOrder;
        for (Item item : items) {
            String title = cut(item.title().trim(), 250);
            if ("VIDEO".equals(item.kind()) && !"LINK".equals(item.delivery())) {
                slideService.addVideoSlide(video(item, title, status, order++), chapterId, instituteId);
            } else if ("FILE".equals(item.delivery())) {
                slideService.addDocumentSlide(document("PDF", item.value(), title, credit(item), status, order++), chapterId, instituteId);
            } else if ("INTERACTIVE".equals(item.kind()) && OUR_INTERACTIVE.matcher(item.value()).matches()) {
                slideService.addDocumentSlide(document("HTML", interactiveHtml(item.value(), title), title, credit(item), status, order++), chapterId, instituteId);
            } else {
                String url = HtmlUtils.htmlEscape(item.value());
                String html = "<html><head></head><body><p><a href='" + url + "' target='_blank' rel='noreferrer noopener'>"
                        + HtmlUtils.htmlEscape(title) + "</a></p></body></html>";
                slideService.addDocumentSlide(document("DOC", html, title, credit(item), status, order++), chapterId, instituteId);
            }
        }
        slideService.addDocumentSlide(document("DOC", creditsHtml(items), CREDITS_TITLE, null, status, order), chapterId, instituteId);
        return items.size();
    }

    /** The page in a frame. Its quiz result is passed on, so a finished quiz counts like any other lesson page. */
    static String interactiveHtml(String address, String title) {
        return "<!DOCTYPE html><html><head><meta charset='utf-8'><meta name='viewport' content='width=device-width,initial-scale=1'>"
                + "<style>html,body{margin:0}iframe{display:block;width:100%;height:clamp(540px,60vw,680px);border:0}</style></head><body>"
                + "<iframe id='activity' title='" + HtmlUtils.htmlEscape(title) + "' src='" + HtmlUtils.htmlEscape(address)
                + "' allow='fullscreen *'></iframe><script>addEventListener('message',function(e){var d=e.data;"
                + "if(e.source===document.getElementById('activity').contentWindow&&d&&d.type==='vacademy:complete')"
                + "parent.postMessage({type:d.type,score:d.score,maxScore:d.maxScore,wrong:d.wrong},'*')})</script></body></html>";
    }

    private static AddVideoSlideDTO video(Item item, String title, String status, int order) {
        boolean live = PUBLISHED.equals(status);
        VideoSlideDTO source = new VideoSlideDTO();
        source.setId(UUID.randomUUID().toString());
        source.setTitle(title);
        source.setDescription("");
        source.setUrl(item.value());
        source.setVideoLengthInMillis(0L);
        if (live) {
            source.setPublishedUrl(item.value());
            source.setPublishedVideoLengthInMillis(0L);
        }
        source.setSourceType("FILE".equals(item.delivery()) ? "FILE_ID" : "VIDEO");
        AddVideoSlideDTO slide = new AddVideoSlideDTO();
        slide.setId(UUID.randomUUID().toString());
        slide.setTitle(title);
        slide.setDescription(credit(item));
        slide.setSlideOrder(order);
        slide.setStatus(status);
        slide.setNewSlide(true);
        slide.setVideoSlide(source);
        return slide;
    }

    private static AddDocumentSlideDTO document(String type, String data, String title, String description, String status, int order) {
        DocumentSlideDTO source = new DocumentSlideDTO();
        source.setId(UUID.randomUUID().toString());
        source.setType(type);
        source.setData(data);
        source.setTitle(title);
        source.setTotalPages(1);
        AddDocumentSlideDTO slide = new AddDocumentSlideDTO();
        slide.setId(UUID.randomUUID().toString());
        slide.setTitle(title);
        slide.setDescription(description);
        slide.setSlideOrder(order);
        slide.setStatus(status);
        slide.setNewSlide(true);
        slide.setDocumentSlide(source);
        return slide;
    }

    static String creditsHtml(List<Item> items) {
        StringBuilder html = new StringBuilder("<html><head></head><body><p>This chapter uses openly licensed material from:</p><ul>");
        for (Item item : items) {
            html.append("<li>").append(HtmlUtils.htmlEscape(item.title().trim())).append(": ")
                    .append(HtmlUtils.htmlEscape(item.credit().trim())).append(", ")
                    .append(HtmlUtils.htmlEscape(item.licence().trim()));
            if (item.sourceUrl() != null && item.sourceUrl().startsWith("https://")) {
                html.append(" (<a href='").append(HtmlUtils.htmlEscape(item.sourceUrl()))
                        .append("' target='_blank' rel='noreferrer noopener'>source</a>)");
            }
            html.append("</li>");
        }
        return html.append("</ul></body></html>").toString();
    }

    private static String credit(Item item) {
        return cut(item.credit().trim() + ", " + item.licence().trim(), 250);
    }

    static void check(List<Item> items) {
        if (items.isEmpty()) throw new VacademyException("Choose at least one item");
        if (items.size() > MAX_ITEMS) throw new VacademyException("Add at most " + MAX_ITEMS + " items at a time");
        for (Item item : items) {
            if (item == null || blank(item.title()) || blank(item.value()) || item.kind() == null || !KINDS.contains(item.kind())) {
                throw new VacademyException("An item is incomplete");
            }
            if (blank(item.credit()) || blank(item.licence())) {
                throw new VacademyException("\"" + item.title() + "\" has no credit line");
            }
            boolean ok = switch (item.delivery() == null ? "" : item.delivery()) {
                case "FILE" -> FILE_ID.matcher(item.value()).matches() && !"INTERACTIVE".equals(item.kind());
                case "YOUTUBE" -> "VIDEO".equals(item.kind()) && YOUTUBE.matcher(item.value()).matches();
                case "LINK" -> item.value().startsWith("https://");
                default -> false;
            };
            if (!ok) throw new VacademyException("\"" + item.title() + "\" cannot be added");
        }
    }

    private static boolean blank(String v) {
        return v == null || v.isBlank();
    }

    private static String cut(String v, int max) {
        return v.length() <= max ? v : v.substring(0, max);
    }
}
