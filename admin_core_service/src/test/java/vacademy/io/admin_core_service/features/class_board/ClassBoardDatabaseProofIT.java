package vacademy.io.admin_core_service.features.class_board;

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
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import vacademy.io.admin_core_service.AdminCoreServiceApplication;
import vacademy.io.admin_core_service.features.auth_service.service.AsyncEnrollmentEmailService;
import vacademy.io.admin_core_service.features.auth_service.service.AuthService;
import vacademy.io.admin_core_service.features.class_board.controller.ClassBoardLearnerController;
import vacademy.io.admin_core_service.features.class_board.controller.ClassBoardStaffController;
import vacademy.io.admin_core_service.features.class_board.dto.ClassBoardDTO;
import vacademy.io.admin_core_service.features.class_board.dto.ClassBoardDetailDTO;
import vacademy.io.admin_core_service.features.class_board.dto.CreateBoardRequestDTO;
import vacademy.io.admin_core_service.features.class_board.dto.LearnerBoardDTO;
import vacademy.io.admin_core_service.features.class_board.dto.LearnerBoardItemDTO;
import vacademy.io.admin_core_service.features.class_board.dto.SaveSceneRequestDTO;
import vacademy.io.admin_core_service.features.class_board.dto.SlideBoardDTO;
import vacademy.io.admin_core_service.features.class_board.dto.UpdateBoardRequestDTO;
import vacademy.io.admin_core_service.features.class_board.repository.ClassBoardRepository;
import vacademy.io.admin_core_service.features.institute.dto.settings.GenericSettingRequest;
import vacademy.io.admin_core_service.features.institute.manager.InstituteSettingManager;
import vacademy.io.admin_core_service.features.invoice.service.InvoiceService;
import vacademy.io.admin_core_service.features.media_service.service.MediaService;
import vacademy.io.admin_core_service.features.notification.service.DynamicNotificationService;
import vacademy.io.admin_core_service.features.notification_service.service.PaymentNotificatonService;
import vacademy.io.admin_core_service.features.workflow.service.WorkflowTriggerService;
import vacademy.io.common.auth.dto.UserServiceDTO;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.auth.service.JwtService;
import vacademy.io.common.exceptions.ForbiddenException;
import vacademy.io.common.exceptions.VacademyException;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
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
 * Database-backed proof of the class board: the real Spring context on a local Postgres whose
 * schema came from the real Flyway chain, through the staff and learner controllers and the real
 * access guard, and for the scene save also over real HTTP (the 409 body, the size limit and a
 * large body through Tomcat and Jackson). Rows the guards read are seeded with SQL.
 *
 * <p>Same harness, database preparation and launch command as ClassNotesDatabaseProofIT /
 * CommerceM1DatabaseProofIT: skipped unless {@code COMMERCE_IT_PG_URL} names a database on this
 * machine; nothing leaves the machine. The tests run in order and build on each other.
 */
@SpringBootTest(classes = AdminCoreServiceApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(ClassBoardDatabaseProofIT.CommerceHarness.class)
@org.springframework.test.context.ContextConfiguration(initializers = ClassBoardDatabaseProofIT.NoOtherProofConfigs.class)
@EnabledIfEnvironmentVariable(named = "COMMERCE_IT_PG_URL", matches = "jdbc:postgresql://(127\\.0\\.0\\.1|localhost)[:/].*")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class ClassBoardDatabaseProofIT {

    private static final String COMMERCE_PROOF = "vacademy.io.admin_core_service.features.commerce.CommerceM1DatabaseProofIT";

    /** As in ClassNotesDatabaseProofIT: keeps the nested configurations of other proofs out of this context. */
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
                if (!(outer.endsWith("IT") || outer.endsWith("Test")) || outer.endsWith("ClassBoardDatabaseProofIT")) continue;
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
            return new String[] { COMMERCE_PROOF + "$LocalOnly" };
        }
    }

    /** The commerce proof's property pinning: the local datasource, every outside URL closed, jobs off. */
    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) throws Exception {
        java.lang.reflect.Method m = Class.forName(COMMERCE_PROOF).getDeclaredMethod("database", DynamicPropertyRegistry.class);
        m.setAccessible(true);
        m.invoke(null, registry);
    }

    @Autowired private JdbcTemplate db;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private ClassBoardStaffController staff;
    @Autowired private ClassBoardLearnerController learner;
    @Autowired private ClassBoardRepository boardRepository;
    @Autowired private InstituteSettingManager instituteSettingManager;
    @Autowired private JwtService jwtService;
    @Autowired private PlatformTransactionManager transactionManager;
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

    private static final String ROOT = "/admin-core-service/class-board/v1";
    private static final int FOUR_MB = 4 * 1024 * 1024;

    private final String run = UUID.randomUUID().toString().substring(0, 8);
    private final String inst = UUID.randomUUID().toString();
    private final String otherInst = UUID.randomUUID().toString();
    private final String autoShareInst = UUID.randomUUID().toString();
    private final String subOrg = UUID.randomUUID().toString();
    private final String batch1 = UUID.randomUUID().toString();
    private final String batch2 = UUID.randomUUID().toString();
    private final String otherBatch = UUID.randomUUID().toString();
    private final String autoShareBatch = UUID.randomUUID().toString();

    private final CustomUserDetails teacherA = principal("teacher-a-" + run, "TEACHER");
    private final CustomUserDetails teacherB = principal("teacher-b-" + run, "TEACHER");
    /** A custom role (neither ADMIN nor TEACHER) whose only faculty mapping is batch 1 of a sub-org. */
    private final CustomUserDetails branchTeacher = principal("branch-teacher-" + run, "BRANCH FACULTY");
    private final CustomUserDetails otherAdmin = principal("other-admin-" + run, "ADMIN");
    private final CustomUserDetails learner1 = principal("learner-1-" + run, "STUDENT");
    private final CustomUserDetails learner2 = principal("learner-2-" + run, "STUDENT");
    private final CustomUserDetails expiredLearner = principal("learner-old-" + run, "STUDENT");
    private final CustomUserDetails stranger = principal("stranger-" + run, "STUDENT");
    private final String httpTeacher = "http-teacher-" + run;

    private String boardA;      // batch 1, first created
    private String boardB;      // batch 1, second created
    private String boardC;      // batch 2
    private String branchBoard; // batch 1, created by the branch teacher

    // ---------------------------------------------------------------- seeding

    @BeforeAll
    void seed() {
        db.update("INSERT INTO level (id, level_name, status) VALUES ('DEFAULT', 'DEFAULT', 'ACTIVE') ON CONFLICT DO NOTHING");
        db.update("INSERT INTO session (id, session_name, status) VALUES ('DEFAULT', 'DEFAULT', 'ACTIVE') ON CONFLICT DO NOTHING");
        // The key this service signs its user lookup with (answered by the commerce proof's auth stub).
        db.update("INSERT INTO client_secret_key (client_name, secret_key) VALUES ('admin_core_service', 'local-only') ON CONFLICT DO NOTHING");
        for (String id : List.of(inst, otherInst, autoShareInst, subOrg)) {
            db.update("INSERT INTO institutes (id, name) VALUES (?, ?)", id, "Class Board Proof " + id.substring(0, 8));
        }
        batches(inst, batch1, batch2);
        batches(otherInst, otherBatch);
        batches(autoShareInst, autoShareBatch);

        // The branch teacher's grant, as SubOrgTeamService writes it.
        db.update("INSERT INTO faculty_subject_package_session_mapping (id, user_id, package_session_id, name, status, "
                        + "user_type, access_type, access_id, linkage_type, suborg_id) "
                        + "VALUES (?, ?, ?, 'Branch Teacher', 'ACTIVE', 'ROLE', 'PACKAGE_SESSION', ?, 'SUB_ORG', ?)",
                UUID.randomUUID().toString(), branchTeacher.getUserId(), batch1, batch1, subOrg);

        enrol(learner1, batch1, "ACTIVE");
        enrol(learner2, batch2, "ACTIVE");
        enrol(expiredLearner, batch1, "INACTIVE");
    }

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

    private CreateBoardRequestDTO createBody(String institute, String batch, String name) {
        return body(CreateBoardRequestDTO.class, objectMapper.createObjectNode().put("institute_id", institute)
                .put("package_session_id", batch).put("name", name).toString());
    }

    private SaveSceneRequestDTO sceneBody(String scene, int baseVersion) {
        return body(SaveSceneRequestDTO.class, sceneJsonBody(scene, baseVersion));
    }

    private String sceneJsonBody(String scene, int baseVersion) {
        return objectMapper.createObjectNode().put("scene_json", scene).put("base_version", baseVersion).toString();
    }

    private ClassBoardDTO create(CustomUserDetails user, String clientInstitute, String institute, String batch, String name) {
        as(clientInstitute);
        ResponseEntity<ClassBoardDTO> response = staff.create(createBody(institute, batch, name), user);
        assertEquals(HttpStatus.OK, response.getStatusCode());
        return response.getBody();
    }

    private List<ClassBoardDTO> list(CustomUserDetails user, String clientInstitute, String institute, String batch) {
        as(clientInstitute);
        ResponseEntity<List<ClassBoardDTO>> response = staff.boards(institute, batch, user);
        assertEquals(HttpStatus.OK, response.getStatusCode());
        return response.getBody();
    }

    private List<String> listIds(CustomUserDetails user, String batch) {
        return list(user, inst, inst, batch).stream().map(ClassBoardDTO::getId).toList();
    }

    private ClassBoardDetailDTO read(CustomUserDetails user, String boardId) {
        as(inst);
        ResponseEntity<ClassBoardDetailDTO> response = staff.board(boardId, user);
        assertEquals(HttpStatus.OK, response.getStatusCode());
        return response.getBody();
    }

    private ResponseEntity<Object> save(CustomUserDetails user, String boardId, String scene, int baseVersion) {
        as(inst);
        return staff.saveScene(boardId, sceneBody(scene, baseVersion), user);
    }

    private int saveOk(CustomUserDetails user, String boardId, String scene, int baseVersion) {
        ResponseEntity<Object> response = save(user, boardId, scene, baseVersion);
        assertEquals(HttpStatus.OK, response.getStatusCode());
        JsonNode node = json(response.getBody());
        assertEquals(Set.of("version"), keys(node));
        return node.get("version").asInt();
    }

    private ClassBoardDTO update(CustomUserDetails user, String boardId, String json) {
        as(inst);
        ResponseEntity<ClassBoardDTO> response = staff.update(boardId, body(UpdateBoardRequestDTO.class, json), user);
        assertEquals(HttpStatus.OK, response.getStatusCode());
        return response.getBody();
    }

    private List<LearnerBoardItemDTO> learnerList(CustomUserDetails user, String batch) {
        as(inst);
        ResponseEntity<List<LearnerBoardItemDTO>> response = learner.boards(batch, user);
        assertEquals(HttpStatus.OK, response.getStatusCode());
        return response.getBody();
    }

    private Object learnerBoard(CustomUserDetails user, String boardId) {
        as(inst);
        ResponseEntity<Object> response = learner.board(boardId, user);
        assertEquals(HttpStatus.OK, response.getStatusCode());
        return response.getBody();
    }

    private void assertUnavailable(Object body) {
        assertEquals("{\"available\":false}", json(body).toString());
    }

    private Map<String, Object> boardRow(String boardId) {
        return db.queryForMap("SELECT * FROM class_board WHERE id = ?", boardId);
    }

    private String storedScene(String boardId) {
        List<String> rows = db.queryForList("SELECT scene_json FROM class_board_scene WHERE board_id = ?", String.class, boardId);
        return rows.isEmpty() ? null : rows.get(0);
    }

    private long count(String sql, Object... args) {
        return db.queryForObject(sql, Long.class, args);
    }

    private static String scene(String marker) {
        return "{\"v\":1,\"elements\":[{\"id\":\"" + marker + "\",\"type\":\"freedraw\",\"points\":[[0,0],[10,12]]},"
                + "{\"id\":\"e-" + marker + "\",\"type\":\"embeddable\",\"link\":\"https://board.vacademy.io/c/slide-1\","
                + "\"customData\":{\"vboard\":{\"kind\":\"deck\",\"slide_id\":\"slide-1\",\"chapter_id\":\"ch-1\","
                + "\"title\":\"Thermodynamics \\\"L1\\\" — ऊष्मा\",\"source\":{\"base_url\":\"https://cdn.example.invalid/d/\"},"
                + "\"state\":{\"index\":7}}}}],"
                + "\"app_state\":{\"view_background_color\":\"transparent\",\"scroll_x\":12.5,\"scroll_y\":-40,\"zoom\":1.25},"
                + "\"files\":{}}";
    }

    /** A scene of about {@code bytes} UTF-8 bytes: an inline image, as a dropped picture is stored. */
    private static String bigScene(int bytes, String marker) {
        String head = "{\"v\":1,\"elements\":[{\"id\":\"" + marker + "\",\"type\":\"image\",\"fileId\":\"f1\"}],"
                + "\"app_state\":{\"view_background_color\":\"#ffffff\",\"scroll_x\":0,\"scroll_y\":0,\"zoom\":1},"
                + "\"files\":{\"f1\":{\"mimeType\":\"image/png\",\"id\":\"f1\",\"note\":\"quote \\\" slash \\\\ नमस्ते 🙂\","
                + "\"dataURL\":\"data:image/png;base64,";
        String tail = "\"}}}";
        StringBuilder sb = new StringBuilder(bytes + 64).append(head);
        String chunk = "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNkYPhfDwAChwGA60e6kgAAAABJRU5ErkJggg+/";
        int target = bytes - head.getBytes(StandardCharsets.UTF_8).length - tail.length();
        while (sb.length() - head.length() + chunk.length() <= target) {
            sb.append(chunk);
        }
        while (sb.length() - head.length() < target) {
            sb.append('A');
        }
        return sb.append(tail).toString();
    }

    // ------------------------------------------------------------ real HTTP

    private String token() throws Exception {
        Class<?> c = Class.forName(COMMERCE_PROOF);
        java.lang.reflect.Method stubUser = c.getDeclaredMethod("stubUser", String.class, boolean.class, String[].class);
        stubUser.setAccessible(true);
        Object user = stubUser.invoke(null, httpTeacher, false, new String[] { inst, "TEACHER" });
        java.lang.reflect.Field roles = c.getDeclaredField("STUB_ROLES");
        roles.setAccessible(true);
        @SuppressWarnings("unchecked")
        List<vacademy.io.common.auth.entity.UserRole> userRoles =
                ((Map<String, List<vacademy.io.common.auth.entity.UserRole>>) roles.get(null)).get(httpTeacher);
        return jwtService.generateToken((vacademy.io.common.auth.entity.User) user, userRoles, List.of());
    }

    private HttpResponse<String> http(String method, String path, String token, String jsonBody) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + ROOT + path))
                .header("Content-Type", "application/json");
        if (token != null) {
            request.header("Authorization", "Bearer " + token).header("clientId", inst);
        }
        request.method(method, jsonBody == null ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofString(jsonBody, StandardCharsets.UTF_8));
        return HttpClient.newHttpClient().send(request.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
    }

    // ------------------------------------------------------------------ proof

    @Test
    @Order(1)
    void theMigrationCreatedTheTwoTables() {
        assertEquals("779", db.queryForObject("SELECT version FROM flyway_schema_history WHERE script = "
                + "'V779__Class_board.sql' AND success", String.class));
        assertEquals(0L, count("SELECT count(*) FROM flyway_schema_history WHERE NOT success"));
        for (String table : List.of("class_board", "class_board_scene")) {
            assertEquals(1L, count("SELECT count(*) FROM information_schema.tables WHERE table_name = ?", table), table);
        }
        assertEquals(1L, count("SELECT count(*) FROM pg_indexes WHERE tablename = 'class_board' AND indexdef LIKE "
                + "'%(institute_id, package_session_id, status)%'"));
    }

    @Test
    @Order(2)
    void boardsAreListedPerBatchMostRecentlyUpdatedFirst() throws Exception {
        assertEquals(List.of(), list(teacherA, inst, inst, batch1));

        ClassBoardDTO a = create(teacherA, inst, inst, batch1, "  Thermodynamics board  ");
        boardA = a.getId();
        assertNotNull(boardA);
        assertEquals("Thermodynamics board", a.getName(), "the name is trimmed");
        assertEquals(0, a.getVersion());
        assertFalse(a.isSharedWithLearners());
        assertEquals(teacherA.getUserId(), a.getUpdatedBy());
        assertNotNull(a.getCreatedAt());
        assertEquals(a.getCreatedAt(), a.getUpdatedAt());

        Map<String, Object> row = boardRow(boardA);
        assertEquals(inst, row.get("institute_id"));
        assertEquals(batch1, row.get("package_session_id"));
        assertEquals("ACTIVE", row.get("status"));
        assertEquals(0, row.get("version"));
        assertEquals(false, row.get("shared_with_learners"));
        assertNull(row.get("sub_org_id"));
        assertEquals(teacherA.getUserId(), row.get("created_by"));
        assertEquals(0L, count("SELECT count(*) FROM class_board_scene WHERE board_id = ?", boardA), "no scene row yet");

        Thread.sleep(20);
        boardB = create(teacherB, inst, inst, batch1, "Revision").getId();
        Thread.sleep(20);
        boardC = create(teacherB, inst, inst, batch2, "Batch 2 board").getId();

        assertEquals(List.of(boardB, boardA), listIds(teacherA, batch1));
        assertEquals(List.of(boardC), listIds(teacherA, batch2));

        // A new board opens with no scene.
        ClassBoardDetailDTO fresh = read(teacherA, boardA);
        assertEquals(boardA, fresh.getId());
        assertEquals(0, fresh.getVersion());
        assertNull(fresh.getSceneJson());
        assertTrue(json(fresh).has("scene_json") && json(fresh).get("scene_json").isNull(), "scene_json is sent as null");

        // A name is required and limited to 200 characters.
        as(inst);
        for (String bad : List.of("", "   ", "x".repeat(201))) {
            assertEquals(HttpStatus.BAD_REQUEST, assertThrows(VacademyException.class,
                    () -> staff.create(createBody(inst, batch1, bad), teacherA)).getStatus());
        }
        assertEquals(HttpStatus.BAD_REQUEST, assertThrows(VacademyException.class, () -> staff.create(
                body(CreateBoardRequestDTO.class, "{\"institute_id\":\"" + inst + "\",\"package_session_id\":\"" + batch1 + "\"}"),
                teacherA)).getStatus());
        assertEquals(2L, count("SELECT count(*) FROM class_board WHERE package_session_id = ?", batch1));
    }

    @Test
    @Order(3)
    void savingASceneBumpsTheVersionAndAStaleSaveIsRefusedWithTheCurrentVersion() throws Exception {
        Thread.sleep(20);
        String first = scene("first");
        assertEquals(1, saveOk(teacherA, boardA, first, 0));
        assertEquals(first, storedScene(boardA));
        assertEquals(1, boardRow(boardA).get("version"));

        ClassBoardDetailDTO reloaded = read(teacherB, boardA);
        assertEquals(1, reloaded.getVersion());
        assertEquals(first, reloaded.getSceneJson());
        assertEquals(teacherA.getUserId(), reloaded.getUpdatedBy());
        assertTrue(reloaded.getUpdatedAt().isAfter(reloaded.getCreatedAt()));
        // The board just edited is now first in its batch's list, and the list shows the new version.
        assertEquals(List.of(boardA, boardB), listIds(teacherA, batch1));
        assertEquals(1, list(teacherA, inst, inst, batch1).get(0).getVersion());

        // A save from the version this client loaded before the first save: refused, nothing written.
        Map<String, Object> before = boardRow(boardA);
        ResponseEntity<Object> stale = save(teacherB, boardA, scene("stale"), 0);
        assertEquals(HttpStatus.CONFLICT, stale.getStatusCode());
        assertEquals("{\"code\":\"BOARD_VERSION_CONFLICT\",\"version\":1}", json(stale.getBody()).toString());
        assertEquals(first, storedScene(boardA));
        assertEquals(before, boardRow(boardA), "a refused save leaves the board row untouched");
        // A version from the future is just as stale.
        assertEquals(HttpStatus.CONFLICT, save(teacherB, boardA, scene("future"), 5).getStatusCode());
        assertEquals(first, storedScene(boardA));

        // From the current version it goes through, and the next one from the answer of that save.
        String second = scene("second");
        assertEquals(2, saveOk(teacherB, boardA, second, 1));
        assertEquals(3, saveOk(teacherB, boardA, scene("third"), 2));
        assertEquals(scene("third"), storedScene(boardA));
        assertEquals(teacherB.getUserId(), boardRow(boardA).get("updated_by"));
        assertEquals(1L, count("SELECT count(*) FROM class_board_scene WHERE board_id = ?", boardA));

        // The count the service relies on, straight from the driver: 1 when the version matches, else 0.
        TransactionTemplate tx = new TransactionTemplate(transactionManager);
        assertEquals(Integer.valueOf(0), tx.execute(s -> boardRepository.bumpVersionIfAt(boardA, 2, "probe")));
        assertEquals(Integer.valueOf(0), tx.execute(s -> boardRepository.bumpVersionIfAt(UUID.randomUUID().toString(), 0, "probe")));
        assertEquals(3, boardRow(boardA).get("version"));
        assertEquals(Integer.valueOf(1), tx.execute(s -> {
            int n = boardRepository.bumpVersionIfAt(boardA, 3, "probe");
            s.setRollbackOnly();
            return n;
        }));
        assertEquals(3, boardRow(boardA).get("version"), "the probe was rolled back");
        assertEquals(teacherB.getUserId(), boardRow(boardA).get("updated_by"));

        // base_version and scene_json are both required.
        as(inst);
        assertEquals(HttpStatus.BAD_REQUEST, assertThrows(VacademyException.class, () -> staff.saveScene(boardA,
                body(SaveSceneRequestDTO.class, objectMapper.createObjectNode().put("scene_json", second).toString()),
                teacherA)).getStatus());
        assertEquals(HttpStatus.BAD_REQUEST, assertThrows(VacademyException.class, () -> staff.saveScene(boardA,
                body(SaveSceneRequestDTO.class, "{\"base_version\":3}"), teacherA)).getStatus());
        assertEquals(HttpStatus.NOT_FOUND, assertThrows(VacademyException.class,
                () -> staff.saveScene(UUID.randomUUID().toString(), sceneBody(second, 0), teacherA)).getStatus());
        assertEquals(3, boardRow(boardA).get("version"));
    }

    @Test
    @Order(4)
    void ofTwoSavesFromTheSameVersionExactlyOneWins() throws Exception {
        java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors.newFixedThreadPool(2);
        try {
            for (int round = 0; round < 12; round++) {
                int base = (Integer) boardRow(boardB).get("version");
                assertEquals(round, base);
                java.util.concurrent.CountDownLatch go = new java.util.concurrent.CountDownLatch(1);
                List<String> scenes = List.of(scene("r" + round + "-one"), scene("r" + round + "-two"));
                List<java.util.concurrent.Future<ResponseEntity<Object>>> calls = new ArrayList<>();
                for (int i = 0; i < 2; i++) {
                    CustomUserDetails teacher = i == 0 ? teacherA : teacherB;
                    String scene = scenes.get(i);
                    calls.add(pool.submit(() -> {
                        go.await();
                        return save(teacher, boardB, scene, base);
                    }));
                }
                go.countDown();
                List<ResponseEntity<Object>> answers = List.of(calls.get(0).get(30, java.util.concurrent.TimeUnit.SECONDS),
                        calls.get(1).get(30, java.util.concurrent.TimeUnit.SECONDS));
                int winner = answers.get(0).getStatusCode() == HttpStatus.OK ? 0 : 1;
                ResponseEntity<Object> won = answers.get(winner);
                ResponseEntity<Object> lost = answers.get(1 - winner);
                assertEquals(HttpStatus.OK, won.getStatusCode(), "round " + round);
                assertEquals(HttpStatus.CONFLICT, lost.getStatusCode(), "round " + round);
                assertEquals("{\"version\":" + (base + 1) + "}", json(won.getBody()).toString());
                assertEquals("{\"code\":\"BOARD_VERSION_CONFLICT\",\"version\":" + (base + 1) + "}", json(lost.getBody()).toString());
                assertEquals(base + 1, boardRow(boardB).get("version"));
                assertEquals(scenes.get(winner), storedScene(boardB), "the stored scene is the winner's");
                assertEquals((winner == 0 ? teacherA : teacherB).getUserId(), boardRow(boardB).get("updated_by"));
            }
        } finally {
            pool.shutdownNow();
        }
        assertEquals(12, boardRow(boardB).get("version"));
    }

    @Test
    @Order(5)
    void renameAndShareChangeOnlyWhatWasSent() throws Exception {
        String sceneBefore = storedScene(boardA);
        Thread.sleep(20);
        ClassBoardDTO renamed = update(teacherA, boardA, "{\"name\":\"  Heat and work \"}");
        assertEquals("Heat and work", renamed.getName());
        assertFalse(renamed.isSharedWithLearners());
        assertEquals(3, renamed.getVersion(), "a rename does not move the scene version");
        assertEquals(teacherA.getUserId(), renamed.getUpdatedBy());
        assertEquals("Heat and work", boardRow(boardA).get("name"));

        ClassBoardDTO shared = update(teacherB, boardA, "{\"shared\":true}");
        assertTrue(shared.isSharedWithLearners());
        assertEquals("Heat and work", shared.getName());
        assertEquals(true, boardRow(boardA).get("shared_with_learners"));

        ClassBoardDTO both = update(teacherA, boardA, "{\"name\":\"Thermodynamics board\",\"shared\":false}");
        assertEquals("Thermodynamics board", both.getName());
        assertFalse(both.isSharedWithLearners());
        assertEquals(3, boardRow(boardA).get("version"));
        assertEquals(sceneBefore, storedScene(boardA));
        // An autosave that started before the rename still goes through.
        assertEquals(4, saveOk(teacherA, boardA, sceneBefore, 3));

        as(inst);
        for (String bad : List.of("{}", "{\"name\":\"  \"}", "{\"name\":\"" + "x".repeat(201) + "\"}")) {
            assertEquals(HttpStatus.BAD_REQUEST, assertThrows(VacademyException.class,
                    () -> staff.update(boardA, body(UpdateBoardRequestDTO.class, bad), teacherA), bad).getStatus());
        }
        assertEquals(HttpStatus.NOT_FOUND, assertThrows(VacademyException.class, () -> staff.update(
                UUID.randomUUID().toString(), body(UpdateBoardRequestDTO.class, "{\"shared\":true}"), teacherA)).getStatus());
        assertEquals("Thermodynamics board", boardRow(boardA).get("name"));
    }

    @Test
    @Order(6)
    void aSceneThatIsTooLargeOrNotAJsonObjectIsRefusedAndALargeOneRoundTrips() throws Exception {
        Map<String, Object> before = boardRow(boardA);
        String sceneBefore = storedScene(boardA);
        int version = (Integer) before.get("version");

        String tooLarge = bigScene(FOUR_MB + 1, "too-large");
        assertEquals(FOUR_MB + 1, tooLarge.getBytes(StandardCharsets.UTF_8).length);
        as(inst);
        assertEquals(HttpStatus.PAYLOAD_TOO_LARGE, assertThrows(VacademyException.class,
                () -> staff.saveScene(boardA, sceneBody(tooLarge, version), teacherA)).getStatus());
        for (String malformed : List.of("{\"v\":1,\"elements\":[", "not json", "[1,2,3]", "\"a string\"", "", "42", "null",
                "{\"v\":1} trailing", "{\"v\":1}{\"v\":2}")) {
            assertEquals(HttpStatus.BAD_REQUEST, assertThrows(VacademyException.class,
                    () -> staff.saveScene(boardA, sceneBody(malformed, version), teacherA), malformed).getStatus(), malformed);
        }
        assertEquals(before, boardRow(boardA), "nothing was written by a refused save");
        assertEquals(sceneBefore, storedScene(boardA));

        // About 3.5 MB, with quotes, backslashes, Devanagari and an emoji in it: stored and returned whole.
        String large = bigScene(3_500_000, "large");
        assertEquals(3_500_000, large.getBytes(StandardCharsets.UTF_8).length);
        assertEquals(version + 1, saveOk(teacherA, boardA, large, version));
        assertEquals(large, storedScene(boardA));
        assertEquals(large, read(teacherB, boardA).getSceneJson());
        assertEquals(3_500_000L, count("SELECT octet_length(scene_json) FROM class_board_scene WHERE board_id = ?", boardA));

        // Exactly 4 MB is the largest that is taken.
        String limit = bigScene(FOUR_MB, "limit");
        assertEquals(FOUR_MB, limit.getBytes(StandardCharsets.UTF_8).length);
        assertEquals(version + 2, saveOk(teacherA, boardA, limit, version + 1));
        assertEquals(limit, storedScene(boardA));
        // The list is still seven small fields per board.
        assertTrue(objectMapper.writeValueAsString(list(teacherA, inst, inst, batch1)).length() < 1000);
    }

    @Test
    @Order(7)
    void overHttpTheConflictBodyTheLimitsAndALargeBodyArriveAsTheClientExpects() throws Exception {
        String token = token();
        HttpResponse<String> created = http("POST", "/staff/boards", token, objectMapper.createObjectNode()
                .put("institute_id", inst).put("package_session_id", batch2).put("name", "HTTP board").toString());
        assertEquals(200, created.statusCode(), created.body());
        JsonNode item = objectMapper.readTree(created.body());
        assertEquals(Set.of("id", "name", "shared_with_learners", "version", "updated_at", "updated_by", "created_at"), keys(item));
        String id = item.get("id").asText();
        assertEquals(httpTeacher, item.get("updated_by").asText());
        assertEquals(httpTeacher, boardRow(id).get("created_by"));

        // A 3.5 MB scene through Tomcat and Jackson, there and back.
        String large = bigScene(3_500_000, "http-large");
        HttpResponse<String> saved = http("PUT", "/staff/boards/" + id + "/scene", token, sceneJsonBody(large, 0));
        assertEquals(200, saved.statusCode(), saved.body());
        assertEquals("{\"version\":1}", saved.body());
        assertEquals(large, storedScene(id));
        HttpResponse<String> got = http("GET", "/staff/boards/" + id, token, null);
        assertEquals(200, got.statusCode());
        JsonNode detail = objectMapper.readTree(got.body());
        assertEquals(Set.of("id", "name", "shared_with_learners", "version", "updated_at", "updated_by", "created_at", "scene_json"),
                keys(detail));
        assertEquals(large, detail.get("scene_json").asText());
        assertEquals(1, detail.get("version").asInt());

        // Stale: 409 and exactly the body the client matches on.
        HttpResponse<String> stale = http("PUT", "/staff/boards/" + id + "/scene", token, sceneJsonBody(scene("http-stale"), 0));
        assertEquals(409, stale.statusCode());
        assertEquals("{\"code\":\"BOARD_VERSION_CONFLICT\",\"version\":1}", stale.body());
        assertTrue(stale.headers().firstValue("Content-Type").orElse("").startsWith("application/json"));
        assertEquals(large, storedScene(id));

        // Over 4 MB: the whole body is read and answered 413; not an object: 400. Nothing written.
        HttpResponse<String> tooLarge = http("PUT", "/staff/boards/" + id + "/scene", token,
                sceneJsonBody(bigScene(FOUR_MB + 1, "http-too-large"), 1));
        assertEquals(413, tooLarge.statusCode(), tooLarge.body());
        HttpResponse<String> wayTooLarge = http("PUT", "/staff/boards/" + id + "/scene", token,
                sceneJsonBody(bigScene(12 * 1024 * 1024, "http-12mb"), 1));
        assertEquals(413, wayTooLarge.statusCode(), wayTooLarge.body().substring(0, Math.min(300, wayTooLarge.body().length())));
        // Past Jackson's own 20,000,000-character string limit the body is not readable at all: still refused.
        HttpResponse<String> unreadable = http("PUT", "/staff/boards/" + id + "/scene", token,
                sceneJsonBody(bigScene(21_000_000, "http-21mb"), 1));
        assertTrue(unreadable.statusCode() >= 400, "status " + unreadable.statusCode());
        System.out.println("CLASS_BOARD_PROOF_HTTP_21MB " + unreadable.statusCode() + " "
                + unreadable.body().substring(0, Math.min(400, unreadable.body().length())));
        HttpResponse<String> malformed = http("PUT", "/staff/boards/" + id + "/scene", token, sceneJsonBody("[1,2,3]", 1));
        assertEquals(400, malformed.statusCode(), malformed.body());
        assertEquals(404, http("GET", "/staff/boards/" + UUID.randomUUID(), token, null).statusCode());
        assertEquals(large, storedScene(id));
        assertEquals(1, boardRow(id).get("version"));
        System.out.println("CLASS_BOARD_PROOF_HTTP 413=" + tooLarge.body() + " 400=" + malformed.body());

        HttpResponse<String> listed = http("GET", "/staff/boards?instituteId=" + inst + "&packageSessionId=" + batch2, token, null);
        assertEquals(200, listed.statusCode());
        assertFalse(listed.body().contains("scene_json"));
        assertTrue(listed.body().length() < 1000, "the list carries no scene");
        assertEquals(id, objectMapper.readTree(listed.body()).get(0).get("id").asText());

        HttpResponse<String> deleted = http("DELETE", "/staff/boards/" + id, token, null);
        assertEquals(204, deleted.statusCode());
        assertEquals("", deleted.body());
        assertEquals(404, http("GET", "/staff/boards/" + id, token, null).statusCode());
        assertEquals(List.of(boardC), listIds(teacherA, batch2));
    }

    @Test
    @Order(8)
    void aBranchTeacherWorksOnlyOnTheirOwnBatch() {
        ClassBoardDTO own = create(branchTeacher, inst, inst, batch1, "Branch board");
        branchBoard = own.getId();
        assertEquals(subOrg, boardRow(branchBoard).get("sub_org_id"));
        assertNull(boardRow(boardA).get("sub_org_id"), "an institute teacher's board has no branch");
        assertEquals(1, saveOk(branchTeacher, branchBoard, scene("branch"), 0));
        assertEquals(scene("branch"), read(branchTeacher, branchBoard).getSceneJson());
        assertEquals(3, list(branchTeacher, inst, inst, batch1).size());
        assertEquals("Branch", update(branchTeacher, branchBoard, "{\"name\":\"Branch\"}").getName());

        // Batch 2 is not theirs: every route refuses, and nothing is written.
        Map<String, Object> rowC = boardRow(boardC);
        long boardsBefore = count("SELECT count(*) FROM class_board WHERE package_session_id = ?", batch2);
        as(inst);
        assertThrows(ForbiddenException.class, () -> staff.boards(inst, batch2, branchTeacher));
        assertThrows(ForbiddenException.class, () -> staff.create(createBody(inst, batch2, "Not mine"), branchTeacher));
        assertThrows(ForbiddenException.class, () -> staff.board(boardC, branchTeacher));
        assertThrows(ForbiddenException.class, () -> staff.saveScene(boardC, sceneBody(scene("intruder"), 0), branchTeacher));
        assertThrows(ForbiddenException.class, () -> staff.update(boardC,
                body(UpdateBoardRequestDTO.class, "{\"name\":\"Taken\",\"shared\":true}"), branchTeacher));
        assertThrows(ForbiddenException.class, () -> staff.delete(boardC, branchTeacher));
        assertEquals(rowC, boardRow(boardC));
        assertNull(storedScene(boardC));
        assertEquals(boardsBefore, count("SELECT count(*) FROM class_board WHERE package_session_id = ?", batch2));
    }

    @Test
    @Order(9)
    void anotherInstitutesStaffAndLearnersAreRefusedOnStaffRoutes() {
        Map<String, Object> rowA = boardRow(boardA);
        String sceneA = storedScene(boardA);
        int version = (Integer) rowA.get("version");
        long boards = count("SELECT count(*) FROM class_board");
        UpdateBoardRequestDTO rename = body(UpdateBoardRequestDTO.class, "{\"name\":\"Taken\",\"shared\":true}");

        // An admin of another institute: their token is for their own institute.
        as(otherInst);
        assertThrows(ForbiddenException.class, () -> staff.boards(inst, batch1, otherAdmin));
        assertThrows(ForbiddenException.class, () -> staff.create(createBody(inst, batch1, "Theirs"), otherAdmin));
        assertThrows(ForbiddenException.class, () -> staff.board(boardA, otherAdmin));
        assertThrows(ForbiddenException.class, () -> staff.saveScene(boardA, sceneBody(scene("x"), version), otherAdmin));
        assertThrows(ForbiddenException.class, () -> staff.update(boardA, rename, otherAdmin));
        assertThrows(ForbiddenException.class, () -> staff.delete(boardA, otherAdmin));
        // Naming their own institute with this institute's batch does not get them in either.
        assertThrows(ForbiddenException.class, () -> staff.boards(otherInst, batch1, otherAdmin));
        assertThrows(ForbiddenException.class, () -> staff.create(createBody(otherInst, batch1, "Theirs"), otherAdmin));
        // They do work in their own institute.
        assertEquals(List.of(), list(otherAdmin, otherInst, otherInst, otherBatch));

        // A learner of this institute, even one self-signed-up with TEACHER as well.
        for (CustomUserDetails caller : List.of(learner1, principal(learner1.getUserId(), "STUDENT", "TEACHER"))) {
            as(inst);
            assertThrows(ForbiddenException.class, () -> staff.boards(inst, batch1, caller));
            assertThrows(ForbiddenException.class, () -> staff.create(createBody(inst, batch1, "Mine"), caller));
            assertThrows(ForbiddenException.class, () -> staff.board(boardA, caller));
            assertThrows(ForbiddenException.class, () -> staff.saveScene(boardA, sceneBody(scene("x"), version), caller));
            assertThrows(ForbiddenException.class, () -> staff.update(boardA, rename, caller));
            assertThrows(ForbiddenException.class, () -> staff.delete(boardA, caller));
        }
        // A caller with no institute header at all.
        as(null);
        assertThrows(ForbiddenException.class, () -> staff.board(boardA, teacherA));

        assertEquals(rowA, boardRow(boardA));
        assertEquals(sceneA, storedScene(boardA));
        assertEquals(boards, count("SELECT count(*) FROM class_board"));
    }

    @Test
    @Order(10)
    void aLearnerSeesOnlyTheSharedBoardsOfTheirOwnBatch() throws Exception {
        // Nothing shared yet.
        assertEquals(List.of(), learnerList(learner1, batch1));
        assertUnavailable(learnerBoard(learner1, boardA));

        saveOk(teacherA, boardA, scene("for-learners"), (Integer) boardRow(boardA).get("version"));
        update(teacherA, boardA, "{\"shared\":true}");
        update(teacherB, boardC, "{\"shared\":true}");
        saveOk(teacherB, boardC, scene("batch-2"), 0);

        List<LearnerBoardItemDTO> mine = learnerList(learner1, batch1);
        assertEquals(List.of(boardA), mine.stream().map(LearnerBoardItemDTO::getId).toList(), "only the shared board");
        assertEquals("Thermodynamics board", mine.get(0).getName());
        assertNotNull(mine.get(0).getUpdatedAt());

        Object got = learnerBoard(learner1, boardA);
        LearnerBoardDTO board = (LearnerBoardDTO) got;
        assertTrue(board.isAvailable());
        assertEquals(boardA, board.getId());
        assertEquals(scene("for-learners"), board.getSceneJson());
        assertEquals(Set.of("available", "id", "name", "updated_at", "scene_json"), keys(json(got)));

        // Unshared boards of their batch, and batch 2's shared board, are not theirs.
        assertUnavailable(learnerBoard(learner1, boardB));
        assertUnavailable(learnerBoard(learner1, branchBoard));
        assertUnavailable(learnerBoard(learner1, boardC));
        assertEquals(List.of(), learnerList(learner1, batch2));

        // A batch-2 learner: batch 2's board only.
        assertEquals(List.of(boardC), learnerList(learner2, batch2).stream().map(LearnerBoardItemDTO::getId).toList());
        assertEquals(scene("batch-2"), ((LearnerBoardDTO) learnerBoard(learner2, boardC)).getSceneJson());
        assertEquals(List.of(), learnerList(learner2, batch1));
        assertUnavailable(learnerBoard(learner2, boardA));

        // Not enrolled, an ended enrolment, staff, an unknown board: all the same answer.
        for (CustomUserDetails caller : List.of(stranger, expiredLearner, teacherA)) {
            assertEquals(List.of(), learnerList(caller, batch1));
            assertUnavailable(learnerBoard(caller, boardA));
        }
        assertUnavailable(learnerBoard(learner1, UUID.randomUUID().toString()));
        assertEquals(List.of(), learnerList(learner1, UUID.randomUUID().toString()));

        // A second shared board: the list is most recently updated first.
        Thread.sleep(20);
        update(teacherA, boardB, "{\"shared\":true}");
        assertEquals(List.of(boardB, boardA), learnerList(learner1, batch1).stream().map(LearnerBoardItemDTO::getId).toList());
        // Shared before anything was saved on it: available, with a null scene.
        String empty = create(teacherA, inst, inst, batch1, "Empty").getId();
        update(teacherA, empty, "{\"shared\":true}");
        JsonNode emptyBoard = json(learnerBoard(learner1, empty));
        assertEquals(Set.of("available", "id", "name", "updated_at", "scene_json"), keys(emptyBoard));
        assertTrue(emptyBoard.get("available").asBoolean());
        assertTrue(emptyBoard.get("scene_json").isNull());
        as(inst);
        staff.delete(empty, teacherA);

        // Unshared again: gone for the learner.
        update(teacherA, boardB, "{\"shared\":false}");
        assertEquals(List.of(boardA), learnerList(learner1, batch1).stream().map(LearnerBoardItemDTO::getId).toList());
        assertUnavailable(learnerBoard(learner1, boardB));
    }

    @Test
    @Order(11)
    void aDeletedBoardAndItsSceneAreGoneFromEveryRoute() {
        // boardA is shared and has a scene.
        assertTrue(((LearnerBoardDTO) learnerBoard(learner1, boardA)).isAvailable());
        int version = (Integer) boardRow(boardA).get("version");
        String sceneA = storedScene(boardA);

        as(inst);
        assertEquals(HttpStatus.NO_CONTENT, staff.delete(boardA, teacherB).getStatusCode());
        Map<String, Object> row = boardRow(boardA);
        assertEquals("DELETED", row.get("status"));
        assertEquals(teacherB.getUserId(), row.get("updated_by"));
        assertEquals(sceneA, storedScene(boardA), "soft delete: the rows stay");

        assertFalse(listIds(teacherA, batch1).contains(boardA));
        as(inst);
        assertEquals(HttpStatus.NOT_FOUND, assertThrows(VacademyException.class, () -> staff.board(boardA, teacherA)).getStatus());
        assertEquals(HttpStatus.NOT_FOUND, assertThrows(VacademyException.class,
                () -> staff.saveScene(boardA, sceneBody(scene("after-delete"), version), teacherA)).getStatus());
        assertEquals(HttpStatus.NOT_FOUND, assertThrows(VacademyException.class, () -> staff.update(boardA,
                body(UpdateBoardRequestDTO.class, "{\"name\":\"Back\"}"), teacherA)).getStatus());
        assertEquals(HttpStatus.NOT_FOUND, assertThrows(VacademyException.class, () -> staff.delete(boardA, teacherA)).getStatus());
        assertEquals(List.of(), learnerList(learner1, batch1));
        assertUnavailable(learnerBoard(learner1, boardA));

        assertEquals(row, boardRow(boardA), "nothing after the delete changed the row");
        assertEquals(sceneA, storedScene(boardA));
        // The other boards of the batch are untouched.
        assertEquals(List.of(branchBoard, boardB).stream().sorted().toList(), listIds(teacherA, batch1).stream().sorted().toList());
    }

    @Test
    @Order(12)
    void theInstituteSettingDecidesWhetherANewBoardStartsShared() {
        CustomUserDetails admin = principal("auto-admin-" + run, "ADMIN");
        ClassBoardDTO before = create(admin, autoShareInst, autoShareInst, autoShareBatch, "Before");
        assertFalse(before.isSharedWithLearners());

        // Saved the way the admin settings screen saves any setting; the same setting class notes reads.
        instituteSettingManager.saveGenericSetting(admin, autoShareInst, "CLASS_NOTES_SETTING",
                new GenericSettingRequest("Class notes", Map.of("autoShareWithLearners", true)));
        ClassBoardDTO after = create(admin, autoShareInst, autoShareInst, autoShareBatch, "After");
        assertTrue(after.isSharedWithLearners());
        assertEquals(true, boardRow(after.getId()).get("shared_with_learners"));
        assertEquals(false, boardRow(before.getId()).get("shared_with_learners"), "only new boards");

        instituteSettingManager.saveGenericSetting(admin, autoShareInst, "CLASS_NOTES_SETTING",
                new GenericSettingRequest("Class notes", Map.of("autoShareWithLearners", false)));
        assertFalse(create(admin, autoShareInst, autoShareInst, autoShareBatch, "Off again").isSharedWithLearners());
    }

    @Test
    @Order(13)
    void theJsonCarriesExactlyTheKeysOfTheSpec() {
        Set<String> item = Set.of("id", "name", "shared_with_learners", "version", "updated_at", "updated_by", "created_at");
        ClassBoardDTO created = create(teacherA, inst, inst, batch1, "Keys");
        assertEquals(item, keys(json(created)));
        JsonNode listed = json(list(teacherA, inst, inst, batch1));
        assertTrue(listed.isArray());
        listed.forEach(node -> assertEquals(item, keys(node)));
        assertEquals(item, keys(json(update(teacherA, created.getId(), "{\"shared\":true}"))));

        Set<String> detail = new TreeSet<>(item);
        detail.add("scene_json");
        assertEquals(detail, keys(json(read(teacherA, created.getId()))));
        saveOk(teacherA, created.getId(), scene("keys"), 0);
        JsonNode read = json(read(teacherA, created.getId()));
        assertEquals(detail, keys(read));
        assertTrue(read.get("scene_json").isTextual(), "the scene is a string, not embedded JSON");
        assertTrue(read.get("updated_at").isTextual());
        assertTrue(read.get("created_at").isTextual());
        assertEquals(java.time.Instant.parse(read.get("updated_at").asText()), read(teacherA, created.getId()).getUpdatedAt());

        assertEquals(Set.of("version"), keys(json(save(teacherA, created.getId(), scene("keys-2"), 1).getBody())));
        assertEquals(Set.of("code", "version"), keys(json(save(teacherA, created.getId(), scene("keys-3"), 1).getBody())));

        JsonNode learnerItems = json(learnerList(learner1, batch1));
        assertEquals(1, learnerItems.size());
        assertEquals(Set.of("id", "name", "updated_at"), keys(learnerItems.get(0)));
        JsonNode learnerBoard = json(learnerBoard(learner1, created.getId()));
        assertEquals(Set.of("available", "id", "name", "updated_at", "scene_json"), keys(learnerBoard));
        assertFalse(learnerBoard.toString().contains(teacherA.getUserId()), "no teacher ids for learners");
        assertFalse(learnerItems.toString().contains(teacherA.getUserId()));
        assertEquals(Set.of("available"), keys(json(learnerBoard(stranger, created.getId()))));

        // The request bodies are read with the names the admin app sends.
        SaveSceneRequestDTO save = sceneBody("{}", 7);
        assertEquals("{}", save.getSceneJson());
        assertEquals(7, save.getBaseVersion());
        UpdateBoardRequestDTO upd = body(UpdateBoardRequestDTO.class, "{\"name\":\"n\",\"shared\":true}");
        assertEquals("n", upd.getName());
        assertEquals(true, upd.getShared());
        assertNotEquals(null, createBody(inst, batch1, "n").getPackageSessionId());
    }

    @Test
    @Order(14)
    void theRoutesAreMappedAsTheSpecNamesThemAndClosedWithoutAToken() throws Exception {
        Set<String> mapped = new TreeSet<>();
        handlerMapping.getHandlerMethods().forEach((info, method) -> {
            if (method.getBeanType().getPackageName().startsWith("vacademy.io.admin_core_service.features.class_board")) {
                info.getMethodsCondition().getMethods().forEach(verb ->
                        info.getPatternValues().forEach(pattern -> mapped.add(verb + " " + pattern)));
            }
        });
        assertEquals(new TreeSet<>(List.of(
                "GET " + ROOT + "/staff/boards",
                "POST " + ROOT + "/staff/boards",
                "GET " + ROOT + "/staff/boards/{boardId}",
                "PUT " + ROOT + "/staff/boards/{boardId}/scene",
                "PUT " + ROOT + "/staff/boards/{boardId}",
                "DELETE " + ROOT + "/staff/boards/{boardId}",
                "GET " + ROOT + "/staff/slide-boards",
                "GET " + ROOT + "/learner/boards",
                "GET " + ROOT + "/learner/boards/{boardId}",
                "GET " + ROOT + "/learner/slide-boards")), mapped);

        List<String> statuses = new ArrayList<>();
        for (String path : List.of(
                "/staff/boards?instituteId=" + inst + "&packageSessionId=" + batch1,
                "/staff/boards/" + boardB,
                "/learner/boards?packageSessionId=" + batch1,
                "/learner/boards/" + boardB)) {
            HttpResponse<String> response = http("GET", path, null, null);
            statuses.add(path.replaceAll("[0-9a-f-]{36}", "{id}") + " -> " + response.statusCode());
            assertTrue(response.statusCode() == 401 || response.statusCode() == 403, path + " -> " + response.statusCode());
            assertFalse(response.body().contains("scene_json"), response.body());
            assertFalse(response.body().contains("Revision"), response.body());
        }
        HttpResponse<String> put = http("PUT", "/staff/boards/" + boardB + "/scene", null, sceneJsonBody(scene("anon"), 12));
        assertTrue(put.statusCode() == 401 || put.statusCode() == 403);
        assertEquals(12, boardRow(boardB).get("version"));
        System.out.println("CLASS_BOARD_PROOF_NO_TOKEN " + statuses);
    }

    // ------------------------------------------------------- boards under a slide

    /** A board holding the slide once; {@code removed} marks that element as taken off the board. */
    private static String sceneWithSlide(String slideId, boolean removed) {
        return "{\"v\":1,\"elements\":[{\"id\":\"x\",\"type\":\"embeddable\",\"isDeleted\":" + removed
                + ",\"customData\":{\"vboard\":{\"kind\":\"deck\",\"slide_id\":\"" + slideId + "\"}}}],\"files\":{}}";
    }

    private String boardWith(CustomUserDetails user, String batch, String name, String scene) {
        String id = create(user, inst, inst, batch, name).getId();
        saveOk(user, id, scene, 0);
        return id;
    }

    private List<String> slideBoardNames(CustomUserDetails user, String slideId) {
        as(inst);
        return staff.slideBoards(inst, slideId, user).getBody().stream().map(SlideBoardDTO::getName).toList();
    }

    private List<String> learnerSlideBoardNames(CustomUserDetails user, String batch, String slideId) {
        as(inst);
        return learner.slideBoards(batch, slideId, user).getBody().stream().map(SlideBoardDTO::getName).toList();
    }

    @Test
    @Order(15)
    void aSlideListsTheBoardsItIsPlacedOnForThoseWhoMaySeeThem() {
        String slide = "slide-" + UUID.randomUUID();
        String alpha = boardWith(teacherA, batch1, "Alpha " + run, sceneWithSlide(slide, false));
        boardWith(teacherA, batch1, "Beta " + run, sceneWithSlide("another-" + slide, false));
        boardWith(teacherA, batch1, "Gamma " + run, sceneWithSlide(slide, true));
        boardWith(teacherB, batch2, "Delta " + run, sceneWithSlide(slide, false));
        update(teacherA, alpha, "{\"shared\":true}");

        // Admins: every board holding it, most recently used first; a removed slide and another slide do not count.
        assertEquals(List.of("Alpha " + run, "Delta " + run), slideBoardNames(otherAdmin, slide));
        as(inst);
        SlideBoardDTO first = staff.slideBoards(inst, slide, otherAdmin).getBody().get(0);
        assertEquals(batch1, first.getPackageSessionId());
        assertTrue(first.getBatchName().startsWith("Physics"), first.getBatchName());
        assertNotEquals(null, first.getUpdatedAt());

        // Other staff: the batches they teach, and their own boards.
        assertEquals(List.of("Alpha " + run), slideBoardNames(branchTeacher, slide));
        assertEquals(List.of("Alpha " + run), slideBoardNames(teacherA, slide));
        assertEquals(List.of("Delta " + run), slideBoardNames(teacherB, slide));

        // Learners: their own batch, shared boards only, no batch details.
        assertEquals(List.of("Alpha " + run), learnerSlideBoardNames(learner1, batch1, slide));
        as(inst);
        SlideBoardDTO seen = learner.slideBoards(batch1, slide, learner1).getBody().get(0);
        assertEquals(null, seen.getPackageSessionId());
        assertEquals(null, seen.getBatchName());
        assertEquals(List.of(), learnerSlideBoardNames(learner2, batch2, slide), "Delta is not shared");
        assertEquals(List.of(), learnerSlideBoardNames(learner2, batch1, slide), "not their batch");
        assertEquals(List.of(), learnerSlideBoardNames(expiredLearner, batch1, slide));

        // Another institute's staff, and learners on the staff route, are refused.
        as(otherInst);
        assertThrows(RuntimeException.class, () -> staff.slideBoards(inst, slide, otherAdmin));
        as(inst);
        assertThrows(RuntimeException.class, () -> staff.slideBoards(inst, slide, learner1));
    }
}
