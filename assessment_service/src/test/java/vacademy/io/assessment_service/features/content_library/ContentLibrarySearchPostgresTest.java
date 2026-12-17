package vacademy.io.assessment_service.features.content_library;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ScriptUtils;
import org.springframework.test.util.ReflectionTestUtils;
import vacademy.io.assessment_service.features.content_library.dto.ContentLibraryDtos.DetectedTag;
import vacademy.io.assessment_service.features.content_library.dto.ContentLibraryDtos.SearchHit;
import vacademy.io.assessment_service.features.content_library.dto.ContentLibraryDtos.SearchRequest;
import vacademy.io.assessment_service.features.content_library.dto.ContentLibraryDtos.SearchResponse;
import vacademy.io.assessment_service.features.content_library.dto.ContentLibraryDtos.TagCount;
import vacademy.io.assessment_service.features.content_library.dto.ContentLibraryDtos.TopicHit;
import vacademy.io.assessment_service.features.content_library.service.ContentLibrarySearchIndexer;
import vacademy.io.assessment_service.features.content_library.service.ContentLibrarySearchService;
import vacademy.io.assessment_service.features.content_library.service.ContentLibrarySearchStore;
import vacademy.io.assessment_service.features.content_library.service.ContentLibraryStore;
import vacademy.io.assessment_service.features.question_core.dto.QuestionDTO;
import vacademy.io.assessment_service.features.question_library.dto.LibraryQuestionDto;
import vacademy.io.assessment_service.features.question_library.entity.QuestionLibraryNode;
import vacademy.io.assessment_service.features.question_library.service.QuestionLibraryAccess;
import vacademy.io.assessment_service.features.question_library.service.QuestionLibraryScope;
import vacademy.io.assessment_service.features.question_library.service.QuestionLibraryService;
import vacademy.io.assessment_service.features.question_library.service.QuestionLibraryTreeResolver;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * The library search on a real Postgres. Skipped unless CONTENT_LIBRARY_TEST_DB_URL points at an
 * empty throwaway database: it drops its tables. CONTENT_LIBRARY_SCALE_DB_URL points at one already
 * filled with the whole library, for timing.
 */
class ContentLibrarySearchPostgresTest {

    private JdbcTemplate jdbc;
    private ContentLibrarySearchStore store;
    private ContentLibrarySearchIndexer indexer;
    private ContentLibrarySearchService service;
    private Set<String> hidden = Set.of();

    private void connect(String url) {
        var ds = new DriverManagerDataSource(url, "postgres", "pw");
        jdbc = new JdbcTemplate(ds);
        var named = new NamedParameterJdbcTemplate(ds);
        store = new ContentLibrarySearchStore(named);
        QuestionLibraryAccess access = mock(QuestionLibraryAccess.class);
        when(access.ownerInstituteId()).thenReturn("owner");
        QuestionLibraryTreeResolver tree = mock(QuestionLibraryTreeResolver.class);
        when(tree.activeNodes(anyString())).thenAnswer(i -> nodes());
        QuestionLibraryScope scope = mock(QuestionLibraryScope.class);
        when(scope.of(anyString())).thenAnswer(i -> new QuestionLibraryScope.View("owner", false,
                nodes().stream().filter(n -> !hidden.contains(n.getId())).toList(), Set.of()));
        QuestionLibraryService questions = mock(QuestionLibraryService.class);
        when(questions.questionsByIds(any(), any())).thenAnswer(i -> ((Collection<?>) i.getArgument(1)).stream().map(id -> {
            QuestionDTO q = new QuestionDTO();
            q.setId((String) id);
            return LibraryQuestionDto.builder().question(q).build();
        }).toList());
        indexer = new ContentLibrarySearchIndexer(store, access, tree, 0);
        service = new ContentLibrarySearchService(store, new ContentLibraryStore(named), scope, questions);
    }

    private List<QuestionLibraryNode> cached;

    private List<QuestionLibraryNode> nodes() {
        if (cached == null) {
            cached = jdbc.query("SELECT id, parent_id, name FROM question_library_node WHERE status = 'ACTIVE' ORDER BY display_order", (rs, i) -> {
                QuestionLibraryNode n = new QuestionLibraryNode();
                n.setId(rs.getString(1));
                n.setParentId(rs.getString(2));
                n.setName(rs.getString(3));
                return n;
            });
        }
        return cached;
    }

    private void refresh() {
        cached = null;
        ReflectionTestUtils.invokeMethod(indexer, "refresh");
        ReflectionTestUtils.setField(service, "wordsReadAt", 0L);
    }

    private void node(String id, String parent, String name) {
        jdbc.update("INSERT INTO question_library_node (id, institute_id, parent_id, name) VALUES (?, 'owner', ?, ?)", id, parent, name);
    }

    private void material(String id, String kind, String title, String url, String... places) {
        jdbc.update("INSERT INTO content_library_material (id, institute_id, kind, delivery, title, language, source, source_ref, content_url, licence, credit) "
                + "VALUES (?, 'owner', ?, 'LINK', ?, 'English', 'S', ?, ?, 'CC BY 4.0', 'c')", id, kind, title, id, url);
        for (String place : places) jdbc.update("INSERT INTO content_library_material_node (node_id, material_id) VALUES (?, ?)", place, id);
    }

    private void question(String id, String html, String place) {
        jdbc.update("INSERT INTO assessment_rich_text_data VALUES (?, ?)", id, html);
        jdbc.update("INSERT INTO question (id, institute_id, status, text_id) VALUES (?, 'owner', 'ACTIVE', ?)", id, id);
        jdbc.update("INSERT INTO question_library_mapping (node_id, question_id, institute_id) VALUES (?, ?, 'owner')", place, id);
    }

    private void small() throws Exception {
        connect(System.getenv("CONTENT_LIBRARY_TEST_DB_URL"));
        jdbc.execute("DROP TABLE IF EXISTS content_library_search, content_library_search_word, content_library_search_state, content_library_search_log, "
                + "content_library_interest, content_library_material_node, content_library_material, question_library_version, "
                + "question_library_mapping, question_library_node, question, assessment_rich_text_data CASCADE");
        jdbc.execute("CREATE TABLE assessment_rich_text_data (id VARCHAR(255) PRIMARY KEY, content TEXT)");
        jdbc.execute("CREATE TABLE question (id VARCHAR(255) PRIMARY KEY, institute_id VARCHAR(255), status VARCHAR(50), source_type VARCHAR(50), text_id VARCHAR(255))");
        try (var c = jdbc.getDataSource().getConnection()) {
            for (String file : List.of("V61__question_library", "V82__content_library_material", "V84__content_library_search")) {
                ScriptUtils.executeSqlScript(c, new ClassPathResource("db/migration/" + file + ".sql"));
            }
        }
        node("ncert", null, "NCERT");
        node("c10", "ncert", "Class 10");
        node("sci10", "c10", "Science");
        node("elec", "sci10", "Electricity");
        node("c6", "ncert", "Class 6");
        node("sci6", "c6", "Science");
        node("circ", "sci6", "Electricity and Circuits");
        node("stem", null, "STEM");
        node("phy", "stem", "Physics");
        node("waves", "phy", "Electric charge");
        material("v1", "VIDEO", "Ohm's law", "https://x/1", "elec");
        material("v2", "VIDEO", "Making a torch", "https://x/2", "circ");
        material("i1", "INTERACTIVE", "Balloons and static electricity", "https://x/3", "elec");
        material("i2", "INTERACTIVE", "Balloons and static electricity", "https://x/3", "waves");
        material("p1", "PDF", "Electricity notes (for teachers)", "https://x/4", "elec");
        material("p2", "PDF", "Chapter notes", "https://x/5", "elec");
        question("q1", "<p>Define the unit of <b>resistance</b></p>", "elec");
        refresh();
    }

    private SearchResponse search(String text, Map<String, List<String>> tags) {
        return service.search("client", new SearchRequest(text, tags), 0, 24);
    }

    private static List<String> titles(SearchResponse r) {
        return r.hits().stream().map(h -> h.material() == null ? h.question().getQuestion().getId() : h.material().title()).toList();
    }

    private static Map<String, Long> tag(SearchResponse r, String group) {
        return r.tags().get(group).stream().collect(Collectors.toMap(TagCount::value, TagCount::count));
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "CONTENT_LIBRARY_TEST_DB_URL", matches = "jdbc:postgresql://(localhost|127\\.0\\.0\\.1).*")
    void findsEveryKindByTopicClassAndTitle() throws Exception {
        small();
        SearchResponse r = search("electricity class 10", null);
        assertThat(r.detected()).containsExactly(new DetectedTag("CLASS", "10", "class 10"));
        assertThat(titles(r)).containsExactlyInAnyOrder("Ohm's law", "Balloons and static electricity", "Chapter notes",
                "Electricity notes (for teachers)", "q1");
        assertThat(titles(r).indexOf("Chapter notes")).as("papers for teachers come last").isLessThan(titles(r).indexOf("Electricity notes (for teachers)"));
        assertThat(r.totals()).containsEntry("VIDEO", 1L).containsEntry("PDF", 2L).containsEntry("INTERACTIVE", 1L).containsEntry("QUESTION", 1L);
        assertThat(tag(r, "CLASS")).as("the other class shows what it would add").containsEntry("10", 5L).containsEntry("6", 1L);
        assertThat(r.topics()).extracting(TopicHit::id).containsExactly("elec");

        assertThat(titles(search("ohms law", null))).containsExactly("Ohm's law");
        assertThat(titles(search("electricity class 10 videos", null))).containsExactly("Ohm's law");
        assertThat(titles(search("class 6", null))).containsExactly("Making a torch");
        assertThat(search("balloon", null).totals()).as("one file in two places is one result").containsEntry("INTERACTIVE", 1L);
        assertThat(tag(search("balloon", null), "BOARD")).containsEntry("NCERT", 1L).containsEntry("STEM", 1L);
        assertThat(titles(search("electricity", Map.of("KIND", List.of("PDF"), "AUDIENCE", List.of("STUDENT"))))).containsExactly("Chapter notes");
        SearchResponse close = search("resistance dinosaur", null);
        assertThat(close.closest()).isTrue();
        assertThat(titles(close)).containsExactly("q1");
        assertThat(search("dinosaur", null).hits()).isEmpty();
        assertThat(search("  ", null).hits()).isEmpty();
        search("'); DROP TABLE question; --", null);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM question", Integer.class)).isEqualTo(1);
        SearchResponse otherClass = search("torch electricity class 10", null);
        assertThat(otherClass.closest()).as("the torch is in class 6").isTrue();
        assertThat(titles(otherClass)).contains("Ohm's law").doesNotContain("Making a torch");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM content_library_search_log WHERE query = 'dinosaur' AND results = 0", Integer.class)).isEqualTo(1);
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "CONTENT_LIBRARY_TEST_DB_URL", matches = "jdbc:postgresql://(localhost|127\\.0\\.0\\.1).*")
    void hiddenRemovedAndRenamedThingsAreFollowed() throws Exception {
        small();
        hidden = Set.of("elec");
        SearchResponse r = search("electricity", null);
        assertThat(titles(r)).as("only the copy on a visible topic is left").containsExactlyInAnyOrder("Making a torch", "Balloons and static electricity");
        assertThat(r.hits()).extracting(SearchHit::path).noneMatch(p -> p.contains("Class 10"));
        assertThat(tag(r, "CLASS")).containsOnlyKeys("6");
        hidden = Set.of();

        store.dropItems(List.of("v1"));
        assertThat(search("ohms law", null).hits()).isEmpty();
        refresh();
        assertThat(search("ohms law", null).hits()).as("still in the library, so it comes back").hasSize(1);

        jdbc.update("UPDATE content_library_material SET status = 'DELETED' WHERE id = 'v1'");
        jdbc.update("UPDATE question SET status = 'DELETED' WHERE id = 'q1'");
        jdbc.update("UPDATE question_library_node SET name = 'Light' WHERE id = 'circ'");
        refresh();
        assertThat(search("ohms law", null).hits()).isEmpty();
        assertThat(search("resistance", null).hits()).isEmpty();
        assertThat(titles(search("light", null))).containsExactly("Making a torch");
        String before = jdbc.queryForObject("SELECT string_agg(xmin::text, ',' ORDER BY node_id, item_id) FROM content_library_search", String.class);
        refresh();
        assertThat(jdbc.queryForObject("SELECT string_agg(xmin::text, ',' ORDER BY node_id, item_id) FROM content_library_search", String.class))
                .as("nothing changed, nothing written").isEqualTo(before);
        assertThat(store.claim()).as("not due again for an hour").isFalse();
        store.ask();
        assertThat(jdbc.queryForObject("SELECT due_at < now() + interval '2 minutes' FROM content_library_search_state", Boolean.class)).isTrue();
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "CONTENT_LIBRARY_SCALE_DB_URL", matches = "jdbc:postgresql://(localhost|127\\.0\\.0\\.1).*")
    void theWholeLibrary() {
        connect(System.getenv("CONTENT_LIBRARY_SCALE_DB_URL"));
        for (int i = 0; i < 2; i++) {
            long t = System.currentTimeMillis();
            refresh();
            System.out.println("REFRESH " + (System.currentTimeMillis() - t) + " ms, rows "
                    + jdbc.queryForObject("SELECT COUNT(*) FROM content_library_search", Long.class));
        }
        System.out.println(jdbc.queryForList("SELECT pg_size_pretty(pg_total_relation_size('content_library_search')) AS size, (SELECT count(*) FROM content_library_search_word) AS words"));
        search("warm up", null);
        for (String q : System.getenv("CONTENT_LIBRARY_QUERIES").split(";")) {
            long t = System.currentTimeMillis();
            SearchResponse r = search(q, null);
            System.out.println("\n## " + q + "  " + (System.currentTimeMillis() - t) + " ms " + r.totals() + " corrected=" + r.corrected()
                    + " closest=" + r.closest() + " capped=" + r.capped() + " " + r.detected().stream().map(DetectedTag::value).toList());
            System.out.println("   topics " + r.topics().stream().map(x -> x.path() + x.counts()).toList());
            r.tags().forEach((g, v) -> System.out.println("   " + g + " " + v.stream().limit(6).map(x -> x.value() + ":" + x.count()).toList()));
            r.hits().stream().filter(h -> h.material() != null).collect(Collectors.groupingBy(SearchHit::kind)).forEach((k, v) ->
                    System.out.println("   " + k + " " + v.stream().limit(4).map(h -> h.material().title() + " [" + h.path() + "]").toList()));
        }
    }
}
