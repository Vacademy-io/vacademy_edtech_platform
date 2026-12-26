package vacademy.io.admin_core_service.features.workflow.engine;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.test.util.ReflectionTestUtils;
import vacademy.io.admin_core_service.core.security.RecordInstituteResolver.Kind;
import vacademy.io.admin_core_service.features.workflow.enums.ExecutionLogStatus;
import vacademy.io.admin_core_service.features.workflow.enums.NodeType;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** The institute and the records a step may act for, for each value of {@code workflow.own-institute.mode}. */
class StepInstituteGuardTest extends OwnInstituteTestBase {

    // ── the institute ─────────────────────────────────────────────────────────

    @Test
    void aBlankInstituteAndTheWorkflowsOwnGiveTheWorkflowsOwn() {
        for (String given : new String[] {null, "", "  ", OWN, " inst-1 "}) {
            for (String mode : MODES) {
                StepInstituteGuard.Step step = guard(mode).step(NodeType.SEND_EMAIL);
                assertEquals("enforce".equals(mode) ? OWN : given, step.institute("instituteId", given), mode);
                assertNull(step.check(), mode);
            }
        }
        assertEquals(List.of(), lines());
        verifyNoInteractions(records);
    }

    @Test
    void anotherInstituteIsUsedInLogModeAndRefusedWhenEnforced() {
        for (String mode : MODES) {
            StepInstituteGuard.Step step = guard(mode).step(NodeType.COMBOT);
            assertEquals("enforce".equals(mode) ? OWN : OTHER, step.institute("instituteId", OTHER), mode);
            assertEquals("enforce".equals(mode) ? OTHER_INSTITUTE : null, step.check(), mode);
            assertLine(mode, "COMBOT", "instituteId", "instituteId");
            startAgain();
        }
    }

    @Test
    void theFirstKeyThatHasAValueNamesTheInstitute() {
        String[] keys = {"instituteIdForWhatsapp", "instituteId"};
        for (String mode : MODES) {
            boolean enforced = "enforce".equals(mode);
            StepInstituteGuard.Step step = guard(mode).step(NodeType.SEND_WHATSAPP);
            assertEquals(OWN, step.institute(Map.of("instituteIdForWhatsapp", OWN, "instituteId", OTHER), keys), mode);
            assertNull(step.check(), mode);
            assertEquals(enforced ? OWN : null, step.institute(Map.of(), keys), mode);
            assertNull(step.check(), mode);
            assertEquals(List.of(), lines(), mode);

            assertEquals(enforced ? OWN : OTHER,
                    step.institute(Map.of("instituteIdForWhatsapp", " ", "instituteId", OTHER), keys), mode);
            assertEquals(enforced ? OTHER_INSTITUTE : null, step.check(), mode);
            assertLine(mode, "SEND_WHATSAPP", "instituteId", "instituteId");
            startAgain();
        }
    }

    @Test
    void oneLinePerReasonWithACountOfTheValues() {
        StepInstituteGuard.Step step = guard("log").step(NodeType.SEND_EMAIL);
        step.institute("instituteId", OTHER);
        step.institute("instituteId", OTHER);
        step.institute("instituteId", "inst-3");
        step.institute("instituteIdForWhatsapp", OTHER);
        assertNull(step.check());
        // The same reason again in the same step run.
        step.institute("instituteId", "inst-4");
        assertNull(step.check());
        assertEquals(List.of(line("log", "SEND_EMAIL", "instituteId", "instituteId") + " count=2",
                line("log", "SEND_EMAIL", "instituteIdForWhatsapp", "instituteId")), lines());
    }

    // ── records ───────────────────────────────────────────────────────────────

    @Test
    void aRecordOfAnotherInstituteIsUsedInLogModeAndRefusedWhenEnforced() {
        for (String mode : MODES) {
            StepInstituteGuard.Step step = guard(mode).step(NodeType.SET_LEAD_STATUS);
            step.uses("leadId", "responseId", Kind.LEAD, "other-lead");
            assertEquals("enforce".equals(mode) ? otherRecord("responseId") : null, step.check(), mode);
            assertLine(mode, "SET_LEAD_STATUS", "leadId", "responseId");
            verify(records, times("off".equals(mode) ? 0 : 1)).ofOtherInstitutes(Kind.LEAD, Set.of("other-lead"), OWN);
            startAgain();
        }
    }

    @Test
    void aRecordOfTheInstituteAndAnIdThatNamesNothingPassInEveryMode() {
        for (String mode : MODES) {
            StepInstituteGuard.Step step = guard(mode).step(NodeType.SET_LEAD_STATUS);
            step.uses("responseId", "responseId", Kind.LEAD, "lead-1");
            step.uses("userId", "userId", Kind.PERSON, null);
            step.uses("userId", "userId", Kind.PERSON, List.of());
            step.uses("userId", "userId", Kind.PERSON, " , ");
            assertNull(step.check(), mode);
        }
        assertEquals(List.of(), lines());
        verify(records, never()).ofOtherInstitutes(eq(Kind.PERSON), anyCollection(), anyString());
    }

    @Test
    void theRecordsOfOneKindAreLookedUpTogetherAndOnlyOnce() {
        List<String> people = IntStream.range(0, 5000).mapToObj(i -> "user-" + i).toList();
        for (String mode : List.of("log", "enforce")) {
            StepInstituteGuard.Step step = guard(mode).step(NodeType.CALL_AI);
            people.forEach(id -> step.uses("item", "userId", Kind.PERSON, id));
            step.uses("batchId", "batchId", Kind.PACKAGE_SESSION, "ps-1, ps-2,ps-1");
            step.uses("batchIds", "batchIds", Kind.PACKAGE_SESSION, Arrays.asList("ps-2", null, "ps-3,ps-4"));
            assertNull(step.check(), mode);
            // Named again: known by now.
            step.uses("item", "userId", Kind.PERSON, people);
            assertNull(step.check(), mode);

            verify(records, times(2)).ofOtherInstitutes(any(), anyCollection(), anyString());
            verify(records).ofOtherInstitutes(eq(Kind.PERSON), idsOf(people), eq(OWN));
            verify(records).ofOtherInstitutes(eq(Kind.PACKAGE_SESSION), idsOf(List.of("ps-1", "ps-2", "ps-3", "ps-4")), eq(OWN));
            startAgain();
        }
    }

    private static Collection<String> idsOf(Collection<String> expected) {
        return org.mockito.ArgumentMatchers.argThat(ids -> ids != null && Set.copyOf(ids).equals(Set.copyOf(expected))
                && ids.size() == Set.copyOf(expected).size());
    }

    /** A query cuts the blanks off an id with trim or with strip, so an id is looked up as either leaves it. */
    @Test
    void anIdIsLookedUpWithoutTheBlanksAroundItWhicheverTheyAre() {
        // strip cuts off an em space and leaves a control character; trim does the opposite.
        String ids = "\u2003other-1\u2003,\u0001other-2";
        for (String mode : MODES) {
            StepInstituteGuard.Step step = guard(mode).step(NodeType.QUERY);
            step.uses("fetch_students_by_batch", "batchId", Kind.PACKAGE_SESSION, ids);
            assertEquals("enforce".equals(mode) ? otherRecord("batchId") : null, step.check(), mode);
            assertEquals("off".equals(mode) ? List.of()
                    : List.of(line(mode, "QUERY", "fetch_students_by_batch", "batchId") + " count=2"), lines(), mode);
            startAgain();
        }
    }

    @Test
    void severalRecordsOfOthersAreOneLineWithACount() {
        StepInstituteGuard.Step step = guard("enforce").step(NodeType.QUERY);
        step.uses("fetch_students_by_batch", "batchId", Kind.PACKAGE_SESSION, "ps-1,other-1,other-2,other-1");
        assertEquals(otherRecord("batchId"), step.check());
        assertEquals(List.of(line("enforce", "QUERY", "fetch_students_by_batch", "batchId") + " count=2"), lines());
        // A step that was refused stays refused.
        step.uses("fetch_students_by_batch", "batchId", Kind.PACKAGE_SESSION, "ps-1");
        assertEquals(otherRecord("batchId"), step.check());
        assertEquals(1, lines().size());
    }

    @Test
    void theFirstKeyOfTheContextThatHasAValueIsTheOneThatCounts() {
        Map<String, Object> context = new HashMap<>();
        context.put("responseId", " ");
        context.put("leadUserId", "null");
        context.put("leadId", "other-lead");
        context.put("userId", "other-user");
        StepInstituteGuard.Step step = guard("log").step(NodeType.CALL_AI);
        step.usesFirstOf(context, "responseId", Kind.LEAD, "responseId", "leadId");
        step.usesFirstOf(context, "userId", Kind.PERSON, "leadUserId", "userId");
        step.usesFirstOf(context, "workflowId", Kind.WORKFLOW, "workflowId");
        step.check();
        assertEquals(Set.of(line("log", "CALL_AI", "leadId", "responseId"), line("log", "CALL_AI", "userId", "userId")),
                Set.copyOf(lines()));
    }

    @Test
    void thePeopleOfTheEventAndTheRunningWorkflowAreNotLookedUp() {
        WorkflowRun.set(new WorkflowRun("other-wf", OWN, Set.of("other-user")));
        for (String mode : MODES) {
            StepInstituteGuard.Step step = guard(mode).step(NodeType.SCHEDULE_TASK);
            step.uses("userId", "userId", Kind.PERSON, "other-user");
            step.uses("workflowId", "workflowId", Kind.WORKFLOW, "other-wf");
            assertNull(step.check(), mode);
        }
        verifyNoInteractions(records);
        assertEquals(List.of(), lines());

        // Only as people, and only for this run.
        StepInstituteGuard.Step step = guard("enforce").step(NodeType.SCHEDULE_TASK);
        step.uses("responseId", "responseId", Kind.LEAD, "other-user");
        assertEquals(otherRecord("responseId"), step.check());
        WorkflowRun.set(new WorkflowRun("other-wf", OWN));
        step = guard("enforce").step(NodeType.SCHEDULE_TASK);
        step.uses("userId", "userId", Kind.PERSON, "other-user");
        assertEquals(otherRecord("userId"), step.check());
    }

    @Test
    void outsideARunNothingIsLookedAt() {
        for (WorkflowRun run : new WorkflowRun[] {null, new WorkflowRun("wf-1", null), new WorkflowRun("wf-1", " ")}) {
            WorkflowRun.set(run);
            StepInstituteGuard.Step step = guard("enforce").step(NodeType.SEND_EMAIL);
            assertFalse(step.enforced());
            assertSame(OTHER, step.institute("instituteId", OTHER));
            step.uses("userId", "userId", Kind.PERSON, "other-user");
            Map<String, Object> parameters = new HashMap<>(Map.of("instituteId", OTHER));
            step.query("fetch_live_sessions", parameters);
            assertEquals(Map.of("instituteId", OTHER), parameters);
            assertNull(step.check());
            assertEquals(OTHER, guard("enforce").forExpression(OTHER));
        }
        verifyNoInteractions(records);
        assertEquals(List.of(), lines());
    }

    @Test
    void theItemsOfALoopAreLookedUpTogetherInLogModeAndOneByOneWhenEnforced() {
        StepInstituteGuard.Step step = guard("log").step(NodeType.ACTION);
        for (String id : List.of("user-1", "other-1", "other-2")) {
            step.uses("key", "userId", Kind.PERSON, id);
            assertNull(step.checkItem());
        }
        verifyNoInteractions(records);
        assertNull(step.check());
        verify(records).ofOtherInstitutes(eq(Kind.PERSON), idsOf(List.of("user-1", "other-1", "other-2")), eq(OWN));
        assertEquals(List.of(line("log", "ACTION", "key", "userId") + " count=2"), lines());
        startAgain();

        step = guard("enforce").step(NodeType.ACTION);
        step.uses("key", "userId", Kind.PERSON, "user-1");
        assertNull(step.checkItem());
        step.uses("key", "userId", Kind.PERSON, "other-1");
        assertEquals(otherRecord("userId"), step.checkItem());
    }

    // ── when the records cannot be read ───────────────────────────────────────

    @Test
    void recordsThatCannotBeReadStopTheStepOnlyWhenEnforced() {
        when(records.ofOtherInstitutes(any(), anyCollection(), anyString()))
                .thenThrow(new IllegalStateException("no connection for user-1"));
        for (String mode : MODES) {
            StepInstituteGuard.Step step = guard(mode).step(NodeType.CALL_AI);
            step.uses("userId", "userId", Kind.PERSON, "user-1");
            assertEquals("enforce".equals(mode) ? StepInstituteGuard.NOT_CHECKED : null, step.check(), mode);
            // Not tried again in this step run.
            step.uses("item", "userId", Kind.PERSON, "user-2");
            assertEquals("enforce".equals(mode) ? StepInstituteGuard.NOT_CHECKED : null, step.check(), mode);
            assertEquals("off".equals(mode) ? List.of() : List.of(lookupFailed(mode)), lines(), mode);
            verify(records, times("off".equals(mode) ? 0 : 1)).ofOtherInstitutes(any(), anyCollection(), anyString());
            startAgain();
        }
        assertEquals("This step was refused: whether its records belong to this workflow's institute could not be "
                + "checked just now.", StepInstituteGuard.NOT_CHECKED);
    }

    private static String lookupFailed(String mode) {
        return "WORKFLOW_INSTITUTE_LOOKUP_FAILED step=CALL_AI what=userId param=userId workflowId=wf-1 "
                + "instituteId=inst-1 error=IllegalStateException mode=" + mode;
    }

    /** Log mode pauses after a lookup that failed; an enforced step does not, so it stops asking by itself. */
    @Test
    void afterALookupThatFailedAnEnforcedStepLooksUpNoOtherKindOfRecord() {
        for (boolean readable : new boolean[] {true, false}) {
            if (!readable) {
                when(records.ofOtherInstitutes(any(), anyCollection(), anyString()))
                        .thenThrow(new IllegalStateException("no connection for user-1"));
            }
            StepInstituteGuard.Step step = guard("enforce").step(NodeType.CALL_AI);
            step.uses("userId", "userId", Kind.PERSON, "user-1");
            step.uses("responseId", "responseId", Kind.LEAD, "lead-1");
            step.uses("batchId", "batchId", Kind.PACKAGE_SESSION, "ps-1");
            assertEquals(readable ? null : StepInstituteGuard.NOT_CHECKED, step.check());
            verify(records, times(readable ? 3 : 1)).ofOtherInstitutes(any(), anyCollection(), anyString());
            assertEquals(readable ? 0 : 1, lines().size(), lines().toString());
            startAgain();
        }
    }

    /** One more step of a run; it names one record. */
    private static String nextStep(StepInstituteGuard guard, String userId) {
        StepInstituteGuard.Step step = guard.step(NodeType.CALL_AI);
        step.uses("userId", "userId", Kind.PERSON, userId);
        return step.check();
    }

    @Test
    void whenNoRecordCanBeReadTheStepsOfARunAskOnceInLogModeAndEachWhenEnforced() {
        when(records.ofOtherInstitutes(any(), anyCollection(), anyString()))
                .thenThrow(new IllegalStateException("no connection for user-1"));
        for (String mode : List.of("log", "enforce")) {
            boolean enforced = "enforce".equals(mode);
            StepInstituteGuard guard = guard(mode);
            for (int i = 0; i < 7; i++) {
                assertEquals(enforced ? StepInstituteGuard.NOT_CHECKED : null, nextStep(guard, "user-" + i), mode);
            }
            verify(records, times(enforced ? 7 : 1)).ofOtherInstitutes(any(), anyCollection(), anyString());
            assertEquals(Collections.nCopies(enforced ? 7 : 1, lookupFailed(mode)), lines());
            startAgain();
        }
    }

    @Test
    void afterALookupThatFailedLogModeLooksNothingUpFor30Seconds() {
        long[] now = {5_000_000};
        StepInstituteGuard guard = guard("log");
        assertTrue(Math.abs(System.currentTimeMillis() - guard.clock.getAsLong()) < 60_000);
        guard.clock = () -> now[0];
        StepInstituteGuard.Step started = guard.step(NodeType.CALL_AI);
        started.uses("userId", "userId", Kind.PERSON, "other-1");
        when(records.ofOtherInstitutes(any(), anyCollection(), anyString()))
                .thenThrow(new IllegalStateException("no connection for user-1")).thenReturn(Set.of("other-1"));
        nextStep(guard, "other-1");
        assertEquals(List.of(lookupFailed("log")), lines());
        startAgain();

        // Neither the steps that come now nor one that named its records before.
        for (long later : new long[] {0, 5_000, 29_999}) {
            now[0] = 5_000_000 + later;
            assertNull(nextStep(guard, "other-1"));
        }
        assertNull(started.check());
        verify(records, never()).ofOtherInstitutes(any(), anyCollection(), anyString());
        assertEquals(List.of(), lines());
        // What needs no lookup is compared all the time.
        StepInstituteGuard.Step sender = guard.step(NodeType.COMBOT);
        assertEquals(OTHER, sender.institute("instituteId", OTHER));
        assertNull(sender.check());
        assertEquals(List.of(line("log", "COMBOT", "instituteId", "instituteId")), lines());
        startAgain();

        now[0] = 5_030_000;
        for (int i = 0; i < 2; i++) {
            assertNull(nextStep(guard, "other-1"));
        }
        verify(records, times(2)).ofOtherInstitutes(any(), anyCollection(), anyString());
        assertEquals(Collections.nCopies(2, line("log", "CALL_AI", "userId", "userId")), lines());
    }

    @Test
    void whenTheRecordsCanBeReadAgainAnEnforcedStepRunsAtOnce() {
        when(records.ofOtherInstitutes(any(), anyCollection(), anyString()))
                .thenThrow(new IllegalStateException("no connection for user-1")).thenReturn(Set.of("other-1"));
        StepInstituteGuard guard = guard("enforce");
        assertEquals(StepInstituteGuard.NOT_CHECKED, nextStep(guard, "user-1"));
        assertNull(nextStep(guard, "user-1"));
        assertEquals(otherRecord("userId"), nextStep(guard, "other-1"));
        assertEquals(List.of(lookupFailed("enforce"), line("enforce", "CALL_AI", "userId", "userId")), lines());
    }

    // ── the lines ─────────────────────────────────────────────────────────────

    @Test
    void theLinesShowAnIdOnlyWhenItLooksLikeOne() {
        WorkflowRun.set(new WorkflowRun("wf\n1", "someone@example.com"));
        StepInstituteGuard.Step step = guard("log").step(NodeType.QUERY);
        step.institute("fetch_live_sessions", OTHER);
        step.check();
        assertEquals(List.of("WORKFLOW_OTHER_INSTITUTE step=QUERY what=fetch_live_sessions param=instituteId "
                + "workflowId=invalid instituteId=invalid mode=log"), lines());
    }

    @Test
    void theLinesNameNoValueOfAStep() {
        StepInstituteGuard.Step step = guard("log").step(NodeType.QUERY);
        step.institute("fetch_live_sessions", "someone@example.com");
        step.uses("fetch_live_session_participants", "liveSessionId", Kind.LIVE_SESSION, "other-919800000000");
        step.check();
        assertEquals(2, lines().size());
        assertTrue(lines().stream().noneMatch(l -> l.contains("@") || l.contains("9198")), lines().toString());
    }

    // ── the run log ───────────────────────────────────────────────────────────

    @Test
    void aRefusedStepWithoutAnEntryOfItsOwnGetsOneInTheRunLog() {
        guard("enforce").logRefusal(context(OWN), NodeType.COMBOT, "why");
        verify(runLog).startNodeExecution(eq("exec-1"), eq("node-1"), eq(NodeType.COMBOT), any());
        assertFailedInTheRunLog("why");
        startAgain();

        // A webhook's run has no execution to write to.
        Map<String, Object> context = context(OWN);
        context.remove("executionId");
        guard("enforce").logRefusal(context, NodeType.COMBOT, "why");
        verify(runLog, never()).startNodeExecution(anyString(), anyString(), any(NodeType.class), any());
        verify(runLog, never()).completeNodeExecution(any(), any(ExecutionLogStatus.class), any(), any());
    }

    @Test
    void aRefusalIsToldFromAnyOtherError() {
        assertTrue(StepInstituteGuard.isRefusal(OTHER_INSTITUTE));
        assertTrue(StepInstituteGuard.isRefusal(otherRecord("batchId")));
        assertTrue(StepInstituteGuard.isRefusal(StepInstituteGuard.NOT_CHECKED));
        assertFalse(StepInstituteGuard.isRefusal("No ABANDONED_CART entry found"));
        assertFalse(StepInstituteGuard.isRefusal(null));
        assertFalse(StepInstituteGuard.isRefusal(5));
    }

    // ── names in expressions ──────────────────────────────────────────────────

    @Test
    void anExpressionReadsNamesInTheWorkflowsInstituteWhenEnforced() {
        assertEquals(OTHER, guard("off").forExpression(OTHER));
        assertEquals(OTHER, guard("log").forExpression(OTHER));
        assertEquals(OWN, guard("enforce").forExpression(OTHER));
        assertEquals(OWN, guard("enforce").forExpression(null));
        assertEquals(List.of(), lines());
    }

    // ── the setting ───────────────────────────────────────────────────────────

    @Test
    void anyOtherValueIsReadAsLogAndTheValueInForceIsWrittenAtStartup() {
        Map<String, String> read = new LinkedHashMap<>();
        read.put("off", "off");
        read.put(" ENFORCE ", "enforce");
        read.put("Log", "log");
        read.put("", "log");
        read.put("true", "log");
        read.put(null, "log");
        List<String> expected = new ArrayList<>();
        read.forEach((value, inForce) -> {
            ReflectionTestUtils.invokeMethod(guard(value), "logSetting");
            expected.add("Institute a workflow step acts for: workflow.own-institute.mode=" + inForce + ".");
        });
        assertEquals(expected, lines());
    }

    @Test
    void theDeploymentStartsInLogMode() throws Exception {
        Properties declared = new Properties();
        try (InputStream in = getClass().getResourceAsStream("/application.properties")) {
            declared.load(in);
        }
        assertEquals("${WORKFLOW_OWN_INSTITUTE_MODE:log}", declared.getProperty("workflow.own-institute.mode"));
        Value injected = (Value) StepInstituteGuard.class.getConstructors()[0].getParameterAnnotations()[2][0];
        assertEquals("${workflow.own-institute.mode:log}", injected.value());
    }
}
