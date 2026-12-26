package vacademy.io.admin_core_service.features.class_notes;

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
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import vacademy.io.admin_core_service.AdminCoreServiceApplication;
import vacademy.io.admin_core_service.features.auth_service.service.AsyncEnrollmentEmailService;
import vacademy.io.admin_core_service.features.auth_service.service.AuthService;
import vacademy.io.admin_core_service.features.class_notes.controller.ClassNotesLearnerController;
import vacademy.io.admin_core_service.features.class_notes.controller.ClassNotesStaffController;
import vacademy.io.admin_core_service.features.class_notes.dto.ClassLogEntryDTO;
import vacademy.io.admin_core_service.features.class_notes.dto.ClassRecordDTO;
import vacademy.io.admin_core_service.features.class_notes.dto.InkRequestDTO;
import vacademy.io.admin_core_service.features.class_notes.dto.LearnerClassRecordDTO;
import vacademy.io.admin_core_service.features.class_notes.dto.ShareRequestDTO;
import vacademy.io.admin_core_service.features.class_notes.dto.SittingProgressRequestDTO;
import vacademy.io.admin_core_service.features.class_notes.dto.StartSittingRequestDTO;
import vacademy.io.admin_core_service.features.institute.dto.settings.GenericSettingRequest;
import vacademy.io.admin_core_service.features.institute.manager.InstituteSettingManager;
import vacademy.io.admin_core_service.features.invoice.service.InvoiceService;
import vacademy.io.admin_core_service.features.media_service.service.MediaService;
import vacademy.io.admin_core_service.features.notification.service.DynamicNotificationService;
import vacademy.io.admin_core_service.features.notification_service.service.PaymentNotificatonService;
import vacademy.io.admin_core_service.features.workflow.service.WorkflowTriggerService;
import vacademy.io.common.auth.dto.UserServiceDTO;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.exceptions.ForbiddenException;
import vacademy.io.common.exceptions.VacademyException;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Database-backed proof of class notes (Teach mode): the real Spring context on a local Postgres
 * whose schema came from the real Flyway chain, through the staff and learner controllers and the
 * real access guard. Rows the guards read (institute, package, batches, slide, faculty mappings,
 * learner memberships) are seeded with SQL; everything else goes through the controllers.
 *
 * <p>Skipped unless {@code COMMERCE_IT_PG_URL} names a database on this machine (same pattern and
 * launch command as CommerceM1DatabaseProofIT); nothing leaves the machine. The tests run
 * in order and build on each other. It writes rows and leaves them there.
 */
@SpringBootTest(classes = AdminCoreServiceApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(ClassNotesDatabaseProofIT.CommerceHarness.class)
@org.springframework.test.context.ContextConfiguration(initializers = ClassNotesDatabaseProofIT.NoOtherProofConfigs.class)
@EnabledIfEnvironmentVariable(named = "COMMERCE_IT_PG_URL", matches = "jdbc:postgresql://(127\\.0\\.0\\.1|localhost)[:/].*")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class ClassNotesDatabaseProofIT {

    /**
     * Other proofs nest their own @Configuration (LearnerHomeDatabaseProofIT.Config declares a second
     * dataSource). The application scans vacademy.io twice: @SpringBootApplication, and
     * SharedConfigurationReference's plain @ComponentScan, which has no exclude filter, so a
     * TypeExcludeFilter cannot keep them out. The scanner skips a class whose bean name already holds
     * a definition of that class that did not come from a scan, so each such name is taken here
     * before the context refreshes. The commerce harness below is imported explicitly.
     */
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
                if (!(outer.endsWith("IT") || outer.endsWith("Test")) || outer.endsWith("ClassNotesDatabaseProofIT")) continue;
                String beanName = org.springframework.context.annotation.AnnotationBeanNameGenerator.INSTANCE
                        .generateBeanName(found, registry);
                if (!registry.containsBeanDefinition(beanName)) {
                    // Same class name, so the scanner takes it as the class already registered; abstract
                    // with a factory method name, so it is neither created nor read as a configuration class.
                    org.springframework.beans.factory.support.GenericBeanDefinition taken =
                            new org.springframework.beans.factory.support.GenericBeanDefinition();
                    taken.setBeanClassName(name);
                    taken.setFactoryMethodName("neverCreated");
                    taken.setAbstract(true);
                    taken.setLazyInit(true);
                    registry.registerBeanDefinition(beanName, taken);
                    System.out.println("CLASS_NOTES_PROOF_KEPT_OUT " + name);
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

    /** The commerce proof's property pinning: the local datasource, every outside URL closed, jobs off. */
    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) throws Exception {
        Class<?> c = Class.forName("vacademy.io.admin_core_service.features.commerce.CommerceM1DatabaseProofIT");
        java.lang.reflect.Method m = c.getDeclaredMethod("database", DynamicPropertyRegistry.class);
        m.setAccessible(true);
        m.invoke(null, registry);
    }

    @Autowired private JdbcTemplate db;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private ClassNotesStaffController staff;
    @Autowired private ClassNotesLearnerController learner;
    @Autowired private InstituteSettingManager instituteSettingManager;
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
    
    private static final String INK_A0 = "{\"v\":1,\"strokes\":[{\"t\":\"pen\",\"c\":\"#ff0000\",\"w\":0.004,\"p\":[0.1,0.1,0.2,0.2]}]}";
    private static final String INK_A0_AGAIN = "{\"v\":1,\"strokes\":[{\"t\":\"pen\",\"c\":\"#ff0000\",\"w\":0.004,\"p\":[0.1,0.1,0.2,0.2]},"
            + "{\"t\":\"hl\",\"c\":\"#ffff00\",\"w\":0.02,\"p\":[0.3,0.3,0.4,0.4]}]}";
    private static final String INK_A19 = "{\"v\":1,\"strokes\":[{\"t\":\"hl\",\"c\":\"#00ff00\",\"w\":0.02,\"p\":[0.5,0.5,0.6,0.6]}]}";
    private static final String INK_B3 = "{\"v\":1,\"strokes\":[{\"t\":\"pen\",\"c\":\"#0000ff\",\"w\":0.004,\"p\":[0.7,0.7,0.8,0.8]}]}";

    private final String run = UUID.randomUUID().toString().substring(0, 8);
    private final String inst = UUID.randomUUID().toString();
    private final String otherInst = UUID.randomUUID().toString();
    private final String autoShareInst = UUID.randomUUID().toString();
    private final String subOrg = UUID.randomUUID().toString();
    private final String batch1 = UUID.randomUUID().toString();
    private final String batch2 = UUID.randomUUID().toString();
    private final String otherBatch = UUID.randomUUID().toString();
    private final String autoShareBatch = UUID.randomUUID().toString();
    private final String lecture = UUID.randomUUID().toString();
    private final String lecture2 = UUID.randomUUID().toString();
    private final String branchLecture = UUID.randomUUID().toString();
    private final String chapter = UUID.randomUUID().toString();

    private final CustomUserDetails teacherA = principal("teacher-a-" + run, "TEACHER");
    private final CustomUserDetails teacherB = principal("teacher-b-" + run, "TEACHER");
    /** A custom role (neither ADMIN nor TEACHER) whose only faculty mapping is batch 1 of a sub-org. */
    private final CustomUserDetails branchTeacher = principal("branch-teacher-" + run, "BRANCH FACULTY");
    private final CustomUserDetails otherAdmin = principal("other-admin-" + run, "ADMIN");
    private final CustomUserDetails learner1 = principal("learner-1-" + run, "STUDENT");
    private final CustomUserDetails learner2 = principal("learner-2-" + run, "STUDENT");
    private final CustomUserDetails expiredLearner = principal("learner-old-" + run, "STUDENT");
    private final CustomUserDetails stranger = principal("stranger-" + run, "STUDENT");

    private String recordA;
    private String recordB;
    private String firstSittingA;
    private String secondSittingA;

    // ---------------------------------------------------------------- seeding

    @BeforeAll
    void seed() {
        db.update("INSERT INTO level (id, level_name, status) VALUES ('DEFAULT', 'DEFAULT', 'ACTIVE') ON CONFLICT DO NOTHING");
        db.update("INSERT INTO session (id, session_name, status) VALUES ('DEFAULT', 'DEFAULT', 'ACTIVE') ON CONFLICT DO NOTHING");
        for (String id : List.of(inst, otherInst, autoShareInst, subOrg)) {
            db.update("INSERT INTO institutes (id, name) VALUES (?, ?)", id, "Class Notes Proof " + id.substring(0, 8));
        }
        batches(inst, batch1, batch2);
        batches(otherInst, otherBatch);
        batches(autoShareInst, autoShareBatch);
        slide(lecture, "Thermodynamics L1");
        slide(lecture2, "Thermodynamics L2");
        slide(branchLecture, "Branch lecture");

        // The branch teacher's grant, as SubOrgTeamService writes it.
        db.update("INSERT INTO faculty_subject_package_session_mapping (id, user_id, package_session_id, name, status, "
                        + "user_type, access_type, access_id, linkage_type, suborg_id) "
                        + "VALUES (?, ?, ?, 'Branch Teacher', 'ACTIVE', 'ROLE', 'PACKAGE_SESSION', ?, 'SUB_ORG', ?)",
                UUID.randomUUID().toString(), branchTeacher.getUserId(), batch1, batch1, subOrg);

        enrol(learner1, batch1, "ACTIVE");
        enrol(learner2, batch2, "ACTIVE");
        enrol(expiredLearner, batch1, "INACTIVE");
    }

    /** One package of {@code institute} with the given batches. */
    private void batches(String institute, String... batchIds) {
        String pkg = UUID.randomUUID().toString();
        db.update("INSERT INTO package (id, status, package_name) VALUES (?, 'ACTIVE', ?)", pkg, "Physics " + run);
        db.update("INSERT INTO package_institute (id, package_id, institute_id) VALUES (?, ?, ?)",
                UUID.randomUUID().toString(), pkg, institute);
        for (String batch : batchIds) {
            db.update("INSERT INTO package_session (id, package_id, level_id, session_id, status) "
                    + "VALUES (?, ?, 'DEFAULT', 'DEFAULT', 'ACTIVE')", batch, pkg);
        }
    }

    private void slide(String id, String title) {
        db.update("INSERT INTO slide (id, source_id, source_type, title, status) VALUES (?, ?, 'DOCUMENT', ?, 'PUBLISHED')",
                id, UUID.randomUUID().toString(), title);
    }

    private void enrol(CustomUserDetails user, String batch, String status) {
        db.update("INSERT INTO student_session_institute_group_mapping (id, user_id, package_session_id, institute_id, "
                        + "status, type, enrolled_date) VALUES (?, ?, ?, ?, ?, 'PACKAGE_SESSION', now())",
                UUID.randomUUID().toString(), user.getUserId(), batch, inst, status);
    }

    @AfterAll
    void clearRequest() {
        RequestContextHolder.resetRequestAttributes();
    }

    // ---------------------------------------------------------------- helpers

    private static CustomUserDetails principal(String userId, String... authorities) {
        UserServiceDTO dto = new UserServiceDTO();
        dto.setUserId(userId);
        dto.setUsername(userId);
        dto.setFullName("Proof User");
        dto.setRootUser(false);
        dto.setAuthorities(List.of(authorities));
        return new CustomUserDetails(dto);
    }

    /** The clientId header of the caller's token: the institute the authorities were minted for. */
    private static void as(String instituteId) {
        MockHttpServletRequest request = new MockHttpServletRequest();
        if (instituteId != null) {
            request.addHeader("clientId", instituteId);
        }
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
    }

    /** Request bodies are read from the JSON the frontends send, with the application's mapper. */
    private <T> T body(Class<T> type, String json) {
        try {
            return objectMapper.readValue(json, type);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private JsonNode json(Object value) {
        try {
            return objectMapper.readTree(objectMapper.writeValueAsString(value));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static Set<String> keys(JsonNode node) {
        Set<String> names = new TreeSet<>();
        for (Iterator<String> it = node.fieldNames(); it.hasNext();) {
            names.add(it.next());
        }
        return names;
    }

    private static String quote(String value) {
        return value == null ? "null" : "\"" + value + "\"";
    }

    private ClassRecordDTO start(CustomUserDetails user, String clientInstitute, String institute, String batch,
            String slideId, String chapterId, Integer totalSlides) {
        as(clientInstitute);
        StartSittingRequestDTO request = body(StartSittingRequestDTO.class, "{\"institute_id\":" + quote(institute)
                + ",\"package_session_id\":" + quote(batch) + ",\"slide_id\":" + quote(slideId)
                + ",\"chapter_id\":" + quote(chapterId) + ",\"total_slides\":" + totalSlides + "}");
        ResponseEntity<ClassRecordDTO> response = staff.startSitting(request, user);
        assertEquals(HttpStatus.OK, response.getStatusCode());
        return response.getBody();
    }

    private void progress(CustomUserDetails user, String clientInstitute, String sittingId, int index, int slideNo) {
        as(clientInstitute);
        ResponseEntity<Void> response = staff.progress(sittingId, body(SittingProgressRequestDTO.class,
                "{\"position_index\":" + index + ",\"position_slide\":" + slideNo + "}"), user);
        assertEquals(HttpStatus.NO_CONTENT, response.getStatusCode());
    }

    private void ink(CustomUserDetails user, String clientInstitute, String recordId, int pageKey, String strokes) {
        as(clientInstitute);
        InkRequestDTO request = body(InkRequestDTO.class,
                objectMapper.createObjectNode().put("strokes_json", strokes).toString());
        assertEquals(HttpStatus.NO_CONTENT, staff.ink(recordId, pageKey, request, user).getStatusCode());
    }

    private void share(CustomUserDetails user, String clientInstitute, String recordId, boolean shared) {
        as(clientInstitute);
        assertEquals(HttpStatus.NO_CONTENT, staff.share(recordId,
                body(ShareRequestDTO.class, "{\"shared\":" + shared + "}"), user).getStatusCode());
    }

    private Object staffRecord(CustomUserDetails user, String clientInstitute, String institute, String batch, String slideId) {
        as(clientInstitute);
        ResponseEntity<Object> response = staff.record(institute, batch, slideId, user);
        assertEquals(HttpStatus.OK, response.getStatusCode());
        return response.getBody();
    }

    private List<ClassLogEntryDTO> log(CustomUserDetails user, String clientInstitute, String institute, String batch) {
        as(clientInstitute);
        return staff.log(institute, batch, user).getBody();
    }

    private LearnerClassRecordDTO learnerRecord(CustomUserDetails user, String batch, String slideId) {
        as(inst);
        ResponseEntity<LearnerClassRecordDTO> response = learner.record(batch, slideId, user);
        assertEquals(HttpStatus.OK, response.getStatusCode());
        return response.getBody();
    }

    private void assertUnavailable(LearnerClassRecordDTO dto) {
        assertFalse(dto.isAvailable());
        assertEquals("{\"available\":false}", json(dto).toString());
    }

    private Map<String, Object> recordRow(String recordId) {
        return db.queryForMap("SELECT * FROM class_record WHERE id = ?", recordId);
    }

    private List<Map<String, Object>> inkRows(String recordId) {
        return db.queryForList("SELECT page_key, strokes_json, updated_by FROM class_record_ink WHERE record_id = ? "
                + "ORDER BY page_key", recordId);
    }

    private long count(String sql, Object... args) {
        return db.queryForObject(sql, Long.class, args);
    }

    // ------------------------------------------------------------------ proof

    @Test
    @Order(1)
    void theMigrationCreatedTheThreeTables() {
        assertEquals("778", db.queryForObject("SELECT version FROM flyway_schema_history WHERE script = "
                + "'V778__Class_notes.sql' AND success", String.class));
        assertEquals(0L, count("SELECT count(*) FROM flyway_schema_history WHERE NOT success"));
        for (String table : List.of("class_record", "class_record_ink", "class_record_sitting")) {
            assertEquals(1L, count("SELECT count(*) FROM information_schema.tables WHERE table_name = ?", table), table);
        }
    }

    @Test
    @Order(2)
    void aTeacherStartsProgressesWritesAndResumes() {
        // Nothing yet: the record route answers exactly {"exists": false}.
        assertEquals("{\"exists\":false}", json(staffRecord(teacherA, inst, inst, batch1, lecture)).toString());

        ClassRecordDTO started = start(teacherA, inst, inst, batch1, lecture, chapter, 40);
        recordA = started.getId();
        firstSittingA = started.getSittingId();
        assertNotNull(recordA);
        assertNotNull(firstSittingA);
        assertTrue(started.isExists());
        assertEquals(0, started.getPositionIndex());
        assertEquals(0, started.getPositionSlide());
        assertEquals(0, started.getMaxSlideReached());
        assertEquals(40, started.getTotalSlides());
        assertEquals(chapter, started.getChapterId());
        assertNull(started.getSubOrgId());
        assertFalse(started.isSharedWithLearners());
        assertNull(started.getLastTaughtAt());
        assertEquals(List.of(), started.getInk());
        assertEquals(1, started.getSittings().size());
        assertEquals(firstSittingA, started.getSittings().get(0).getId());

        Map<String, Object> row = recordRow(recordA);
        assertEquals(inst, row.get("institute_id"));
        assertEquals(batch1, row.get("package_session_id"));
        assertEquals(lecture, row.get("slide_id"));
        assertEquals(0, row.get("position_index"));
        assertEquals(0, row.get("position_slide"));
        assertEquals(false, row.get("shared_with_learners"));
        assertNull(row.get("sub_org_id"));
        assertNotNull(row.get("created_at"));

        progress(teacherA, inst, firstSittingA, 7, 5);
        progress(teacherA, inst, firstSittingA, 57, 19);
        row = recordRow(recordA);
        assertEquals(57, row.get("position_index"));
        assertEquals(19, row.get("position_slide"));
        assertEquals(19, row.get("max_slide_reached"));
        assertEquals(teacherA.getUserId(), row.get("last_teacher_user_id"));
        assertNotNull(row.get("last_taught_at"));
        Map<String, Object> sitting = db.queryForMap("SELECT * FROM class_record_sitting WHERE id = ?", firstSittingA);
        assertEquals(0, sitting.get("from_slide"));
        assertEquals(19, sitting.get("to_slide"));
        assertEquals(teacherA.getUserId(), sitting.get("teacher_user_id"));
        assertNotNull(sitting.get("ended_at"));

        ink(teacherA, inst, recordA, 0, INK_A0);
        ink(teacherA, inst, recordA, 19, INK_A19);
        // Saving a slide again replaces its strokes; still one row for that slide.
        ink(teacherA, inst, recordA, 0, INK_A0_AGAIN);
        List<Map<String, Object>> stored = inkRows(recordA);
        assertEquals(2, stored.size());
        assertEquals(0, stored.get(0).get("page_key"));
        assertEquals(INK_A0_AGAIN, stored.get(0).get("strokes_json"));
        assertEquals(19, stored.get(1).get("page_key"));
        assertEquals(INK_A19, stored.get(1).get("strokes_json"));
        assertEquals(teacherA.getUserId(), stored.get(0).get("updated_by"));

        // Going back does not lower "covered up to".
        progress(teacherA, inst, firstSittingA, 57, 19);

        // Teach again: the same record, where the class stopped, with the ink.
        ClassRecordDTO resumed = start(teacherA, inst, inst, batch1, lecture, chapter, 40);
        secondSittingA = resumed.getSittingId();
        assertEquals(recordA, resumed.getId());
        assertNotEquals(firstSittingA, secondSittingA);
        assertEquals(57, resumed.getPositionIndex());
        assertEquals(19, resumed.getPositionSlide());
        assertEquals(19, resumed.getMaxSlideReached());
        assertNotNull(resumed.getLastTaughtAt());
        assertEquals(2, resumed.getInk().size());
        assertEquals(0, resumed.getInk().get(0).getPageKey());
        assertEquals(INK_A0_AGAIN, resumed.getInk().get(0).getStrokesJson());
        assertEquals(19, resumed.getInk().get(1).getPageKey());
        assertEquals(INK_A19, resumed.getInk().get(1).getStrokesJson());
        assertEquals(2, resumed.getSittings().size());
        assertEquals(secondSittingA, resumed.getSittings().get(0).getId(), "newest sitting first");
        assertEquals(19, resumed.getSittings().get(0).getFromSlide());

        assertEquals(1L, count("SELECT count(*) FROM class_record WHERE package_session_id = ? AND slide_id = ?", batch1, lecture));
        assertEquals(2L, count("SELECT count(*) FROM class_record_sitting WHERE record_id = ?", recordA));
        assertEquals(19, db.queryForObject("SELECT from_slide FROM class_record_sitting WHERE id = ?", Integer.class, secondSittingA));

        // Stepping back in the second sitting moves the position, not the furthest slide reached.
        progress(teacherA, inst, secondSittingA, 30, 10);
        row = recordRow(recordA);
        assertEquals(30, row.get("position_index"));
        assertEquals(10, row.get("position_slide"));
        assertEquals(19, row.get("max_slide_reached"));
        assertEquals(19, db.queryForObject("SELECT to_slide FROM class_record_sitting WHERE id = ?", Integer.class, secondSittingA));
        progress(teacherA, inst, secondSittingA, 57, 19);

        // The record route returns the same thing without opening a sitting.
        ClassRecordDTO read = (ClassRecordDTO) staffRecord(teacherA, inst, inst, batch1, lecture);
        assertEquals(recordA, read.getId());
        assertNull(read.getSittingId());
        assertEquals(19, read.getPositionSlide());
        assertEquals(2L, count("SELECT count(*) FROM class_record_sitting WHERE record_id = ?", recordA));
    }

    @Test
    @Order(3)
    void theSameLectureInAnotherBatchIsASeparateRecord() {
        Map<String, Object> batch1Before = recordRow(recordA);
        List<Map<String, Object>> batch1InkBefore = inkRows(recordA);

        ClassRecordDTO started = start(teacherB, inst, inst, batch2, lecture, chapter, 40);
        recordB = started.getId();
        assertNotEquals(recordA, recordB);
        assertEquals(batch2, started.getPackageSessionId());
        assertEquals(0, started.getPositionIndex());
        assertEquals(0, started.getPositionSlide());
        assertEquals(0, started.getMaxSlideReached());
        assertEquals(List.of(), started.getInk());
        assertEquals(1, started.getSittings().size());

        progress(teacherB, inst, started.getSittingId(), 9, 3);
        ink(teacherB, inst, recordB, 3, INK_B3);

        Map<String, Object> rowB = recordRow(recordB);
        assertEquals(9, rowB.get("position_index"));
        assertEquals(3, rowB.get("position_slide"));
        assertEquals(3, rowB.get("max_slide_reached"));
        assertEquals(teacherB.getUserId(), rowB.get("last_teacher_user_id"));
        assertEquals(1, inkRows(recordB).size());
        assertEquals(INK_B3, inkRows(recordB).get(0).get("strokes_json"));

        assertEquals(batch1Before, recordRow(recordA), "batch 1's record is untouched");
        assertEquals(batch1InkBefore, inkRows(recordA), "batch 1's ink is untouched");

        ClassRecordDTO readB = (ClassRecordDTO) staffRecord(teacherB, inst, inst, batch2, lecture);
        assertEquals(1, readB.getInk().size());
        assertEquals(3, readB.getInk().get(0).getPageKey());
        ClassRecordDTO readA = (ClassRecordDTO) staffRecord(teacherA, inst, inst, batch1, lecture);
        assertEquals(List.of(0, 19), readA.getInk().stream().map(i -> i.getPageKey()).toList());

        // Progress belongs to the teacher who opened the sitting.
        as(inst);
        assertThrows(ForbiddenException.class, () -> staff.progress(secondSittingA,
                body(SittingProgressRequestDTO.class, "{\"position_index\":1,\"position_slide\":1}"), teacherB));
        assertEquals(batch1Before, recordRow(recordA));
    }

    @Test
    @Order(4)
    void aBranchTeacherIsKeptToTheBatchesOfTheirMapping() {
        // Their own batch: allowed, and the record they create carries their branch.
        ClassRecordDTO own = start(branchTeacher, inst, inst, batch1, branchLecture, null, 12);
        assertEquals(subOrg, own.getSubOrgId());
        assertEquals(subOrg, recordRow(own.getId()).get("sub_org_id"));
        assertNull(recordRow(own.getId()).get("chapter_id"));
        progress(branchTeacher, inst, own.getSittingId(), 4, 2);
        ink(branchTeacher, inst, own.getId(), 2, INK_A19);
        assertEquals(2, log(branchTeacher, inst, inst, batch1).size());
        // An institute teacher's record on the same batch stays without a branch.
        assertNull(recordRow(recordA).get("sub_org_id"));

        // Batch 2 is not theirs: every route refuses, and nothing is written.
        long recordsBefore = count("SELECT count(*) FROM class_record WHERE package_session_id = ?", batch2);
        long sittingsBefore = count("SELECT count(*) FROM class_record_sitting WHERE record_id = ?", recordB);
        Map<String, Object> rowB = recordRow(recordB);
        List<Map<String, Object>> inkB = inkRows(recordB);
        String sittingB = db.queryForObject("SELECT id FROM class_record_sitting WHERE record_id = ?", String.class, recordB);
        as(inst);
        assertThrows(ForbiddenException.class, () -> staff.startSitting(body(StartSittingRequestDTO.class,
                "{\"institute_id\":\"" + inst + "\",\"package_session_id\":\"" + batch2 + "\",\"slide_id\":\""
                        + branchLecture + "\",\"total_slides\":12}"), branchTeacher));
        assertThrows(ForbiddenException.class, () -> staff.startSitting(body(StartSittingRequestDTO.class,
                "{\"institute_id\":\"" + inst + "\",\"package_session_id\":\"" + batch2 + "\",\"slide_id\":\""
                        + lecture + "\",\"total_slides\":40}"), branchTeacher));
        assertThrows(ForbiddenException.class, () -> staff.record(inst, batch2, lecture, branchTeacher));
        assertThrows(ForbiddenException.class, () -> staff.log(inst, batch2, branchTeacher));
        assertThrows(ForbiddenException.class, () -> staff.ink(recordB, 3,
                body(InkRequestDTO.class, objectMapper.createObjectNode().put("strokes_json", INK_A0).toString()), branchTeacher));
        assertThrows(ForbiddenException.class, () -> staff.share(recordB, body(ShareRequestDTO.class, "{\"shared\":true}"), branchTeacher));
        assertThrows(ForbiddenException.class, () -> staff.progress(sittingB,
                body(SittingProgressRequestDTO.class, "{\"position_index\":1,\"position_slide\":1}"), branchTeacher));
        assertEquals(recordsBefore, count("SELECT count(*) FROM class_record WHERE package_session_id = ?", batch2));
        assertEquals(sittingsBefore, count("SELECT count(*) FROM class_record_sitting WHERE record_id = ?", recordB));
        assertEquals(rowB, recordRow(recordB));
        assertEquals(inkB, inkRows(recordB));
    }

    @Test
    @Order(5)
    void anotherInstitutesStaffAndLearnersAreRefusedOnStaffRoutes() {
        Map<String, Object> rowA = recordRow(recordA);
        List<Map<String, Object>> inkA = inkRows(recordA);
        long sittings = count("SELECT count(*) FROM class_record_sitting WHERE record_id = ?", recordA);
        String startA = "{\"institute_id\":\"" + inst + "\",\"package_session_id\":\"" + batch1 + "\",\"slide_id\":\""
                + lecture + "\",\"total_slides\":40}";
        InkRequestDTO inkBody = body(InkRequestDTO.class, objectMapper.createObjectNode().put("strokes_json", INK_B3).toString());
        SittingProgressRequestDTO progressBody = body(SittingProgressRequestDTO.class, "{\"position_index\":99,\"position_slide\":39}");

        // An admin of another institute: their token is for their own institute.
        as(otherInst);
        assertThrows(ForbiddenException.class, () -> staff.startSitting(body(StartSittingRequestDTO.class, startA), otherAdmin));
        assertThrows(ForbiddenException.class, () -> staff.record(inst, batch1, lecture, otherAdmin));
        assertThrows(ForbiddenException.class, () -> staff.log(inst, batch1, otherAdmin));
        assertThrows(ForbiddenException.class, () -> staff.ink(recordA, 0, inkBody, otherAdmin));
        assertThrows(ForbiddenException.class, () -> staff.share(recordA, body(ShareRequestDTO.class, "{\"shared\":true}"), otherAdmin));
        assertThrows(ForbiddenException.class, () -> staff.progress(secondSittingA, progressBody, otherAdmin));
        // Naming their own institute with this institute's batch does not get them in either.
        assertThrows(ForbiddenException.class, () -> staff.startSitting(body(StartSittingRequestDTO.class,
                "{\"institute_id\":\"" + otherInst + "\",\"package_session_id\":\"" + batch1 + "\",\"slide_id\":\""
                        + lecture + "\",\"total_slides\":40}"), otherAdmin));
        assertThrows(ForbiddenException.class, () -> staff.record(otherInst, batch1, lecture, otherAdmin));
        assertThrows(ForbiddenException.class, () -> staff.log(otherInst, batch1, otherAdmin));
        // They do work in their own institute.
        assertEquals(List.of(), log(otherAdmin, otherInst, otherInst, otherBatch));

        // A learner of this institute, even one self-signed-up with TEACHER as well.
        for (CustomUserDetails caller : List.of(learner1, principal(learner1.getUserId(), "STUDENT", "TEACHER"))) {
            as(inst);
            assertThrows(ForbiddenException.class, () -> staff.startSitting(body(StartSittingRequestDTO.class, startA), caller));
            assertThrows(ForbiddenException.class, () -> staff.record(inst, batch1, lecture, caller));
            assertThrows(ForbiddenException.class, () -> staff.log(inst, batch1, caller));
            assertThrows(ForbiddenException.class, () -> staff.ink(recordA, 0, inkBody, caller));
            assertThrows(ForbiddenException.class, () -> staff.share(recordA, body(ShareRequestDTO.class, "{\"shared\":true}"), caller));
            assertThrows(ForbiddenException.class, () -> staff.progress(secondSittingA, progressBody, caller));
        }
        // A caller with no institute header at all.
        as(null);
        assertThrows(ForbiddenException.class, () -> staff.record(inst, batch1, lecture, teacherA));

        assertEquals(rowA, recordRow(recordA));
        assertEquals(inkA, inkRows(recordA));
        assertEquals(sittings, count("SELECT count(*) FROM class_record_sitting WHERE record_id = ?", recordA));
    }

    @Test
    @Order(6)
    void aLearnerSeesOnlyTheirOwnBatchAndOnlyOnceShared() {
        // Not shared yet.
        assertUnavailable(learnerRecord(learner1, batch1, lecture));

        share(teacherA, inst, recordA, true);
        assertEquals(true, recordRow(recordA).get("shared_with_learners"));

        LearnerClassRecordDTO mine = learnerRecord(learner1, batch1, lecture);
        assertTrue(mine.isAvailable());
        assertEquals(40, mine.getTotalSlides());
        assertEquals(19, mine.getMaxSlideReached());
        assertNotNull(mine.getLastTaughtAt());
        assertEquals(2, mine.getInk().size());
        assertEquals(0, mine.getInk().get(0).getPageKey());
        assertEquals(INK_A0_AGAIN, mine.getInk().get(0).getStrokesJson());
        assertEquals(19, mine.getInk().get(1).getPageKey());
        assertEquals(INK_A19, mine.getInk().get(1).getStrokesJson());
        assertTrue(mine.getInk().stream().noneMatch(i -> INK_B3.equals(i.getStrokesJson())), "never batch 2's ink");

        // Batch 2's record: a batch-1 learner never gets it, shared or not.
        assertUnavailable(learnerRecord(learner1, batch2, lecture));
        // A batch-2 learner never gets batch 1's shared record, and batch 2's is not shared yet.
        assertUnavailable(learnerRecord(learner2, batch1, lecture));
        assertUnavailable(learnerRecord(learner2, batch2, lecture));
        // Not enrolled anywhere; and a membership that is no longer active.
        assertUnavailable(learnerRecord(stranger, batch1, lecture));
        assertUnavailable(learnerRecord(expiredLearner, batch1, lecture));
        // A lecture the batch was never taught.
        assertUnavailable(learnerRecord(learner1, batch1, lecture2));

        share(teacherB, inst, recordB, true);
        LearnerClassRecordDTO theirs = learnerRecord(learner2, batch2, lecture);
        assertTrue(theirs.isAvailable());
        assertEquals(3, theirs.getMaxSlideReached());
        assertEquals(1, theirs.getInk().size());
        assertEquals(INK_B3, theirs.getInk().get(0).getStrokesJson());
        assertUnavailable(learnerRecord(learner1, batch2, lecture));
        assertUnavailable(learnerRecord(learner2, batch1, lecture));
        assertEquals(2, learnerRecord(learner1, batch1, lecture).getInk().size());

        // Unshared again: gone for the learner.
        share(teacherB, inst, recordB, false);
        assertUnavailable(learnerRecord(learner2, batch2, lecture));
    }

    @Test
    @Order(7)
    void theInstituteSettingDecidesWhetherANewRecordStartsShared() {
        CustomUserDetails admin = principal("auto-admin-" + run, "ADMIN");
        // No setting: not shared (also: no chapter and no slide count sent).
        ClassRecordDTO before = start(admin, autoShareInst, autoShareInst, autoShareBatch, lecture, null, null);
        assertFalse(before.isSharedWithLearners());
        assertNull(before.getTotalSlides());
        assertNull(before.getChapterId());
        assertNull(recordRow(before.getId()).get("total_slides"));

        // Saved the way the admin settings screen saves any setting.
        instituteSettingManager.saveGenericSetting(admin, autoShareInst, "CLASS_NOTES_SETTING",
                new GenericSettingRequest("Class notes", Map.of("autoShareWithLearners", true)));

        ClassRecordDTO after = start(admin, autoShareInst, autoShareInst, autoShareBatch, lecture2, chapter, 25);
        assertTrue(after.isSharedWithLearners());
        assertEquals(true, recordRow(after.getId()).get("shared_with_learners"));
        // Only a new record: the earlier one keeps its value, and a re-start does not flip it.
        ClassRecordDTO again = start(admin, autoShareInst, autoShareInst, autoShareBatch, lecture, chapter, 30);
        assertEquals(before.getId(), again.getId());
        assertFalse(again.isSharedWithLearners());
        // A re-start does pick up a new slide count and a chapter the record did not have.
        assertEquals(30, again.getTotalSlides());
        assertEquals(chapter, again.getChapterId());
        assertEquals(30, recordRow(before.getId()).get("total_slides"));

        // Switched off again.
        instituteSettingManager.saveGenericSetting(admin, autoShareInst, "CLASS_NOTES_SETTING",
                new GenericSettingRequest("Class notes", Map.of("autoShareWithLearners", false)));
        ClassRecordDTO off = start(admin, autoShareInst, autoShareInst, autoShareBatch, branchLecture, chapter, 5);
        assertFalse(off.isSharedWithLearners());
        // The institute of the earlier tests has no setting and its records started unshared.
        assertEquals(false, recordRow(recordB).get("shared_with_learners"));
    }

    @Test
    @Order(8)
    void theBatchLogListsEveryLectureNewestTaughtFirst() throws Exception {
        // A second lecture for batch 1, taught after the first.
        Thread.sleep(20);
        ClassRecordDTO second = start(teacherB, inst, inst, batch1, lecture2, chapter, 30);
        progress(teacherB, inst, second.getSittingId(), 12, 6);

        List<ClassLogEntryDTO> entries = log(teacherA, inst, inst, batch1);
        // Last taught: the first lecture by teacher A, then the branch lecture, then this one.
        assertEquals(List.of(lecture2, branchLecture, lecture), entries.stream().map(ClassLogEntryDTO::getSlideId).toList());
        ClassLogEntryDTO newest = entries.get(0);
        assertEquals("Thermodynamics L2", newest.getSlideTitle());
        assertEquals(second.getId(), newest.getId());
        assertEquals(6, newest.getPositionSlide());
        assertEquals(12, newest.getPositionIndex());
        assertEquals(6, newest.getMaxSlideReached());
        assertEquals(30, newest.getTotalSlides());
        assertEquals(teacherB.getUserId(), newest.getLastTeacherUserId());
        assertEquals(1, newest.getSittings().size());
        assertEquals(teacherB.getUserId(), newest.getSittings().get(0).getTeacherUserId());
        assertEquals(0, newest.getSittings().get(0).getFromSlide());
        assertEquals(6, newest.getSittings().get(0).getToSlide());
        assertNotNull(newest.getSittings().get(0).getStartedAt());
        assertNotNull(newest.getSittings().get(0).getEndedAt());

        ClassLogEntryDTO first = entries.get(2);
        assertEquals("Thermodynamics L1", first.getSlideTitle());
        assertEquals(recordA, first.getId());
        assertEquals(chapter, first.getChapterId());
        assertEquals(19, first.getMaxSlideReached());
        assertEquals(40, first.getTotalSlides());
        assertTrue(first.isSharedWithLearners());
        assertEquals(List.of(secondSittingA, firstSittingA), first.getSittings().stream().map(s -> s.getId()).toList());
        assertEquals(List.of(19, 0), first.getSittings().stream().map(s -> s.getFromSlide()).toList());
        assertEquals(List.of(19, 19), first.getSittings().stream().map(s -> s.getToSlide()).toList());
        assertEquals("Branch lecture", entries.get(1).getSlideTitle());
        assertEquals(subOrg, entries.get(1).getSubOrgId());
        assertEquals(branchTeacher.getUserId(), entries.get(1).getLastTeacherUserId());

        // Teaching the first lecture again puts it back on top.
        Thread.sleep(20);
        progress(teacherA, inst, secondSittingA, 60, 20);
        assertEquals(List.of(lecture, lecture2, branchLecture),
                log(teacherA, inst, inst, batch1).stream().map(ClassLogEntryDTO::getSlideId).toList());

        // Batch 2's log has only batch 2's lecture.
        List<ClassLogEntryDTO> other = log(teacherB, inst, inst, batch2);
        assertEquals(List.of(recordB), other.stream().map(ClassLogEntryDTO::getId).toList());
        assertEquals(3, other.get(0).getMaxSlideReached());
    }

    @Test
    @Order(9)
    void inkThatIsTooLargeOrNotJsonIsRefused() {
        List<Map<String, Object>> before = inkRows(recordA);
        as(inst);

        StringBuilder points = new StringBuilder();
        while (points.length() < 512 * 1024) {
            points.append("0.1234,0.5678,");
        }
        String tooLarge = "{\"v\":1,\"strokes\":[{\"t\":\"pen\",\"c\":\"#000000\",\"w\":0.004,\"p\":[" + points + "0.1,0.1]}]}";
        assertTrue(tooLarge.length() > 512 * 1024);
        InkRequestDTO large = body(InkRequestDTO.class, objectMapper.createObjectNode().put("strokes_json", tooLarge).toString());
        VacademyException refused = assertThrows(VacademyException.class, () -> staff.ink(recordA, 5, large, teacherA));
        assertEquals(HttpStatus.PAYLOAD_TOO_LARGE, refused.getStatus());

        for (String malformed : List.of("{\"v\":1,\"strokes\":[", "not json", "[1,2,3]", "\"a string\"", "")) {
            InkRequestDTO bad = body(InkRequestDTO.class, objectMapper.createObjectNode().put("strokes_json", malformed).toString());
            VacademyException e = assertThrows(VacademyException.class, () -> staff.ink(recordA, 5, bad, teacherA), malformed);
            assertEquals(HttpStatus.BAD_REQUEST, e.getStatus(), malformed);
        }
        VacademyException missing = assertThrows(VacademyException.class,
                () -> staff.ink(recordA, 5, body(InkRequestDTO.class, "{}"), teacherA));
        assertEquals(HttpStatus.BAD_REQUEST, missing.getStatus());
        assertEquals(HttpStatus.BAD_REQUEST, assertThrows(VacademyException.class,
                () -> staff.ink(recordA, -1, body(InkRequestDTO.class, objectMapper.createObjectNode()
                        .put("strokes_json", INK_A0).toString()), teacherA)).getStatus());
        assertEquals(HttpStatus.NOT_FOUND, assertThrows(VacademyException.class,
                () -> staff.ink(UUID.randomUUID().toString(), 0, body(InkRequestDTO.class, objectMapper.createObjectNode()
                        .put("strokes_json", INK_A0).toString()), teacherA)).getStatus());

        assertEquals(before, inkRows(recordA), "nothing was written by a refused save");

        // Just under the limit is stored whole.
        StringBuilder fits = new StringBuilder("{\"v\":1,\"strokes\":[{\"t\":\"pen\",\"c\":\"#000000\",\"w\":0.004,\"p\":[");
        while (fits.length() < 500 * 1024) {
            fits.append("0.1234,0.5678,");
        }
        fits.append("0.1,0.1]}]}");
        ink(teacherA, inst, recordA, 5, fits.toString());
        assertEquals(fits.toString(), db.queryForObject("SELECT strokes_json FROM class_record_ink WHERE record_id = ? "
                + "AND page_key = 5", String.class, recordA));
    }

    @Test
    @Order(10)
    void theJsonCarriesTheKeysTheFrontendsRead() {
        // sitting/start
        JsonNode started = json(start(teacherA, inst, inst, batch1, lecture, chapter, 40));
        assertEquals(Set.of("exists", "id", "institute_id", "package_session_id", "slide_id", "chapter_id", "sub_org_id",
                "position_index", "position_slide", "total_slides", "max_slide_reached", "shared_with_learners",
                "last_taught_at", "ink", "sittings", "sitting_id"), keys(started), started.toString());
        assertTrue(started.get("exists").isBoolean() && started.get("exists").asBoolean());
        assertEquals(recordA, started.get("id").asText());
        assertEquals(batch1, started.get("package_session_id").asText());
        assertTrue(started.get("position_index").isInt());
        assertEquals(20, started.get("position_slide").asInt());
        assertEquals(40, started.get("total_slides").asInt());
        assertEquals(20, started.get("max_slide_reached").asInt());
        assertTrue(started.get("shared_with_learners").isBoolean());
        assertTrue(started.get("sub_org_id").isNull());
        assertTrue(started.get("last_taught_at").isTextual(), started.get("last_taught_at").toString());
        assertNotNull(java.time.Instant.parse(started.get("last_taught_at").asText()));
        assertTrue(started.get("sitting_id").isTextual());
        assertTrue(started.get("ink").isArray());
        assertEquals(3, started.get("ink").size());
        for (JsonNode page : started.get("ink")) {
            assertEquals(Set.of("page_key", "strokes_json"), keys(page));
            assertTrue(page.get("page_key").isInt());
            // The strokes travel as a JSON string, in the shared stroke format.
            assertTrue(page.get("strokes_json").isTextual());
            JsonNode strokes = body(JsonNode.class, page.get("strokes_json").asText());
            assertEquals(1, strokes.get("v").asInt());
            assertTrue(strokes.get("strokes").isArray());
        }
        assertTrue(started.get("sittings").isArray());
        assertEquals(3, started.get("sittings").size());
        for (JsonNode sitting : started.get("sittings")) {
            assertEquals(Set.of("id", "teacher_user_id", "started_at", "ended_at", "from_slide", "to_slide"), keys(sitting));
            assertTrue(sitting.get("started_at").isTextual());
            assertTrue(sitting.get("from_slide").isInt());
        }
        assertEquals(started.get("sitting_id").asText(), started.get("sittings").get(0).get("id").asText());
        assertTrue(started.get("sittings").get(0).get("ended_at").isNull());
        assertTrue(started.get("sittings").get(1).get("ended_at").isTextual());

        // GET record: the same keys without sitting_id; and the "no record" body.
        JsonNode read = json(staffRecord(teacherA, inst, inst, batch1, lecture));
        Set<String> expected = new TreeSet<>(keys(started));
        expected.remove("sitting_id");
        assertEquals(expected, keys(read));
        assertEquals("{\"exists\":false}", json(staffRecord(teacherA, inst, inst, batch2, lecture2)).toString());

        // log
        JsonNode entries = json(log(teacherA, inst, inst, batch1));
        assertTrue(entries.isArray());
        assertEquals(3, entries.size());
        for (JsonNode entry : entries) {
            assertEquals(Set.of("id", "slide_id", "slide_title", "chapter_id", "sub_org_id", "position_index",
                    "position_slide", "total_slides", "max_slide_reached", "shared_with_learners",
                    "last_teacher_user_id", "last_taught_at", "sittings"), keys(entry), entry.toString());
            assertTrue(entry.get("sittings").isArray());
            for (JsonNode sitting : entry.get("sittings")) {
                assertEquals(Set.of("id", "teacher_user_id", "started_at", "ended_at", "from_slide", "to_slide"), keys(sitting));
            }
        }
        assertEquals("Thermodynamics L1", entries.get(0).get("slide_title").asText());

        // learner: available, and nothing about teachers or sittings.
        JsonNode mine = json(learnerRecord(learner1, batch1, lecture));
        assertEquals(Set.of("available", "total_slides", "max_slide_reached", "last_taught_at", "ink"), keys(mine), mine.toString());
        assertTrue(mine.get("available").asBoolean());
        assertEquals(40, mine.get("total_slides").asInt());
        assertEquals(20, mine.get("max_slide_reached").asInt());
        assertTrue(mine.get("last_taught_at").isTextual());
        assertEquals(3, mine.get("ink").size());
        for (JsonNode page : mine.get("ink")) {
            assertEquals(Set.of("page_key", "strokes_json"), keys(page));
        }
        assertFalse(mine.toString().contains(teacherA.getUserId()));
        assertFalse(mine.toString().contains("sitting"));
        assertEquals("{\"available\":false}", json(learnerRecord(learner2, batch1, lecture)).toString());
    }

    @Test
    @Order(11)
    void twoTeachersPressingTeachAtOnceShareOneRecord() throws Exception {
        assertEquals(0L, count("SELECT count(*) FROM class_record WHERE package_session_id = ? AND slide_id = ?", batch2, branchLecture));
        java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors.newFixedThreadPool(2);
        java.util.concurrent.CountDownLatch go = new java.util.concurrent.CountDownLatch(1);
        try {
            List<java.util.concurrent.Future<ClassRecordDTO>> calls = new ArrayList<>();
            for (CustomUserDetails teacher : List.of(teacherA, teacherB)) {
                calls.add(pool.submit(() -> {
                    go.await();
                    return start(teacher, inst, inst, batch2, branchLecture, chapter, 12);
                }));
            }
            go.countDown();
            ClassRecordDTO one = calls.get(0).get(30, java.util.concurrent.TimeUnit.SECONDS);
            ClassRecordDTO two = calls.get(1).get(30, java.util.concurrent.TimeUnit.SECONDS);
            assertEquals(one.getId(), two.getId());
            assertNotEquals(one.getSittingId(), two.getSittingId());
            assertEquals(1L, count("SELECT count(*) FROM class_record WHERE package_session_id = ? AND slide_id = ?", batch2, branchLecture));
            assertEquals(2L, count("SELECT count(*) FROM class_record_sitting WHERE record_id = ?", one.getId()));
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    @Order(12)
    void theRoutesAreMappedAsTheFrontendsCallThemAndClosedWithoutAToken() throws Exception {
        Set<String> mapped = new TreeSet<>();
        handlerMapping.getHandlerMethods().forEach((info, method) -> {
            if (method.getBeanType().getPackageName().startsWith("vacademy.io.admin_core_service.features.class_notes")) {
                info.getMethodsCondition().getMethods().forEach(verb ->
                        info.getPatternValues().forEach(pattern -> mapped.add(verb + " " + pattern)));
            }
        });
        String root = "/admin-core-service/class-notes/v1";
        assertEquals(new TreeSet<>(List.of(
                "POST " + root + "/staff/sitting/start",
                "GET " + root + "/staff/record",
                "PUT " + root + "/staff/sitting/{sittingId}/progress",
                "PUT " + root + "/staff/record/{recordId}/ink/{pageKey}",
                "PUT " + root + "/staff/record/{recordId}/share",
                "GET " + root + "/staff/log",
                "GET " + root + "/staff/continue",
                "GET " + root + "/learner/record")), mapped);

        HttpClient client = HttpClient.newHttpClient();
        String base = "http://127.0.0.1:" + port + "/admin-core-service/class-notes/v1";
        List<String> statuses = new ArrayList<>();
        for (String path : List.of(
                "/staff/record?instituteId=" + inst + "&packageSessionId=" + batch1 + "&slideId=" + lecture,
                "/staff/log?instituteId=" + inst + "&packageSessionId=" + batch1,
                "/staff/continue?instituteId=" + inst,
                "/learner/record?packageSessionId=" + batch1 + "&slideId=" + lecture)) {
            HttpResponse<String> response = client.send(HttpRequest.newBuilder(URI.create(base + path)).GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            statuses.add(path + " -> " + response.statusCode());
            assertTrue(response.statusCode() == 401 || response.statusCode() == 403, path + " -> " + response.statusCode());
            assertFalse(response.body().contains("strokes"), response.body());
            assertFalse(response.body().contains("recent"), response.body());
        }
        System.out.println("CLASS_NOTES_PROOF_NO_TOKEN " + statuses);
    }

    // ------------------------------------------------------- continue teaching

    private JsonNode continueCard(CustomUserDetails user, String clientInstitute, String institute) {
        as(clientInstitute);
        ResponseEntity<vacademy.io.admin_core_service.features.class_notes.dto.ContinueTeachingDTO> response =
                staff.continueTeaching(institute, user);
        assertEquals(HttpStatus.OK, response.getStatusCode());
        return json(response.getBody());
    }

    /** "batch/slide" of each item, in the order returned. */
    private static List<String> items(JsonNode list) {
        List<String> out = new ArrayList<>();
        list.forEach(item -> out.add(item.get("package_session_id").asText() + "/" + item.get("slide_id").asText()));
        return out;
    }

    private String structureRow(String table, String nameColumn, String name) {
        String id = UUID.randomUUID().toString();
        db.update("INSERT INTO " + table + " (id, " + nameColumn + ", status) VALUES (?, ?, 'ACTIVE')", id, name);
        return id;
    }

    private void link(String sql, Object... args) {
        Object[] all = new Object[args.length + 1];
        all[0] = UUID.randomUUID().toString();
        System.arraycopy(args, 0, all, 1, args.length);
        db.update(sql, all);
    }

    /** A slide of {@code sourceType} placed in a chapter; a DOCUMENT gets its document_slide row of {@code documentType}. */
    private String placedSlide(String chapterId, String title, String sourceType, String documentType, String status,
            Integer slideOrder) {
        String id = UUID.randomUUID().toString();
        String source = UUID.randomUUID().toString();
        if (documentType != null) {
            db.update("INSERT INTO document_slide (id, type, title) VALUES (?, ?, ?)", source, documentType, title);
        }
        db.update("INSERT INTO slide (id, source_id, source_type, title, status) VALUES (?, ?, ?, ?, ?)",
                id, source, sourceType, title, status);
        link("INSERT INTO chapter_to_slides (id, chapter_id, slide_id, slide_order, status) VALUES (?, ?, ?, ?, ?)",
                chapterId, id, slideOrder, status);
        return id;
    }

    @Test
    @Order(13)
    void continueTeachingShowsWhatThisTeacherTaughtAndWhatComesNext() {
        // ---- a course of its own: two batches that reach the same chapter through different subjects and modules
        String cInst = UUID.randomUUID().toString();
        db.update("INSERT INTO institutes (id, name) VALUES (?, ?)", cInst, "Continue Proof " + run);
        String course = UUID.randomUUID().toString();
        String courseName = "Chemistry " + run;
        db.update("INSERT INTO package (id, status, package_name) VALUES (?, 'ACTIVE', ?)", course, courseName);
        link("INSERT INTO package_institute (id, package_id, institute_id) VALUES (?, ?, ?)", course, cInst);
        String level11 = structureRow("level", "level_name", "Class 11");
        String level12 = structureRow("level", "level_name", "Class 12");
        String year = structureRow("session", "session_name", "2026-27");
        String cb1 = UUID.randomUUID().toString();
        String cb2 = UUID.randomUUID().toString();
        String cb3 = UUID.randomUUID().toString();
        db.update("INSERT INTO package_session (id, package_id, level_id, session_id, status) VALUES (?, ?, ?, ?, 'ACTIVE')",
                cb1, course, level11, year);
        db.update("INSERT INTO package_session (id, package_id, level_id, session_id, status) VALUES (?, ?, ?, ?, 'ACTIVE')",
                cb2, course, level12, year);
        db.update("INSERT INTO package_session (id, package_id, level_id, session_id, status) VALUES (?, ?, ?, ?, 'ACTIVE')",
                cb3, course, level11, year);

        String s1 = structureRow("subject", "subject_name", "Physical Chemistry");
        String s2 = structureRow("subject", "subject_name", "Chemistry (12)");
        String m1 = structureRow("modules", "module_name", "Thermo");
        String m2 = structureRow("modules", "module_name", "Thermo revision");
        String m3 = structureRow("modules", "module_name", "Equilibrium");
        String ch1 = structureRow("chapter", "chapter_name", "First law");
        String ch2 = structureRow("chapter", "chapter_name", "Second law");
        String ch9 = structureRow("chapter", "chapter_name", "Le Chatelier");
        // Batches 1 and 3 reach chapter 1 through subject 1 / module 1; batch 2 through subject 2 / module 2.
        for (String batch : List.of(cb1, cb3)) {
            link("INSERT INTO subject_session (id, subject_id, session_id, subject_order) VALUES (?, ?, ?, 1)", s1, batch);
        }
        link("INSERT INTO subject_session (id, subject_id, session_id, subject_order) VALUES (?, ?, ?, 1)", s2, cb2);
        link("INSERT INTO subject_module_mapping (id, subject_id, module_id, module_order) VALUES (?, ?, ?, 1)", s1, m1);
        link("INSERT INTO subject_module_mapping (id, subject_id, module_id, module_order) VALUES (?, ?, ?, 2)", s1, m3);
        link("INSERT INTO subject_module_mapping (id, subject_id, module_id, module_order) VALUES (?, ?, ?, 1)", s2, m2);
        link("INSERT INTO module_chapter_mapping (id, chapter_id, module_id) VALUES (?, ?, ?)", ch1, m1);
        link("INSERT INTO module_chapter_mapping (id, chapter_id, module_id) VALUES (?, ?, ?)", ch1, m2);
        link("INSERT INTO module_chapter_mapping (id, chapter_id, module_id) VALUES (?, ?, ?)", ch2, m1);
        link("INSERT INTO module_chapter_mapping (id, chapter_id, module_id) VALUES (?, ?, ?)", ch9, m3);
        // Chapter 2 is given the LOWER id-independent order number 2; chapter 1 is 1. Batch 3 has only chapter 1.
        String cpsm = "INSERT INTO chapter_package_session_mapping (id, chapter_id, package_session_id, status, chapter_order) "
                + "VALUES (?, ?, ?, 'ACTIVE', ?)";
        link(cpsm, ch1, cb1, 1);
        link(cpsm, ch2, cb1, 2);
        link(cpsm, ch9, cb1, 1);
        link(cpsm, ch1, cb2, 1);
        link(cpsm, ch1, cb3, 1);

        // Chapter 1 as the slide list shows it: L1 (no slide_order, so first), a video, a draft deck,
        // a Word-type document, then the PDF lecture L2.
        String l1 = placedSlide(ch1, "L1 Heat and work", "DOCUMENT", "PPT_ANIM", "PUBLISHED", null);
        String video = placedSlide(ch1, "Recap video", "VIDEO", null, "PUBLISHED", 0);
        String draft = placedSlide(ch1, "L1b draft deck", "DOCUMENT", "PPT_ANIM", "DRAFT", 1);
        String wordDoc = placedSlide(ch1, "Worksheet", "DOCUMENT", "DOC", "PUBLISHED", 2);
        String l2 = placedSlide(ch1, "L2 Enthalpy", "DOCUMENT", "PDF", "PUBLISHED", 3);
        String l3 = placedSlide(ch2, "L3 Entropy", "DOCUMENT", "PPT_ANIM", "PUBLISHED", 0);
        String l9 = placedSlide(ch9, "L9 Other module", "DOCUMENT", "PPT_ANIM", "PUBLISHED", 0);

        CustomUserDetails teacherC = principal("teacher-c-" + run, "TEACHER");
        CustomUserDetails teacherD = principal("teacher-d-" + run, "TEACHER");
        CustomUserDetails branchC = principal("branch-c-" + run, "BRANCH FACULTY");
        String grant = "INSERT INTO faculty_subject_package_session_mapping (id, user_id, package_session_id, name, status, "
                + "user_type, access_type, access_id, linkage_type, suborg_id) "
                + "VALUES (?, ?, ?, 'Branch C', 'ACTIVE', 'ROLE', 'PACKAGE_SESSION', ?, 'SUB_ORG', ?)";
        link(grant, branchC.getUserId(), cb1, cb1, subOrg);
        link(grant, branchC.getUserId(), cb3, cb3, subOrg);

        // ---- nothing taught yet: exactly two empty lists
        assertEquals("{\"recent\":[],\"next\":[]}", continueCard(teacherC, cInst, cInst).toString());

        // ---- one finished lecture: resume shows it, and "next" is L2, past the video, the draft and the Word document
        ClassRecordDTO c1 = start(teacherC, cInst, cInst, cb1, l1, ch1, 10);
        progress(teacherC, cInst, c1.getSittingId(), 18, 9);
        JsonNode card = continueCard(teacherC, cInst, cInst);
        assertEquals(List.of(cb1 + "/" + l1), items(card.get("recent")));
        assertTrue(card.get("recent").get(0).get("finished").asBoolean());
        assertEquals(List.of(cb1 + "/" + l2), items(card.get("next")));
        JsonNode nextL2 = card.get("next").get(0);
        assertEquals("L2 Enthalpy", nextL2.get("slide_title").asText());
        assertEquals("DOCUMENT", nextL2.get("slide_type").asText());
        assertEquals("PDF", nextL2.get("document_type").asText());
        assertEquals(ch1, nextL2.get("chapter_id").asText());
        assertEquals("First law", nextL2.get("chapter_name").asText());
        assertEquals("First law", nextL2.get("after_chapter_name").asText());
        assertEquals(l1, nextL2.get("after_slide_id").asText());
        assertEquals(m1, nextL2.get("module_id").asText());
        assertEquals(s1, nextL2.get("subject_id").asText());
        assertEquals(course, nextL2.get("course_id").asText());
        for (String skipped : List.of(video, draft, wordDoc)) {
            assertFalse(card.toString().contains(skipped), "a slide Teach cannot open or an unpublished one was offered");
        }
        System.out.println("CLASS_NOTES_PROOF_CONTINUE_FIRST " + card);

        // ---- two lectures in batch 1 and one in batch 2: newest taught first, each named and identified for ITS batch
        ClassRecordDTO c2 = start(teacherC, cInst, cInst, cb2, l1, ch1, 10);
        progress(teacherC, cInst, c2.getSittingId(), 8, 4);
        ClassRecordDTO c3 = start(teacherC, cInst, cInst, cb1, l2, ch1, 5);
        progress(teacherC, cInst, c3.getSittingId(), 2, 2);
        card = continueCard(teacherC, cInst, cInst);
        assertEquals(List.of(cb1 + "/" + l2, cb2 + "/" + l1, cb1 + "/" + l1), items(card.get("recent")));
        JsonNode newest = card.get("recent").get(0);
        assertEquals(c3.getId(), newest.get("record_id").asText());
        assertEquals("Class 11 " + courseName, newest.get("batch_name").asText());
        assertEquals(course, newest.get("course_id").asText());
        assertEquals(courseName, newest.get("course_name").asText());
        assertEquals(level11, newest.get("level_id").asText());
        assertEquals("Class 11", newest.get("level_name").asText());
        assertEquals(year, newest.get("session_id").asText());
        assertEquals("2026-27", newest.get("session_name").asText());
        assertEquals(s1, newest.get("subject_id").asText());
        assertEquals("Physical Chemistry", newest.get("subject_name").asText());
        assertEquals(m1, newest.get("module_id").asText());
        assertEquals("Thermo", newest.get("module_name").asText());
        assertEquals(ch1, newest.get("chapter_id").asText());
        assertEquals("First law", newest.get("chapter_name").asText());
        assertEquals("L2 Enthalpy", newest.get("slide_title").asText());
        assertEquals("DOCUMENT", newest.get("slide_type").asText());
        assertEquals("PDF", newest.get("document_type").asText());
        assertEquals(2, newest.get("position_index").asInt());
        assertEquals(2, newest.get("position_slide").asInt());
        assertEquals(5, newest.get("total_slides").asInt());
        assertEquals(2, newest.get("max_slide_reached").asInt());
        assertFalse(newest.get("finished").asBoolean());
        assertFalse(newest.get("shared_with_learners").asBoolean());
        assertTrue(newest.get("last_taught_at").asText().matches("\\d{4}-\\d{2}-\\d{2}T.*Z"), newest.get("last_taught_at").asText());
        // The same chapter and slide, but batch 2 reaches them through ITS subject and module.
        JsonNode inBatch2 = card.get("recent").get(1);
        assertEquals(c2.getId(), inBatch2.get("record_id").asText());
        assertEquals("Class 12 " + courseName, inBatch2.get("batch_name").asText());
        assertEquals(level12, inBatch2.get("level_id").asText());
        assertEquals(s2, inBatch2.get("subject_id").asText());
        assertEquals("Chemistry (12)", inBatch2.get("subject_name").asText());
        assertEquals(m2, inBatch2.get("module_id").asText());
        assertEquals("Thermo revision", inBatch2.get("module_name").asText());
        assertEquals(ch1, inBatch2.get("chapter_id").asText());
        assertEquals("PPT_ANIM", inBatch2.get("document_type").asText());
        assertFalse(inBatch2.get("finished").asBoolean());
        assertTrue(card.get("recent").get(2).get("finished").asBoolean());
        // Batch 1's latest lecture (L2) is unfinished and so is batch 2's: nothing is "next".
        assertEquals(0, card.get("next").size());

        // ---- the keys, exactly
        Set<String> place = Set.of("package_session_id", "batch_name", "course_id", "course_name", "level_id",
                "level_name", "session_id", "session_name", "subject_id", "subject_name", "module_id", "module_name",
                "chapter_id", "chapter_name", "slide_id", "slide_title", "slide_type", "document_type");
        Set<String> recentKeys = new TreeSet<>(place);
        recentKeys.addAll(List.of("record_id", "position_index", "position_slide", "total_slides", "max_slide_reached",
                "finished", "last_taught_at", "shared_with_learners"));
        Set<String> nextKeys = new TreeSet<>(place);
        nextKeys.addAll(List.of("after_chapter_name", "after_slide_id", "after_slide_title"));
        assertEquals(new TreeSet<>(List.of("recent", "next")), keys(card));
        assertEquals(recentKeys, keys(newest));
        assertEquals(nextKeys, keys(nextL2));

        // ---- finishing L2 moves "next" to the following chapter of the same module
        progress(teacherC, cInst, c3.getSittingId(), 4, 4);
        card = continueCard(teacherC, cInst, cInst);
        assertEquals(List.of(cb1 + "/" + l2, cb2 + "/" + l1, cb1 + "/" + l1), items(card.get("recent")));
        assertTrue(card.get("recent").get(0).get("finished").asBoolean());
        assertEquals(List.of(cb1 + "/" + l3), items(card.get("next")));
        assertEquals(ch2, card.get("next").get(0).get("chapter_id").asText());
        assertEquals("Second law", card.get("next").get(0).get("chapter_name").asText());
        assertEquals("First law", card.get("next").get(0).get("after_chapter_name").asText());
        assertEquals("L2 Enthalpy", card.get("next").get(0).get("after_slide_title").asText());
        System.out.println("CLASS_NOTES_PROOF_CONTINUE_EXAMPLE " + card);

        // ---- another teacher finishes L3 in batch 1: it is skipped, and "next" does not cross into another module
        ClassRecordDTO d1 = start(teacherD, cInst, cInst, cb1, l3, ch2, 3);
        progress(teacherD, cInst, d1.getSittingId(), 2, 2);
        card = continueCard(teacherC, cInst, cInst);
        assertEquals(List.of(cb1 + "/" + l2, cb2 + "/" + l1, cb1 + "/" + l1), items(card.get("recent")));
        assertEquals(0, card.get("next").size());
        assertFalse(card.toString().contains(l9), "next crossed into another module");
        assertFalse(card.toString().contains(d1.getId()), "another teacher's record appeared");
        // ... and that teacher sees only their own lecture.
        JsonNode cardD = continueCard(teacherD, cInst, cInst);
        assertEquals(List.of(cb1 + "/" + l3), items(cardD.get("recent")));
        assertEquals(d1.getId(), cardD.get("recent").get(0).get("record_id").asText());
        assertEquals("Second law", cardD.get("recent").get(0).get("chapter_name").asText());
        assertEquals(0, cardD.get("next").size());

        // ---- batch 2: finishing its lecture gives a "next" with batch 2's own subject and module
        progress(teacherC, cInst, c2.getSittingId(), 18, 9);
        card = continueCard(teacherC, cInst, cInst);
        assertEquals(List.of(cb2 + "/" + l1, cb1 + "/" + l2, cb1 + "/" + l1), items(card.get("recent")));
        assertEquals(List.of(cb2 + "/" + l2), items(card.get("next")));
        JsonNode nextBatch2 = card.get("next").get(0);
        assertEquals("Class 12 " + courseName, nextBatch2.get("batch_name").asText());
        assertEquals(s2, nextBatch2.get("subject_id").asText());
        assertEquals(m2, nextBatch2.get("module_id").asText());
        assertEquals(level12, nextBatch2.get("level_id").asText());
        assertEquals(ch1, nextBatch2.get("chapter_id").asText());

        // ---- a branch-scoped teacher: both granted batches while granted, never the one whose grant was removed
        ClassRecordDTO b3 = start(branchC, cInst, cInst, cb3, l1, ch1, 10);
        progress(branchC, cInst, b3.getSittingId(), 6, 3);
        ClassRecordDTO b1 = start(branchC, cInst, cInst, cb1, l1, ch1, 10);
        progress(branchC, cInst, b1.getSittingId(), 18, 9);
        assertEquals(c1.getId(), b1.getId());
        JsonNode cardBranch = continueCard(branchC, cInst, cInst);
        assertEquals(List.of(cb1 + "/" + l1, cb3 + "/" + l1), items(cardBranch.get("recent")));
        assertEquals(1, db.update("UPDATE faculty_subject_package_session_mapping SET status = 'INACTIVE' "
                + "WHERE user_id = ? AND package_session_id = ?", branchC.getUserId(), cb3));
        cardBranch = continueCard(branchC, cInst, cInst);
        assertEquals(List.of(cb1 + "/" + l1), items(cardBranch.get("recent")));
        assertFalse(cardBranch.toString().contains(cb3), "a batch outside the caller's grants was returned");
        assertFalse(cardBranch.toString().contains(b3.getId()));
        // The branch teacher's sittings changed nothing in the first teacher's order.
        assertEquals(List.of(cb2 + "/" + l1, cb1 + "/" + l2, cb1 + "/" + l1),
                items(continueCard(teacherC, cInst, cInst).get("recent")));

        // ---- refused: staff signed in to another institute, and a learner
        as(otherInst);
        assertThrows(ForbiddenException.class, () -> staff.continueTeaching(cInst, otherAdmin));
        as(cInst);
        assertThrows(ForbiddenException.class, () -> staff.continueTeaching(cInst, learner1));

        // ---- a lecture unlinked from the batch disappears: first the chapter link of batch 2, then a slide of batch 1
        long recordsBefore = count("SELECT count(*) FROM class_record");
        long sittingsBefore = count("SELECT count(*) FROM class_record_sitting");
        assertEquals(1, db.update("UPDATE chapter_package_session_mapping SET status = 'DELETED' "
                + "WHERE chapter_id = ? AND package_session_id = ?", ch1, cb2));
        card = continueCard(teacherC, cInst, cInst);
        assertEquals(List.of(cb1 + "/" + l2, cb1 + "/" + l1), items(card.get("recent")));
        assertFalse(card.toString().contains(cb2), "a lecture unlinked from its batch was still returned");
        assertEquals(1, db.update("UPDATE chapter_to_slides SET status = 'DELETED' WHERE chapter_id = ? AND slide_id = ?",
                ch1, l2));
        card = continueCard(teacherC, cInst, cInst);
        assertEquals(List.of(cb1 + "/" + l1), items(card.get("recent")));
        assertFalse(card.toString().contains(l2));
        assertEquals(0, card.get("next").size());
        // Reading the card wrote nothing.
        assertEquals(recordsBefore, count("SELECT count(*) FROM class_record"));
        assertEquals(sittingsBefore, count("SELECT count(*) FROM class_record_sitting"));
    }

    @Test
    @Order(99)
    void thePagesSwitchReachesTheBatchsLearnersOnly() {
        CustomUserDetails admin = principal("pages-admin-" + run, "ADMIN");
        CustomUserDetails reader = principal("pages-learner-" + run, "STUDENT");
        enrol(reader, autoShareBatch, "ACTIVE");
        assertNull(learnerRecord(reader, autoShareBatch, branchLecture).getPagesView(), "off by default");

        instituteSettingManager.saveGenericSetting(admin, autoShareInst, "CLASS_NOTES_SETTING",
                new GenericSettingRequest("Class notes", Map.of("autoShareWithLearners", false, "learnerPagesView", true)));
        LearnerClassRecordDTO none = learnerRecord(reader, autoShareBatch, branchLecture);
        assertFalse(none.isAvailable(), "no notes yet");
        assertEquals(Boolean.TRUE, none.getPagesView(), "told even before there are notes");
        assertUnavailable(learnerRecord(learner1, autoShareBatch, branchLecture));
        assertNull(learnerRecord(learner1, batch1, branchLecture).getPagesView(), "another institute keeps its view");

        instituteSettingManager.saveGenericSetting(admin, autoShareInst, "CLASS_NOTES_SETTING",
                new GenericSettingRequest("Class notes", Map.of("autoShareWithLearners", false)));
    }
}
