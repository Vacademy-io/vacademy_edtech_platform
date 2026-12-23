package vacademy.io.admin_core_service.features.workflow.engine;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;
import vacademy.io.admin_core_service.core.security.RecordInstituteResolver.Kind;
import vacademy.io.admin_core_service.features.audience.entity.AudienceResponse;
import vacademy.io.admin_core_service.features.audience.entity.LeadStatus;
import vacademy.io.admin_core_service.features.audience.repository.AudienceResponseRepository;
import vacademy.io.admin_core_service.features.audience.repository.LeadStatusRepository;
import vacademy.io.admin_core_service.features.audience.repository.UserLeadProfileRepository;
import vacademy.io.admin_core_service.features.audience.service.LeadStatusService;
import vacademy.io.admin_core_service.features.audience.service.LeadTierService;
import vacademy.io.admin_core_service.features.audience.service.UserLeadProfileService;
import vacademy.io.admin_core_service.features.telephony.core.AiCallNodeDispatcher;
import vacademy.io.admin_core_service.features.telephony.core.AiCallingSettingsService;
import vacademy.io.admin_core_service.features.telephony.core.dto.AiCallRequestDTO;
import vacademy.io.admin_core_service.features.telephony.core.dto.AiCallingSettingsPojo;
import vacademy.io.admin_core_service.features.telephony.persistence.repository.TelephonyCallLogRepository;
import vacademy.io.admin_core_service.features.telephony.queue.AiCallQueueService;
import vacademy.io.admin_core_service.features.workflow.repository.WorkflowExecutionRepository;
import vacademy.io.admin_core_service.features.workflow.repository.WorkflowExecutionStateRepository;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

/** CALL_AI, SET_LEAD_STATUS and SET_LEAD_TIER act on the leads and people of the workflow's institute. */
class OwnInstituteLeadStepsTest extends OwnInstituteTestBase {

    private static final String COHORT = "{\"forEach\":{\"source\":\"#ctx['people']\"}}";

    private final AiCallNodeDispatcher calls = mock(AiCallNodeDispatcher.class);
    private final WorkflowExecutionStateRepository paused = mock(WorkflowExecutionStateRepository.class);
    private final AiCallingSettingsService settings = mock(AiCallingSettingsService.class);

    private final LeadStatusRepository statuses = mock(LeadStatusRepository.class);
    private final LeadStatusService leadStatuses = mock(LeadStatusService.class);

    private final AudienceResponseRepository responses = mock(AudienceResponseRepository.class);
    private final UserLeadProfileService profiles = mock(UserLeadProfileService.class);
    private final LeadTierService tiers = mock(LeadTierService.class);

    @BeforeEach
    void everyInstituteHasTheStatusTheTierAndCalling() {
        AiCallingSettingsPojo on = new AiCallingSettingsPojo();
        on.setEnabled(true);
        on.setCallingShifts(List.of()); // no calling hours: a call is placed at any time of day
        when(settings.get(anyString())).thenReturn(on);
        when(statuses.findByInstituteIdAndStatusKey(anyString(), eq("CONTACTED"))).thenAnswer(call -> {
            LeadStatus status = new LeadStatus();
            status.setId("status-of-" + call.getArgument(0));
            return Optional.of(status);
        });
        when(tiers.isKnownTier(anyString(), eq("HOT"))).thenReturn(true);
        when(responses.findById(anyString())).thenAnswer(call -> Optional.of(
                AudienceResponse.builder().id(call.getArgument(0)).userId("user-of-" + call.getArgument(0)).build()));
    }

    private static Map<String, Object> context(String instituteId, String... keysAndValues) {
        Map<String, Object> context = context(instituteId);
        for (int i = 0; i < keysAndValues.length; i += 2) {
            context.put(keysAndValues[i], keysAndValues[i + 1]);
        }
        return context;
    }

    private void nextMode() {
        startAgain();
        clearInvocations(calls, paused, leadStatuses, profiles, responses);
    }

    // ── CALL_AI, one person ───────────────────────────────────────────────────

    private Map<String, Object> call(String mode, Map<String, Object> context, String config) {
        return new CallAiNodeHandler(calls, mock(AiCallQueueService.class), settings,
                mock(UserLeadProfileRepository.class), paused, mock(WorkflowExecutionRepository.class), spel,
                mock(TelephonyCallLogRepository.class), guard(mode)).handle(context, config, Map.of(), 0);
    }

    private AiCallRequestDTO queued() {
        ArgumentCaptor<AiCallRequestDTO> request = ArgumentCaptor.forClass(AiCallRequestDTO.class);
        verify(calls).enqueue(request.capture(), any());
        return request.getValue();
    }

    /** The call of {@code context} is queued in off and log mode, and refused with {@code sentence} in enforce. */
    private void assertCalledUnlessEnforced(Map<String, Object> context, String what, String param, String sentence) {
        Set<String> keysOfTheAnswer = null;
        for (String mode : MODES) {
            Map<String, Object> result = call(mode, new HashMap<>(context), "{}");
            if ("enforce".equals(mode)) {
                assertEquals(sentence, result.get("error"));
                assertNull(result.get("aiCallQueued"));
                verifyNoInteractions(calls, paused);
                assertFailedInTheRunLog(sentence);
            } else {
                assertEquals(true, result.get("aiCallQueued"), mode);
                assertEquals(context.get("instituteId"), queued().getInstituteId(), mode);
                verify(paused).save(any());
                assertTrue(keysOfTheAnswer == null || keysOfTheAnswer.equals(result.keySet()), mode);
                keysOfTheAnswer = result.keySet();
            }
            assertLine(mode, "CALL_AI", what, param);
            nextMode();
        }
    }

    @Test
    void aCallForAnotherInstituteIsQueuedInLogModeAndNotWhenEnforced() {
        assertCalledUnlessEnforced(context(OTHER, "userId", "user-1", "phone", "910000000001"),
                "instituteId", "instituteId", OTHER_INSTITUTE);
    }

    @Test
    void aCallToAPersonOfAnotherInstituteIsQueuedInLogModeAndNotWhenEnforced() {
        assertCalledUnlessEnforced(context(OWN, "userId", "other-user"), "userId", "userId", otherRecord("userId"));
        assertCalledUnlessEnforced(context(OWN, "leadUserId", "other-user", "userId", "user-1"),
                "leadUserId", "userId", otherRecord("userId"));
    }

    @Test
    void aCallAboutALeadOfAnotherInstituteIsQueuedInLogModeAndNotWhenEnforced() {
        assertCalledUnlessEnforced(context(OWN, "responseId", "other-lead", "userId", "user-1"),
                "responseId", "responseId", otherRecord("responseId"));
        assertCalledUnlessEnforced(context(OWN, "leadId", "other-lead", "phone", "910000000001"),
                "leadId", "responseId", otherRecord("responseId"));
    }

    /** Makes {@code id} a record of another institute, and one of this kind only. */
    private void onlyAmong(Kind kind, String id) {
        when(records.ofOtherInstitutes(any(), anyCollection(), eq(OWN))).thenAnswer(call -> {
            Collection<String> ids = call.getArgument(1);
            return call.getArgument(0) == kind && ids.contains(id) ? Set.of(id) : Set.of();
        });
    }

    @Test
    void aCallUnderALeadABatchOrARowOfAnotherInstituteIsQueuedInLogModeAndNotWhenEnforced() {
        for (Kind kind : List.of(Kind.LEAD, Kind.PACKAGE_SESSION, Kind.ENROLMENT)) {
            onlyAmong(kind, "subject-1");
            assertCalledUnlessEnforced(context(OWN, "userId", "user-1", "responseId", "lead-1",
                            "subjectType", "PACKAGE_SESSION_STUDENT", "subjectId", "subject-1"),
                    "subjectId", "subjectId", otherRecord("subjectId"));
        }
    }

    @Test
    void aSubjectThatIsTheLeadItselfIsLookedUpAsTheLeadOnly() {
        for (String mode : List.of("log", "enforce")) {
            assertEquals(true, call(mode, context(OWN, "responseId", "lead-1", "subjectId", "lead-1"), "{}").get("aiCallQueued"));
            verify(records).ofOtherInstitutes(Kind.LEAD, Set.of("lead-1"), OWN);
            verifyNoMoreInteractions(records);
            nextMode();
        }
    }

    @Test
    void aCallToTheWorkflowsOwnPeopleIsQueuedInEveryMode() {
        // The person of the event is the institute's own, whatever the stored rows say by now.
        WorkflowRun.set(new WorkflowRun("wf-1", OWN, Set.of("other-user")));
        List<Map<String, Object>> rightful = List.of(
                context(OWN, "userId", "user-1", "responseId", "lead-1"),
                context(OWN, "userId", "other-user"),
                context(OWN, "userId", "user-1", "subjectType", "PACKAGE_SESSION_STUDENT", "subjectId", "batch-1"),
                context(OWN, "phone", "910000000001"));
        for (Map<String, Object> context : rightful) {
            for (String mode : MODES) {
                assertEquals(true, call(mode, new HashMap<>(context), "{}").get("aiCallQueued"), mode + " " + context);
                assertEquals(OWN, queued().getInstituteId(), mode);
                nextMode();
            }
        }
        assertEquals(List.of(), lines());
    }

    // ── CALL_AI, a list of people ─────────────────────────────────────────────

    /** People of the institute in batch-1 of its own, and {@code others}, who come without a batch. */
    private static List<Map<String, Object>> people(int own, String... others) {
        List<Map<String, Object>> people = new ArrayList<>(IntStream.range(0, own)
                .mapToObj(i -> Map.<String, Object>of("userId", "user-" + i, "packageSessionId", "batch-1")).toList());
        for (String other : others) {
            people.add(Map.of("userId", other));
        }
        return people;
    }

    @Test
    void aListWithAPersonOfAnotherInstituteIsCalledInLogModeAndNobodyWhenEnforced() {
        for (String mode : MODES) {
            Map<String, Object> context = context(OWN);
            context.put("people", people(3, "other-1", "other-2"));
            Map<String, Object> result = call(mode, context, COHORT);
            if ("enforce".equals(mode)) {
                assertEquals(Map.of("error", otherRecord("userId"), "aiCallCohortError", otherRecord("userId")), result);
                verifyNoInteractions(calls);
                assertFailedInTheRunLog(otherRecord("userId"));
            } else {
                assertEquals(5, result.get("aiCallCohortQueued"), mode);
                assertEquals(true, result.get("aiCallDone"), mode);
                verify(calls, times(5)).enqueue(any());
            }
            assertEquals("off".equals(mode) ? List.of() : List.of(line(mode, "CALL_AI", "item", "userId") + " count=2"),
                    lines(), mode);
            nextMode();
        }
    }

    @Test
    void aListUnderABatchOfAnotherInstituteIsCalledInLogModeAndNobodyWhenEnforced() {
        for (String mode : MODES) {
            Map<String, Object> context = context(OWN, "subjectId", "other-batch-1");
            List<Map<String, Object>> people = people(2, "user-without-a-batch");
            people.add(Map.of("userId", "user-3", "packageSessionId", "other-batch-2"));
            context.put("people", people);
            Map<String, Object> result = call(mode, context, COHORT);
            assertEquals("enforce".equals(mode) ? otherRecord("subjectId") : null, result.get("error"), mode);
            verify(calls, times("enforce".equals(mode) ? 0 : 4)).enqueue(any());
            assertEquals("off".equals(mode) ? List.of() : List.of(line(mode, "CALL_AI", "item", "subjectId") + " count=2"),
                    lines(), mode);
            nextMode();
        }
    }

    @Test
    void aSubjectNoCallOfTheListIsUnderKeepsNobodyFromBeingCalled() {
        for (String mode : MODES) {
            Map<String, Object> context = context(OWN, "subjectId", "other-batch-1");
            List<Map<String, Object>> people = people(2);
            people.add(Map.of("packageSessionId", "other-batch-2"));
            context.put("people", people);
            Map<String, Object> result = call(mode, context, COHORT);
            assertEquals(2, result.get("aiCallCohortQueued"), mode);
            assertEquals(1, result.get("aiCallCohortSkipped"), mode);
            nextMode();
        }
        assertEquals(List.of(), lines());
    }

    @Test
    void aListForAnotherInstituteIsCalledInLogModeAndNobodyWhenEnforced() {
        for (String mode : MODES) {
            Map<String, Object> context = context(OTHER);
            context.put("people", people(2));
            Map<String, Object> result = call(mode, context, COHORT);
            assertEquals("enforce".equals(mode) ? OTHER_INSTITUTE : null, result.get("error"), mode);
            verify(calls, times("enforce".equals(mode) ? 0 : 2)).enqueue(any());
            assertLine(mode, "CALL_AI", "instituteId", "instituteId");
            nextMode();
        }
    }

    @Test
    void aListOfTheWorkflowsOwnPeopleIsLookedUpOnceAndCalledInEveryMode() {
        for (String mode : MODES) {
            Map<String, Object> context = context(OWN);
            context.put("people", people(5000));
            assertEquals(5000, call(mode, context, COHORT).get("aiCallCohortQueued"), mode);
            verify(calls, times(5000)).enqueue(any());
            int lookups = "off".equals(mode) ? 0 : 1;
            verify(records, times(lookups)).ofOtherInstitutes(eq(Kind.PERSON), anyCollection(), eq(OWN));
            verify(records, times(lookups)).ofOtherInstitutes(Kind.LEAD, Set.of("batch-1"), OWN);
            verify(records, times(lookups)).ofOtherInstitutes(Kind.PACKAGE_SESSION, Set.of("batch-1"), OWN);
            verify(records, times(lookups)).ofOtherInstitutes(Kind.ENROLMENT, Set.of("batch-1"), OWN);
            verifyNoMoreInteractions(records);
            assertEquals(List.of(), lines(), mode);
            nextMode();
        }
    }

    // ── SET_LEAD_STATUS ───────────────────────────────────────────────────────

    private Map<String, Object> setStatus(String mode, Map<String, Object> context) {
        SetLeadStatusNodeHandler handler = new SetLeadStatusNodeHandler(statuses, guard(mode));
        ReflectionTestUtils.setField(handler, "leadStatusService", leadStatuses);
        return handler.handle(context, "{\"statusKey\":\"CONTACTED\"}", Map.of(), 0);
    }

    @Test
    void theStatusOfALeadOfAnotherInstituteChangesInLogModeAndNotWhenEnforced() {
        for (String mode : MODES) {
            Map<String, Object> result = setStatus(mode, context(OWN, "responseId", "other-lead"));
            if ("enforce".equals(mode)) {
                assertEquals(Map.of("error", otherRecord("responseId")), result);
                verifyNoInteractions(leadStatuses);
                assertFailedInTheRunLog(otherRecord("responseId"));
            } else {
                assertEquals(true, result.get("leadStatusChanged"), mode);
                verify(leadStatuses).changeLeadStatus("other-lead", "status-of-inst-1", null, "AI_WORKFLOW");
            }
            assertLine(mode, "SET_LEAD_STATUS", "responseId", "responseId");
            nextMode();
        }
    }

    @Test
    void aStatusOfAnotherInstituteIsUsedInLogModeAndNotWhenEnforced() {
        for (String mode : MODES) {
            Map<String, Object> result = setStatus(mode, context(OTHER, "leadId", "lead-1"));
            if ("enforce".equals(mode)) {
                assertEquals(Map.of("error", OTHER_INSTITUTE), result);
                verifyNoInteractions(leadStatuses);
            } else {
                verify(leadStatuses).changeLeadStatus("lead-1", "status-of-inst-2", null, "AI_WORKFLOW");
            }
            assertLine(mode, "SET_LEAD_STATUS", "instituteId", "instituteId");
            nextMode();
        }
    }

    @Test
    void theStatusOfALeadOfTheWorkflowsInstituteChangesInEveryMode() {
        for (String mode : MODES) {
            assertEquals(true, setStatus(mode, context(OWN, "responseId", "lead-1")).get("leadStatusChanged"), mode);
            verify(leadStatuses).changeLeadStatus("lead-1", "status-of-inst-1", null, "AI_WORKFLOW");
            nextMode();
        }
        assertEquals(List.of(), lines());
    }

    // ── SET_LEAD_TIER ─────────────────────────────────────────────────────────

    private Map<String, Object> setTier(String mode, Map<String, Object> context) {
        SetLeadTierNodeHandler handler = new SetLeadTierNodeHandler(responses, guard(mode));
        ReflectionTestUtils.setField(handler, "userLeadProfileService", profiles);
        ReflectionTestUtils.setField(handler, "leadTierService", tiers);
        return handler.handle(context, "{\"tierKey\":\"hot\"}", Map.of(), 0);
    }

    private void assertTierSetUnlessEnforced(Map<String, Object> context, String person, String what, String param) {
        for (String mode : MODES) {
            Map<String, Object> result = setTier(mode, new HashMap<>(context));
            if ("enforce".equals(mode)) {
                assertEquals(Map.of("error", otherRecord(param)), result);
                verifyNoInteractions(profiles);
                assertFailedInTheRunLog(otherRecord(param));
            } else {
                assertEquals(true, result.get("leadTierChanged"), mode);
                verify(profiles).updateLeadTier(person, OWN, "HOT");
            }
            assertLine(mode, "SET_LEAD_TIER", what, param);
            nextMode();
        }
    }

    @Test
    void theTierOfALeadOrPersonOfAnotherInstituteIsSetInLogModeAndNotWhenEnforced() {
        assertTierSetUnlessEnforced(context(OWN, "leadId", "other-lead"), "user-of-other-lead", "leadId", "responseId");
        assertTierSetUnlessEnforced(context(OWN, "leadUserId", "other-user"), "other-user", "leadUserId", "userId");
    }

    @Test
    void theTierOfALeadOfTheWorkflowsInstituteIsSetInEveryMode() {
        for (String mode : MODES) {
            assertEquals(true, setTier(mode, context(OWN, "responseId", "lead-1")).get("leadTierChanged"), mode);
            verify(profiles).updateLeadTier("user-of-lead-1", OWN, "HOT");
            nextMode();
            assertEquals(true, setTier(mode, context(OWN, "userId", "user-1")).get("leadTierChanged"), mode);
            verify(profiles).updateLeadTier("user-1", OWN, "HOT");
            nextMode();
        }
        assertEquals(List.of(), lines());
    }

    @Test
    void theTierInAnotherInstituteIsSetInLogModeAndNotWhenEnforced() {
        for (String mode : MODES) {
            Map<String, Object> result = setTier(mode, context(OTHER, "userId", "user-1"));
            if ("enforce".equals(mode)) {
                assertEquals(Map.of("error", OTHER_INSTITUTE), result);
                verifyNoInteractions(profiles);
            } else {
                verify(profiles).updateLeadTier("user-1", OTHER, "HOT");
            }
            assertLine(mode, "SET_LEAD_TIER", "instituteId", "instituteId");
            nextMode();
        }
    }
}
