package vacademy.io.admin_core_service.features.workflow.engine;

import com.fasterxml.jackson.core.JsonProcessingException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import vacademy.io.admin_core_service.core.security.RecordInstituteResolver.Kind;
import vacademy.io.admin_core_service.features.workflow.engine.PrebuiltQueryInputs.Rows;
import vacademy.io.admin_core_service.features.workflow.engine.action.DataProcessorStrategyRegistry;
import vacademy.io.admin_core_service.features.workflow.engine.action.IteratorProcessorStrategy;
import vacademy.io.admin_core_service.features.workflow.enums.ExecutionLogStatus;
import vacademy.io.admin_core_service.features.workflow.spel.SpelEvaluator;
import vacademy.io.common.auth.dto.UserDTO;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

/** A ready-made query, in a QUERY step and in a loop, reads and writes records of the workflow's institute. */
class OwnInstituteQueryStepTest extends OwnInstituteTestBase {

    private final QueryNodeHandler.QueryService queries = mock(QueryNodeHandler.QueryService.class);

    @BeforeEach
    void everyQueryAnswers() {
        when(queries.execute(anyString(), anyMap())).thenReturn(Map.of("rows", 1));
    }

    private Map<String, Object> query(String mode, Map<String, Object> context, String key, Map<String, Object> parameters) {
        return new QueryNodeHandler(json, spel, queries, runLog, guard(mode))
                .handle(context, text(Map.of("prebuiltKey", key, "params", parameters)), Map.of(), 0);
    }

    private String text(Object value) {
        try {
            return json.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    private void nextMode() {
        startAgain();
        clearInvocations(queries);
    }

    // ── the parameters of a query, from its entry in the table ────────────────

    /** What a step gives this query for records of its own institute. */
    private static Map<String, Object> ownRecords(PrebuiltQueryInputs.Entry entry) {
        Map<String, Object> parameters = new HashMap<>();
        for (PrebuiltQueryInputs.Input input : entry.records()) {
            if (parameters.containsKey(input.parameters().get(0))) {
                continue;
            }
            give(parameters, input, input.parameters().get(0), "own-" + input.kind());
        }
        return parameters;
    }

    private static void give(Map<String, Object> parameters, PrebuiltQueryInputs.Input input, String name, Object value) {
        int dot = name.indexOf('.');
        if (dot < 0) {
            parameters.put(name, value);
        } else {
            parameters.put(name.substring(0, dot), new HashMap<>(Map.of(name.substring(dot + 1), value)));
        }
        // A participant is a person unless its type says BATCH.
        parameters.remove("sourceType");
        if (!input.when().test(parameters)) {
            parameters.put("sourceType", "BATCH");
        }
        assertTrue(input.when().test(parameters), name);
    }

    @Test
    void everyQueryRunsOnRecordsOfTheWorkflowsInstituteInEveryMode() {
        PrebuiltQueryInputs.all().forEach((key, entry) -> {
            for (String mode : MODES) {
                Map<String, Object> parameters = ownRecords(entry);
                assertEquals(Map.of("rows", 1), query(mode, context(OWN), key, parameters), key + " " + mode);
                parameters.put("instituteId", OWN);
                verify(queries).execute(key, parameters);
                verifyNoMoreInteractions(queries);
                assertEquals(List.of(), lines(), key + " " + mode);
                verify(runLog).completeNodeExecution(eq("log-1"), eq(ExecutionLogStatus.SUCCESS), any(), eq(null));
                nextMode();
            }
        });
    }

    @Test
    void aRecordOfAnotherInstituteIsQueriedInLogModeAndNotWhenEnforced() {
        List<String> tried = new ArrayList<>();
        PrebuiltQueryInputs.all().forEach((key, entry) -> {
            for (PrebuiltQueryInputs.Input input : entry.records()) {
                for (String name : input.parameters()) {
                    for (String mode : MODES) {
                        Map<String, Object> parameters = ownRecords(entry);
                        input.parameters().forEach(other -> parameters.remove(other.split("\\.")[0]));
                        give(parameters, input, name, "other-" + input.kind());
                        Map<String, Object> result = query(mode, context(OWN), key, parameters);
                        if ("enforce".equals(mode)) {
                            assertEquals(Map.of("error", otherRecord(name)), result, key);
                            verifyNoInteractions(queries);
                            assertFailedInTheRunLog(otherRecord(name));
                        } else {
                            assertEquals(Map.of("rows", 1), result, key + " " + mode);
                            parameters.put("instituteId", OWN);
                            verify(queries).execute(key, parameters);
                        }
                        assertLine(mode, "QUERY", key, name);
                        nextMode();
                    }
                    tried.add(key + "/" + name + "/" + input.kind());
                }
            }
        });
        assertTrue(tried.size() >= 22, tried.toString());
        assertTrue(tried.contains("createSessionParticipent/sourceId/PERSON")
                && tried.contains("createSessionParticipent/sourceId/PACKAGE_SESSION")
                && tried.contains("updateSSIGMRemaingDaysByOne/ssigm.ssigmId/ENROLMENT"), tried.toString());
    }

    @Test
    void anotherInstituteIsQueriedInLogModeAndNotWhenEnforced() {
        PrebuiltQueryInputs.all().forEach((key, entry) -> {
            // Named by the step, or taken from the run context.
            for (boolean named : new boolean[] {true, false}) {
                for (String mode : MODES) {
                    Map<String, Object> parameters = ownRecords(entry);
                    if (named) {
                        parameters.put("instituteId", "#ctx['branch']");
                    }
                    Map<String, Object> context = context(named ? OWN : OTHER);
                    context.put("branch", OTHER);
                    Map<String, Object> result = query(mode, context, key, parameters);
                    if ("enforce".equals(mode)) {
                        assertEquals(Map.of("error", OTHER_INSTITUTE), result, key);
                        verifyNoInteractions(queries);
                        assertFailedInTheRunLog(OTHER_INSTITUTE);
                    } else {
                        assertEquals(Map.of("rows", 1), result, key + " " + mode);
                        parameters.put("instituteId", OTHER);
                        verify(queries).execute(key, parameters);
                    }
                    assertLine(mode, "QUERY", key, "instituteId");
                    nextMode();
                }
            }
        });
    }

    @Test
    void aBlankInstituteBecomesTheWorkflowsOwnWhenEnforced() {
        for (String key : List.of("fetch_live_sessions", "fetch_students_by_batch")) {
            for (String blank : new String[] {null, "", " "}) {
                for (String mode : MODES) {
                    query(mode, context(blank), key, Map.of());
                    Map<String, Object> parameters = new HashMap<>();
                    parameters.put("instituteId", "enforce".equals(mode) ? OWN : blank);
                    verify(queries).execute(key, parameters);
                    assertEquals(List.of(), lines(), key + " " + mode);
                    nextMode();
                }
            }
        }
    }

    @Test
    void aTestRunOfAWritingQueryIsCheckedToo() {
        for (String mode : MODES) {
            Map<String, Object> context = context(OWN);
            context.put("dryRun", true);
            Map<String, Object> result = query(mode, context, "createSessionSchedule", Map.of("sessionId", "other-session"));
            assertEquals("enforce".equals(mode) ? Map.of("error", otherRecord("sessionId"))
                    : Map.of("dryRun", true, "skippedMutatingQuery", "createSessionSchedule"), result, mode);
            assertLine(mode, "QUERY", "createSessionSchedule", "sessionId");
            nextMode();
        }
        verifyNoInteractions(queries);
    }

    @Test
    void recordsThatCannotBeLookedUpStopTheQueryOnlyWhenEnforced() {
        when(records.ofOtherInstitutes(any(), anyCollection(), anyString())).thenThrow(new IllegalStateException("down"));
        for (String mode : MODES) {
            Map<String, Object> result = query(mode, context(OWN), "fetch_students_by_batch", Map.of("batchId", "ps-1"));
            if ("enforce".equals(mode)) {
                assertEquals(Map.of("error", StepInstituteGuard.NOT_CHECKED), result);
                assertFailedInTheRunLog(StepInstituteGuard.NOT_CHECKED);
            }
            verify(queries, times("enforce".equals(mode) ? 0 : 1)).execute(anyString(), anyMap());
            nextMode();
        }
    }

    // ── a query that answers every institute when it is given none ────────────

    @Test
    void theBillsOfEveryInstituteAreReadInLogModeAndThoseOfTheWorkflowsInstituteWhenEnforced() {
        String key = "getUpcomingFeeInstallments";
        assertEquals(Rows.OF_THE_INSTITUTE_OR_ALL, PrebuiltQueryInputs.of(key).rows());
        for (String mode : MODES) {
            // A loop hands on nothing but the parameters it names.
            Map<String, Object> answer = loop(mode, List.of("a"), key, Map.of("daysBeforeWindow", 3));
            assertEquals(true, answer.get("iterator_completed"), mode);
            verify(queries).execute(key, "enforce".equals(mode)
                    ? Map.of("daysBeforeWindow", 3, "instituteId", OWN) : Map.of("daysBeforeWindow", 3));
            assertEquals("log".equals(mode) ? List.of(line(mode, "ACTION", key, "instituteId")) : List.of(), lines(), mode);
            nextMode();

            query(mode, context(OWN), key, Map.of("instituteId", ""));
            verify(queries).execute(key, Map.of("instituteId", "enforce".equals(mode) ? OWN : ""));
            assertEquals("log".equals(mode) ? List.of(line(mode, "QUERY", key, "instituteId")) : List.of(), lines(), mode);
            nextMode();

            // The usual step: the institute comes from the run context.
            query(mode, context(OWN), key, Map.of());
            verify(queries).execute(key, Map.of("instituteId", OWN));
            assertEquals(List.of(), lines(), mode);
            nextMode();
        }
    }

    // ── loops ─────────────────────────────────────────────────────────────────

    private static final String PRESENT = "checkStudentIsPresentInPackageSession";
    private static final Map<String, Object> OF_THE_ITEM = Map.of("userId", "'user-1'", "packageSessionId", "#ctx['item']");

    private Map<String, Object> loop(String mode, List<?> items, String key, Map<String, Object> parameters) {
        return loop(mode, items, Map.of("operation", "QUERY", "prebuiltKey", key, "params", parameters));
    }

    private Map<String, Object> loop(String mode, List<?> items, Map<String, Object> forEach) {
        return loop(mode, spel, items, forEach);
    }

    private Map<String, Object> loop(String mode, SpelEvaluator expressions, List<?> items, Map<String, Object> forEach) {
        DataProcessorStrategyRegistry registry = mock(DataProcessorStrategyRegistry.class);
        when(registry.getStrategy("ITERATOR")).thenReturn(new IteratorProcessorStrategy(json, expressions, queries,
                mock(HttpRequestNodeHandler.class), guard(mode)));
        Map<String, Object> context = context(OWN);
        context.put("items", items);
        return new ActionNodeHandler(json, registry, runLog).handle(context, text(Map.of("dataProcessor", "ITERATOR",
                "config", Map.of("on", "#ctx['items']", "forEach", forEach))), Map.of(), 0);
    }

    private void assertLoopRefused(Map<String, Object> result, String sentence) {
        assertEquals(sentence, result.get("error"));
        assertEquals(false, result.get("iterator_completed"));
        assertTrue(String.valueOf(result.get("iterator_error")).endsWith(sentence), String.valueOf(result));
        assertFailedInTheRunLog(sentence);
    }

    @Test
    void aLoopThatNamesARecordOfAnotherInstituteRunsInLogModeAndChangesNothingWhenEnforced() {
        for (String mode : MODES) {
            Map<String, Object> result = loop(mode, List.of("ps-1", "other-1", "other-2"), PRESENT, OF_THE_ITEM);
            if ("enforce".equals(mode)) {
                assertLoopRefused(result, otherRecord("packageSessionId"));
                verifyNoInteractions(queries);
            } else {
                assertEquals(true, result.get("iterator_completed"), mode);
                assertNull(result.get("error"), mode);
                for (String batch : List.of("ps-1", "other-1", "other-2")) {
                    verify(queries).execute(PRESENT, Map.of("userId", "user-1", "packageSessionId", batch));
                }
            }
            assertEquals("off".equals(mode) ? List.of()
                    : List.of(line(mode, "ACTION", PRESENT, "packageSessionId") + " count=2"), lines(), mode);
            nextMode();
        }
    }

    @Test
    void whatOnlyShowsAtItsItemStopsTheLoopThere() {
        Map<String, Object> parameters = Map.of("packageSessionId", "#ctx['item'].intern()");
        for (String mode : MODES) {
            Map<String, Object> result = loop(mode, List.of("ps-1", "other-1", "ps-2"), PRESENT, parameters);
            if ("enforce".equals(mode)) {
                assertLoopRefused(result, otherRecord("packageSessionId"));
                verify(queries).execute(PRESENT, Map.of("packageSessionId", "ps-1"));
                verify(queries, never()).execute(PRESENT, Map.of("packageSessionId", "other-1"));
            } else {
                assertEquals(true, result.get("iterator_completed"), mode);
            }
            verify(queries, times("enforce".equals(mode) ? 1 : 3)).execute(anyString(), anyMap());
            assertLine(mode, "ACTION", PRESENT, "packageSessionId");
            nextMode();
        }
    }

    /** However an item's id is read: the records of all items are one look, before anything is done for the first. */
    @Test
    void anIdThatIsOnlyReadStopsTheLoopBeforeItsFirstItem() {
        List<UserDTO> items = Stream.of("ps-1", "other-1", "ps-2").map(id -> UserDTO.builder().id(id).build()).toList();
        for (String id : List.of("#ctx['item'].getId()", "#ctx['item'].id.concat('')", "T(String).valueOf(#ctx['item'].id)",
                "#ctx['item'].id.replace('_', '-')", "#ctx['item'].id.substring(0)", "#ctx['item'].id.split(',')[0]",
                "#ctx['item'].id.toUpperCase().toLowerCase()")) {
            for (String mode : MODES) {
                Map<String, Object> result = loop(mode, items, PRESENT, Map.of("packageSessionId", id));
                assertEquals("enforce".equals(mode) ? otherRecord("packageSessionId") : null, result.get("error"), mode + " " + id);
                verify(queries, times("enforce".equals(mode) ? 0 : 3)).execute(anyString(), anyMap());
                verify(records, times("off".equals(mode) ? 0 : 1)).ofOtherInstitutes(any(), anyCollection(), anyString());
                assertLine(mode, "ACTION", PRESENT, "packageSessionId");
                nextMode();
            }
        }
    }

    @Test
    void aLoopInsideALoopIsReadAheadToo() {
        Map<String, Object> inner = Map.of("operation", "ITERATOR", "on", "#ctx['item']['batches']",
                "forEach", Map.of("operation", "QUERY", "prebuiltKey", PRESENT, "params", Map.of("packageSessionId", "#ctx['item1']")));
        List<Object> groups = List.of(Map.of("batches", List.of("ps-1", "ps-2")), Map.of("batches", List.of("ps-3", "other-1")));
        for (String mode : MODES) {
            Map<String, Object> result = loop(mode, groups, inner);
            if ("enforce".equals(mode)) {
                assertLoopRefused(result, otherRecord("packageSessionId"));
            }
            verify(queries, times("enforce".equals(mode) ? 0 : 4)).execute(anyString(), anyMap());
            assertLine(mode, "ACTION", PRESENT, "packageSessionId");
            nextMode();
        }
    }

    /** Log mode refuses nothing, so it evaluates no expression of a loop before the item it belongs to. */
    @Test
    void theExpressionsOfALoopAreReadAheadOnlyWhenEnforced() {
        Map<String, Object> inner = Map.of("operation", "ITERATOR", "on", "#ctx['item']['batches']",
                "forEach", Map.of("operation", "QUERY", "prebuiltKey", PRESENT, "params", Map.of("packageSessionId", "#ctx['item1']")));
        List<Object> groups = List.of(Map.of("batches", List.of("ps-1", "ps-2")), Map.of("batches", List.of("ps-3")));
        for (String mode : MODES) {
            SpelEvaluator expressions = spy(spel);
            assertEquals(true, loop(mode, expressions, groups, inner).get("iterator_completed"), mode);
            assertEquals(3, loop(mode, expressions, List.of("ps-1", "ps-2", "ps-3"),
                    Map.of("operation", "QUERY", "prebuiltKey", PRESENT, "params", OF_THE_ITEM)).get("item_count"), mode);
            // Enforced: the batches of each of the two groups and the id of each of the three batches, then both
            // parameters of the three items of the second loop.
            verify(expressions, times("enforce".equals(mode) ? 2 + 3 + 6 : 0)).peek(anyString(), anyMap());
            verify(queries, times(6)).execute(anyString(), anyMap());
            nextMode();
        }
    }

    @Test
    void theRecordsOfFiveThousandItemsAreOneLook() {
        List<String> batches = IntStream.range(0, 5000).mapToObj(i -> "ps-" + i).toList();
        for (String mode : MODES) {
            assertEquals(5000, loop(mode, batches, PRESENT, OF_THE_ITEM).get("item_count"), mode);
            verify(queries, times(5000)).execute(anyString(), anyMap());
            verify(records, times("off".equals(mode) ? 0 : 1)).ofOtherInstitutes(any(), anyCollection(), anyString());
            verify(records, times("off".equals(mode) ? 0 : 1)).ofOtherInstitutes(eq(Kind.PACKAGE_SESSION), anyCollection(), eq(OWN));
            assertEquals(List.of(), lines(), mode);
            nextMode();
        }
    }
}
