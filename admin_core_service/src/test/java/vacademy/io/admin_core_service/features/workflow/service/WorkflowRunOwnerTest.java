package vacademy.io.admin_core_service.features.workflow.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import vacademy.io.admin_core_service.features.institute.repository.InstituteRepository;
import vacademy.io.admin_core_service.features.workflow.engine.NodeHandler;
import vacademy.io.admin_core_service.features.workflow.engine.NodeHandlerRegistry;
import vacademy.io.admin_core_service.features.workflow.engine.WorkflowRun;
import vacademy.io.admin_core_service.features.workflow.entity.NodeTemplate;
import vacademy.io.admin_core_service.features.workflow.entity.Workflow;
import vacademy.io.admin_core_service.features.workflow.entity.WorkflowNodeMapping;
import vacademy.io.admin_core_service.features.workflow.repository.NodeTemplateRepository;
import vacademy.io.admin_core_service.features.workflow.repository.WorkflowNodeMappingRepository;
import vacademy.io.admin_core_service.features.workflow.repository.WorkflowRepository;
import vacademy.io.admin_core_service.features.workflow.spel.SpelEvaluator;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * The run a node handler sees ({@link WorkflowRun}) is that of the workflow's own row, whatever the
 * start data or an earlier node put on the context, and it ends with the run.
 */
class WorkflowRunOwnerTest {

    private final WorkflowRepository workflows = mock(WorkflowRepository.class);
    private final WorkflowNodeMappingRepository mappings = mock(WorkflowNodeMappingRepository.class);
    private final NodeTemplateRepository templates = mock(NodeTemplateRepository.class);
    private final NodeHandlerRegistry handlers = mock(NodeHandlerRegistry.class);
    private final NodeHandler handler = mock(NodeHandler.class);
    private final WorkflowEngineService engine = new WorkflowEngineService(workflows, mappings, templates, handlers,
            mock(SpelEvaluator.class), new ObjectMapper(), mock(InstituteRepository.class));

    private final List<WorkflowRun> seen = new ArrayList<>();

    @BeforeEach
    void setUp() {
        when(handlers.getHandler(anyString())).thenReturn(handler);
        workflow("wf-1", "inst-1", "first", "second");
        workflow("wf-2", "inst-2", "only");
    }

    @AfterEach
    void tearDown() {
        WorkflowRun.set(null);
    }

    private void workflow(String id, String instituteId, String... nodes) {
        Workflow row = new Workflow();
        row.setId(id);
        row.setName(id);
        row.setInstituteId(instituteId);
        when(workflows.findById(id)).thenReturn(Optional.of(row));
        List<WorkflowNodeMapping> rows = new ArrayList<>();
        List<NodeTemplate> own = new ArrayList<>();
        for (int i = 0; i < nodes.length; i++) {
            String node = id + "-" + nodes[i];
            rows.add(WorkflowNodeMapping.builder().id("m-" + node).workflowId(id).nodeTemplateId(node).nodeOrder(i)
                    .isStartNode(i == 0).isEndNode(i == nodes.length - 1).build());
            NodeTemplate template = new NodeTemplate();
            template.setId(node);
            template.setInstituteId(instituteId);
            template.setNodeType("ANY");
            template.setConfigJson(i == nodes.length - 1 ? "{}"
                    : "{\"routing\":[{\"type\":\"goto\",\"targetNodeId\":\"" + id + "-" + nodes[i + 1] + "\"}]}");
            own.add(template);
        }
        when(mappings.findByWorkflowIdOrderByNodeOrderAsc(id)).thenReturn(rows);
        when(templates.findByInstituteIdAndStatus(instituteId, "ACTIVE")).thenReturn(own);
    }

    @Test
    void everyNodeSeesTheInstituteOfTheWorkflowsOwnRow() {
        when(handler.handle(any(), anyString(), any(), anyInt())).thenAnswer(call -> {
            seen.add(WorkflowRun.current());
            // A node may put any key on the context.
            return Map.of("instituteId", "inst-2", "workflowId", "wf-2");
        });

        Map<String, Object> context = engine.run("wf-1", new HashMap<>(Map.of("instituteId", "inst-2", "workflowId", "wf-2")));

        assertThat(seen).containsExactly(new WorkflowRun("wf-1", "inst-1"), new WorkflowRun("wf-1", "inst-1"));
        assertThat(context).containsEntry("instituteId", "inst-2");
        assertThat(WorkflowRun.current()).isNull();
    }

    @Test
    void aRunInsideARunPutsTheOuterOneBack() {
        when(handler.handle(any(), anyString(), any(), anyInt())).thenAnswer(call -> {
            seen.add(WorkflowRun.current());
            if (seen.size() == 1) {
                engine.run("wf-2", new HashMap<>());
                seen.add(WorkflowRun.current());
            }
            return Map.of();
        });

        engine.run("wf-1", new HashMap<>());

        assertThat(seen).containsExactly(new WorkflowRun("wf-1", "inst-1"), new WorkflowRun("wf-2", "inst-2"),
                new WorkflowRun("wf-1", "inst-1"), new WorkflowRun("wf-1", "inst-1"));
        assertThat(WorkflowRun.current()).isNull();
    }

    @Test
    void theRunEndsWhenANodeFailsOrTheWorkflowIsNotThere() {
        when(handler.handle(any(), anyString(), any(), anyInt())).thenThrow(new IllegalStateException("no"));
        engine.run("wf-1", new HashMap<>());
        assertThat(WorkflowRun.current()).isNull();

        when(workflows.findById("gone")).thenReturn(Optional.empty());
        engine.run("gone", new HashMap<>());
        assertThat(WorkflowRun.current()).isNull();

        when(mappings.findByWorkflowIdOrderByNodeOrderAsc("wf-2")).thenThrow(new IllegalStateException("no"));
        WorkflowRun outer = new WorkflowRun("wf-0", "inst-0");
        WorkflowRun.set(outer);
        engine.run("wf-2", new HashMap<>());
        assertThat(WorkflowRun.current()).isEqualTo(outer);
    }
}
