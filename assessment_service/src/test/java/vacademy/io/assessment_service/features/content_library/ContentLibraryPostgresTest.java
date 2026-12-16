package vacademy.io.assessment_service.features.content_library;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ScriptUtils;
import vacademy.io.assessment_service.features.content_library.dto.ContentLibraryDtos.FilterRequest;
import vacademy.io.assessment_service.features.content_library.dto.ContentLibraryDtos.ImportItem;
import vacademy.io.assessment_service.features.content_library.dto.ContentLibraryDtos.ImportRequest;
import vacademy.io.assessment_service.features.content_library.dto.ContentLibraryDtos.Interest;
import vacademy.io.assessment_service.features.content_library.dto.ContentLibraryDtos.Material;
import vacademy.io.assessment_service.features.content_library.dto.ContentLibraryDtos.Pack;
import vacademy.io.assessment_service.features.content_library.service.ContentLibraryFiles;
import vacademy.io.assessment_service.features.content_library.service.ContentLibraryService;
import vacademy.io.assessment_service.features.content_library.service.ContentLibraryStore;
import vacademy.io.assessment_service.features.question_library.entity.QuestionLibraryNode;
import vacademy.io.assessment_service.features.question_library.repository.QuestionLibraryNodeRepository;
import vacademy.io.assessment_service.features.question_library.service.QuestionLibraryScope;
import vacademy.io.common.exceptions.VacademyException;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * The real SQL on a real Postgres, with the real V61 and V82 scripts. Skipped unless
 * CONTENT_LIBRARY_TEST_DB_URL points at an empty throwaway database: it drops its tables.
 */
@EnabledIfEnvironmentVariable(named = "CONTENT_LIBRARY_TEST_DB_URL", matches = "jdbc:postgresql://(localhost|127\\.0\\.0\\.1).*")
class ContentLibraryPostgresTest {

    private static final String OWNER = "owner";
    private static final String CLIENT = "client";

    private JdbcTemplate jdbc;
    private ContentLibraryStore store;
    private ContentLibraryFiles files;
    private ContentLibraryService service;
    private final List<QuestionLibraryNode> nodes = new ArrayList<>();
    private Set<String> hidden = Set.of();

    @BeforeEach
    void setUp() throws Exception {
        var ds = new DriverManagerDataSource(System.getenv("CONTENT_LIBRARY_TEST_DB_URL"), "postgres", "pw");
        jdbc = new JdbcTemplate(ds);
        jdbc.execute("DROP TABLE IF EXISTS content_library_interest, content_library_material_node, content_library_material, "
                + "question_library_version, question_library_mapping, question_library_node CASCADE");
        try (var c = ds.getConnection()) {
            ScriptUtils.executeSqlScript(c, new ClassPathResource("db/migration/V61__question_library.sql"));
            ScriptUtils.executeSqlScript(c, new ClassPathResource("db/migration/V82__content_library_material.sql"));
        }
        store = new ContentLibraryStore(new NamedParameterJdbcTemplate(ds));
        files = mock(ContentLibraryFiles.class);
        when(files.canCopyFrom(anyString())).thenAnswer(i -> i.getArgument(0, String.class).startsWith("https://obj.diksha.gov.in/")
                || i.getArgument(0, String.class).startsWith("https://files.odev.oci.diksha.gov.in/"));
        when(files.reserve(anyString())).thenAnswer(i -> UUID.randomUUID().toString());

        QuestionLibraryNodeRepository repo = mock(QuestionLibraryNodeRepository.class);
        when(repo.findByInstituteIdAndStatusOrderByDisplayOrderAscCreatedAtAsc(any(), any())).thenAnswer(i -> List.copyOf(nodes));
        when(repo.findMaxDisplayOrder(any(), any())).thenAnswer(i -> nodes.size());
        when(repo.saveAndFlush(any())).thenAnswer(i -> {
            QuestionLibraryNode n = i.getArgument(0);
            n.setId(UUID.randomUUID().toString());
            jdbc.update("INSERT INTO question_library_node (id, institute_id, parent_id, name, display_order) VALUES (?,?,?,?,?)",
                    n.getId(), n.getInstituteId(), n.getParentId(), n.getName(), n.getDisplayOrder());
            nodes.add(n);
            return n;
        });
        QuestionLibraryScope scope = mock(QuestionLibraryScope.class);
        when(scope.of(anyString())).thenAnswer(i -> new QuestionLibraryScope.View(OWNER, OWNER.equals(i.getArgument(0)),
                nodes.stream().filter(n -> OWNER.equals(i.getArgument(0)) || !hidden.contains(n.getId())).toList(), Set.of()));
        service = new ContentLibraryService(store, files, scope, repo);
    }

    private static ImportItem item(String ref, String title, String kind, String chapter, String licence, long plays) {
        return new ImportItem(List.of("NCERT", "Class 10", "Science", chapter), kind,
                "INTERACTIVE".equals(kind) ? "LINK" : "FILE", title, null, "English", "DIKSHA",
                ref, null, "https://obj.diksha.gov.in/" + ref, null, 10L, licence, "CBSE via DIKSHA", plays, null);
    }

    private String node(String name) {
        return nodes.stream().filter(n -> n.getName().equals(name)).findFirst().orElseThrow().getId();
    }

    @Test
    void importsOnceAndRefusesLicencesWeMayNotSell() {
        var items = List.of(item("1", "Ohm's law", "VIDEO", "Electricity", "CC BY 4.0", 5),
                item("2", "Notes", "PDF", "Electricity", "CC BY-SA 4.0", 1),
                item("3", "NC", "PDF", "Electricity", "CC BY-NC-SA 4.0", 1),
                item("4", "ND", "PDF", "Electricity", "CC BY-ND 4.0", 1));
        var first = service.importItems(OWNER,  "u", new ImportRequest(items, false));
        assertThat(first.saved()).isEqualTo(2);
        assertThat(first.errors()).hasSize(2);
        assertThat(first.nodesCreated()).isEqualTo(4);
        var again = service.importItems(OWNER,  "u", new ImportRequest(items, false));
        assertThat(again.nodesCreated()).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM content_library_material", Long.class)).isEqualTo(2);
        var counts = service.counts(CLIENT);
        assertThat(counts.byNode().get(node("NCERT"))).containsEntry("VIDEO", 1L).containsEntry("PDF", 1L);
    }

    @Test
    void aHiddenTopicIsHiddenEverywhere() {
        service.importItems(OWNER,  "u", new ImportRequest(List.of(item("1", "Ohm's law", "VIDEO", "Electricity", "CC BY 4.0", 5),
                item("2", "Nerves", "VIDEO", "Control", "CC BY 4.0", 5)), false));
        String id = service.list(CLIENT, new FilterRequest(List.of(node("Electricity")), null, null, null, false), 0, 10).content().get(0).id();
        hidden = Set.of(node("Electricity"));
        assertThat(service.list(CLIENT, null, 0, 10).content()).extracting(Material::title).containsExactly("Nerves");
        assertThat(service.list(CLIENT, new FilterRequest(List.of(node("Electricity")), null, null, null, false), 0, 10).content()).isEmpty();
        assertThatThrownBy(() -> service.prepare(CLIENT, List.of(id))).isInstanceOf(VacademyException.class);
        assertThat(service.list(OWNER, null, 0, 10).totalElements()).isEqualTo(2);
    }

    @Test
    void countsCanBeAskedForOneCourseOrTheFirstLevels() {
        service.importItems(OWNER, "u", new ImportRequest(List.of(item("1", "Ohm's law", "VIDEO", "Electricity", "CC BY 4.0", 5),
                new ImportItem(List.of("Goa Board", "Class 9"), "PDF", "FILE", "Notes", null, "English", "DIKSHA", "2", null,
                        "https://obj.diksha.gov.in/2", null, 10L, "CC BY 4.0", "Goa via DIKSHA", 1L, null)), false));
        var first = service.counts(CLIENT, 2, null);
        assertThat(first.byNode()).containsOnlyKeys(node("NCERT"), node("Class 10"), node("Goa Board"), node("Class 9"));
        assertThat(first.byNode().get(node("NCERT"))).containsEntry("VIDEO", 1L);
        assertThat(first.total()).containsEntry("VIDEO", 1L).containsEntry("PDF", 1L);
        assertThat(service.counts(CLIENT, null, node("Science")).byNode())
                .containsOnlyKeys(node("NCERT"), node("Class 10"), node("Science"), node("Electricity"));
        hidden = Set.of(node("Electricity"));
        assertThat(service.counts(CLIENT, null, node("Electricity")).byNode()).isEmpty();
    }

    @Test
    void searchTreatsPercentAndUnderscoreAsText() {
        service.importItems(OWNER,  "u", new ImportRequest(List.of(item("1", "100% marks", "VIDEO", "Electricity", "CC BY 4.0", 5),
                item("2", "Nerves", "VIDEO", "Control", "CC BY 4.0", 5)), false));
        assertThat(service.list(CLIENT, new FilterRequest(null, null, null, "%", false), 0, 10).totalElements()).isEqualTo(1);
        assertThat(service.list(CLIENT, new FilterRequest(null, null, null, "_", false), 0, 10).totalElements()).isZero();
        assertThat(service.list(CLIENT, new FilterRequest(null, null, null, "NERV", false), 0, 10).totalElements()).isEqualTo(1);
    }

    @Test
    void oneFileIsReservedOnceAndTheQueueRetriesThenGivesUp() {
        service.importItems(OWNER,  "u", new ImportRequest(List.of(item("1", "Ohm's law", "VIDEO", "Electricity", "CC BY 4.0", 5)), false));
        String id = service.list(CLIENT, null, 0, 10).content().get(0).id();
        String file = service.prepare(CLIENT, List.of(id)).get(0).fileId();
        assertThat(file).isNotBlank();
        assertThat(service.prepare("another", List.of(id)).get(0).fileId()).isEqualTo(file);
        assertThat(store.reserveFile(id, "other")).isFalse();

        assertThat(store.claimCopy()).isPresent();
        assertThat(store.claimCopy()).as("nobody else takes a copy that is running").isEmpty();
        store.copyFailed(id, "boom");
        assertThat(store.claimCopy()).as("waits before trying again").isEmpty();
        for (int i = 2; i <= 5; i++) {
            jdbc.update("UPDATE content_library_material SET copy_started_at = now() - interval '3 hours'");
            assertThat(store.claimCopy().orElseThrow().attempts()).isEqualTo(i);
            store.copyFailed(id, "boom");
        }
        assertThat(service.list(CLIENT, null, 0, 10).content().get(0).copyStatus()).isEqualTo("FAILED");
        assertThat(store.claimCopy()).isEmpty();
        assertThat(service.prepare(CLIENT, List.of(id)).get(0).fileId()).as("a retry keeps the same file").isEqualTo(file);
        assertThat(store.claimCopy()).isPresent();
        store.copyDone(id, 42);
        assertThat(service.list(CLIENT, null, 0, 10).content().get(0).copyStatus()).isEqualTo("READY");
    }

    @Test
    void remembersWhatAnInstituteTeaches() {
        service.importItems(OWNER,  "u", new ImportRequest(List.of(item("1", "Ohm's law", "VIDEO", "Electricity", "CC BY 4.0", 5)), false));
        assertThat(service.interest(CLIENT).chosen()).isFalse();
        service.saveInterest(CLIENT, "u", new Interest(true, List.of(node("Class 10"), "not-a-topic"), List.of("English")));
        assertThat(service.interest(CLIENT)).isEqualTo(new Interest(true, List.of(node("Class 10")), List.of("English")));
    }

    @Test
    void realClass10FilesMakeAFullCourse() throws Exception {
        String dir = System.getenv("CONTENT_LIBRARY_SAMPLE_DIR");
        org.junit.jupiter.api.Assumptions.assumeTrue(dir != null);
        ObjectMapper mapper = new ObjectMapper().setPropertyNamingStrategy(PropertyNamingStrategies.SNAKE_CASE);
        int saved = 0;
        for (String name : List.of("Science", "Mathematics")) {
            List<ImportItem> all = mapper.readValue(Files.readString(Path.of(dir, "import_class10_" + name + ".json")), ImportRequest.class).items();
            for (int i = 0; i < all.size(); i += 200) {
                var done = service.importItems(OWNER,  "u", new ImportRequest(all.subList(i, Math.min(all.size(), i + 200)), false));
                assertThat(done.errors()).isEmpty();
                saved += done.saved();
            }
        }
        Pack pack = service.pack(CLIENT, node("Science"), List.of("English"));
        System.out.println("SAVED " + saved + " COUNTS " + service.counts(CLIENT).total());
        pack.chapters().forEach(c -> System.out.println("PACK " + c.name() + " -> "
                + c.materials().stream().map(m -> m.kind() + ":" + m.title()).toList()));
        assertThat(pack.chapters()).hasSize(13).allSatisfy(c -> assertThat(c.materials()).isNotEmpty());
    }

    @Test
    void aDifferentDashOrCaseIsTheSameTopic() {
        service.importItems(OWNER,  "u", new ImportRequest(List.of(item("1", "A", "VIDEO", "Light \u2013 Reflection", "CC BY 4.0", 5)), false));
        assertThat(service.importItems(OWNER,  "u", new ImportRequest(List.of(
                item("2", "B", "VIDEO", "light - reflection", "CC BY 4.0", 5)), false)).nodesCreated()).isZero();
    }

    @Test
    void partsOfOneSeriesComeInOrder() {
        service.importItems(OWNER,  "u", new ImportRequest(List.of(item("1", "Acids, Part-III", "VIDEO", "Acids", "CC BY 4.0", 9),
                item("2", "Acids, Part-II", "VIDEO", "Acids", "CC BY 4.0", 8), item("3", "Soap", "VIDEO", "Acids", "CC BY 4.0", 7),
                item("4", "Acids, Part-I", "VIDEO", "Acids", "CC BY 4.0", 6)), false));
        assertThat(service.pack(CLIENT, node("Science"), null).chapters().get(0).materials()).extracting(Material::title)
                .containsExactly("Acids, Part-I", "Acids, Part-II", "Acids, Part-III", "Soap");
    }

    @Test
    void aTopicWithActivitiesOnlyStillGivesACourse() {
        service.importItems(OWNER, "u", new ImportRequest(List.of(
                item("1", "Circuit kit", "INTERACTIVE", "Electricity", "CC BY 4.0", 5),
                item("2", "Acids", "VIDEO", "Acids", "CC BY 4.0", 5),
                item("3", "pH scale", "INTERACTIVE", "Acids", "CC BY 4.0", 9)), false));
        assertThat(service.pack(CLIENT, node("Science"), null).chapters())
                .flatExtracting(c -> c.materials()).extracting(Material::title)
                .containsExactlyInAnyOrder("Circuit kit", "Acids");
    }

    @Test
    void onlyTheOwnerSeesItemsUntilTheyAreApproved() {
        var items = new ImportRequest(List.of(item("1", "Good", "VIDEO", "Electricity", "CC BY 4.0", 5),
                item("2", "Bad", "VIDEO", "Electricity", "CC BY 4.0", 5)), true);
        service.importItems(OWNER, "u", items);
        assertThat(service.counts(CLIENT).total()).isEmpty();
        assertThat(service.counts(CLIENT).waiting()).isZero();
        assertThat(service.list(CLIENT, null, 0, 10).content()).isEmpty();
        assertThat(service.list(CLIENT, new FilterRequest(null, null, null, null, true), 0, 10).content()).isEmpty();
        assertThat(service.pack(CLIENT, node("Science"), null).chapters()).isEmpty();
        assertThat(service.counts(OWNER).waiting()).isEqualTo(2);
        var waiting = service.list(OWNER, new FilterRequest(null, null, null, null, true), 0, 10).content();
        assertThat(waiting).hasSize(2);
        String good = waiting.stream().filter(m -> m.title().equals("Good")).findFirst().orElseThrow().id();
        String bad = waiting.stream().filter(m -> m.title().equals("Bad")).findFirst().orElseThrow().id();
        assertThatThrownBy(() -> service.prepare(CLIENT, List.of(good))).isInstanceOf(VacademyException.class);

        assertThat(service.approve(OWNER, List.of(good))).isEqualTo(1);
        assertThat(service.remove(OWNER, List.of(bad))).isEqualTo(1);
        service.importItems(OWNER, "u", items);
        assertThat(service.list(CLIENT, null, 0, 10).content()).extracting(Material::title)
                .as("importing again keeps what the teacher decided").containsExactly("Good");
        assertThat(service.counts(OWNER).waiting()).isZero();
    }

    @Test
    void importedItemsShowAtOnceAndStayRemoved() {
        var items = new ImportRequest(List.of(item("1", "Good", "VIDEO", "Electricity", "CC BY 4.0", 5),
                item("2", "Bad", "VIDEO", "Electricity", "CC BY 4.0", 5)), false);
        service.importItems(OWNER, "u", items);
        var shown = service.list(CLIENT, null, 0, 10).content();
        assertThat(shown).hasSize(2);
        service.remove(OWNER, List.of(shown.stream().filter(m -> m.title().equals("Bad")).findFirst().orElseThrow().id()));
        service.importItems(OWNER, "u", items);
        assertThat(service.list(CLIENT, null, 0, 10).content()).extracting(Material::title).containsExactly("Good");
    }
}
