package vacademy.io.admin_core_service.features.workflow.engine;

import org.junit.jupiter.api.Test;
import vacademy.io.admin_core_service.core.security.RecordInstituteResolver.Kind;
import vacademy.io.admin_core_service.features.workflow.engine.PrebuiltQueryInputs.Given;
import vacademy.io.admin_core_service.features.workflow.engine.PrebuiltQueryInputs.Rows;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The table of what decides whose rows a ready-made query answers, held against the source of the query
 * service: a query without an entry, or one that reads an id its entry does not name, fails here.
 */
class PrebuiltQueryInputsTest {

    private static final Path SERVICES = Path.of("src/main/java/vacademy/io/admin_core_service/features/workflow/service");

    /** Ids a query reads that do not widen its answer: next to them it is limited by the institute or a record of the entry. */
    private static final Map<String, Set<String>> OTHER_IDS = Map.of(
            "checkStudentIsPresentInPackageSession", Set.of("userId"),
            // The files and the author of a new live session of the institute.
            "createLiveSession", Set.of("backgroundScoreFileId", "coverFileId", "createdByUserId", "thumbnailFileId"),
            "fetch_audience_responses_filtered", Set.of("audienceId"),
            "fetch_enrollment_details", Set.of("packageSessionId", "packageSessionIds", "userId"),
            "fetch_institute_admin_emails", Set.of("userIds"),
            "getAudienceResponsesByDayDifference", Set.of("audienceId"),
            // The name a workflow gives its own link.
            "getOrCreateShortLink", Set.of("sourceId"));

    /** The keys of the query service, each with the code it runs. */
    private static Map<String, String> queries() throws IOException {
        String source = Files.readString(SERVICES.resolve("QueryServiceImpl.java"));
        String routes = method(source, "public Map<String, Object> execute(");
        Map<String, String> queries = new TreeMap<>();
        Matcher route = Pattern.compile("case \"([^\"]+)\":\\s*return (\\w+)\\(params\\);").matcher(routes);
        while (route.find()) {
            String code = method(source, "Map<String, Object> " + route.group(2) + "(Map<String, Object> params) {");
            if (code.contains("monthlyPaymentExportService.build(params)")) {
                code += Files.readString(SERVICES.resolve("MonthlyPaymentExportService.java"));
            }
            queries.put(route.group(1), code);
        }
        assertEquals(routes.split("case \"", -1).length - 1, queries.size(), "a case that is written in another way");
        return queries;
    }

    private static String method(String source, String start) {
        int from = source.indexOf(start);
        assertTrue(from >= 0, start);
        return source.substring(from, source.indexOf("\n    }\n", from));
    }

    @Test
    void everyKeyOfTheQueryServiceHasAnEntry() throws IOException {
        assertEquals(queries().keySet(), PrebuiltQueryInputs.all().keySet());
        assertTrue(PrebuiltQueryInputs.all().size() >= 29, "the queries were not found in the source");
    }

    @Test
    void aQueryReadsWhatItsEntryNames() throws IOException {
        Map<String, String> queries = queries();
        PrebuiltQueryInputs.all().forEach((key, entry) -> {
            for (PrebuiltQueryInputs.Input input : entry.records()) {
                for (String name : input.parameters()) {
                    for (String part : name.split("\\.")) {
                        assertTrue(queries.get(key).contains(".get(\"" + part + "\")"), key + " does not read " + name);
                    }
                }
            }
            assertTrue(entry.rows() == Rows.OF_THE_RECORDS || idsRead(queries.get(key)).contains("instituteId"), key);
            assertEquals(entry.rows() == Rows.OF_THE_INSTITUTE || entry.rows() == Rows.OF_THE_INSTITUTE_OR_ALL,
                    entry.records().isEmpty(), key);
        });
    }

    @Test
    void anEntryNamesEveryIdItsQueryReads() throws IOException {
        queries().forEach((key, code) -> {
            Set<String> named = new TreeSet<>(Set.of(PrebuiltQueryInputs.INSTITUTE));
            named.addAll(OTHER_IDS.getOrDefault(key, Set.of()));
            PrebuiltQueryInputs.of(key).records().forEach(input ->
                    input.parameters().forEach(name -> named.add(name.split("\\.")[0])));
            Set<String> read = idsRead(code);
            read.removeAll(named);
            assertEquals(Set.of(), read, key + " reads an id that its entry does not name");
        });
        // And every id in the lists above is one its query reads.
        Map<String, String> queries = queries();
        OTHER_IDS.forEach((key, ids) -> assertTrue(idsRead(queries.get(key)).containsAll(ids), key));
    }

    /** The parameters of a query that are ids by their name. */
    private static Set<String> idsRead(String code) {
        Set<String> ids = new TreeSet<>();
        Matcher read = Pattern.compile("params\\.get(?:OrDefault)?\\(\"(\\w*(?:Ids?|_ids?))\"").matcher(code);
        while (read.find()) {
            ids.add(read.group(1));
        }
        return ids;
    }

    @Test
    void theIdsOfAQueryAreFoundInItsCode() {
        assertEquals(Set.of("batchId", "package_session_ids", "packageSessionIds"), idsRead(
                "Object a = params.get(\"package_session_ids\"); b = params.getOrDefault(\"packageSessionIds\", null);"
                        + "(String) params.get(\"batchId\"); params.get(\"daysAhead\"); mappingData.get(\"ssigmId\");"));
    }

    // ── what a step gave ──────────────────────────────────────────────────────

    @Test
    void theFirstParameterThatIsThereIsTheOneTheQueryReads() {
        PrebuiltQueryInputs.Entry entry = PrebuiltQueryInputs.of("fetch_ssigm_by_package");
        Map<String, Object> parameters = new HashMap<>();
        assertEquals(List.of(), entry.given(parameters));
        parameters.put("batchId", "ps-3");
        assertEquals(List.of(new Given("batchId", Kind.PACKAGE_SESSION, "ps-3")), entry.given(parameters));
        parameters.put("packageSessionIds", List.of("ps-1", "ps-2"));
        parameters.put("package_session_ids", null);
        assertEquals(List.of(new Given("packageSessionIds", Kind.PACKAGE_SESSION, List.of("ps-1", "ps-2"))), entry.given(parameters));
    }

    @Test
    void aParticipantIsAPersonUnlessItsTypeSaysBatch() {
        PrebuiltQueryInputs.Entry entry = PrebuiltQueryInputs.of("createSessionParticipent");
        Map<String, Object> parameters = new HashMap<>(Map.of("sourceId", "id-1", "sessionId", "s-1"));
        Given session = new Given("sessionId", Kind.LIVE_SESSION, "s-1");
        assertEquals(List.of(session, new Given("sourceId", Kind.PERSON, "id-1")), entry.given(parameters));
        parameters.put("sourceType", "USER");
        assertEquals(List.of(session, new Given("sourceId", Kind.PERSON, "id-1")), entry.given(parameters));
        parameters.put("sourceType", "BATCH");
        assertEquals(List.of(session, new Given("sourceId", Kind.PACKAGE_SESSION, "id-1")), entry.given(parameters));
    }

    @Test
    void anIdInsideAMapIsReadFromThere() {
        PrebuiltQueryInputs.Entry entry = PrebuiltQueryInputs.of("updateSSIGMRemaingDaysByOne");
        assertEquals(List.of(new Given("ssigm.ssigmId", Kind.ENROLMENT, "row-1")),
                entry.given(Map.of("ssigm", Map.of("ssigmId", "row-1", "remainingDays", 4))));
        assertEquals(List.of(), entry.given(Map.of("ssigm", "row-1")));
        assertEquals(List.of(), entry.given(Map.of()));
    }

    @Test
    void aKeyTheQueryServiceDoesNotKnowHasNoEntry() {
        assertNull(PrebuiltQueryInputs.of("no_such_query"));
        assertNull(PrebuiltQueryInputs.of(null));
        assertNotNull(PrebuiltQueryInputs.of("fetch_live_sessions"));
    }
}
