package vacademy.io.assessment_service.features.assessment_folder.service;

import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.domain.EntityScan;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.util.ReflectionTestUtils;
import vacademy.io.assessment_service.features.assessment_folder.dto.AssessmentFolderDto;
import vacademy.io.assessment_service.features.assessment_folder.dto.AssessmentFolderRequest;
import vacademy.io.assessment_service.features.assessment_folder.dto.LearnerFolderListRequest;
import vacademy.io.assessment_service.features.assessment_folder.dto.LearnerFolderListResponse;
import vacademy.io.assessment_service.features.assessment_folder.dto.MoveFolderRequest;
import vacademy.io.assessment_service.features.assessment_folder.repository.AssessmentFolderMappingRepository;
import vacademy.io.assessment_service.features.assessment_folder.repository.AssessmentFolderRepository;
import vacademy.io.common.exceptions.VacademyException;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Subfolders against real Postgres, through the real native and derived queries.
 * Everything rolls back. Skipped unless ASSESSMENT_TEST_DB_URL is set, so CI stays green.
 * <pre>
 *   institute A, learner in batch b1:
 *     eng (ACTIVE)          t1, t8 (draft)
 *       gram (ACTIVE)       t2, t3
 *         tenses (ACTIVE)   t4
 *     hid (HIDDEN)          t5
 *       hidChild (ACTIVE)   t6
 *     other (ACTIVE)        t7 (only batch b2, not this learner)
 *     not in a folder       t9
 *   institute B: folder "b-folder" with tb
 * </pre>
 */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@ContextConfiguration(classes = AssessmentFolderNestingPersistenceTest.OrmOnlyConfig.class)
@EnabledIfEnvironmentVariable(named = "ASSESSMENT_TEST_DB_URL", matches = ".+")
class AssessmentFolderNestingPersistenceTest {

    private static final String A = "zz-afn-inst-a";
    private static final String B = "zz-afn-inst-b";

    @Configuration
    @EntityScan(basePackages = "vacademy.io")
    @EnableJpaRepositories(basePackages = "vacademy.io.assessment_service.features.assessment_folder.repository")
    static class OrmOnlyConfig {
    }

    @DynamicPropertySource
    static void datasource(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> System.getenv("ASSESSMENT_TEST_DB_URL"));
        registry.add("spring.datasource.username", () -> System.getenv().getOrDefault("ASSESSMENT_TEST_DB_USER", ""));
        registry.add("spring.datasource.password", () -> System.getenv().getOrDefault("ASSESSMENT_TEST_DB_PASSWORD", ""));
        registry.add("spring.flyway.enabled", () -> "false");
        registry.add("spring.jpa.hibernate.ddl-auto", () -> "none");
    }

    @Autowired
    private EntityManager entityManager;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private AssessmentFolderRepository folderRepository;
    @Autowired
    private AssessmentFolderMappingRepository mappingRepository;

    private AssessmentFolderService service;
    private String eng;
    private String gram;
    private String tenses;
    private String hid;
    private String hidChild;
    private String other;

    @BeforeEach
    void setUp() throws Exception {
        // Inside the test transaction: tables (if missing) and rows roll back with everything else.
        jdbc.execute(Files.readString(Path.of("src/main/resources/db/migration/V56__assessment_folders.sql")));
        for (String id : List.of("t1", "t2", "t3", "t4", "t5", "t6", "t9")) test(id, A, "PUBLISHED", "zz-afn-b1");
        test("t7", A, "PUBLISHED", "zz-afn-b2");
        test("t8", A, "DRAFT", "zz-afn-b1");
        test("tb", B, "PUBLISHED", "zz-afn-b1");

        service = new AssessmentFolderService();
        ReflectionTestUtils.setField(service, "folderRepository", folderRepository);
        ReflectionTestUtils.setField(service, "mappingRepository", mappingRepository);

        eng = create(A, "English", null, "ACTIVE", "t1", "t8");
        gram = create(A, "Grammar", eng, "ACTIVE", "t2", "t3");
        tenses = create(A, "Tenses", gram, "ACTIVE", "t4");
        hid = create(A, "Hidden", null, "HIDDEN", "t5");
        hidChild = create(A, "Hidden child", hid, "ACTIVE", "t6");
        other = create(A, "Other batch", null, "ACTIVE", "t7");
        create(B, "b-folder", null, "ACTIVE", "tb");
        entityManager.flush();
        entityManager.clear();
    }

    private void test(String id, String institute, String status, String batch) {
        String full = "zz-afn-" + id;
        jdbc.update("INSERT INTO assessment (id, name, play_mode, evaluation_type, can_switch_section, "
                + "assessment_visibility, status, assessment_type) VALUES (?, ?, 'EXAM', 'AUTO', false, 'PRIVATE', ?, 'ASSESSMENT')",
                full, "Test " + id, status);
        jdbc.update("INSERT INTO assessment_institute_mapping (id, assessment_id, institute_id) VALUES (?, ?, ?)",
                "aim-" + full, full, institute);
        jdbc.update("INSERT INTO assessment_batch_registration (id, assessment_id, batch_id, institute_id, status) "
                + "VALUES (?, ?, ?, ?, 'ACTIVE')", "abr-" + full, full, batch, institute);
    }

    private String create(String institute, String name, String parentId, String status, String... tests) {
        AssessmentFolderRequest request = new AssessmentFolderRequest();
        request.setName(name);
        request.setParentId(parentId);
        request.setStatus(status);
        request.setAssessmentIds(new ArrayList<>(List.of(tests).stream().map(t -> "zz-afn-" + t).toList()));
        String id = service.create(null, institute, request).getId();
        entityManager.flush();
        return id;
    }

    private LearnerFolderListResponse learner(Boolean nested, String parentId) {
        LearnerFolderListRequest request = new LearnerFolderListRequest();
        request.setBatchIds(new ArrayList<>(List.of("zz-afn-b1")));
        request.setUserIds(new ArrayList<>(List.of("zz-afn-user")));
        request.setAssessmentTypes(new ArrayList<>(List.of("ASSESSMENT")));
        request.setNested(nested);
        request.setParentId(parentId);
        return service.listForLearner(A, request);
    }

    private static List<String> ids(List<AssessmentFolderDto> folders) {
        return folders.stream().map(AssessmentFolderDto::getId).toList();
    }

    private static Map<String, Long> totals(List<AssessmentFolderDto> folders) {
        return folders.stream().collect(Collectors.toMap(AssessmentFolderDto::getId, AssessmentFolderDto::getTotalCount));
    }

    @Test
    @DisplayName("old flat answer (older apps): every active folder with a visible test, direct counts, Others as before")
    void flatAnswerAsBefore() {
        LearnerFolderListResponse flat = learner(null, null);
        assertEquals(List.of(eng, gram, tenses, hidChild), ids(flat.getFolders()));
        assertEquals(List.of(1L, 2L, 1L, 1L), flat.getFolders().stream().map(AssessmentFolderDto::getAssessmentCount).toList());
        // t9 (no folder) + t5 (its folder is hidden).
        assertEquals(2L, flat.getUnfiledCount());
        assertNull(flat.getNested());
    }

    @Test
    @DisplayName("nested top level: parents with totals of everything under them; a hidden folder's subfolder in its place")
    void nestedTopLevel() {
        LearnerFolderListResponse top = learner(true, null);
        assertEquals(List.of(eng, hidChild), ids(top.getFolders()));
        assertEquals(Map.of(eng, 4L, hidChild, 1L), totals(top.getFolders()));
        assertEquals(1L, top.getFolders().get(0).getSubfolderCount());
        assertEquals(2L, top.getUnfiledCount());
    }

    @Test
    @DisplayName("nested inside: subfolders, the open folder and the path above it")
    void nestedInside() {
        LearnerFolderListResponse inEng = learner(true, eng);
        assertEquals(List.of(gram), ids(inEng.getFolders()));
        assertEquals(3L, inEng.getFolders().get(0).getTotalCount());
        assertEquals(eng, inEng.getParent().getId());
        assertEquals(1L, inEng.getParent().getAssessmentCount());
        assertTrue(inEng.getPath().isEmpty());

        LearnerFolderListResponse inGram = learner(true, gram);
        assertEquals(List.of(tenses), ids(inGram.getFolders()));
        assertEquals(List.of(eng), ids(inGram.getPath()));

        // A hidden folder or another institute's folder opens empty.
        assertNull(learner(true, hid).getParent());
        assertTrue(learner(true, hid).getFolders().isEmpty());
    }

    @Test
    @DisplayName("learner list: live and upcoming counts follow the bound times and roll up into parents")
    void learnerLiveAndUpcomingCounts() {
        // t2 (in gram) is open now, t4 (in tenses) opens tomorrow, t1 (in eng) closed yesterday.
        jdbc.update("UPDATE assessment SET bound_start_time = now() AT TIME ZONE 'UTC' - interval '1 hour', "
                + "bound_end_time = now() AT TIME ZONE 'UTC' + interval '1 hour' WHERE id = 'zz-afn-t2'");
        jdbc.update("UPDATE assessment SET bound_start_time = now() AT TIME ZONE 'UTC' + interval '1 day', "
                + "bound_end_time = now() AT TIME ZONE 'UTC' + interval '2 day' WHERE id = 'zz-afn-t4'");
        jdbc.update("UPDATE assessment SET bound_start_time = now() AT TIME ZONE 'UTC' - interval '2 day', "
                + "bound_end_time = now() AT TIME ZONE 'UTC' - interval '1 day' WHERE id = 'zz-afn-t1'");
        entityManager.flush();
        entityManager.clear();

        Map<String, AssessmentFolderDto> top = learner(true, null).getFolders().stream()
                .collect(Collectors.toMap(AssessmentFolderDto::getId, f -> f));
        assertEquals(1L, top.get(eng).getLiveCount());
        assertEquals(1L, top.get(eng).getUpcomingCount());

        Map<String, AssessmentFolderDto> inEng = learner(true, eng).getFolders().stream()
                .collect(Collectors.toMap(AssessmentFolderDto::getId, f -> f));
        assertEquals(1L, inEng.get(gram).getLiveCount());
        assertEquals(1L, inEng.get(gram).getUpcomingCount());

        // The flat list older apps read carries the folder's own counts.
        Map<String, AssessmentFolderDto> flat = learner(null, null).getFolders().stream()
                .collect(Collectors.toMap(AssessmentFolderDto::getId, f -> f));
        assertEquals(0L, flat.get(eng).getLiveCount());
        assertEquals(1L, flat.get(gram).getLiveCount());
        assertEquals(1L, flat.get(tenses).getUpcomingCount());
    }

    @Test
    @DisplayName("admin list: every folder with its parent, direct counts incl. drafts")
    void adminList() {
        Map<String, AssessmentFolderDto> byId = service.listForAdmin(A).stream()
                .collect(Collectors.toMap(AssessmentFolderDto::getId, f -> f));
        assertEquals(6, byId.size());
        assertNull(byId.get(eng).getParentId());
        assertEquals(eng, byId.get(gram).getParentId());
        assertEquals(gram, byId.get(tenses).getParentId());
        assertEquals(2L, byId.get(eng).getAssessmentCount());
        assertNull(byId.get(eng).getTotalCount());
    }

    @Test
    @DisplayName("move: no loops, no other institute; to top level and back")
    void moveFolder() {
        assertThrows(VacademyException.class, () -> service.moveFolder(A, new MoveFolderRequest(eng, tenses)));
        assertThrows(VacademyException.class, () -> service.moveFolder(A, new MoveFolderRequest(eng, eng)));
        String bFolder = folderRepository.findByInstituteIdOrderByDisplayOrderAscCreatedAtAsc(B).get(0).getId();
        assertThrows(VacademyException.class, () -> service.moveFolder(A, new MoveFolderRequest(eng, bFolder)));
        assertThrows(VacademyException.class, () -> service.moveFolder(B, new MoveFolderRequest(eng, null)));

        service.moveFolder(A, new MoveFolderRequest(tenses, " "));
        entityManager.flush();
        LearnerFolderListResponse top = learner(true, null);
        assertEquals(List.of(eng, hidChild, tenses), ids(top.getFolders()));
        assertEquals(3L, totals(top.getFolders()).get(eng));

        service.moveFolder(A, new MoveFolderRequest(tenses, gram));
        entityManager.flush();
        assertEquals(4L, totals(learner(true, null).getFolders()).get(eng));
    }

    @Test
    @DisplayName("delete: subfolders move up with their tests; the folder's own tests go to Others")
    void deleteKeepsSubfolders() {
        service.delete(A, gram);
        entityManager.flush();
        entityManager.clear();
        assertEquals(eng, folderRepository.findById(tenses).orElseThrow().getParentId());
        assertTrue(folderRepository.findById(gram).isEmpty());

        LearnerFolderListResponse top = learner(true, null);
        assertEquals(2L, totals(top.getFolders()).get(eng));
        // t2, t3 left with the deleted folder: now in Others with t9 and t5.
        assertEquals(4L, top.getUnfiledCount());
        assertEquals(List.of(tenses), ids(learner(true, eng).getFolders()));
    }

    @Test
    @DisplayName("create under another institute's folder is refused")
    void createUnderForeignParent() {
        String bFolder = folderRepository.findByInstituteIdOrderByDisplayOrderAscCreatedAtAsc(B).get(0).getId();
        AssessmentFolderRequest request = new AssessmentFolderRequest();
        request.setName("Sneaky");
        request.setParentId(bFolder);
        assertThrows(VacademyException.class, () -> service.create(null, A, request));
        assertEquals(6, service.listForAdmin(A).size());
    }
}
