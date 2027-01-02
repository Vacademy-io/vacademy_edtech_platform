package vacademy.io.admin_core_service.features.workflow.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import vacademy.io.admin_core_service.features.institute.repository.InstituteRepository;
import vacademy.io.admin_core_service.features.workflow.engine.NodeHandlerRegistry;
import vacademy.io.admin_core_service.features.workflow.engine.WorkflowRun;
import vacademy.io.admin_core_service.features.workflow.entity.Workflow;
import vacademy.io.admin_core_service.features.workflow.repository.NodeTemplateRepository;
import vacademy.io.admin_core_service.features.workflow.repository.WorkflowNodeMappingRepository;
import vacademy.io.admin_core_service.features.workflow.repository.WorkflowRepository;
import vacademy.io.admin_core_service.features.workflow.spel.SpelEvaluator;
import vacademy.io.admin_core_service.features.workflow.util.WorkflowSubjectResolver;
import vacademy.io.common.auth.dto.UserDTO;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * A run knows whom its event is about: the people the event names in the workflow's institute, not those a
 * person, a schedule or a webhook puts into the context, and not those of the run before it or of a run
 * inside it.
 */
class WorkflowRunPeopleTest {

    private final WorkflowSubjectResolver subjects = new WorkflowSubjectResolver(new ObjectMapper());

    @AfterEach
    void endTheRun() {
        WorkflowRun.set(null);
    }

    // ── the run ───────────────────────────────────────────────────────────────

    @Test
    void thePeopleAreThoseOfTheOneRunThatStarts() {
        String answer = WorkflowRun.forPeople("inst-1", Arrays.asList("user-1", null, "user-1"), () -> {
            assertEquals(new WorkflowRun("wf-1", "inst-1", Set.of("user-1")), WorkflowRun.starting("wf-1", "inst-1"));
            // A run that this one starts is about somebody else.
            assertEquals(new WorkflowRun("wf-2", "inst-1"), WorkflowRun.starting("wf-2", "inst-1"));
            return "done";
        });
        assertEquals("done", answer);
        assertEquals(new WorkflowRun("wf-3", "inst-1"), WorkflowRun.starting("wf-3", "inst-1"));
    }

    @Test
    void aWorkflowOfAnotherInstituteStartsWithoutThem() {
        for (String institute : Arrays.asList("inst-2", "", null)) {
            assertEquals(Set.of(), WorkflowRun.forPeople(institute, List.of("user-1"),
                    () -> WorkflowRun.starting("wf-1", "inst-1")).people(), "of " + institute);
        }
        assertEquals(Set.of(), WorkflowRun.forPeople(null, List.of("user-1"),
                () -> WorkflowRun.starting("wf-1", null)).people());
        assertEquals(Set.of("user-1"), WorkflowRun.forPeople("inst-1", List.of("user-1"),
                () -> WorkflowRun.starting("wf-1", "inst-1")).people());
    }

    @Test
    void aStartThatFailsLeavesNobodyForTheNextRun() {
        assertThrows(IllegalStateException.class, () -> WorkflowRun.forPeople("inst-1", List.of("user-1"), () -> {
            throw new IllegalStateException("no");
        }));
        assertEquals(Set.of(), WorkflowRun.starting("wf-1", "inst-1").people());
    }

    @Test
    void theEngineTakesThemForItsRun() {
        WorkflowRepository workflows = mock(WorkflowRepository.class);
        WorkflowNodeMappingRepository mappings = mock(WorkflowNodeMappingRepository.class);
        Workflow workflow = new Workflow();
        workflow.setId("wf-1");
        workflow.setInstituteId("inst-1");
        when(workflows.findById("wf-1")).thenReturn(Optional.of(workflow));
        List<WorkflowRun> seen = new ArrayList<>();
        when(mappings.findByWorkflowIdOrderByNodeOrderAsc("wf-1")).thenAnswer(call -> {
            seen.add(WorkflowRun.current());
            return List.of();
        });
        WorkflowEngineService engine = new WorkflowEngineService(workflows, mappings, mock(NodeTemplateRepository.class),
                mock(NodeHandlerRegistry.class), mock(SpelEvaluator.class), new ObjectMapper(), mock(InstituteRepository.class));

        WorkflowRun.forPeople("inst-1", List.of("user-1"), () -> engine.run("wf-1", new HashMap<>(Map.of("userId", "user-2"))));
        engine.run("wf-1", new HashMap<>(Map.of("userId", "user-2")));

        assertEquals(List.of(new WorkflowRun("wf-1", "inst-1", Set.of("user-1")), new WorkflowRun("wf-1", "inst-1")), seen);
        assertNull(WorkflowRun.current());
    }

    // ── the event ─────────────────────────────────────────────────────────────

    @Test
    void everyPersonAnEventNamesIsOneOfThem() {
        Map<String, Object> context = new HashMap<>();
        context.put("userId", "user-1");
        context.put("studentUserId", "user-2");
        context.put("learnerId", " ");
        context.put("leadUserId", "user-3");
        context.put("user", UserDTO.builder().id("user-4").build());
        context.put("student", Map.of("id", "user-5"));
        context.put("admin", UserDTO.builder().id("user-6").build());
        context.put("member", new UserDTO());
        // Not a person, or a person it does not say is one.
        context.put("counselorId", "user-7");
        context.put("instituteId", "inst-1");
        context.put("batch", Map.of("id", "ps-1"));
        context.put("nothing", null);
        assertEquals(Set.of("user-1", "user-2", "user-3", "user-4", "user-5", "user-6"), subjects.peopleOf(context));
        assertEquals(Set.of(), subjects.peopleOf(Map.of()));
        assertEquals(Set.of(), subjects.peopleOf(null));
    }

    /** The people the run of an event starts with. */
    private static Set<String> startedFor(WorkflowSubjectResolver resolver, Map<String, Object> event) {
        WorkflowTriggerServiceLogTest.Engine engine = new WorkflowTriggerServiceLogTest.Engine("LEAD_SUBMITTED");
        ReflectionTestUtils.setField(engine.service, "workflowSubjectResolver", resolver);
        List<WorkflowRun> runs = new ArrayList<>();
        when(engine.runner.run(anyString(), anyMap())).thenAnswer(call -> {
            runs.add(WorkflowRun.starting(call.getArgument(0), "inst-1"));
            return Map.of("done", true);
        });
        assertEquals(Map.of("done", true), engine.service.handleTriggerEvents("LEAD_SUBMITTED", "list-1", "inst-1", event));
        assertEquals(1, runs.size());
        return runs.get(0).people();
    }

    @Test
    void anEventStartsItsRunForThePeopleItNames() {
        assertEquals(Set.of("user-1", "user-2"), startedFor(subjects,
                new HashMap<>(Map.of("userId", "user-1", "user", UserDTO.builder().id("user-2").build()))));
        assertEquals(Set.of(), startedFor(subjects, new HashMap<>(Map.of("campaign", "x"))));
    }

    @Test
    void anEventWhosePeopleCannotBeReadStillRuns() {
        WorkflowSubjectResolver broken = mock(WorkflowSubjectResolver.class);
        when(broken.peopleOf(anyMap())).thenThrow(new IllegalStateException("no"));
        assertEquals(Set.of(), startedFor(broken, new HashMap<>(Map.of("userId", "user-1"))));
    }
}
