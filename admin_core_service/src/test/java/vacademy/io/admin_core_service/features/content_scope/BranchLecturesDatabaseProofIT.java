package vacademy.io.admin_core_service.features.content_scope;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.TestMethodOrder;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import vacademy.io.admin_core_service.AdminCoreServiceApplication;
import vacademy.io.admin_core_service.features.auth_service.service.AsyncEnrollmentEmailService;
import vacademy.io.admin_core_service.features.auth_service.service.AuthService;
import vacademy.io.admin_core_service.features.chapter.controller.ChapterController;
import vacademy.io.admin_core_service.features.chapter.dto.ChapterDTO;
import vacademy.io.admin_core_service.features.chapter.dto.UpdateChapterOrderDTO;
import vacademy.io.admin_core_service.features.chapter.service.ChapterService;
import vacademy.io.admin_core_service.features.content_scope.controller.ContentScopeController;
import vacademy.io.admin_core_service.features.content_scope.service.ContentScopeGuard;
import vacademy.io.admin_core_service.features.course.controller.AdminCourseApprovalController;
import vacademy.io.admin_core_service.features.course.controller.CourseController;
import vacademy.io.admin_core_service.features.course.controller.TeacherCourseApprovalController;
import vacademy.io.admin_core_service.features.course.dto.CopyCourseContentRequest;
import vacademy.io.admin_core_service.features.course_settings.controller.DripConditionController;
import vacademy.io.admin_core_service.features.course_settings.dto.DripConditionSettingsDTO;
import vacademy.io.admin_core_service.features.institute.dto.settings.GenericSettingRequest;
import vacademy.io.admin_core_service.features.institute.manager.InstituteSettingManager;
import vacademy.io.admin_core_service.features.invoice.service.InvoiceService;
import vacademy.io.admin_core_service.features.live_session.controller.LiveSessionContentLinkController;
import vacademy.io.admin_core_service.features.live_session.dto.LinkContentRequestDTO;
import vacademy.io.admin_core_service.features.live_session.dto.RenameContentLinkRequestDTO;
import vacademy.io.admin_core_service.features.live_session.service.LiveSessionContentLinkService;
import vacademy.io.admin_core_service.features.media_service.service.MediaService;
import vacademy.io.admin_core_service.features.module.controller.ModuleController;
import vacademy.io.admin_core_service.features.module.dto.ModuleDTO;
import vacademy.io.admin_core_service.features.module.dto.UpdateModuleOrderDTO;
import vacademy.io.admin_core_service.features.notification.service.DynamicNotificationService;
import vacademy.io.admin_core_service.features.notification_service.service.PaymentNotificatonService;
import vacademy.io.admin_core_service.features.session.contoller.SessionController;
import vacademy.io.admin_core_service.features.slide.controller.AssessmentSlideController;
import vacademy.io.admin_core_service.features.slide.controller.AssignmentSlideController;
import vacademy.io.admin_core_service.features.slide.controller.AudioSlideController;
import vacademy.io.admin_core_service.features.slide.controller.HtmlVideoSlideController;
import vacademy.io.admin_core_service.features.slide.controller.QuestionSlideController;
import vacademy.io.admin_core_service.features.slide.controller.QuizSlideController;
import vacademy.io.admin_core_service.features.slide.controller.ScormController;
import vacademy.io.admin_core_service.features.slide.controller.SlideContentHistoryController;
import vacademy.io.admin_core_service.features.slide.controller.SlideController;
import vacademy.io.admin_core_service.features.slide.controller.VideoSlideController;
import vacademy.io.admin_core_service.features.slide.dto.AddAudioSlideDTO;
import vacademy.io.admin_core_service.features.slide.dto.AddDocumentSlideDTO;
import vacademy.io.admin_core_service.features.slide.dto.AddScormSlideDTO;
import vacademy.io.admin_core_service.features.slide.dto.AddVideoSlideDTO;
import vacademy.io.admin_core_service.features.slide.dto.SlideDTO;
import vacademy.io.admin_core_service.features.slide.dto.UpdateSlideOrderDTO;
import vacademy.io.admin_core_service.features.slide.service.SlideService;
import vacademy.io.admin_core_service.features.subject.controller.SubjectController;
import vacademy.io.admin_core_service.features.subject.dto.UpdateSubjectOrderDTO;
import vacademy.io.admin_core_service.features.workflow.service.WorkflowTriggerService;
import vacademy.io.common.auth.dto.UserServiceDTO;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.exceptions.ForbiddenException;
import vacademy.io.common.institute.dto.SubjectDTO;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * Database-backed proof of branch lectures (CONTENT_OWNERSHIP_SETTING.branchLectures): the real
 * Spring context on a local Postgres whose schema came from the real Flyway chain, through the
 * real chapter / slide / module / subject / course controllers and the real guard. Only the rows
 * a course hangs off (institute, package, batches, the branch teacher's faculty mappings, a live
 * session) are seeded with SQL; all course content is created through the controllers.
 *
 * <p>One list of writes against a SHARED lecture and the shared structure ({@link #sharedWrites})
 * is run four times: setting off / branch teacher (allowed, as on main), setting on / branch
 * teacher (each refused with 403 and the content tables byte-identical before and after),
 * setting on / ADMIN and TEACHER (allowed), and setting switched off again (allowed).
 *
 * <p>Skipped unless {@code COMMERCE_IT_PG_URL} names a database on this machine (same harness and
 * launch command as ClassNotesDatabaseProofIT / CommerceM1DatabaseProofIT); nothing leaves the
 * machine. The tests run in order and build on each other. It writes rows and leaves them there.
 */
@SpringBootTest(classes = AdminCoreServiceApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(BranchLecturesDatabaseProofIT.CommerceHarness.class)
@org.springframework.test.context.ContextConfiguration(initializers = BranchLecturesDatabaseProofIT.NoOtherProofConfigs.class)
@EnabledIfEnvironmentVariable(named = "COMMERCE_IT_PG_URL", matches = "jdbc:postgresql://(127\\.0\\.0\\.1|localhost)[:/].*")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class BranchLecturesDatabaseProofIT {

    /** See ClassNotesDatabaseProofIT.NoOtherProofConfigs: keeps other proofs' nested configurations out. */
    static class NoOtherProofConfigs implements
            org.springframework.context.ApplicationContextInitializer<org.springframework.context.ConfigurableApplicationContext> {
        @Override
        public void initialize(org.springframework.context.ConfigurableApplicationContext context) {
            org.springframework.beans.factory.support.BeanDefinitionRegistry registry =
                    (org.springframework.beans.factory.support.BeanDefinitionRegistry) context.getBeanFactory();
            org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider finder =
                    new org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider(false);
            finder.addIncludeFilter(new org.springframework.core.type.filter.AnnotationTypeFilter(
                    org.springframework.context.annotation.Configuration.class));
            for (org.springframework.beans.factory.config.BeanDefinition found : finder.findCandidateComponents("vacademy.io")) {
                String name = found.getBeanClassName();
                int dollar = name == null ? -1 : name.indexOf('$');
                if (dollar < 0) continue;
                String outer = name.substring(0, dollar);
                if (!(outer.endsWith("IT") || outer.endsWith("Test")) || outer.endsWith("BranchLecturesDatabaseProofIT")) continue;
                String beanName = org.springframework.context.annotation.AnnotationBeanNameGenerator.INSTANCE
                        .generateBeanName(found, registry);
                if (!registry.containsBeanDefinition(beanName)) {
                    org.springframework.beans.factory.support.GenericBeanDefinition taken =
                            new org.springframework.beans.factory.support.GenericBeanDefinition();
                    taken.setBeanClassName(name);
                    taken.setFactoryMethodName("neverCreated");
                    taken.setAbstract(true);
                    taken.setLazyInit(true);
                    registry.registerBeanDefinition(beanName, taken);
                }
            }
        }
    }

    /** Reuses the commerce proof's no-jobs / local-only configuration (package-private there). */
    static class CommerceHarness implements org.springframework.context.annotation.ImportSelector {
        @Override
        public String[] selectImports(org.springframework.core.type.AnnotationMetadata metadata) {
            return new String[] { "vacademy.io.admin_core_service.features.commerce.CommerceM1DatabaseProofIT$LocalOnly" };
        }
    }

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) throws Exception {
        Class<?> c = Class.forName("vacademy.io.admin_core_service.features.commerce.CommerceM1DatabaseProofIT");
        java.lang.reflect.Method m = c.getDeclaredMethod("database", DynamicPropertyRegistry.class);
        m.setAccessible(true);
        m.invoke(null, registry);
    }

    /** Every table a content write can touch; a refused call must leave all of them identical. */
    private static final List<String> CONTENT_TABLES = List.of("slide", "chapter", "chapter_to_slides",
            "chapter_package_session_mapping", "modules", "subject", "subject_session", "subject_module_mapping",
            "module_chapter_mapping", "document_slide", "video", "video_slide_question", "quiz_slide",
            "quiz_slide_question", "question_slide", "option", "assignment_slide", "assignment_slide_question",
            "html_video_slide", "audio_slide", "assessment_slide", "scorm_slide", "rich_text_data",
            "slide_content_history", "live_session_content_links", "package", "package_session", "package_institute");

    private static final Set<String> GUARD_MESSAGES = Set.of(ContentScopeGuard.SHARED_LECTURE,
            ContentScopeGuard.BATCH_NOT_GRANTED, ContentScopeGuard.SHARED_STRUCTURE, ContentScopeGuard.COURSE_LEVEL);

    @Autowired private JdbcTemplate db;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private InstituteSettingManager instituteSettingManager;
    @Autowired private ContentScopeController scope;
    @Autowired private ChapterController chapters;
    @Autowired private ChapterService chapterService;
    @Autowired private SlideController slides;
    @Autowired private SlideService slideService;
    @Autowired private VideoSlideController videoSlides;
    @Autowired private QuizSlideController quizSlides;
    @Autowired private QuestionSlideController questionSlides;
    @Autowired private AssignmentSlideController assignmentSlides;
    @Autowired private HtmlVideoSlideController htmlVideoSlides;
    @Autowired private AssessmentSlideController assessmentSlides;
    @Autowired private AudioSlideController audioSlides;
    @Autowired private ScormController scormSlides;
    @Autowired private SlideContentHistoryController history;
    @Autowired private ModuleController modules;
    @Autowired private SubjectController subjects;
    @Autowired private DripConditionController drip;
    @Autowired private SessionController sessions;
    @Autowired private CourseController courses;
    @Autowired private TeacherCourseApprovalController teacherApproval;
    @Autowired private AdminCourseApprovalController adminApproval;
    @Autowired private LiveSessionContentLinkController liveLinks;
    @Autowired private LiveSessionContentLinkService liveLinkService;
    @Autowired private org.springframework.transaction.PlatformTransactionManager transactionManager;
    @LocalServerPort private int port;
    @Autowired
    @org.springframework.beans.factory.annotation.Qualifier("requestMappingHandlerMapping")
    private org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping handlerMapping;

    @MockBean private AuthService authService;
    @MockBean private WorkflowTriggerService workflowTriggerService;
    @MockBean private InvoiceService invoiceService;
    @MockBean private PaymentNotificatonService paymentNotificatonService;
    @MockBean private DynamicNotificationService dynamicNotificationService;
    @MockBean private AsyncEnrollmentEmailService asyncEnrollmentEmailService;
    @MockBean private MediaService mediaService;

    private final String run = UUID.randomUUID().toString().substring(0, 8);
    private final String inst = id();
    private final String course = id();
    /** The branch teacher's two batches, and another branch's batch of the same course. */
    private final String myBatch = id();
    private final String myBatch2 = id();
    private final String otherBatch = id();
    private final String liveSession = id();

    private final CustomUserDetails admin = principal("admin-" + run, "ADMIN");
    private final CustomUserDetails teacher = principal("teacher-" + run, "TEACHER");
    /** A custom role (neither ADMIN nor TEACHER) whose faculty mappings name myBatch and myBatch2. */
    private final CustomUserDetails branchTeacher = principal("branch-teacher-" + run, "BRANCH FACULTY");
    private final CustomUserDetails learner = principal("learner-" + run, "STUDENT");

    private String subject;
    private String module;
    private String sharedChapter;
    /** Slides of the shared lecture, by type, as {slideId, sourceId}. */
    private final Map<String, String[]> shared = new LinkedHashMap<>();
    private String ownChapter;
    private final List<String> outcomes = new ArrayList<>();

    // ---------------------------------------------------------------- seeding

    @BeforeAll
    void seed() {
        db.update("INSERT INTO level (id, level_name, status) VALUES ('DEFAULT', 'DEFAULT', 'ACTIVE') ON CONFLICT DO NOTHING");
        db.update("INSERT INTO session (id, session_name, status) VALUES ('DEFAULT', 'DEFAULT', 'ACTIVE') ON CONFLICT DO NOTHING");
        // Course duplication creates the INVITED batch every course has.
        db.update("INSERT INTO level (id, level_name, status) VALUES ('INVITED', 'INVITED', 'ACTIVE') ON CONFLICT DO NOTHING");
        db.update("INSERT INTO session (id, session_name, status) VALUES ('INVITED', 'INVITED', 'ACTIVE') ON CONFLICT DO NOTHING");
        db.update("INSERT INTO institutes (id, name) VALUES (?, ?)", inst, "Branch Lectures Proof " + run);
        db.update("INSERT INTO package (id, status, package_name, course_depth) VALUES (?, 'ACTIVE', ?, 5)", course,
                "Physics " + run);
        db.update("INSERT INTO package_institute (id, package_id, institute_id) VALUES (?, ?, ?)", id(), course, inst);
        for (String batch : List.of(myBatch, myBatch2, otherBatch)) {
            batch(batch);
        }
        // The branch teacher's grants, as SubOrgTeamService writes them.
        for (String batch : List.of(myBatch, myBatch2)) {
            db.update("INSERT INTO faculty_subject_package_session_mapping (id, user_id, package_session_id, name, status, "
                    + "user_type, access_type, access_id, linkage_type) "
                    + "VALUES (?, ?, ?, 'Branch Teacher', 'ACTIVE', 'ROLE', 'PACKAGE_SESSION', ?, 'SUB_ORG')",
                    id(), branchTeacher.getUserId(), batch, batch);
        }
        db.update("INSERT INTO live_session (id, institute_id, created_by_user_id, title, status, allow_play_pause, "
                + "allow_rewind, show_to_learners) VALUES (?, ?, ?, 'Class', 'LIVE', false, false, true)",
                liveSession, inst, admin.getUserId());
    }

    private void batch(String batchId) {
        db.update("INSERT INTO package_session (id, package_id, level_id, session_id, status) "
                + "VALUES (?, ?, 'DEFAULT', 'DEFAULT', 'ACTIVE')", batchId, course);
    }

    @AfterAll
    void report() {
        RequestContextHolder.resetRequestAttributes();
        outcomes.forEach(line -> System.out.println("BRANCH_LECTURES_PROOF " + line));
    }

    // ---------------------------------------------------------------- helpers

    private static String id() {
        return UUID.randomUUID().toString();
    }

    private static CustomUserDetails principal(String userId, String... authorities) {
        UserServiceDTO dto = new UserServiceDTO();
        dto.setUserId(userId);
        dto.setUsername(userId);
        dto.setFullName("Proof User");
        dto.setRootUser(false);
        dto.setAuthorities(List.of(authorities));
        return new CustomUserDetails(dto);
    }

    /** The request of {@code user} signed in to the institute: clientId header and the "user" attribute. */
    private void as(CustomUserDetails user) {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("clientId", inst);
        request.setAttribute("user", user);
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
    }

    private <T> T body(Class<T> type, String json) {
        try {
            return objectMapper.readValue(json, type);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static String q(String value) {
        return value == null ? "null" : "\"" + value + "\"";
    }

    private void setting(Boolean branchLectures) {
        as(admin);
        instituteSettingManager.saveGenericSetting(admin, inst, "CONTENT_OWNERSHIP_SETTING",
                new GenericSettingRequest("Content ownership", Map.of("branchLectures", branchLectures)));
    }

    /** A hash of every content table: equal before and after means the call wrote nothing. */
    private String fingerprint() {
        StringBuilder all = new StringBuilder();
        for (String table : CONTENT_TABLES) {
            all.append(table).append('=').append(db.queryForObject("SELECT count(*) || ':' || "
                    + "coalesce(md5(string_agg(md5(t::text), '' ORDER BY md5(t::text))), '') FROM \"" + table + "\" t",
                    String.class)).append(';');
        }
        return all.toString();
    }

    private static boolean isGuardRefusal(Throwable t) {
        return t instanceof ForbiddenException && GUARD_MESSAGES.contains(t.getMessage());
    }

    private List<String> liveBatchesOf(String chapterId) {
        return db.queryForList("SELECT package_session_id FROM chapter_package_session_mapping "
                + "WHERE chapter_id = ? AND status <> 'DELETED' ORDER BY 1", String.class, chapterId);
    }

    private String slideStatus(String slideId) {
        return db.queryForObject("SELECT status FROM slide WHERE id = ?", String.class, slideId);
    }

    // ------------------------------------------------- controller call helpers

    private String addChapter(CustomUserDetails user, String name, String... batches) {
        as(user);
        ChapterDTO dto = body(ChapterDTO.class, "{\"chapter_name\":" + q(name) + "}");
        return chapters.addChapter(dto, user, subject, module, String.join(",", batches)).getBody().getId();
    }

    private void updateChapter(CustomUserDetails user, String chapterId, String name, String... batches) {
        as(user);
        chapters.updateChapter(body(ChapterDTO.class, "{\"chapter_name\":" + q(name) + ",\"chapter_order\":7}"),
                user, chapterId, module, subject, String.join(",", batches));
    }

    private void reorderChapter(CustomUserDetails user, String chapterId, String batch, int order) {
        as(user);
        chapters.updateChapterOrder(List.of(body(UpdateChapterOrderDTO.class, "{\"chapter_id\":" + q(chapterId)
                + ",\"package_session_id\":" + q(batch) + ",\"chapter_order\":" + order + "}")), user);
    }

    private String documentJson(String slideId, String sourceId, String title, String status, boolean isNew) {
        return "{\"id\":" + q(slideId) + ",\"title\":" + q(title) + ",\"description\":\"d\",\"slide_order\":1,"
                + "\"status\":" + q(status) + ",\"new_slide\":" + isNew + ",\"notify\":false,"
                + "\"document_slide\":{\"id\":" + q(sourceId) + ",\"type\":\"DOC\",\"data\":" + q("<p>" + title + "</p>")
                + ",\"title\":" + q(title) + "}}";
    }

    private void document(CustomUserDetails user, String chapterId, String slideId, String sourceId, String title,
            String status, boolean isNew) {
        as(user);
        slides.addDocumentSlide(body(AddDocumentSlideDTO.class, documentJson(slideId, sourceId, title, status, isNew)),
                chapterId, module, subject, myBatch, inst, user);
    }

    private void legacyVideo(CustomUserDetails user, String chapterId, String slideId, String sourceId, boolean isNew) {
        as(user);
        slides.addVideoSlide(body(AddVideoSlideDTO.class, "{\"id\":" + q(slideId) + ",\"title\":\"Video\","
                + "\"description\":\"d\",\"slide_order\":2,\"status\":\"DRAFT\",\"new_slide\":" + isNew
                + ",\"notify\":false,\"video_slide\":{\"id\":" + q(sourceId) + ",\"title\":\"Video\","
                + "\"url\":\"https://youtu.be/abc\",\"source_type\":\"VIDEO\",\"video_length_in_millis\":1000}}"),
                chapterId, module, subject, myBatch, inst, user);
    }

    private SlideDTO typedBody(String slideId, String title, boolean isNew, String typeField, String typeJson) {
        return body(SlideDTO.class, "{\"id\":" + q(slideId) + ",\"title\":" + q(title) + ",\"description\":\"d\","
                + "\"status\":\"DRAFT\",\"slide_order\":3,\"new_slide\":" + isNew + ",\"" + typeField + "\":" + typeJson + "}");
    }

    /** One add-or-update call of a typed slide endpoint. */
    private void typed(CustomUserDetails user, String type, String chapterId, String slideId, String sourceId,
            boolean isNew) {
        as(user);
        String text = "{\"type\":\"HTML\",\"content\":\"text\"}";
        switch (type) {
            case "video" -> videoSlides.addOrUpdateVideoSlide(typedBody(slideId, "Video+", isNew, "video_slide",
                    "{\"id\":" + q(sourceId) + ",\"title\":\"Video+\",\"url\":\"https://youtu.be/xyz\",\"source_type\":\"VIDEO\"}"),
                    chapterId, inst, myBatch, module, subject, user);
            case "quiz" -> quizSlides.addOrUpdateQuizSlide(typedBody(slideId, "Quiz", isNew, "quiz_slide",
                    "{\"id\":" + q(sourceId) + ",\"title\":\"Quiz\",\"description\":" + text + ",\"questions\":[]}"),
                    chapterId, inst, myBatch, subject, module, user);
            case "question" -> questionSlides.addQuestionSlide(typedBody(slideId, "Question", isNew, "question_slide",
                    "{\"id\":" + q(sourceId) + ",\"question_type\":\"LONG_ANSWER\",\"question_response_type\":\"TEXT\","
                            + "\"access_level\":\"PUBLIC\",\"evaluation_type\":\"MANUAL\",\"points\":1,"
                            + "\"re_attempt_count\":1,\"default_question_time_mins\":1,\"parent_rich_text\":" + text
                            + ",\"explanation_text_data\":" + text + ",\"text_data\":" + text + ",\"options\":[]}"),
                    chapterId, inst, myBatch, module, subject, user);
            case "assignment" -> {
                SlideDTO assignment = typedBody(slideId, "Assignment", isNew, "assignment_slide", "{\"id\":"
                        + q(sourceId) + ",\"parent_rich_text\":" + text + ",\"text_data\":" + text
                        + ",\"re_attempt_count\":1,\"questions\":[]}");
                if (isNew) {
                    assignmentSlides.addAssignmentSlide(assignment, chapterId, inst, myBatch, subject, module, user);
                } else {
                    // The assignment update reads a lazy collection and has no transaction of its own; a real
                    // request has the open-session-in-view session, which this stands in for.
                    new org.springframework.transaction.support.TransactionTemplate(transactionManager)
                            .executeWithoutResult(tx -> assignmentSlides.addAssignmentSlide(assignment, chapterId,
                                    inst, myBatch, subject, module, user));
                }
            }
            case "html-video" -> htmlVideoSlides.addOrUpdateHtmlVideoSlide(typedBody(slideId, "Html video", isNew,
                    "html_video_slide", "{\"id\":" + q(sourceId) + ",\"url\":\"https://example.invalid/v\",\"video_length_in_millis\":1000}"),
                    chapterId, inst, myBatch, module, subject, user);
            case "assessment" -> assessmentSlides.addOrUpdateAssessmentSlide(typedBody(slideId, "Assessment", isNew,
                    "assessment_slide", "{\"id\":" + q(sourceId) + ",\"assessment_id\":" + q("assessment-of-" + sourceId) + "}"),
                    chapterId, inst, myBatch, subject, module, user);
            case "audio" -> audioSlides.addOrUpdateAudioSlide(typedBody(slideId, "Audio", isNew, "audio_slide",
                    "{\"id\":" + q(sourceId) + ",\"title\":\"Audio\",\"audio_file_id\":\"file-1\",\"source_type\":\"FILE\"}"),
                    chapterId, inst, myBatch, module, subject, user);
            case "audio-simple" -> audioSlides.addUpdateAudioSlide(body(AddAudioSlideDTO.class, "{\"id\":" + q(slideId)
                    + ",\"title\":\"Audio simple\",\"status\":\"DRAFT\",\"slide_order\":4,\"new_slide\":" + isNew
                    + ",\"notify\":false,\"audio_slide\":{\"id\":" + q(sourceId) + ",\"title\":\"Audio simple\","
                    + "\"audio_file_id\":\"file-2\",\"source_type\":\"FILE\"}}"),
                    chapterId, module, subject, myBatch, inst, user);
            case "scorm" -> scormSlides.addOrUpdateScormSlide(body(AddScormSlideDTO.class, "{\"id\":" + q(slideId)
                    + ",\"title\":\"Scorm\",\"status\":\"DRAFT\",\"slide_order\":5,\"new_slide\":" + isNew
                    + ",\"notify\":false,\"scorm_slide\":{\"id\":" + q(sourceId) + "}}"),
                    chapterId, inst, myBatch, module, subject, user);
            default -> throw new IllegalArgumentException(type);
        }
    }

    private static final List<String> TYPES = List.of("video", "quiz", "question", "assignment", "html-video",
            "assessment", "audio", "audio-simple", "scorm");

    private void status(CustomUserDetails user, String chapterId, String slideId, String status) {
        as(user);
        slides.updateSlideStatus(chapterId, slideId, inst, status, user);
    }

    private void reorderSlide(CustomUserDetails user, String chapterId, String slideId, int order) {
        as(user);
        slides.updateSlideOrder(List.of(body(UpdateSlideOrderDTO.class,
                "{\"slide_id\":" + q(slideId) + ",\"slide_order\":" + order + "}")), chapterId, user);
    }

    private void copySlide(CustomUserDetails user, String slideId, String fromChapter, String toChapter) {
        as(user);
        slides.copySlide(slideId, fromChapter, module, subject, myBatch, toChapter, module, subject, myBatch,
                null, null, user);
    }

    private void moveSlide(CustomUserDetails user, String slideId, String fromChapter, String toChapter) {
        as(user);
        slides.moveSlide(slideId, fromChapter, module, subject, myBatch, toChapter, module, subject, myBatch,
                null, null, user);
    }

    private void dripRule(CustomUserDetails user, String level, String levelId) {
        as(user);
        drip.saveDripSettings(body(DripConditionSettingsDTO.class, "{\"enabled\":true,\"conditions\":[{\"level\":"
                + q(level) + ",\"level_id\":" + q(levelId) + ",\"enabled\":true,\"drip_condition\":{\"after\":"
                + q(id()) + "}}]}"), user);
    }

    /** A throwaway document slide in the chapter, made by the admin; returns {slideId, sourceId}. */
    private String[] adminDocument(String chapterId) {
        String[] ids = { id(), id() };
        document(admin, chapterId, ids[0], ids[1], "Throwaway", "PUBLISHED", true);
        return ids;
    }

    /** A throwaway chapter made by the admin and linked to the given batches. */
    private String adminChapter(String... batches) {
        return addChapter(admin, "Throwaway " + id().substring(0, 6), batches);
    }

    /** The newest saved version of a content row (the history is keyed by the content row, not the slide). */
    private Long latestHistory(String sourceId) {
        List<Long> ids = db.queryForList("SELECT id FROM slide_content_history WHERE source_id = ? ORDER BY id DESC LIMIT 1",
                Long.class, sourceId);
        return ids.isEmpty() ? null : ids.get(0);
    }

    // ------------------------------------------------- the shared-content writes

    /** One write: {@code prepare} runs as the admin and is not part of what is judged; {@code act} is the call. */
    private record Write(String name, boolean mustSucceed, Supplier<Object[]> prepare,
            BiConsumer<CustomUserDetails, Object[]> act) {
    }

    private Write write(String name, BiConsumer<CustomUserDetails, Object[]> act) {
        return new Write(name, true, () -> new Object[0], act);
    }

    private Write write(String name, Supplier<Object[]> prepare, BiConsumer<CustomUserDetails, Object[]> act) {
        return new Write(name, true, prepare, act);
    }

    /** A flow with preconditions of its own (course states, other services): it must not be refused by the guard. */
    private Write lenient(String name, Supplier<Object[]> prepare, BiConsumer<CustomUserDetails, Object[]> act) {
        return new Write(name, false, prepare, act);
    }

    private static String s(Object[] context, int index) {
        return (String) context[index];
    }

    /**
     * Every write endpoint, aimed at the shared lecture (linked to another branch's batch too), at
     * a batch outside the branch teacher's grants, or at the shared subject / module / course.
     */
    private List<Write> sharedWrites() {
        List<Write> all = new ArrayList<>();

        // -- chapters
        all.add(write("chapter.add on another branch's batch", (u, c) -> addChapter(u, "Lecture X", otherBatch)));
        all.add(write("chapter.add on own + another branch's batch", (u, c) -> addChapter(u, "Lecture Y", myBatch, otherBatch)));
        all.add(write("chapter.update shared", (u, c) -> updateChapter(u, sharedChapter, "Thermodynamics L1", myBatch, myBatch2, otherBatch)));
        all.add(write("chapter.update shared, naming only own batches (would unlink nothing of the other branch, still shared)",
                () -> new Object[] { adminChapter(myBatch, otherBatch) },
                (u, c) -> updateChapter(u, s(c, 0), "Renamed by branch", myBatch)));
        all.add(write("chapter.reorder shared in own batch", (u, c) -> reorderChapter(u, sharedChapter, myBatch, 3)));
        all.add(write("chapter.delete shared from own batch", () -> new Object[] { adminChapter(myBatch, otherBatch) },
                (u, c) -> {
                    as(u);
                    chapters.deleteChapter(List.of(s(c, 0)), module, subject, myBatch, u);
                }));
        all.add(write("chapter.copy shared to own batch", () -> new Object[] { adminChapter(myBatch, otherBatch) },
                (u, c) -> {
                    as(u);
                    chapters.copyChapter(myBatch2, module, s(c, 0), false, u);
                }));
        all.add(write("chapter.move shared between own batches (service; see note on the controller)",
                () -> new Object[] { adminChapter(myBatch, otherBatch) },
                (u, c) -> {
                    as(u);
                    chapterService.moveChapter(myBatch, module, subject, myBatch2, module, subject, s(c, 0), u);
                }));

        // -- slides of the shared lecture: the two generic endpoints
        all.add(write("slide.document add", (u, c) -> document(u, sharedChapter, id(), id(), "New doc", "DRAFT", true)));
        all.add(write("slide.document update", (u, c) -> document(u, sharedChapter, shared.get("document")[0],
                shared.get("document")[1], "Edited doc " + id().substring(0, 4), "PUBLISHED", false)));
        all.add(write("slide.video(legacy) add", (u, c) -> legacyVideo(u, sharedChapter, id(), id(), true)));
        all.add(write("slide.video(legacy) update", (u, c) -> legacyVideo(u, sharedChapter, shared.get("legacy-video")[0],
                shared.get("legacy-video")[1], false)));
        // -- every typed endpoint, add and update
        for (String type : TYPES) {
            all.add(write("slide." + type + " add", (u, c) -> typed(u, type, sharedChapter, id(), id(), true)));
            all.add(write("slide." + type + " update", (u, c) -> typed(u, type, sharedChapter, shared.get(type)[0],
                    shared.get(type)[1], false)));
        }
        // -- naming an OWN chapter does not open a shared slide or a shared slide's content row
        all.add(new Write("slide.document update of a shared slide, sent with the caller's own chapter id", false,
                () -> new Object[0], (u, c) -> document(u, ownChapterOrShared(), shared.get("document")[0],
                        shared.get("document")[1], "Hijack", "PUBLISHED", false)));
        all.add(new Write("slide.quiz add in own chapter carrying a shared slide's content id", false,
                () -> new Object[0], (u, c) -> typed(u, "quiz", ownChapterOrShared(), id(), shared.get("quiz")[1], true)));

        // -- status, order, copy, move, history, assessment unlink
        for (String to : List.of("PUBLISHED", "UNSYNC", "DRAFT", "DELETED")) {
            all.add(write("slide.status " + to, () -> adminDocument(sharedChapter), (u, c) -> status(u, sharedChapter, s(c, 0), to)));
        }
        all.add(write("slide.reorder", (u, c) -> reorderSlide(u, sharedChapter, shared.get("document")[0], 9)));
        all.add(write("slide.copy into the shared lecture", (u, c) -> copySlide(u, shared.get("document")[0], sharedChapter, sharedChapter)));
        all.add(write("slide.move out of the shared lecture",
                () -> new Object[] { adminDocument(sharedChapter)[0], adminChapter(myBatch) },
                (u, c) -> moveSlide(u, s(c, 0), sharedChapter, s(c, 1))));
        all.add(write("slide.move into the shared lecture", () -> {
            String from = adminChapter(myBatch);
            return new Object[] { adminDocument(from)[0], from };
        }, (u, c) -> moveSlide(u, s(c, 0), s(c, 1), sharedChapter)));
        all.add(write("slide.history restore", () -> {
            // Two edits by the admin, so the trigger has written a version to restore.
            String[] doc = adminDocument(sharedChapter);
            document(admin, sharedChapter, doc[0], doc[1], "Throwaway v2", "DRAFT", false);
            document(admin, sharedChapter, doc[0], doc[1], "Throwaway v3", "DRAFT", false);
            Long version = latestHistory(doc[1]);
            assertNotNull(version, "the history trigger wrote no version for the slide");
            return new Object[] { doc[0], version };
        }, (u, c) -> {
            as(u);
            history.restore(s(c, 0), (Long) c[1], "DRAFT", sharedChapter, u);
        }));
        all.add(write("slide.assessment unlink (delete linked slides)", () -> {
            String[] ids = { id(), id() };
            typed(admin, "assessment", sharedChapter, ids[0], ids[1], true);
            return new Object[] { "assessment-of-" + ids[1] };
        }, (u, c) -> {
            as(u);
            assessmentSlides.deleteLinkedSlides(s(c, 0), u);
        }));

        // -- drip rules (part of the lecture)
        all.add(write("drip rule on the shared lecture", (u, c) -> dripRule(u, "chapter", sharedChapter)));
        all.add(write("drip rule on a shared slide", (u, c) -> dripRule(u, "slide", shared.get("document")[0])));

        // -- live class "add to course"
        all.add(write("live-session add to course", (u, c) -> {
            as(u);
            liveLinks.linkContent(body(LinkContentRequestDTO.class, "{\"session_id\":" + q(liveSession)
                    + ",\"source\":{\"kind\":\"UPLOAD_PDF\",\"file_id\":" + q("file-" + id()) + "},\"title\":\"Class notes\","
                    + "\"slide_status\":\"DRAFT\",\"destinations\":[{\"package_session_id\":" + q(myBatch)
                    + ",\"chapter_id\":" + q(sharedChapter) + ",\"module_id\":" + q(module) + ",\"subject_id\":"
                    + q(subject) + "}]}"), u);
        }));
        all.add(lenient("live-session rename linked slide", this::adminLiveLink, (u, c) -> {
            as(u);
            RenameContentLinkRequestDTO rename = body(RenameContentLinkRequestDTO.class, "{\"title\":\"Renamed\"}");
            liveLinks.renameLink(s(c, 0), rename, u);
        }));
        all.add(lenient("live-session remove linked slide", this::adminLiveLink, (u, c) -> {
            as(u);
            liveLinks.deleteLink(s(c, 0), u);
        }));

        // -- modules and subjects
        all.add(write("module.add", (u, c) -> {
            as(u);
            modules.addModule(subject, myBatch, body(ModuleDTO.class, "{\"module_name\":\"Unit " + id().substring(0, 4) + "\"}"), u);
        }));
        all.add(write("module.update", (u, c) -> {
            as(u);
            modules.updateModule(module, body(ModuleDTO.class, "{\"module_name\":\"Unit 1\"}"), u);
        }));
        all.add(write("module.reorder", (u, c) -> {
            as(u);
            modules.updateModuleOrder(List.of(body(UpdateModuleOrderDTO.class, "{\"subject_id\":" + q(subject)
                    + ",\"module_id\":" + q(module) + ",\"module_order\":1}")), u);
        }));
        all.add(write("module.delete", () -> {
            as(admin);
            return new Object[] { modules.addModule(subject, myBatch,
                    body(ModuleDTO.class, "{\"module_name\":\"Throwaway unit\"}"), admin).getBody().getId() };
        }, (u, c) -> {
            as(u);
            modules.addModule(List.of(s(c, 0)), subject, myBatch, u);
        }));
        all.add(write("subject.add", (u, c) -> {
            as(u);
            subjects.addSubject(body(SubjectDTO.class, "{\"subject_name\":\"Subject " + id().substring(0, 6) + "\"}"), myBatch, u);
        }));
        all.add(write("subject.update", (u, c) -> {
            as(u);
            subjects.updateSubject(body(SubjectDTO.class, "{\"subject_name\":\"Physics\"}"), subject, u);
        }));
        all.add(write("subject.reorder", (u, c) -> {
            as(u);
            subjects.updateSubjectOrder(List.of(body(UpdateSubjectOrderDTO.class, "{\"subject_id\":" + q(subject)
                    + ",\"package_session_id\":" + q(myBatch) + ",\"subject_order\":1}")), u);
        }));
        all.add(write("subject.delete", () -> {
            as(admin);
            return new Object[] { subjects.addSubject(body(SubjectDTO.class,
                    "{\"subject_name\":\"Throwaway " + id().substring(0, 6) + "\"}"), myBatch, admin).getBody().getId() };
        }, (u, c) -> {
            as(u);
            subjects.updateSubject(List.of(s(c, 0)), myBatch, u);
        }));

        // -- whole-batch and whole-course flows
        all.add(lenient("session.copy-study-material", this::freshBatch, (u, c) -> {
            as(u);
            sessions.copyStudyMaterial(myBatch, s(c, 0), u);
        }));
        all.add(lenient("course.copy-content", this::freshBatch, (u, c) -> {
            as(u);
            courses.copyCourseContent(body(CopyCourseContentRequest.class, "{\"sourcePackageSessionId\":" + q(myBatch)
                    + ",\"targetPackageSessionIds\":[" + q(s(c, 0)) + "],\"mode\":\"VALUE\"}"), u);
        }));
        all.add(lenient("course.duplicate", () -> new Object[0], (u, c) -> {
            as(u);
            courses.duplicateCourse(inst, course, null, u);
        }));
        all.add(lenient("course.restructure (dry run)", () -> new Object[0], (u, c) -> {
            as(u);
            courses.restructureCourse(inst, course, body(
                    vacademy.io.admin_core_service.features.course.dto.restructure.CourseRestructureRequestDTO.class,
                    "{\"dry_run\":true,\"target_depth\":5}"), u);
        }));
        all.add(lenient("course-approval.create-editable-copy", () -> new Object[0], (u, c) -> {
            as(u);
            teacherApproval.createEditableCopy(course, u);
        }));
        all.add(lenient("course-approval.approve", () -> new Object[0], (u, c) -> {
            as(u);
            adminApproval.approveCourse(course, "ok", u);
        }));
        return all;
    }

    /** The branch teacher's own lecture once it exists; before that (setting off) the shared one. */
    private String ownChapterOrShared() {
        return ownChapter != null ? ownChapter : sharedChapter;
    }

    private Object[] freshBatch() {
        String batch = id();
        batch(batch);
        return new Object[] { batch };
    }

    /** A slide the admin added to the shared lecture from the live class; returns the link id. */
    private Object[] adminLiveLink() {
        as(admin);
        liveLinks.linkContent(body(LinkContentRequestDTO.class, "{\"session_id\":" + q(liveSession)
                + ",\"source\":{\"kind\":\"UPLOAD_PDF\",\"file_id\":" + q("file-" + id()) + "},\"title\":\"Class notes\","
                + "\"slide_status\":\"DRAFT\",\"destinations\":[{\"package_session_id\":" + q(myBatch)
                + ",\"chapter_id\":" + q(sharedChapter) + "}]}"), admin);
        return new Object[] { db.queryForObject("SELECT id FROM live_session_content_links WHERE session_id = ? "
                + "ORDER BY created_at DESC LIMIT 1", String.class, liveSession) };
    }

    /** Runs every shared write as {@code actor}, expecting none to be refused by the guard. */
    private void expectAllowed(String phase, CustomUserDetails actor) {
        int succeeded = 0;
        int ownFailure = 0;
        for (Write w : sharedWrites()) {
            Object[] context = w.prepare().get();
            try {
                w.act().accept(actor, context);
                succeeded++;
                outcomes.add(phase + " | " + w.name() + " | OK");
            } catch (Throwable t) {
                if (isGuardRefusal(t)) {
                    fail(phase + ": '" + w.name() + "' was refused by the branch-lectures guard: " + t.getMessage());
                }
                if (w.mustSucceed()) {
                    throw new AssertionError(phase + ": '" + w.name() + "' failed: " + t, t);
                }
                ownFailure++;
                outcomes.add(phase + " | " + w.name() + " | passed the guard, then failed on its own: "
                        + t.getClass().getSimpleName() + ": " + t.getMessage());
            }
        }
        outcomes.add(phase + " | TOTAL ok=" + succeeded + " own-failure=" + ownFailure + " guard-refusals=0");
    }

    // ------------------------------------------------------------------ tests

    @Test
    @Order(1)
    void adminBuildsTheSharedCourse() {
        as(admin);
        subject = subjects.addSubject(body(SubjectDTO.class, "{\"subject_name\":\"Physics\"}"),
                String.join(",", myBatch, myBatch2, otherBatch), admin).getBody().getId();
        module = modules.addModule(subject, myBatch, body(ModuleDTO.class, "{\"module_name\":\"Unit 1\"}"), admin)
                .getBody().getId();
        sharedChapter = addChapter(admin, "Thermodynamics L1", myBatch, myBatch2, otherBatch);
        assertEquals(3, liveBatchesOf(sharedChapter).size());

        shared.put("document", new String[] { id(), id() });
        document(admin, sharedChapter, shared.get("document")[0], shared.get("document")[1], "Shared doc", "PUBLISHED", true);
        shared.put("legacy-video", new String[] { id(), id() });
        legacyVideo(admin, sharedChapter, shared.get("legacy-video")[0], shared.get("legacy-video")[1], true);
        for (String type : TYPES) {
            String[] ids = { id(), id() };
            typed(admin, type, sharedChapter, ids[0], ids[1], true);
            // The services generate their own ids for some content rows: read back what was stored.
            String storedSource = db.queryForObject("SELECT source_id FROM slide WHERE id = ?", String.class, ids[0]);
            shared.put(type, new String[] { ids[0], storedSource });
        }
        assertEquals(TYPES.size() + 2, db.queryForObject(
                "SELECT count(*) FROM chapter_to_slides WHERE chapter_id = ?", Integer.class, sharedChapter));
    }

    @Test
    @Order(2)
    void settingAbsent_branchTeacherWritesSharedContentExactlyAsOnMain() {
        JsonNode me = me(branchTeacher);
        assertFalse(me.get("enabled").asBoolean());
        assertFalse(me.get("restricted").asBoolean());
        assertEquals(0, me.get("batch_ids").size());
        expectAllowed("SETTING ABSENT / branch teacher", branchTeacher);
    }

    @Test
    @Order(3)
    void settingOn_readHelper() {
        setting(true);

        // The grants are whatever the faculty mappings say now (copying a batch's content, done above
        // with the setting off, also copies its faculty mappings onto the new batch).
        List<String> granted = db.queryForList("SELECT DISTINCT access_id FROM faculty_subject_package_session_mapping "
                + "WHERE user_id = ? AND status = 'ACTIVE' ORDER BY 1", String.class, branchTeacher.getUserId());
        assertTrue(granted.containsAll(List.of(myBatch, myBatch2)));
        assertFalse(granted.contains(otherBatch));
        JsonNode mine = me(branchTeacher);
        assertEquals("{\"enabled\":true,\"restricted\":true,\"batch_ids\":" + objectMapper.valueToTree(granted) + "}",
                mine.toString());
        outcomes.add("READ HELPER branch teacher: " + mine);
        for (CustomUserDetails staff : List.of(admin, teacher)) {
            assertEquals("{\"enabled\":true,\"restricted\":false,\"batch_ids\":[]}", me(staff).toString());
        }
        outcomes.add("READ HELPER admin: " + me(admin));

        // Staff only, and only of the institute the caller is signed in to.
        as(learner);
        assertThrows(RuntimeException.class, () -> scope.me(inst, learner));
        MockHttpServletRequest elsewhere = new MockHttpServletRequest();
        elsewhere.addHeader("clientId", id());
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(elsewhere));
        assertThrows(RuntimeException.class, () -> scope.me(inst, admin));

        // The route is registered, and without a token it is not served.
        assertTrue(handlerMapping.getHandlerMethods().keySet().stream()
                .anyMatch(info -> info.toString().contains("/admin-core-service/content-scope/v1/me")));
        try {
            HttpResponse<String> anonymous = HttpClient.newHttpClient().send(HttpRequest.newBuilder(URI.create(
                    "http://127.0.0.1:" + port + "/admin-core-service/content-scope/v1/me?instituteId=" + inst)).GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            assertTrue(anonymous.statusCode() == 401 || anonymous.statusCode() == 403,
                    "unauthenticated status " + anonymous.statusCode());
            outcomes.add("READ HELPER without a token: HTTP " + anonymous.statusCode());
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private JsonNode me(CustomUserDetails user) {
        as(user);
        return objectMapper.valueToTree(scope.me(inst, user).getBody());
    }

    @Test
    @Order(4)
    void settingOn_branchTeacherOwnsTheirOwnLectures() {
        // Create: own batch, and "all my batches".
        ownChapter = addChapter(branchTeacher, "Branch revision", myBatch);
        assertEquals(List.of(myBatch), liveBatchesOf(ownChapter));
        String ownBoth = addChapter(branchTeacher, "Branch doubts", myBatch, myBatch2);
        assertEquals(2, liveBatchesOf(ownBoth).size());

        // Slides in the own lecture: add, edit, publish, reorder, copy, move, restore, delete.
        String[] doc = { id(), id() };
        document(branchTeacher, ownChapter, doc[0], doc[1], "My notes", "DRAFT", true);
        document(branchTeacher, ownChapter, doc[0], doc[1], "My notes v2", "DRAFT", false);
        assertEquals("My notes v2", db.queryForObject("SELECT title FROM slide WHERE id = ?", String.class, doc[0]));
        status(branchTeacher, ownChapter, doc[0], "PUBLISHED");
        assertEquals("PUBLISHED", slideStatus(doc[0]));
        status(branchTeacher, ownChapter, doc[0], "UNSYNC");
        document(branchTeacher, ownChapter, doc[0], doc[1], "My notes v3", "PUBLISHED", false);
        assertEquals("PUBLISHED", slideStatus(doc[0]));

        String[] video = { id(), id() };
        legacyVideo(branchTeacher, ownChapter, video[0], video[1], true);
        legacyVideo(branchTeacher, ownChapter, video[0], video[1], false);
        for (String type : TYPES) {
            String[] ids = { id(), id() };
            typed(branchTeacher, type, ownChapter, ids[0], ids[1], true);
            String storedSource = db.queryForObject("SELECT source_id FROM slide WHERE id = ?", String.class, ids[0]);
            typed(branchTeacher, type, ownChapter, ids[0], storedSource, false);
        }
        int placed = db.queryForObject("SELECT count(*) FROM chapter_to_slides WHERE chapter_id = ?", Integer.class, ownChapter);
        assertEquals(TYPES.size() + 2, placed);

        reorderSlide(branchTeacher, ownChapter, doc[0], 5);
        assertEquals(5, db.queryForObject("SELECT slide_order FROM chapter_to_slides WHERE chapter_id = ? AND slide_id = ?",
                Integer.class, ownChapter, doc[0]));

        // Copy a head-office slide INTO the own lecture: allowed, and it is a separate slide.
        copySlide(branchTeacher, shared.get("document")[0], sharedChapter, ownChapter);
        assertEquals(placed + 1, db.queryForObject("SELECT count(*) FROM chapter_to_slides WHERE chapter_id = ?",
                Integer.class, ownChapter));
        copySlide(branchTeacher, doc[0], ownChapter, ownBoth);
        moveSlide(branchTeacher, video[0], ownChapter, ownBoth);
        assertEquals("DELETED", db.queryForObject("SELECT status FROM chapter_to_slides WHERE chapter_id = ? AND slide_id = ?",
                String.class, ownChapter, video[0]));

        Long version = latestHistory(doc[1]);
        assertNotNull(version);
        as(branchTeacher);
        history.restore(doc[0], version, "DRAFT", ownChapter, branchTeacher);
        dripRule(branchTeacher, "chapter", ownChapter);
        dripRule(branchTeacher, "slide", doc[0]);
        as(branchTeacher);
        liveLinks.linkContent(body(LinkContentRequestDTO.class, "{\"session_id\":" + q(liveSession)
                + ",\"source\":{\"kind\":\"UPLOAD_PDF\",\"file_id\":\"file-own\"},\"title\":\"Class notes\","
                + "\"slide_status\":\"DRAFT\",\"destinations\":[{\"package_session_id\":" + q(myBatch)
                + ",\"chapter_id\":" + q(ownChapter) + "}]}"), branchTeacher);

        String[] toDelete = { id(), id() };
        document(branchTeacher, ownChapter, toDelete[0], toDelete[1], "Scrap", "DRAFT", true);
        status(branchTeacher, ownChapter, toDelete[0], "DELETED");
        assertEquals("DELETED", slideStatus(toDelete[0]));

        // The own lecture itself: rename, reorder, share with the other own batch, unshare, delete.
        updateChapter(branchTeacher, ownChapter, "Branch revision (renamed)", myBatch);
        assertEquals("Branch revision (renamed)", db.queryForObject("SELECT chapter_name FROM chapter WHERE id = ?",
                String.class, ownChapter));
        reorderChapter(branchTeacher, ownChapter, myBatch, 2);
        as(branchTeacher);
        chapters.copyChapter(myBatch2, module, ownChapter, false, branchTeacher);
        assertEquals(2, liveBatchesOf(ownChapter).size());
        updateChapter(branchTeacher, ownChapter, "Branch revision (renamed)", myBatch);
        assertEquals(List.of(myBatch), liveBatchesOf(ownChapter));
        as(branchTeacher);
        chapterService.moveChapter(myBatch, module, subject, myBatch2, module, subject, ownBoth, branchTeacher);
        as(branchTeacher);
        chapters.deleteChapter(List.of(ownBoth), module, subject, myBatch2, branchTeacher);
        assertEquals(List.of(), liveBatchesOf(ownBoth));
        // Deleted everywhere, it is still the teacher's own: bringing it back onto an own batch is allowed.
        updateChapter(branchTeacher, ownBoth, "Branch doubts", myBatch);

        // ...but an own lecture can never be linked to another branch's batch, by any route.
        String before = fingerprint();
        assertRefused(ContentScopeGuard.BATCH_NOT_GRANTED,
                () -> updateChapter(branchTeacher, ownChapter, "Leak", myBatch, otherBatch));
        assertRefused(ContentScopeGuard.BATCH_NOT_GRANTED, () -> {
            as(branchTeacher);
            chapters.copyChapter(otherBatch, module, ownChapter, false, branchTeacher);
        });
        assertRefused(ContentScopeGuard.BATCH_NOT_GRANTED, () -> {
            as(branchTeacher);
            chapterService.moveChapter(myBatch, module, subject, otherBatch, module, subject, ownChapter, branchTeacher);
        });
        assertRefused(ContentScopeGuard.BATCH_NOT_GRANTED, () -> reorderChapter(branchTeacher, ownChapter, otherBatch, 1));
        assertEquals(before, fingerprint());
        outcomes.add("SETTING ON / branch teacher | own lecture: create, slides of every type, publish, reorder, copy, move, "
                + "restore, drip, live-class material, delete, rename, re-link within own batches | OK");
    }

    private void assertRefused(String message, Runnable call) {
        ForbiddenException refused = assertThrows(ForbiddenException.class, call::run);
        assertEquals(message, refused.getMessage());
    }

    @Test
    @Order(5)
    void settingOn_branchTeacherIsRefusedOnSharedContentAndNothingIsWritten() {
        int refusedCount = 0;
        for (Write w : sharedWrites()) {
            Object[] context = w.prepare().get();
            String before = fingerprint();
            ForbiddenException refused = assertThrows(ForbiddenException.class,
                    () -> w.act().accept(branchTeacher, context), w.name());
            assertTrue(GUARD_MESSAGES.contains(refused.getMessage()), w.name() + ": " + refused.getMessage());
            assertEquals(before, fingerprint(), w.name() + " wrote something although it was refused");
            outcomes.add("SETTING ON / branch teacher | " + w.name() + " | 403 \"" + refused.getMessage()
                    + "\" | content tables unchanged");
            refusedCount++;
        }
        outcomes.add("SETTING ON / branch teacher | TOTAL refused=" + refusedCount + " of " + refusedCount);
        // The shared lecture is still linked to all three batches and still has its slides.
        assertEquals(3, liveBatchesOf(sharedChapter).size());
    }

    @Test
    @Order(6)
    void settingOn_adminAndTeacherDoAllOfItAsToday() {
        expectAllowed("SETTING ON / ADMIN", admin);
        expectAllowed("SETTING ON / TEACHER", teacher);
    }

    @Test
    @Order(7)
    void settingOn_callsWithNoEndUserAreNotChecked() {
        // What a scheduled job or a provider callback does: the same services, no principal.
        RequestContextHolder.resetRequestAttributes();
        String[] doc = adminDocumentWithoutRequest();
        slideService.updateSlideStatus(inst, sharedChapter, doc[0], "DRAFT", null);
        assertEquals("DRAFT", slideStatus(doc[0]));
        // Recording auto-link: the overload that takes the session creator's id, not a principal.
        int before = db.queryForObject("SELECT count(*) FROM chapter_to_slides WHERE chapter_id = ?", Integer.class, sharedChapter);
        liveLinkService.linkContent(body(LinkContentRequestDTO.class, "{\"session_id\":" + q(liveSession)
                + ",\"source\":{\"kind\":\"UPLOAD_PDF\",\"file_id\":\"file-auto\"},\"title\":\"Auto\","
                + "\"slide_status\":\"DRAFT\",\"destinations\":[{\"package_session_id\":" + q(myBatch)
                + ",\"chapter_id\":" + q(sharedChapter) + "}]}"), branchTeacher.getUserId());
        assertEquals(before + 1, db.queryForObject("SELECT count(*) FROM chapter_to_slides WHERE chapter_id = ?",
                Integer.class, sharedChapter));
        outcomes.add("SETTING ON / no end user | slide status change and recording auto-link on the shared lecture | OK");
    }

    private String[] adminDocumentWithoutRequest() {
        String[] ids = adminDocument(sharedChapter);
        RequestContextHolder.resetRequestAttributes();
        return ids;
    }

    @Test
    @Order(8)
    void settingSwitchedOffAgain_branchTeacherIsUnrestrictedAgain() {
        setting(false);
        assertEquals("{\"enabled\":false,\"restricted\":false,\"batch_ids\":[]}", me(branchTeacher).toString());
        expectAllowed("SETTING OFF AGAIN / branch teacher", branchTeacher);
        assertNotEquals(null, sharedChapter);
    }
}
